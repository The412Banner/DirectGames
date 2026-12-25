//! A game's screen buffers. Each image is an Android display buffer the app also holds, so a frame
//! goes to the display without being copied: we send "show buffer N" with a fence, and get the
//! buffer back with a fence once the display has moved on.

use crate::{instance::{self, Device}, log, surface, timing::{self, Times}};
use ash::vk::{self, Handle};
use dglink::{kind, Message, RecvError};
use std::collections::VecDeque;
use std::ffi::c_void;
use std::os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd};
use std::sync::atomic::{AtomicI32, Ordering::Relaxed};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, OnceLock};
use std::time::{Duration, Instant};

pub const USAGE: vk::ImageUsageFlags = vk::ImageUsageFlags::from_raw(
    vk::ImageUsageFlags::COLOR_ATTACHMENT.as_raw() | vk::ImageUsageFlags::SAMPLED.as_raw() | vk::ImageUsageFlags::TRANSFER_SRC.as_raw()
        | vk::ImageUsageFlags::TRANSFER_DST.as_raw() | vk::ImageUsageFlags::STORAGE.as_raw() | vk::ImageUsageFlags::INPUT_ATTACHMENT.as_raw(),
);

#[repr(C)]
#[derive(Clone, Copy)]
struct BufferDesc { width: u32, height: u32, layers: u32, format: u32, usage: u64, stride: u32, rfu0: u32, rfu1: u64 }

#[link(name = "nativewindow")]
extern "C" {
    fn AHardwareBuffer_allocate(desc: *const BufferDesc, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_release(buffer: *mut c_void);
    fn AHardwareBuffer_sendHandleToUnixSocket(buffer: *const c_void, socket: i32) -> i32;
}

const GPU_READ: u64 = 1 << 8;
const GPU_DRAW: u64 = 1 << 9;
const DISPLAY: u64 = 1 << 11;
/// Only for saving pictures in tests.
const CPU_READ: u64 = 3;
/// Read by the processor now and then: such a buffer is laid out in plain rows.
const PLAIN: u64 = 2;

/// Mesa's drivers for chips other than Adreno do not know in which compressed form the phone lays out a
/// display buffer. They draw plain rows into it, the display unpacks them, and the picture is scrambled
/// (Mali-G57 with PanVK). The makers' own drivers know their phone's forms. DG_PLAIN = 0 or 1 decides for tests.
pub fn plain(driver: vk::DriverId) -> bool {
    match std::env::var("DG_PLAIN").as_deref() {
        Ok("0") => false,
        Ok("1") => true,
        _ => matches!(driver, vk::DriverId::MESA_PANVK | vk::DriverId::MESA_RADV),
    }
}

/// Android's number for a Vulkan format, or None when the display cannot take it.
fn buffer_format(f: vk::Format) -> Option<u32> {
    Some(match f {
        vk::Format::R8G8B8A8_UNORM | vk::Format::R8G8B8A8_SRGB => 1,
        vk::Format::B8G8R8A8_UNORM | vk::Format::B8G8R8A8_SRGB => 5,
        vk::Format::R16G16B16A16_SFLOAT => 0x16,
        vk::Format::A2B10G10R10_UNORM_PACK32 => 0x2b,
        _ => return None,
    })
}

/// What stands in the handle of a Qualcomm phone's buffer: None on other phones, else whether it is
/// laid out compressed.
fn qualcomm(buffer: *mut c_void) -> Option<bool> {
    type Handle = unsafe extern "C" fn(*const c_void) -> *const i32;
    static F: OnceLock<Option<Handle>> = OnceLock::new();
    // SAFETY: Android gives this function exactly this signature; a handle is its size, the number of
    // its files, the number of its values, then both.
    unsafe {
        let f = (*F.get_or_init(|| {
            let p = libc::dlsym(libc::RTLD_DEFAULT, c"AHardwareBuffer_getNativeHandle".as_ptr());
            (!p.is_null()).then(|| std::mem::transmute(p))
        }))?;
        let h = f(buffer);
        if h.is_null() || *h.add(1) < 0 || *h.add(2) < 3 { return None; }
        let values = std::slice::from_raw_parts(h.add(3 + *h.add(1) as usize), 3);
        layout(values)
    }
}

fn layout(values: &[i32]) -> Option<bool> {
    if values[0] as u32 == u32::from_be_bytes(*b"gmsm") { return Some(values[1] as u32 & 0x0800_0000 != 0); }
    // Since the Snapdragon 8 Elite another part of Android's makes them ("snapalloc").
    (values[..2] == [0, 1]).then(|| values[2] as u32 & 0x0800_0000 != 0)
}

/// Compressed, if the phone is one with Qualcomm's buffers (elsewhere the same bit means something
/// else). Only such a picture can the display turn and enlarge by itself; any other keeps the graphics
/// chip busy at every refresh, and the game has to wait.
fn compressed() -> u64 {
    static BIT: OnceLock<u64> = OnceLock::new();
    *BIT.get_or_init(|| {
        let Some(b) = ask(64, 64, 1, 0) else { return 0 };
        let known = qualcomm(b).is_some();
        // SAFETY: the buffer was just made and is used nowhere else.
        unsafe { AHardwareBuffer_release(b) };
        if known { 1 << 28 } else { 0 }
    })
}

fn allocate(width: u32, height: u32, format: u32, plain: bool) -> Option<*mut c_void> {
    let more = if std::env::var_os("DG_SHOTS").is_some() { CPU_READ } else if plain { PLAIN } else { compressed() };
    ask(width, height, format, more).or_else(|| if more == 0 { None } else { ask(width, height, format, if plain { PLAIN } else { 0 }) })
}

/// Qualcomm's phones have no compressed buffers with blue first, which is what most games ask for. But
/// Turnip keeps red first in all its compressed pictures and only swaps the two when a shader reads or
/// writes them, so for the display it is a picture with red first.
fn red_first(d: &Device, width: u32, height: u32, format: u32) -> Option<*mut c_void> {
    const BLUE_FIRST: u32 = 5;
    if format != BLUE_FIRST || !d.turnip || d.plain || compressed() == 0 { return None; }
    let b = allocate(width, height, 1, false)?;
    if qualcomm(b) == Some(true) { return Some(b); }
    // SAFETY: the buffer was just made and is used nowhere else.
    unsafe { AHardwareBuffer_release(b) };
    None
}

fn ask(width: u32, height: u32, format: u32, more: u64) -> Option<*mut c_void> {
    let desc = BufferDesc { width, height, layers: 1, format, usage: GPU_READ | GPU_DRAW | DISPLAY | more, stride: 0, rfu0: 0, rfu1: 0 };
    let mut b = std::ptr::null_mut();
    // SAFETY: valid description and place for the result.
    (unsafe { AHardwareBuffer_allocate(&desc, &mut b) } == 0 && !b.is_null()).then_some(b)
}

/// The formats this phone can make display buffers for.
pub fn formats() -> &'static [vk::Format] {
    static LIST: OnceLock<Vec<vk::Format>> = OnceLock::new();
    LIST.get_or_init(|| {
        [vk::Format::B8G8R8A8_UNORM, vk::Format::B8G8R8A8_SRGB, vk::Format::R8G8B8A8_UNORM, vk::Format::R8G8B8A8_SRGB,
         vk::Format::A2B10G10R10_UNORM_PACK32, vk::Format::R16G16B16A16_SFLOAT]
            .into_iter()
            .filter(|&f| match buffer_format(f).and_then(|n| allocate(64, 64, n, false)) {
                // SAFETY: the buffer was just made and is used nowhere else.
                Some(b) => { unsafe { AHardwareBuffer_release(b) }; true }
                None => { log!("no display buffers in {f:?}"); false }
            })
            .collect()
    })
}

struct Image {
    buffer: *mut c_void,
    image: vk::Image,
    memory: vk::DeviceMemory,
    /// Signalled when the frame in this image is drawn; turned into a fence for the display.
    drawn: vk::Semaphore,
}

/// The user's live choices: vsync (0 = as the game wants, 1 = on, 2 = off), OpenGL's frame graph.
static VSYNC: AtomicI32 = AtomicI32::new(0);
static GRAPH: AtomicI32 = AtomicI32::new(0);

/// Our OpenGL part (wine/opengl) asks this every frame.
#[no_mangle]
pub extern "C" fn dg_graph() -> i32 { GRAPH.load(Relaxed) }

struct State {
    /// Buffers the game draws into at the moment.
    drawing: usize,
    /// Buffers the game may draw into, longest free first, with the fence that ends their display.
    free: VecDeque<(u32, Option<OwnedFd>)>,
    last_drawn: Vec<Option<OwnedFd>>,
    /// When the numbered frames appear.
    times: Times,
    /// Somebody waits for the app's next message, without holding this state.
    listening: bool,
    closed: bool,
}

struct Swapchain {
    device: Arc<Device>,
    link: OwnedFd,
    images: Vec<Image>,
    every_frame: bool,
    state: Mutex<State>,
    news: Condvar,
}

// SAFETY: the raw buffer pointers are only touched on creation and destruction.
unsafe impl Send for Swapchain {}
unsafe impl Sync for Swapchain {}

unsafe fn get<'a>(s: vk::SwapchainKHR) -> &'a Swapchain {
    &*(s.as_raw() as *const Swapchain)
}

impl Drop for Swapchain {
    fn drop(&mut self) {
        // The game says it is done, but our own "frame drawn" work may still be running.
        for f in self.state.get_mut().unwrap().last_drawn.drain(..).flatten() { dglink::wait_readable(f.as_raw_fd(), 1000); }
        for i in self.images.drain(..) {
            // SAFETY: made by this device, no longer in use.
            unsafe {
                self.device.raw.destroy_semaphore(i.drawn, None);
                self.device.raw.destroy_image(i.image, None);
                self.device.raw.free_memory(i.memory, None);
                AHardwareBuffer_release(i.buffer);
            }
        }
    }
}

unsafe fn make_image(d: &Device, info: &vk::SwapchainCreateInfoKHR) -> Result<Image, vk::Result> {
    let (w, h) = (info.image_extent.width, info.image_extent.height);
    let number = buffer_format(info.image_format).ok_or(vk::Result::ERROR_FORMAT_NOT_SUPPORTED)?;
    // A phone that has no plain buffers for this format still gets a picture.
    let buffer = red_first(d, w, h, number).or_else(|| allocate(w, h, number, d.plain)).or_else(|| allocate(w, h, number, false)).ok_or(vk::Result::ERROR_OUT_OF_DEVICE_MEMORY)?;
    let mut made = Image { buffer, image: vk::Image::null(), memory: vk::DeviceMemory::null(), drawn: vk::Semaphore::null() };
    let result = (|| {
        let mut p = vk::AndroidHardwareBufferPropertiesANDROID::default();
        d.buffers.get_android_hardware_buffer_properties(buffer as *const _, &mut p)?;
        let mut external = vk::ExternalMemoryImageCreateInfo::default().handle_types(vk::ExternalMemoryHandleTypeFlags::ANDROID_HARDWARE_BUFFER_ANDROID);
        // A game may look at the same image in its plain and its sRGB form.
        let views: &[vk::Format] = match info.image_format {
            vk::Format::B8G8R8A8_UNORM | vk::Format::B8G8R8A8_SRGB => &[vk::Format::B8G8R8A8_UNORM, vk::Format::B8G8R8A8_SRGB],
            vk::Format::R8G8B8A8_UNORM | vk::Format::R8G8B8A8_SRGB => &[vk::Format::R8G8B8A8_UNORM, vk::Format::R8G8B8A8_SRGB],
            _ => &[],
        };
        let mut list = vk::ImageFormatListCreateInfo::default().view_formats(views);
        let mut create = vk::ImageCreateInfo::default().image_type(vk::ImageType::TYPE_2D).format(info.image_format)
            .extent(vk::Extent3D { width: w, height: h, depth: 1 }).mip_levels(1).array_layers(1).samples(vk::SampleCountFlags::TYPE_1)
            .tiling(vk::ImageTiling::OPTIMAL).usage(info.image_usage).sharing_mode(info.image_sharing_mode);
        create.queue_family_index_count = info.queue_family_index_count;
        create.p_queue_family_indices = info.p_queue_family_indices;
        create = create.push_next(&mut external);
        if !views.is_empty() && info.flags.contains(vk::SwapchainCreateFlagsKHR::MUTABLE_FORMAT) {
            create = create.flags(vk::ImageCreateFlags::MUTABLE_FORMAT).push_next(&mut list);
        }
        made.image = d.raw.create_image(&create, None)?;
        let mut import = vk::ImportAndroidHardwareBufferInfoANDROID::default().buffer(buffer as *mut _);
        let mut dedicated = vk::MemoryDedicatedAllocateInfo::default().image(made.image);
        let allocate = vk::MemoryAllocateInfo::default().allocation_size(p.allocation_size).memory_type_index(p.memory_type_bits.trailing_zeros())
            .push_next(&mut import).push_next(&mut dedicated);
        made.memory = d.raw.allocate_memory(&allocate, None)?;
        d.raw.bind_image_memory(made.image, made.memory, 0)?;
        let mut export = vk::ExportSemaphoreCreateInfo::default().handle_types(vk::ExternalSemaphoreHandleTypeFlags::SYNC_FD);
        made.drawn = d.raw.create_semaphore(&vk::SemaphoreCreateInfo::default().push_next(&mut export), None)?;
        Ok(())
    })();
    match result {
        Ok(()) => Ok(made),
        Err(e) => {
            d.raw.destroy_image(made.image, None);
            d.raw.free_memory(made.memory, None);
            AHardwareBuffer_release(buffer);
            Err(e)
        }
    }
}

pub unsafe extern "system" fn create(device: vk::Device, info: *const vk::SwapchainCreateInfoKHR, _: *const vk::AllocationCallbacks, out: *mut vk::SwapchainKHR) -> vk::Result {
    let info = &*info;
    let Some(device) = instance::device(device) else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let window = surface::get(info.surface).window;
    // Before the app hears of it: this would fail only after a connection was made and dropped.
    if info.image_extent.width.max(info.image_extent.height) > surface::LARGEST { return vk::Result::ERROR_INITIALIZATION_FAILED; }
    let name = std::env::var("DG_SOCKET").unwrap_or_default();
    let link = match dglink::connect(&name) {
        Ok(l) => l,
        Err(e) => { log!("the app does not answer: {e}"); return vk::Result::ERROR_SURFACE_LOST_KHR; }
    };
    let every_frame = matches!(info.present_mode, vk::PresentModeKHR::FIFO | vk::PresentModeKHR::FIFO_RELAXED);
    // The display chip reads one buffer, has the next one, and gives the one before back only when that
    // has appeared; one more waits. Without vsync the game draws into the rest, and with fewer than
    // seven it would have to wait after all.
    // With vsync `take` keeps the line short; the user may switch between the two at any time.
    let count = info.min_image_count.clamp(8, 10);
    let mut chain = Swapchain {
        device,
        link,
        images: Vec::new(),
        every_frame,
        state: Mutex::new(State { drawing: 0, free: (0..count).map(|i| (i, None)).collect(), last_drawn: (0..count).map(|_| None).collect(), times: Times::default(), listening: false, closed: false }),
        news: Condvar::new(),
    };
    for _ in 0..count {
        match make_image(&chain.device, info) {
            Ok(i) => chain.images.push(i),
            Err(e) => {
                log!("no screen buffer {}x{} {:?}: {e:?}", info.image_extent.width, info.image_extent.height, info.image_format);
                return e;
            }
        }
    }
    let s = chain.link.as_raw_fd();
    let hdr = info.image_color_space == vk::ColorSpaceKHR::HDR10_ST2084_EXT;
    let api = chain.device.api;
    let mut sent = dglink::send(s, &Message::new(kind::HELLO, &[dglink::VERSION, dglink::ROLE_FRAMES, libc::getpid(), window as i32, api]), None)
        .and_then(|_| dglink::send(s, &Message::new(kind::SWAPCHAIN, &[info.image_extent.width as i32, info.image_extent.height as i32, count as i32, hdr as i32]), None));
    for (n, i) in chain.images.iter().enumerate() {
        sent = sent.and_then(|_| dglink::send(s, &Message::new(kind::BUFFER, &[n as i32]), None)).and_then(|_| {
            match AHardwareBuffer_sendHandleToUnixSocket(i.buffer, s) { 0 => Ok(()), e => Err(std::io::Error::from_raw_os_error(-e)) }
        });
    }
    if let Err(e) = sent {
        log!("buffers not handed over: {e}");
        return vk::Result::ERROR_SURFACE_LOST_KHR;
    }
    let packed = match qualcomm(chain.images[0].buffer) { Some(true) => " compressed", Some(false) => " in plain rows", None => "" };
    log!("window {window:#x}: {count} screen buffers {}x{} {:?} {:?}{}{packed}, interface {api}", info.image_extent.width, info.image_extent.height, info.image_format, info.present_mode, if hdr { " HDR10" } else { "" });
    *out = vk::SwapchainKHR::from_raw(Box::into_raw(Box::new(chain)) as u64);
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn destroy(_: vk::Device, s: vk::SwapchainKHR, _: *const vk::AllocationCallbacks) {
    if !s.is_null() { drop(Box::from_raw(s.as_raw() as *mut Swapchain)); }
}

pub unsafe extern "system" fn images(_: vk::Device, s: vk::SwapchainKHR, count: *mut u32, out: *mut vk::Image) -> vk::Result {
    let list: Vec<vk::Image> = get(s).images.iter().map(|i| i.image).collect();
    crate::fill(&list, count, out)
}

impl Swapchain {
    /// Whether every frame is shown, by the game's wish or the user's.
    fn every(&self) -> bool {
        match VSYNC.load(Relaxed) { 1 => true, 2 => false, _ => self.every_frame }
    }

    /// Takes up everything the app has said so far.
    fn listen(&self, state: &mut State) {
        while !state.closed {
            match dglink::recv(self.link.as_raw_fd(), false) {
                Ok((m, fence)) if m.kind == kind::RELEASED && (m.v[0] as usize) < self.images.len() => state.free.push_back((m.v[0] as u32, fence)),
                Ok((m, fence)) if m.kind == kind::SHOWN => state.times.shown(m.v[0], fence),
                Ok((m, _)) if m.kind == kind::OPTIONS => { VSYNC.store(m.v[0], Relaxed); GRAPH.store(m.v[1], Relaxed); }
                Ok((m, _)) => log!("unexpected message {}", m.kind),
                Err(RecvError::Empty) => break,
                Err(_) => state.closed = true,
            }
        }
    }

    /// Waits for news from the app. The game may ask for a buffer and for a frame's time at once
    /// from two threads: one of them listens for both.
    fn wait<'a>(&'a self, mut state: MutexGuard<'a, State>, left: Duration) -> MutexGuard<'a, State> {
        if state.listening { return self.news.wait_timeout(state, left).unwrap().0; }
        state.listening = true;
        drop(state);
        dglink::wait_readable(self.link.as_raw_fd(), (left.as_millis() as i32).clamp(1, 1000));
        let mut state = self.state.lock().unwrap();
        state.listening = false;
        self.listen(&mut state);
        self.news.notify_all();
        state
    }

    /// Takes the longest free buffer, waiting up to `timeout` for the app to hand one back.
    fn take(&self, timeout: u64) -> Result<(u32, Option<OwnedFd>), vk::Result> {
        let start = Instant::now();
        let end = start.checked_add(Duration::from_nanos(timeout));
        let mut state = self.state.lock().unwrap();
        self.listen(&mut state);
        loop {
            if state.closed { return Err(vk::Result::ERROR_SURFACE_LOST_KHR); }
            // With vsync no more than three frames are under way, or each button press would be seen
            // later than needed.
            let under_way = self.images.len() - state.free.len() - state.drawing;
            if !self.every() || state.drawing > 0 || under_way < 3 {
                // Without vsync a better one comes in a moment.
                let any = self.every() || timeout == 0 || start.elapsed() > PATIENCE;
                if let Some(x) = next(&mut state.free, any, |f| dglink::wait_readable(f.as_raw_fd(), 0)) { state.drawing += 1; return Ok(x); }
                if !any && !state.free.is_empty() { state = self.wait(state, PATIENCE); continue; }
            }
            if timeout == 0 { return Err(vk::Result::NOT_READY); }
            let left = end.map_or(Duration::from_secs(1), |e| e.saturating_duration_since(Instant::now()));
            if left.is_zero() { return Err(vk::Result::TIMEOUT); }
            state = self.wait(state, left);
        }
    }

    /// Waits until frame `id` (the game's own number) or a later one is on the display.
    fn until_shown(&self, id: u64, timeout: u64) -> vk::Result {
        let end = Instant::now().checked_add(Duration::from_nanos(timeout));
        let mut state = self.state.lock().unwrap();
        self.listen(&mut state);
        loop {
            let way = state.times.way(id);
            if matches!(way, timing::Way::There) { return vk::Result::SUCCESS; }
            if state.closed { return vk::Result::ERROR_SURFACE_LOST_KHR; }
            let left = end.map_or(Duration::from_secs(1), |e| e.saturating_duration_since(Instant::now()));
            if left.is_zero() { return vk::Result::TIMEOUT; }
            state = match way {
                // Its fence says when; nothing more has to come from the app.
                timing::Way::Coming(f) => {
                    drop(state);
                    dglink::wait_readable(f.as_raw_fd(), (left.as_millis() as i32).clamp(1, 1000));
                    self.state.lock().unwrap()
                }
                _ => self.wait(state, left),
            };
        }
    }
}

/// How long a buffer the display is done with is waited for while there are only others.
const PATIENCE: Duration = Duration::from_millis(2);

/// The buffer to draw into next: the one that is free the longest and no longer read by the display.
/// `any`: rather one that is than none; the game's drawing then waits for the display, up to a whole
/// refresh.
fn next<F>(free: &mut VecDeque<(u32, Option<F>)>, any: bool, ended: impl Fn(&F) -> bool) -> Option<(u32, Option<F>)> {
    match free.iter().position(|(_, f)| f.as_ref().map_or(true, &ended)) {
        Some(n) => free.remove(n).map(|(b, _)| (b, None)),
        None if any => free.pop_front(),
        None => None,
    }
}

pub unsafe extern "system" fn wait_for_present(_: vk::Device, s: vk::SwapchainKHR, id: u64, timeout: u64) -> vk::Result {
    get(s).until_shown(id, timeout)
}

/// What the game says about its HDR picture goes on to the display.
pub unsafe extern "system" fn set_hdr(_: vk::Device, count: u32, chains: *const vk::SwapchainKHR, all: *const vk::HdrMetadataEXT) {
    for k in 0..count as usize {
        let m = &*all.add(k);
        let _ = dglink::send(get(*chains.add(k)).link.as_raw_fd(), &Message::new(kind::HDR, &hdr_values(m)), None);
    }
}

fn hdr_values(m: &vk::HdrMetadataEXT) -> [i32; 12] {
    let c = |p: vk::XYColorEXT| [(p.x * 50_000.0).round() as i32, (p.y * 50_000.0).round() as i32];
    let ([a, b], [d, e], [f, g], [h, i]) = (c(m.display_primary_red), c(m.display_primary_green), c(m.display_primary_blue), c(m.white_point));
    [a, b, d, e, f, g, h, i, m.max_luminance.round() as i32, (m.min_luminance * 10_000.0).round() as i32, m.max_content_light_level.round() as i32, m.max_frame_average_light_level.round() as i32]
}

/// DG_WAIT=1: the processor waits for the chip and for the display, and neither gets a fence of the
/// other. Slower where all is well; a way around drivers that take long over such fences.
fn by_hand() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| std::env::var("DG_WAIT").is_ok_and(|v| v == "1"))
}

/// The end of [f] is waited for here instead of handing it on.
fn ended(f: Option<OwnedFd>) -> Option<OwnedFd> {
    if !by_hand() { return f; }
    if let Some(f) = f { dglink::wait_readable(f.as_raw_fd(), 1000); }
    None
}

unsafe fn acquire_into(s: vk::SwapchainKHR, timeout: u64, semaphore: vk::Semaphore, fence: vk::Fence, index: *mut u32) -> vk::Result {
    let chain = get(s);
    let (n, ready) = match chain.take(timeout) { Ok(x) => x, Err(e) => return e };
    let ready = ended(ready);
    let d = &chain.device;
    // -1 stands for a fence that has already ended.
    let mut copy = -1;
    if !fence.is_null() && !semaphore.is_null() {
        if let Some(r) = &ready { copy = libc::dup(r.as_raw_fd()); }
    }
    let first = ready.map_or(-1, IntoRawFd::into_raw_fd);
    let mut result = Ok(());
    if !semaphore.is_null() {
        result = d.semaphore_fd.import_semaphore_fd(&vk::ImportSemaphoreFdInfoKHR::default().semaphore(semaphore)
            .flags(vk::SemaphoreImportFlags::TEMPORARY).handle_type(vk::ExternalSemaphoreHandleTypeFlags::SYNC_FD).fd(first));
    }
    if !fence.is_null() && result.is_ok() {
        result = d.fence_fd.import_fence_fd(&vk::ImportFenceFdInfoKHR::default().fence(fence)
            .flags(vk::FenceImportFlags::TEMPORARY).handle_type(vk::ExternalFenceHandleTypeFlags::SYNC_FD)
            .fd(if semaphore.is_null() { first } else { copy }));
    }
    if let Err(e) = result {
        log!("the driver does not take the display's fence: {e:?}");
        let mut state = chain.state.lock().unwrap();
        state.drawing -= 1;
        state.free.push_front((n, None));
        return e;
    }
    *index = n;
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn acquire(_: vk::Device, s: vk::SwapchainKHR, timeout: u64, semaphore: vk::Semaphore, fence: vk::Fence, index: *mut u32) -> vk::Result {
    acquire_into(s, timeout, semaphore, fence, index)
}

pub unsafe extern "system" fn acquire2(_: vk::Device, info: *const vk::AcquireNextImageInfoKHR, index: *mut u32) -> vk::Result {
    let i = &*info;
    acquire_into(i.swapchain, i.timeout, i.semaphore, i.fence, index)
}

pub unsafe extern "system" fn present(queue: vk::Queue, info: *const vk::PresentInfoKHR) -> vk::Result {
    let info = &*info;
    let n = info.swapchain_count as usize;
    let chains = std::slice::from_raw_parts(info.p_swapchains, n);
    let indices = std::slice::from_raw_parts(info.p_image_indices, n);
    let waits: &[vk::Semaphore] = if info.wait_semaphore_count == 0 { &[] } else { std::slice::from_raw_parts(info.p_wait_semaphores, info.wait_semaphore_count as usize) };
    let stages = vec![vk::PipelineStageFlags::ALL_COMMANDS; waits.len()];
    let drawn: Vec<vk::Semaphore> = chains.iter().zip(indices).map(|(&s, &i)| get(s).images[i as usize].drawn).collect();
    let d = &get(chains[0]).device;
    let submit = vk::SubmitInfo::default().wait_semaphores(waits).wait_dst_stage_mask(&stages).signal_semaphores(&drawn);
    if let Err(e) = d.raw.queue_submit(queue, &[submit], vk::Fence::null()) { return e; }

    let ids = timing::ids(info);
    let mut all = vk::Result::SUCCESS;
    for (k, (&s, &i)) in chains.iter().zip(indices).enumerate() {
        let chain = get(s);
        let get_fd = vk::SemaphoreGetFdInfoKHR::default().semaphore(drawn[k]).handle_type(vk::ExternalSemaphoreHandleTypeFlags::SYNC_FD);
        let result = match d.semaphore_fd.get_semaphore_fd(&get_fd) {
            Ok(fd) => {
                let fence = ended((fd >= 0).then(|| OwnedFd::from_raw_fd(fd)));
                let number = ids.get(k).filter(|&&id| id != 0).map_or(0, |&id| chain.state.lock().unwrap().times.presented(id));
                let m = Message::new(kind::PRESENT, &[i as i32, chain.every() as i32, number]);
                let sent = dglink::send(chain.link.as_raw_fd(), &m, fence.as_ref().map(AsRawFd::as_raw_fd));
                let mut state = chain.state.lock().unwrap();
                state.last_drawn[i as usize] = fence;
                state.drawing = state.drawing.saturating_sub(1);
                drop(state);
                if sent.is_ok() { vk::Result::SUCCESS } else { vk::Result::ERROR_SURFACE_LOST_KHR }
            }
            Err(e) => e,
        };
        if !info.p_results.is_null() { info.p_results.add(k).write(result); }
        if result != vk::Result::SUCCESS { all = result; }
    }
    all
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_buffer_says_how_it_is_laid_out() {
        let magic = i32::from_be_bytes(*b"gmsm");
        assert_eq!([layout(&[magic, 0x0800_0001, 0]), layout(&[magic, 1, -1]), layout(&[7, 0x0800_0000, 0])], [Some(true), Some(false), None]);
        assert_eq!([layout(&[0, 1, 0x0a00_0000]), layout(&[0, 1, 0x200])], [Some(true), Some(false)]);
    }

    #[test]
    fn a_buffer_the_display_still_reads_comes_last() {
        let mut free: VecDeque<(u32, Option<bool>)> = [(3, Some(false)), (1, Some(true)), (2, None)].into();
        assert_eq!(next(&mut free, true, |f| *f), Some((1, None)));
        assert_eq!(next(&mut free, false, |f| *f), Some((2, None)));
        assert_eq!(next(&mut free, false, |f| *f), None);
        assert_eq!(next(&mut free, true, |f| *f), Some((3, Some(false))), "better than none");
        assert_eq!(next(&mut free, true, |f| *f), None);
    }

    #[test]
    fn mesa_draws_plain_rows_except_on_adreno() {
        assert!(plain(vk::DriverId::MESA_PANVK) && plain(vk::DriverId::MESA_RADV));
        for id in [vk::DriverId::MESA_TURNIP, vk::DriverId::QUALCOMM_PROPRIETARY, vk::DriverId::ARM_PROPRIETARY, vk::DriverId::SAMSUNG_PROPRIETARY, vk::DriverId::IMAGINATION_PROPRIETARY] {
            assert!(!plain(id), "{id:?}");
        }
    }
}
