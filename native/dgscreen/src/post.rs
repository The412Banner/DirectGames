//! What happens to a game's frames between the game and the display when the user wants more than
//! they are: new frames in between (frame generation), a better enlargement, screen effects.
//!
//! One thread of its own with its own Vulkan device. It takes the game's buffers as they are, draws
//! into buffers of ours and hands those back; the engine shows them. The effects and the frame
//! generation are Bannerlator's (native/bannerlator). While nothing is switched on none of this
//! exists and frames go to the display untouched.

use crate::ndk::{log, Buffer};
use crate::turn;
use ash::vk;
use bwl_framegen::{Consumer, FrameGen, RunInput, VsyncSlot, VsyncTimeline};
use bwl_fx::{EffectsChain, EffectsControl, FxDevice, FxInput, FxOrder};
use std::collections::{HashMap, VecDeque};
use std::ffi::CStr;
use std::mem::ManuallyDrop;
use std::os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd};
use std::sync::mpsc;
use std::time::{Duration, Instant};

const SCENE: vk::Format = vk::Format::R8G8B8A8_UNORM;
/// Frames that may be on the graphics chip at once; the frame generation allows no more.
const SLOTS: usize = 2;
/// Buffers for the display: what it holds, what waits, and the next frame with three made ones.
const OUTS: usize = 10;

/// One frame of a game to work on.
pub struct Job {
    pub chain: u64,
    /// Which surface it was meant for; comes back unchanged.
    pub epoch: u32,
    /// Which of the game's buffers it is.
    pub index: usize,
    pub buffer: Buffer,
    pub ready: Option<OwnedFd>,
    /// The size it has on the display.
    pub shown: (i32, i32),
    /// When the display last changed its picture, and the time between two pictures (nanoseconds).
    pub last_vsync: u64,
    pub period: u64,
}

pub enum Work {
    Frame(Job),
    /// The display no longer needs this buffer of ours.
    Back { buffer: usize, fence: Option<OwnedFd> },
    /// These buffers of a game are gone.
    Forget(Vec<usize>),
}

/// A finished picture for the display.
pub struct Picture {
    pub buffer: Buffer,
    pub number: usize,
    pub size: (i32, i32),
    pub ready: Option<OwnedFd>,
    /// When it should appear (monotonic clock), 0 = as soon as possible.
    pub when: u64,
}

pub struct Made {
    pub chain: u64,
    pub epoch: u32,
    pub index: usize,
    /// Ends when the game's buffer has been read.
    pub done: Option<OwnedFd>,
    /// In the order they are to be shown; the game's own frame comes last.
    pub pictures: Vec<Picture>,
    pub failed: bool,
}

pub struct Post { send: mpsc::Sender<Work> }

impl Post {
    /// Starts the thread. `driver` is a driver file, None = the phone's own; `tell` gets every result, and None when the thread ends.
    pub fn start(driver: Option<String>, tell: impl Fn(Option<Made>) + Send + 'static) -> Option<Post> {
        let (send, receive) = mpsc::channel();
        std::thread::Builder::new().name("dgpost".into()).spawn(move || {
            // SAFETY: raises only this thread's priority; refused quietly where not allowed.
            unsafe { libc::setpriority(libc::PRIO_PROCESS, 0, -8) };
            run(driver, &tell, receive);
            tell(None);
        }).ok()?;
        Some(Post { send })
    }

    pub fn work(&self, w: Work) { let _ = self.send.send(w); }
}

fn run(driver: Option<String>, tell: &dyn Fn(Option<Made>), receive: mpsc::Receiver<Work>) {
    // SAFETY: this thread alone owns the device and everything made on it.
    let mut gpu = match unsafe { Gpu::open(driver) } {
        Ok(g) => Some(g),
        Err(e) => { log(&format!("effects and frame generation cannot run: {e}")); None }
    };
    let mut waiting = VecDeque::new();
    loop {
        let Some(w) = waiting.pop_front().or_else(|| receive.recv().ok()) else { return };
        match w {
            Work::Back { buffer, fence } => if let Some(g) = &mut gpu { g.back(buffer, fence) },
            Work::Forget(keys) => if let Some(g) = &mut gpu { unsafe { g.forget(&keys) } },
            Work::Frame(job) => {
                let (chain, epoch, index) = (job.chain, job.epoch, job.index);
                let made = match &mut gpu {
                    // SAFETY: see above.
                    Some(g) => unsafe {
                        // The buffers coming back are what the next frame is drawn into.
                        while g.room() < g.wanted() {
                            match receive.recv_timeout(Duration::from_millis(60)) {
                                Ok(Work::Back { buffer, fence }) => g.back(buffer, fence),
                                Ok(other) => waiting.push_back(other),
                                Err(_) => break,
                            }
                        }
                        g.frame(job)
                    },
                    None => Err("no graphics device".into()),
                };
                let made = made.unwrap_or_else(|e| {
                    log(&format!("a frame was not worked on: {e}"));
                    if e.contains("DEVICE_LOST") { gpu = None; }
                    Made { chain, epoch, index, done: None, pictures: Vec::new(), failed: true }
                });
                tell(Some(made));
            }
        }
    }
}

struct Imported { image: vk::Image, memory: vk::DeviceMemory, size: (u32, u32), _buffer: Buffer }

struct Out { image: Imported, buffer: Buffer, free: bool, fence: Option<OwnedFd> }

struct Slot {
    cmd: vk::CommandBuffer,
    done: vk::Fence,
    finished: vk::Semaphore,
    waits: Vec<vk::Semaphore>,
    scene: Option<(vk::Image, vk::DeviceMemory, (u32, u32))>,
    used: bool,
    small: Option<Tiny>,
}

/// A small copy of a picture that the processor can read, made in two steps so that nothing is skipped.
struct Tiny { half: (vk::Image, vk::DeviceMemory), image: (vk::Image, vk::DeviceMemory), buffer: vk::Buffer, memory: vk::DeviceMemory, at: *const u8, made: u64 }

struct Gpu {
    _entry: ash::Entry,
    instance: ash::Instance,
    dev: ash::Device,
    queue: vk::Queue,
    family: u32,
    foreign: u32,
    memory: vk::PhysicalDeviceMemoryProperties,
    buffers: ash::android::external_memory_android_hardware_buffer::Device,
    fds: ash::khr::external_semaphore_fd::Device,
    slots: Vec<Slot>,
    serial: u64,
    games: HashMap<usize, Imported>,
    outs: Vec<Out>,
    out_size: (u32, u32),
    /// Buffers of an earlier size that are still on the display: numbers below this are old.
    first_out: usize,
    /// Both must be gone before the device is.
    fx: ManuallyDrop<EffectsChain>,
    fg: ManuallyDrop<FrameGen>,
    pool: vk::CommandPool,
    since: Instant,
    done_frames: u32,
    /// Display buffers in plain rows, see dgdriver::plain.
    plain: bool,
}

fn vulkan_format(android: u32) -> Option<vk::Format> {
    Some(match android {
        1 | 2 => vk::Format::R8G8B8A8_UNORM,
        5 => vk::Format::B8G8R8A8_UNORM,
        0x16 => vk::Format::R16G16B16A16_SFLOAT,
        0x2b => vk::Format::A2B10G10R10_UNORM_PACK32,
        _ => return None,
    })
}

const WHOLE: vk::ImageSubresourceRange = vk::ImageSubresourceRange { aspect_mask: vk::ImageAspectFlags::COLOR, base_mip_level: 0, level_count: 1, base_array_layer: 0, layer_count: 1 };
const LAYER: vk::ImageSubresourceLayers = vk::ImageSubresourceLayers { aspect_mask: vk::ImageAspectFlags::COLOR, mip_level: 0, base_array_layer: 0, layer_count: 1 };

fn e(what: &'static str) -> impl Fn(vk::Result) -> String { move |r| format!("{what}: {r:?}") }

impl Gpu {
    /// The given driver, or the phone's own where that one does not start.
    unsafe fn open(driver: Option<String>) -> Result<Gpu, String> {
        if let Some(f) = driver {
            // Inside an app only this library can open one.
            let helper = libc::dlopen(c"libdgextra.so".as_ptr(), libc::RTLD_NOW);
            if !helper.is_null() {
                let open = libc::dlsym(helper, c"dg_open_driver".as_ptr());
                if !open.is_null() { let _ = dgdriver::OPENER.set(std::mem::transmute(open)); }
            }
            match Gpu::new(dgdriver::Source::File(f.into())) {
                Ok(g) => return Ok(g),
                Err(e) => log(&format!("that driver does not work here ({e}); the phone's own takes over")),
            }
        }
        Gpu::new(dgdriver::Source::Phone)
    }

    unsafe fn new(source: dgdriver::Source) -> Result<Gpu, String> {
        let driver = dgdriver::open(&source).map_err(|e| e.to_string())?;
        let entry = ash::Entry::from_static_fn(ash::StaticFn { get_instance_proc_addr: driver.gipa });
        let app = vk::ApplicationInfo::default().application_name(c"DirectGames").api_version(vk::API_VERSION_1_3);
        let instance = entry.create_instance(&vk::InstanceCreateInfo::default().application_info(&app), None).map_err(e("instance"))?;
        let gpu = *instance.enumerate_physical_devices().map_err(e("devices"))?.first().ok_or("no graphics chip")?;
        let family = instance.get_physical_device_queue_family_properties(gpu).iter()
            .position(|q| q.queue_flags.contains(vk::QueueFlags::GRAPHICS | vk::QueueFlags::COMPUTE)).ok_or("no graphics queue")? as u32;
        let have = instance.enumerate_device_extension_properties(gpu).map_err(e("extensions"))?;
        let has = |n: &CStr| have.iter().any(|x| x.extension_name_as_c_str() == Ok(n));
        let mut names = vec![vk::ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_NAME.as_ptr(), vk::KHR_EXTERNAL_SEMAPHORE_FD_NAME.as_ptr()];
        let foreign = if has(vk::EXT_QUEUE_FAMILY_FOREIGN_NAME) {
            names.push(vk::EXT_QUEUE_FAMILY_FOREIGN_NAME.as_ptr());
            vk::QUEUE_FAMILY_FOREIGN_EXT
        } else { vk::QUEUE_FAMILY_EXTERNAL };

        let mut fg = FrameGen::new();
        let mut chain = fg.device_features(&entry, &instance, gpu);
        let queues = [vk::DeviceQueueCreateInfo::default().queue_family_index(family).queue_priorities(&[1.0])];
        let mut info = vk::DeviceCreateInfo::default().queue_create_infos(&queues).enabled_extension_names(&names);
        let mut full = chain.is_some();
        if let Some(c) = &mut chain { info.p_next = c.p_next(); }
        let dev = match instance.create_device(gpu, &info, None) {
            Err(r) if full => {
                log(&format!("the driver refused LSFG's features ({r:?})"));
                full = false;
                info.p_next = std::ptr::null();
                instance.create_device(gpu, &info, None)
            }
            r => r,
        }.map_err(e("device"))?;
        let queue = dev.get_device_queue(family, 0);
        fg.device_ready(&entry, &instance, gpu, &dev, queue, family, full);

        let pool = dev.create_command_pool(&vk::CommandPoolCreateInfo::default().queue_family_index(family).flags(vk::CommandPoolCreateFlags::RESET_COMMAND_BUFFER), None).map_err(e("command pool"))?;
        let cmds = dev.allocate_command_buffers(&vk::CommandBufferAllocateInfo::default().command_pool(pool).command_buffer_count(SLOTS as u32)).map_err(e("commands"))?;
        let mut slots = Vec::new();
        for cmd in cmds {
            let mut export = vk::ExportSemaphoreCreateInfo::default().handle_types(vk::ExternalSemaphoreHandleTypeFlags::SYNC_FD);
            slots.push(Slot {
                cmd,
                done: dev.create_fence(&vk::FenceCreateInfo::default(), None).map_err(e("fence"))?,
                finished: dev.create_semaphore(&vk::SemaphoreCreateInfo::default().push_next(&mut export), None).map_err(e("semaphore"))?,
                waits: Vec::new(),
                scene: None,
                used: false,
                small: None,
            });
        }
        bwl_fx::set_log_sink(|_, m| log(m));
        bwl_framegen::set_session_log(|_, m| log(m));
        let control = EffectsControl::global().clone();
        control.set_order(FxOrder::FrameGenFirst);
        let mut fx = EffectsChain::new(FxDevice::new(&instance, &dev, gpu, family), control);
        fx.set_formats(SCENE, SCENE);
        let mut maker = vk::PhysicalDeviceDriverProperties::default();
        instance.get_physical_device_properties2(gpu, &mut vk::PhysicalDeviceProperties2::default().push_next(&mut maker));
        let plain = dgdriver::plain(maker.driver_id);
        log(&format!("effects and frame generation ready ({}){}", driver.how, if plain { ", buffers in plain rows" } else { "" }));
        Ok(Gpu {
            memory: instance.get_physical_device_memory_properties(gpu),
            buffers: ash::android::external_memory_android_hardware_buffer::Device::new(&instance, &dev),
            fds: ash::khr::external_semaphore_fd::Device::new(&instance, &dev),
            _entry: entry, instance, dev, queue, family, foreign, slots, serial: 0, games: HashMap::new(), outs: Vec::new(), out_size: (0, 0), first_out: 0,
            fx: ManuallyDrop::new(fx), fg: ManuallyDrop::new(fg), pool, since: Instant::now(), done_frames: 0, plain,
        })
    }

    /// How many display buffers the next frame needs, and how many are there.
    fn wanted(&self) -> usize { if self.outs.len() < OUTS { 0 } else { 1 + self.fg.extra_images() as usize } }
    fn room(&self) -> usize { self.outs.iter().filter(|o| o.free).count() }

    fn back(&mut self, number: usize, fence: Option<OwnedFd>) {
        if let Some(o) = number.checked_sub(self.first_out).and_then(|n| self.outs.get_mut(n)) { (o.free, o.fence) = (true, fence); }
    }

    unsafe fn destroy(&self, i: Imported) {
        self.dev.destroy_image(i.image, None);
        self.dev.free_memory(i.memory, None);
    }

    unsafe fn forget(&mut self, keys: &[usize]) {
        let gone: Vec<Imported> = keys.iter().filter_map(|k| self.games.remove(k)).collect();
        if gone.is_empty() { return; }
        let _ = self.dev.device_wait_idle();
        for i in gone { self.destroy(i); }
    }

    /// Makes an Android buffer usable as an image, without a copy.
    unsafe fn import(&self, buffer: &Buffer, usage: vk::ImageUsageFlags) -> Result<Imported, String> {
        let (w, h, android) = buffer.kind();
        let format = vulkan_format(android).ok_or_else(|| format!("a buffer of kind {android}"))?;
        let mut p = vk::AndroidHardwareBufferPropertiesANDROID::default();
        self.buffers.get_android_hardware_buffer_properties(buffer.raw() as *const _, &mut p).map_err(e("buffer"))?;
        let mut external = vk::ExternalMemoryImageCreateInfo::default().handle_types(vk::ExternalMemoryHandleTypeFlags::ANDROID_HARDWARE_BUFFER_ANDROID);
        let image = self.dev.create_image(&vk::ImageCreateInfo::default().image_type(vk::ImageType::TYPE_2D).format(format)
            .extent(vk::Extent3D { width: w, height: h, depth: 1 }).mip_levels(1).array_layers(1).samples(vk::SampleCountFlags::TYPE_1)
            .tiling(vk::ImageTiling::OPTIMAL).usage(usage).push_next(&mut external), None).map_err(e("image"))?;
        let mut from = vk::ImportAndroidHardwareBufferInfoANDROID::default().buffer(buffer.raw() as *mut _);
        let mut only = vk::MemoryDedicatedAllocateInfo::default().image(image);
        let memory = self.dev.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(p.allocation_size)
            .memory_type_index(p.memory_type_bits.trailing_zeros()).push_next(&mut from).push_next(&mut only), None);
        let memory = match memory { Ok(m) => m, Err(r) => { self.dev.destroy_image(image, None); return Err(format!("memory: {r:?}")); } };
        if let Err(r) = self.dev.bind_image_memory(image, memory, 0) {
            self.dev.destroy_image(image, None);
            self.dev.free_memory(memory, None);
            return Err(format!("bind: {r:?}"));
        }
        Ok(Imported { image, memory, size: (w, h), _buffer: buffer.clone() })
    }

    unsafe fn plain_image(&self, w: u32, h: u32) -> Result<(vk::Image, vk::DeviceMemory), String> {
        let image = self.dev.create_image(&vk::ImageCreateInfo::default().image_type(vk::ImageType::TYPE_2D).format(SCENE)
            .extent(vk::Extent3D { width: w, height: h, depth: 1 }).mip_levels(1).array_layers(1).samples(vk::SampleCountFlags::TYPE_1)
            .tiling(vk::ImageTiling::OPTIMAL).usage(vk::ImageUsageFlags::TRANSFER_SRC | vk::ImageUsageFlags::TRANSFER_DST | vk::ImageUsageFlags::SAMPLED), None).map_err(e("image"))?;
        let need = self.dev.get_image_memory_requirements(image);
        let kind = self.memory.memory_types_as_slice().iter().enumerate()
            .position(|(i, t)| need.memory_type_bits & 1 << i != 0 && t.property_flags.contains(vk::MemoryPropertyFlags::DEVICE_LOCAL))
            .unwrap_or(need.memory_type_bits.trailing_zeros() as usize) as u32;
        let memory = self.dev.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(need.size).memory_type_index(kind), None).map_err(e("memory"))?;
        self.dev.bind_image_memory(image, memory, 0).map_err(e("bind"))?;
        Ok((image, memory))
    }

    unsafe fn barrier(&self, cmd: vk::CommandBuffer, image: vk::Image, from: (vk::ImageLayout, vk::AccessFlags, u32), to: (vk::ImageLayout, vk::AccessFlags, u32)) {
        let b = vk::ImageMemoryBarrier::default().image(image).subresource_range(WHOLE).old_layout(from.0).new_layout(to.0)
            .src_access_mask(from.1).dst_access_mask(to.1).src_queue_family_index(from.2).dst_queue_family_index(to.2);
        self.dev.cmd_pipeline_barrier(cmd, vk::PipelineStageFlags::ALL_COMMANDS, vk::PipelineStageFlags::ALL_COMMANDS, vk::DependencyFlags::empty(), &[], &[], &[b]);
    }

    unsafe fn blit(&self, cmd: vk::CommandBuffer, from: vk::Image, layout: vk::ImageLayout, a: (u32, u32), to: vk::Image, b: (u32, u32), filter: vk::Filter) {
        let corner = |s: (u32, u32)| [vk::Offset3D::default(), vk::Offset3D { x: s.0 as i32, y: s.1 as i32, z: 1 }];
        let region = vk::ImageBlit::default().src_subresource(LAYER).dst_subresource(LAYER).src_offsets(corner(a)).dst_offsets(corner(b));
        self.dev.cmd_blit_image(cmd, from, layout, to, vk::ImageLayout::TRANSFER_DST_OPTIMAL, &[region], if a == b { vk::Filter::NEAREST } else { filter });
    }

    /// A display buffer to draw into.
    unsafe fn take_out(&mut self) -> Option<usize> {
        // The one that has waited longest is most likely done.
        if let Some(n) = self.outs.iter().position(|o| o.free && o.fence.as_ref().map_or(true, |f| dglink::wait_readable(f.as_raw_fd(), 0)))
            .or_else(|| (self.outs.len() >= OUTS).then(|| self.outs.iter().position(|o| o.free)).flatten()) {
            self.outs[n].free = false;
            return Some(n);
        }
        if self.outs.len() >= OUTS { return None; }
        let buffer = Buffer::rendered(self.out_size.0, self.out_size.1, self.plain)?;
        let image = self.import(&buffer, vk::ImageUsageFlags::TRANSFER_DST | vk::ImageUsageFlags::COLOR_ATTACHMENT).map_err(|e| log(&e)).ok()?;
        self.outs.push(Out { image, buffer, free: false, fence: None });
        Some(self.outs.len() - 1)
    }

    /// A semaphore of this slot that ends with `fence`.
    unsafe fn wait_for(&mut self, k: usize, n: usize, fence: OwnedFd) -> Result<vk::Semaphore, String> {
        while self.slots[k].waits.len() <= n {
            let s = self.dev.create_semaphore(&vk::SemaphoreCreateInfo::default(), None).map_err(e("semaphore"))?;
            self.slots[k].waits.push(s);
        }
        let s = self.slots[k].waits[n];
        self.fds.import_semaphore_fd(&vk::ImportSemaphoreFdInfoKHR::default().semaphore(s).flags(vk::SemaphoreImportFlags::TEMPORARY)
            .handle_type(vk::ExternalSemaphoreHandleTypeFlags::SYNC_FD).fd(fence.into_raw_fd())).map_err(e("fence"))?;
        Ok(s)
    }

    unsafe fn tiny(&self) -> Result<Tiny, String> {
        let half = self.plain_image(turn::W as u32 * 2, turn::H as u32 * 2)?;
        let image = self.plain_image(turn::W as u32, turn::H as u32)?;
        let size = (turn::W * turn::H * 4) as u64;
        let buffer = self.dev.create_buffer(&vk::BufferCreateInfo::default().size(size).usage(vk::BufferUsageFlags::TRANSFER_DST), None).map_err(e("buffer"))?;
        let need = self.dev.get_buffer_memory_requirements(buffer);
        use vk::MemoryPropertyFlags as M;
        let find = |want: M| self.memory.memory_types_as_slice().iter().enumerate().position(|(i, t)| need.memory_type_bits & 1 << i != 0 && t.property_flags.contains(want));
        let kind = find(M::HOST_VISIBLE | M::HOST_COHERENT | M::HOST_CACHED).or_else(|| find(M::HOST_VISIBLE | M::HOST_COHERENT)).ok_or("no memory to read")? as u32;
        let memory = self.dev.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(need.size).memory_type_index(kind), None).map_err(e("memory"))?;
        self.dev.bind_buffer_memory(buffer, memory, 0).map_err(e("bind"))?;
        let at = self.dev.map_memory(memory, 0, size, vk::MemoryMapFlags::empty()).map_err(e("map"))? as *const u8;
        Ok(Tiny { half, image, buffer, memory, at, made: 0 })
    }

    unsafe fn drop_tiny(&self, t: Tiny) {
        for (image, memory) in [t.half, t.image] { self.dev.destroy_image(image, None); self.dev.free_memory(memory, None); }
        self.dev.destroy_buffer(t.buffer, None);
        self.dev.free_memory(t.memory, None);
    }

    /// The small copy of `scene` for turn.rs; it is read when this slot comes round again.
    unsafe fn copy_small(&mut self, k: usize, scene: vk::Image, size: (u32, u32), when: u64) -> Result<(), String> {
        if self.slots[k].small.is_none() { self.slots[k].small = Some(self.tiny()?); }
        let cmd = self.slots[k].cmd;
        let t = self.slots[k].small.as_mut().ok_or("no copy")?;
        t.made = when;
        let (half, image, buffer) = (t.half.0, t.image.0, t.buffer);
        let (w, h) = (turn::W as u32, turn::H as u32);
        use vk::{AccessFlags as A, ImageLayout as L};
        const NONE: u32 = vk::QUEUE_FAMILY_IGNORED;
        self.barrier(cmd, half, (L::UNDEFINED, A::empty(), NONE), (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE));
        self.barrier(cmd, image, (L::UNDEFINED, A::empty(), NONE), (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE));
        self.blit(cmd, scene, L::GENERAL, size, half, (w * 2, h * 2), vk::Filter::LINEAR);
        self.barrier(cmd, half, (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE), (L::TRANSFER_SRC_OPTIMAL, A::TRANSFER_READ, NONE));
        self.blit(cmd, half, L::TRANSFER_SRC_OPTIMAL, (w * 2, h * 2), image, (w, h), vk::Filter::LINEAR);
        self.barrier(cmd, image, (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE), (L::TRANSFER_SRC_OPTIMAL, A::TRANSFER_READ, NONE));
        let region = vk::BufferImageCopy::default().image_subresource(LAYER).image_extent(vk::Extent3D { width: w, height: h, depth: 1 });
        self.dev.cmd_copy_image_to_buffer(cmd, image, L::TRANSFER_SRC_OPTIMAL, buffer, &[region]);
        let b = vk::BufferMemoryBarrier::default().buffer(buffer).size(vk::WHOLE_SIZE).src_access_mask(A::TRANSFER_WRITE).dst_access_mask(A::HOST_READ).src_queue_family_index(NONE).dst_queue_family_index(NONE);
        self.dev.cmd_pipeline_barrier(cmd, vk::PipelineStageFlags::TRANSFER, vk::PipelineStageFlags::HOST, vk::DependencyFlags::empty(), &[], &[b], &[]);
        Ok(())
    }

    /// The chip has finished this slot's last frame.
    unsafe fn read_small(&mut self, k: usize) {
        let Some(t) = self.slots[k].small.as_mut().filter(|t| t.made > 0) else { return };
        let when = std::mem::take(&mut t.made);
        let mut watch = turn::WATCH.lock().unwrap();
        let Some(w) = watch.as_mut().filter(|w| w.done.is_none()) else { return };
        let all = std::slice::from_raw_parts(t.at, turn::W * turn::H * 4);
        w.see(turn::Small { at: when, px: all.chunks_exact(4).map(|p| ((p[0] as u32 * 77 + p[1] as u32 * 150 + p[2] as u32 * 29) >> 8) as u8).collect() });
        if let Some(d) = &w.done { log(&format!("how the game turns: {d:?} after {} pictures; stick and speed: {:?}", w.pictures, w.points)); }
    }

    unsafe fn frame(&mut self, job: Job) -> Result<Made, String> {
        let came = now();
        let k = self.serial as usize % SLOTS;
        if self.slots[k].used {
            self.dev.wait_for_fences(&[self.slots[k].done], true, 1_000_000_000).map_err(e("the chip is stuck"))?;
            self.slots[k].used = false;
            self.read_small(k);
        }
        self.serial += 1;
        self.fx.begin_frame(self.serial, self.serial.saturating_sub(SLOTS as u64));
        self.fx.sync();

        let key = job.buffer.raw() as usize;
        if !self.games.contains_key(&key) {
            let i = self.import(&job.buffer, vk::ImageUsageFlags::TRANSFER_SRC | vk::ImageUsageFlags::SAMPLED)?;
            self.games.insert(key, i);
        }
        let (game, size) = (self.games[&key].image, self.games[&key].size);

        // An upscaler works at the size on the display; everything else at the game's own size, and
        // the display enlarges it for nothing.
        let s = self.fx.settings();
        let large = (s.spatial_mode() || s.scaling as i32 == PIXELS) && job.shown.0 as u32 * job.shown.1 as u32 > 0;
        let out_size = if large { (job.shown.0.clamp(1, 4096) as u32, job.shown.1.clamp(1, 4096) as u32) } else { size };
        if out_size != self.out_size {
            let _ = self.dev.device_wait_idle();
            self.first_out += self.outs.len();
            for o in std::mem::take(&mut self.outs) { self.destroy(o.image); }
            self.out_size = out_size;
        }
        if self.slots[k].scene.map_or(true, |s| s.2 != size) {
            if let Some((image, memory, _)) = self.slots[k].scene.take() {
                let _ = self.dev.device_wait_idle();
                self.fx.forget_image(image);
                self.dev.destroy_image(image, None);
                self.dev.free_memory(memory, None);
            }
            let (image, memory) = self.plain_image(size.0, size.1)?;
            self.slots[k].scene = Some((image, memory, size));
        }
        let scene = self.slots[k].scene.ok_or("no scene")?.0;
        let cmd = self.slots[k].cmd;
        let mut waits = Vec::new();
        if let Some(f) = job.ready { waits.push(self.wait_for(k, 0, f)?); }

        self.dev.begin_command_buffer(cmd, &vk::CommandBufferBeginInfo::default().flags(vk::CommandBufferUsageFlags::ONE_TIME_SUBMIT)).map_err(e("begin"))?;
        use vk::{AccessFlags as A, ImageLayout as L};
        const NONE: u32 = vk::QUEUE_FAMILY_IGNORED;
        // The game's frame becomes our picture; its buffer goes back right after.
        self.barrier(cmd, game, (L::GENERAL, A::empty(), self.foreign), (L::TRANSFER_SRC_OPTIMAL, A::TRANSFER_READ, self.family));
        self.barrier(cmd, scene, (L::UNDEFINED, A::empty(), NONE), (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE));
        self.blit(cmd, game, L::TRANSFER_SRC_OPTIMAL, size, scene, size, vk::Filter::NEAREST);
        self.barrier(cmd, game, (L::TRANSFER_SRC_OPTIMAL, A::TRANSFER_READ, self.family), (L::GENERAL, A::empty(), self.foreign));
        self.barrier(cmd, scene, (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE), (L::GENERAL, A::MEMORY_READ, NONE));

        if turn::watching() {
            if let Err(x) = self.copy_small(k, scene, size, came) { log(&format!("no small copy: {x}")); }
        } else if let Some(t) = self.slots[k].small.take() { self.drop_tiny(t); }

        // Pictures in between, then the frame itself.
        let mut list: Vec<(vk::Image, u64)> = Vec::new();
        let mut when = 0;
        if self.fg.active() {
            let input = RunInput { image: scene, width: size.0, height: size.1, format: SCENE, consumer: if self.fx.active() { Consumer::Shader } else { Consumer::Transfer } };
            let now = now();
            // A change given to Android now can be on the display one and a half periods later at the earliest.
            let slot = [VsyncSlot { vsync_id: -1, expected_present_ns: next_vsync(job.last_vsync, job.period, now + job.period * 3 / 2), deadline_ns: 0 }];
            let line = VsyncTimeline { now_ns: now, period_ns: job.period, slots: &slot };
            let r = self.fg.run(cmd, &input, (job.period > 0).then_some(&line));
            for g in 0..r.generated as usize { if let Some(i) = r.image(g) { list.push((i, r.targets[g].desired_present_ns)); } }
            when = r.targets[r.generated as usize].desired_present_ns;
            for i in self.fg.take_dropped() { self.fx.forget_image(i); }
        }
        list.push((scene, when));

        let mut pictures = Vec::new();
        let count = list.len();
        for (n, (image, when)) in list.into_iter().enumerate() {
            let Some(o) = self.take_out() else {
                // The display is behind: the made pictures are left out first.
                if n + 1 < count { continue; }
                break;
            };
            if let Some(f) = self.outs[o].fence.take() { if !dglink::wait_readable(f.as_raw_fd(), 0) { let s = self.wait_for(k, waits.len(), f)?; waits.push(s); } }
            let to = self.outs[o].image.image;
            let r = self.fx.record(cmd, &FxInput::general(image, SCENE, size.0 as i32, size.1 as i32), out_size.0 as i32, out_size.1 as i32);
            self.barrier(cmd, to, (L::UNDEFINED, A::empty(), NONE), (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, NONE));
            let filter = self.fx.blit_filter();
            self.blit(cmd, r.image, r.layout, (r.width as u32, r.height as u32), to, out_size, filter);
            self.barrier(cmd, to, (L::TRANSFER_DST_OPTIMAL, A::TRANSFER_WRITE, self.family), (L::GENERAL, A::empty(), self.foreign));
            pictures.push(Picture { buffer: self.outs[o].buffer.clone(), number: self.first_out + o, size: (out_size.0 as i32, out_size.1 as i32), ready: None, when });
        }
        self.dev.end_command_buffer(cmd).map_err(e("end"))?;

        let stages = vec![vk::PipelineStageFlags::ALL_COMMANDS; waits.len()];
        let (finished, cmds) = ([self.slots[k].finished], [cmd]);
        let submit = vk::SubmitInfo::default().command_buffers(&cmds).wait_semaphores(&waits).wait_dst_stage_mask(&stages).signal_semaphores(&finished);
        self.dev.reset_fences(&[self.slots[k].done]).map_err(e("fence"))?;
        self.dev.queue_submit(self.queue, &[submit], self.slots[k].done).map_err(e("submit"))?;
        self.slots[k].used = true;
        self.fg.presented(pictures.len().saturating_sub(1) as u32);
        let fd = self.fds.get_semaphore_fd(&vk::SemaphoreGetFdInfoKHR::default().semaphore(finished[0]).handle_type(vk::ExternalSemaphoreHandleTypeFlags::SYNC_FD)).map_err(e("fence"))?;
        let done = (fd >= 0).then(|| OwnedFd::from_raw_fd(fd));
        for p in &mut pictures { p.ready = done.as_ref().and_then(|f| f.try_clone().ok()); }

        self.done_frames += 1;
        if self.since.elapsed() >= Duration::from_secs(10) {
            let s = bwl_framegen::controls::stats();
            log(&format!("last 10 s: {} frames worked on, {} pictures made in between; {:?}", self.done_frames, bwl_framegen::controls::stats_take(), s));
            (self.since, self.done_frames) = (Instant::now(), 0);
        }
        Ok(Made { chain: job.chain, epoch: job.epoch, index: job.index, done, pictures, failed: false })
    }
}

impl Drop for Gpu {
    fn drop(&mut self) {
        // SAFETY: nothing uses the device any more once it is idle, and everything made on it goes before it.
        unsafe {
            let _ = self.dev.device_wait_idle();
            ManuallyDrop::drop(&mut self.fg);
            ManuallyDrop::drop(&mut self.fx);
            for i in self.games.drain().map(|(_, i)| i).chain(self.outs.drain(..).map(|o| o.image)).collect::<Vec<_>>() { self.destroy(i); }
            for s in std::mem::take(&mut self.slots) {
                if let Some((image, memory, _)) = s.scene { self.dev.destroy_image(image, None); self.dev.free_memory(memory, None); }
                if let Some(t) = s.small { self.drop_tiny(t); }
                for x in s.waits.into_iter().chain([s.finished]) { self.dev.destroy_semaphore(x, None); }
                self.dev.destroy_fence(s.done, None);
            }
            self.dev.destroy_command_pool(self.pool, None);
            self.dev.destroy_device(None);
            self.instance.destroy_instance(None);
        }
    }
}

pub fn now() -> u64 {
    let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
    // SAFETY: a valid place for the time.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut t) };
    t.tv_sec as u64 * 1_000_000_000 + t.tv_nsec as u64
}

/// The first change of the display at or after `from`, given one that was seen.
pub fn next_vsync(seen: u64, period: u64, from: u64) -> u64 {
    if period == 0 || seen == 0 { return from; }
    if seen >= from { return seen - (seen - from) / period * period; }
    seen + (from - seen).div_ceil(period) * period
}

/// Enlarges without smoothing.
const PIXELS: i32 = 2;

/// Everything the user can choose, as it comes from the app (see Screen.kt).
#[derive(Clone, Default, Debug, PartialEq)]
pub struct Look {
    pub scaling: i32,
    pub sharpness: i32,
    pub cas: i32,
    pub deband: i32,
    pub hdr: bool,
    pub fxaa: bool,
    pub toon: bool,
    pub crt: bool,
    pub ntsc: bool,
    pub brightness: f32,
    pub contrast: f32,
    pub gamma: f32,
    pub saturation: f32,
    /// 0 off, 1 LSFG, 2 WFG, 3 Win-FG.
    pub made: i32,
    pub times: i32,
    pub flow: f32,
    /// LSFG: 0 the newest there is, 1 = 3.1, 2 = 4.
    pub model: i32,
}

impl Look {
    pub fn from(v: &[f32; 17]) -> Look {
        Look {
            scaling: v[0] as i32, sharpness: v[1] as i32, cas: v[2] as i32, deband: v[3] as i32, hdr: v[4] > 0.0, fxaa: v[5] > 0.0, toon: v[6] > 0.0, crt: v[7] > 0.0, ntsc: v[8] > 0.0,
            brightness: v[9], contrast: v[10], gamma: v[11], saturation: v[12], made: v[13] as i32, times: v[14] as i32, flow: v[15], model: v[16] as i32,
        }
    }

    /// Hands the choices to the effects and the frame generation; true when there is something to do.
    pub fn apply(&self, hz: f32, shaders: Option<&str>) -> bool {
        let c = EffectsControl::global();
        c.set_scaling(self.scaling);
        c.set_upscale_sharpness(self.sharpness);
        c.set_cas(self.cas > 0, self.cas);
        c.set_hdr(self.hdr);
        c.set_deband(self.deband > 0, self.deband);
        c.set_screen(self.brightness, self.contrast, self.gamma, self.saturation, self.fxaa, self.toon, self.crt, self.ntsc);
        use bwl_framegen::{controls as f, ENGINE_LSFG, ENGINE_WFG, ENGINE_WINFG, ENGINE_ZEROFG};
        f::set_lsfg_cache_path(shaders);
        f::set_engine(match self.made { 2 => ENGINE_WFG, 3 => ENGINE_WINFG, 4 => ENGINE_ZEROFG, _ => ENGINE_LSFG });
        f::set_tuning(self.flow, hz);
        f::set_lsfg_model(self.model, 0);
        let on = self.made != 0 && (self.made != 1 || shaders.is_some());
        f::set_armed(on, self.times);
        on || self.scaling == PIXELS || c.snapshot().active() || turn::watching()
    }
}

/// True while pictures are being made in between.
pub fn making() -> bool { bwl_framegen::controls::running().1 > 0 }

/// What stands in the way of frame generation, in Bannerlator's words; None when nothing does.
pub fn problem() -> Option<String> {
    match bwl_framegen::controls::problem() {
        1 => Some(bwl_framegen::controls::caps_reason()),
        2 => Some("the selected frame-generation engine failed to start or became unavailable; see the game log for details".into()),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_next_change_of_the_display() {
        assert_eq!(next_vsync(1000, 100, 1050), 1100);
        assert_eq!(next_vsync(1000, 100, 1100), 1100);
        assert_eq!(next_vsync(1000, 100, 730), 800);
        assert_eq!(next_vsync(0, 100, 730), 730);
    }
}
