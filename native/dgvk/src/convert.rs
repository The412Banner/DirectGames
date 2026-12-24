//! The graphics chip's part of textures.rs: it turns the blocks of PC textures into blocks its own
//! formats have (ASTC and EAC, a quarter of the memory of plain points), or into plain points.
//!
//! The shaders are MaliBridge's (shaders/README.md). They run in command buffers of our own, which
//! go to the queue right before the game's. So nothing the game has bound is touched, and what it
//! writes into its upload memory up to that moment counts.

use crate::log;
use ash::vk;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Mutex, OnceLock};
use std::thread::JoinHandle;

/// What the shaders are told (bc_decode.comp).
#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Told { from: u32, row: u32, layer: u32, flags: u32, to: u32, pad: u32, w: u32, h: u32 }

pub const OPAQUE: u32 = 1;
pub const SIGNED: u32 = 2;
/// Points may be clear or solid (ETC2 RGB8A1).
pub const HOLES: u32 = 4;
/// The shader that keeps BC1 as small as it is.
pub const TIGHT: usize = 14;
const COUNT: usize = 15;

/// One run of blocks to convert.
#[derive(Clone, Copy)]
pub struct Job {
    /// Number of the shader: 0 to 6 for BC1 to BC7, 7 more for plain points, and TIGHT.
    pub shader: usize,
    pub flags: u32,
    pub from: vk::Buffer,
    pub offset: u64,
    /// Blocks from one line to the next and from one layer to the next, and bytes of a block.
    pub row: u32,
    pub layer: u32,
    pub block: u32,
    pub size: (u32, u32),
    pub layers: u32,
    pub to: vk::Buffer,
    pub place: u64,
    pub bytes: u64,
}

macro_rules! shader { ($n:literal) => { include_bytes!(concat!("../spv/", $n, ".spv")) } }
static SHADERS: [&[u8]; COUNT] = [
    shader!("bc1"), shader!("bc2"), shader!("bc3"), shader!("bc4"), shader!("bc5"), shader!("bc6"), shader!("bc7"),
    shader!("bc1_plain"), shader!("bc2_plain"), shader!("bc3_plain"), shader!("bc4_plain"), shader!("bc5_plain"), shader!("bc6_plain"), shader!("bc7_plain"),
    shader!("bc1_tight"),
];

pub struct Convert {
    sets: vk::DescriptorSetLayout,
    layout: vk::PipelineLayout,
    pipelines: [OnceLock<vk::Pipeline>; COUNT],
    /// Where a storage buffer may begin, and how much of one a shader sees.
    pub align: u64,
    pub most: u64,
    /// Builds the shaders ahead, until the device goes.
    pub ahead: Mutex<Option<JoinHandle<()>>>,
    pub over: AtomicBool,
}

/// A command buffer of ours, with what it needs.
pub struct Work { pool: vk::CommandPool, pub command: vk::CommandBuffer, sets: vk::DescriptorPool, room: u32, family: u32 }

impl Convert {
    pub unsafe fn new(raw: &ash::Device, limits: &vk::PhysicalDeviceLimits) -> Option<Convert> {
        let at = |n| vk::DescriptorSetLayoutBinding::default().binding(n).descriptor_type(vk::DescriptorType::STORAGE_BUFFER).descriptor_count(1).stage_flags(vk::ShaderStageFlags::COMPUTE);
        let sets = raw.create_descriptor_set_layout(&vk::DescriptorSetLayoutCreateInfo::default().bindings(&[at(0), at(1)]), None).ok()?;
        let told = vk::PushConstantRange::default().stage_flags(vk::ShaderStageFlags::COMPUTE).size(size_of::<Told>() as u32);
        let layout = raw.create_pipeline_layout(&vk::PipelineLayoutCreateInfo::default().set_layouts(&[sets]).push_constant_ranges(&[told]), None).ok()?;
        Some(Convert { sets, layout, pipelines: Default::default(), align: limits.min_storage_buffer_offset_alignment.max(256), most: limits.max_storage_buffer_range as u64, ahead: Mutex::new(None), over: AtomicBool::new(false) })
    }

    /// Building takes a moment, so all are made ahead; who comes first waits for the one it needs.
    pub unsafe fn pipeline(&self, raw: &ash::Device, n: usize) -> vk::Pipeline {
        *self.pipelines[n].get_or_init(|| {
            let code: Vec<u32> = SHADERS[n].chunks_exact(4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]])).collect();
            let made = raw.create_shader_module(&vk::ShaderModuleCreateInfo::default().code(&code), None).and_then(|m| {
                let stage = vk::PipelineShaderStageCreateInfo::default().stage(vk::ShaderStageFlags::COMPUTE).module(m).name(c"main");
                let p = raw.create_compute_pipelines(crate::shaders::own(), &[vk::ComputePipelineCreateInfo::default().stage(stage).layout(self.layout)], None);
                raw.destroy_shader_module(m, None);
                p.map(|p| p[0]).map_err(|e| e.1)
            });
            made.unwrap_or_else(|e| { log!("the shader for textures {n} was refused: {e:?}"); vk::Pipeline::null() })
        })
    }

    /// Runs `jobs` in `old`, or in a new command buffer for queues of `family`.
    pub unsafe fn record(&self, raw: &ash::Device, family: u32, old: Option<Work>, jobs: &mut [Job]) -> Result<Work, vk::Result> {
        let need = jobs.len() as u32;
        let old = match old {
            Some(w) if w.room >= need => {
                raw.reset_command_pool(w.pool, vk::CommandPoolResetFlags::empty())?;
                raw.reset_descriptor_pool(w.sets, vk::DescriptorPoolResetFlags::empty())?;
                Some(w)
            }
            Some(w) => { w.free(raw); None }
            None => None,
        };
        let w = match old { Some(w) => w, None => self.work(raw, family, need.max(32).next_power_of_two())? };
        let layouts = vec![self.sets; jobs.len()];
        let sets = match raw.allocate_descriptor_sets(&vk::DescriptorSetAllocateInfo::default().descriptor_pool(w.sets).set_layouts(&layouts)) {
            Ok(s) => s,
            Err(e) => { w.free(raw); return Err(e); }
        };
        // Those of one shader together.
        jobs.sort_by_key(|j| j.shader);
        let parts: Vec<[vk::DescriptorBufferInfo; 2]> = jobs.iter().map(|j| {
            let start = j.offset / self.align * self.align;
            // The last line need not go on to where the next one would begin.
            let blocks = (j.layers as u64 - 1) * j.layer as u64 + (j.size.1.div_ceil(4) as u64 - 1) * j.row as u64 + j.size.0.div_ceil(4) as u64;
            let end = j.offset + blocks * j.block as u64;
            [vk::DescriptorBufferInfo { buffer: j.from, offset: start, range: (end - start).next_multiple_of(4) },
             vk::DescriptorBufferInfo { buffer: j.to, offset: j.place, range: j.bytes.next_multiple_of(4) }]
        }).collect();
        let writes: Vec<vk::WriteDescriptorSet> = sets.iter().zip(&parts).map(|(&s, p)| vk::WriteDescriptorSet::default().dst_set(s).descriptor_type(vk::DescriptorType::STORAGE_BUFFER).buffer_info(p)).collect();
        raw.update_descriptor_sets(&writes, &[]);

        let c = w.command;
        let run = || -> Result<(), vk::Result> {
            raw.begin_command_buffer(c, &vk::CommandBufferBeginInfo::default().flags(vk::CommandBufferUsageFlags::SIMULTANEOUS_USE))?;
            use vk::{AccessFlags as A, PipelineStageFlags as S};
            let wait = |from, a, to, b| raw.cmd_pipeline_barrier(c, from, to, vk::DependencyFlags::empty(), &[vk::MemoryBarrier::default().src_access_mask(a).dst_access_mask(b)], &[], &[]);
            // The game may have copied its data there on the graphics chip.
            wait(S::TRANSFER | S::COMPUTE_SHADER, A::TRANSFER_WRITE | A::SHADER_WRITE, S::COMPUTE_SHADER, A::SHADER_READ);
            let mut now = usize::MAX;
            for ((j, s), p) in jobs.iter().zip(&sets).zip(&parts) {
                if j.shader != now {
                    now = j.shader;
                    let pipeline = self.pipeline(raw, now);
                    if pipeline == vk::Pipeline::null() { return Err(vk::Result::ERROR_UNKNOWN); }
                    raw.cmd_bind_pipeline(c, vk::PipelineBindPoint::COMPUTE, pipeline);
                }
                raw.cmd_bind_descriptor_sets(c, vk::PipelineBindPoint::COMPUTE, self.layout, 0, &[*s], &[]);
                let told = Told { from: ((j.offset - p[0].offset) / 4) as u32, row: j.row, layer: j.layer, flags: j.flags, to: 0, pad: 0, w: j.size.0, h: j.size.1 };
                raw.cmd_push_constants(c, self.layout, vk::ShaderStageFlags::COMPUTE, 0, std::slice::from_raw_parts(&told as *const Told as *const u8, size_of::<Told>()));
                // A group does 8 x 8 blocks of 4 x 4 points.
                raw.cmd_dispatch(c, j.size.0.div_ceil(32), j.size.1.div_ceil(32), j.layers);
            }
            wait(S::COMPUTE_SHADER, A::SHADER_WRITE, S::TRANSFER, A::TRANSFER_READ);
            raw.end_command_buffer(c)
        };
        match run() { Ok(()) => Ok(w), Err(e) => { w.free(raw); Err(e) } }
    }

    unsafe fn work(&self, raw: &ash::Device, family: u32, room: u32) -> Result<Work, vk::Result> {
        let pool = raw.create_command_pool(&vk::CommandPoolCreateInfo::default().queue_family_index(family), None)?;
        let rest = || -> Result<Work, vk::Result> {
            let command = raw.allocate_command_buffers(&vk::CommandBufferAllocateInfo::default().command_pool(pool).command_buffer_count(1))?[0];
            let kinds = [vk::DescriptorPoolSize { ty: vk::DescriptorType::STORAGE_BUFFER, descriptor_count: room * 2 }];
            let sets = raw.create_descriptor_pool(&vk::DescriptorPoolCreateInfo::default().max_sets(room).pool_sizes(&kinds), None)?;
            Ok(Work { pool, command, sets, room, family })
        };
        rest().inspect_err(|_| raw.destroy_command_pool(pool, None))
    }

    pub unsafe fn free(&self, raw: &ash::Device) {
        self.over.store(true, Relaxed);
        if let Some(t) = self.ahead.lock().unwrap_or_else(|e| e.into_inner()).take() { t.join().ok(); }
        for p in self.pipelines.iter().filter_map(OnceLock::get) { raw.destroy_pipeline(*p, None); }
        raw.destroy_pipeline_layout(self.layout, None);
        raw.destroy_descriptor_set_layout(self.sets, None);
    }
}

impl Work {
    pub fn holds(&self, family: u32, jobs: usize) -> bool { self.family == family && self.room as usize >= jobs }

    pub unsafe fn free(self, raw: &ash::Device) {
        raw.destroy_command_pool(self.pool, None);
        raw.destroy_descriptor_pool(self.sets, None);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_shaders_are_whole() {
        for s in SHADERS { assert!(s.len() % 4 == 0 && s[..4] == [3, 2, 0x23, 7], "SPIR-V begins with its number"); }
        assert_eq!(size_of::<Told>(), 32);
    }

    /// Sends made-up textures of every kind through our Vulkan as a game would, lets the graphics
    /// chip read them, and compares with what the processor makes of them. Runs on a phone only:
    /// DG_CHIP=1, with DG_TEXTURES=small or plain.
    #[test]
    fn the_graphics_chip_agrees_with_the_processor() {
        if std::env::var_os("DG_CHIP").is_none() { return; }
        unsafe { every_kind() }
    }

    unsafe fn every_kind() {
        use ash::vk::Format as F;
        let e = ash::Entry::from_static_fn(ash::StaticFn { get_instance_proc_addr: crate::vkGetInstanceProcAddr });
        // DG_TIGHT: as DirectX 12 does.
        let app = vk::ApplicationInfo::default().api_version(vk::API_VERSION_1_3).engine_name(if std::env::var_os("DG_TIGHT").is_some() { c"vkd3d" } else { c"none" });
        let i = e.create_instance(&vk::InstanceCreateInfo::default().application_info(&app), None).unwrap();
        let gpu = i.enumerate_physical_devices().unwrap()[0];
        let one = [1.0];
        let queues = [vk::DeviceQueueCreateInfo::default().queue_family_index(0).queue_priorities(&one)];
        let features = vk::PhysicalDeviceFeatures::default().texture_compression_bc(true);
        let d = i.create_device(gpu, &vk::DeviceCreateInfo::default().queue_create_infos(&queues).enabled_features(&features), None).unwrap();
        let q = d.get_device_queue(0, 0);
        let kinds = i.get_physical_device_memory_properties(gpu);
        let memory = |need: vk::MemoryRequirements, want: vk::MemoryPropertyFlags| {
            let k = (0..kinds.memory_type_count).find(|&k| need.memory_type_bits & (1 << k) != 0 && kinds.memory_types[k as usize].property_flags.contains(want)).unwrap();
            d.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(need.size).memory_type_index(k), None).unwrap()
        };
        let host = vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
        let buffer = |size: u64, usage| {
            let b = d.create_buffer(&vk::BufferCreateInfo::default().size(size).usage(usage), None).unwrap();
            let m = memory(d.get_buffer_memory_requirements(b), host);
            d.bind_buffer_memory(b, m, 0).unwrap();
            (b, d.map_memory(m, 0, vk::WHOLE_SIZE, Default::default()).unwrap() as *mut u8)
        };
        let pool = d.create_command_pool(&vk::CommandPoolCreateInfo::default(), None).unwrap();
        // An odd size, two layers, lines longer than the picture, and data that begins somewhere.
        let (w, h, line, start) = if std::env::var_os("DG_LARGE").is_some() { (2048, 2048, 2048, 0) } else { (70u32, 37u32, 96u32, 48usize) };
        for f in [F::BC1_RGB_UNORM_BLOCK, F::BC1_RGBA_UNORM_BLOCK, F::BC2_UNORM_BLOCK, F::BC3_UNORM_BLOCK, F::BC4_UNORM_BLOCK, F::BC4_SNORM_BLOCK, F::BC5_UNORM_BLOCK, F::BC5_SNORM_BLOCK, F::BC6H_UFLOAT_BLOCK, F::BC7_UNORM_BLOCK] {
            let size = crate::textures::plain(f).unwrap().1;
            let (row, rows) = (line as usize / 4 * size, h.div_ceil(4) as usize);
            let mut seed = 0x1234_5678u32;
            let mut any = || { seed ^= seed << 13; seed ^= seed >> 17; seed ^= seed << 5; seed };
            let mut data: Vec<u8> = (0..row * rows * 2).map(|_| any() as u8).collect();
            // BC7 and BC6H as games have them most: one pair of colours for a block, not far apart.
            // The same for colours of the older ones, and soft edges.
            for b in data.chunks_mut(size) {
                let c = match f { F::BC1_RGB_UNORM_BLOCK | F::BC1_RGBA_UNORM_BLOCK => 0, F::BC2_UNORM_BLOCK | F::BC3_UNORM_BLOCK => 8, _ => usize::MAX };
                if c < 16 {
                    let (x, y) = (u16::from_le_bytes([b[c], b[c + 1]]), u16::from_le_bytes([b[c + 2], b[c + 3]]) & 0x18e3);
                    let y = x ^ y;
                    b[c..c + 2].copy_from_slice(&x.max(y).to_le_bytes()); b[c + 2..c + 4].copy_from_slice(&x.min(y).to_le_bytes());
                    if x == y { b[c + 4..c + 8].fill(0); }
                }
                if f == F::BC3_UNORM_BLOCK { b[1] = b[0].wrapping_add(b[1] & 15); }
                if f == F::BC2_UNORM_BLOCK { let v = b[0] & 15; for k in 0..8 { b[k] = (v << 4 | v) ^ (b[k] & 0x11); } }
                if f == F::BC7_UNORM_BLOCK { b[0] = 0x40; for k in 1..8 { b[k] = 0x55 ^ (b[k] & 0x11); } }
                if f == F::BC6H_UFLOAT_BLOCK { b[0] = b[0] & 0xe0 | 3; for k in 1..9 { b[k] = 0x33 ^ (b[k] & 4); } }
            }
            let (from, at) = buffer((start + data.len()) as u64, vk::BufferUsageFlags::TRANSFER_SRC);
            let (to, seen) = buffer(w as u64 * h as u64 * 2 * 16, vk::BufferUsageFlags::TRANSFER_DST);
            let image = |f, usage| {
                let x = d.create_image(&vk::ImageCreateInfo::default().image_type(vk::ImageType::TYPE_2D).format(f).extent(vk::Extent3D { width: w, height: h, depth: 1 }).mip_levels(1).array_layers(2)
                    .samples(vk::SampleCountFlags::TYPE_1).tiling(vk::ImageTiling::OPTIMAL).usage(usage), None).unwrap();
                let m = memory(d.get_image_memory_requirements(x), Default::default());
                d.bind_image_memory(x, m, 0).unwrap();
                x
            };
            let packed = image(f, vk::ImageUsageFlags::TRANSFER_DST | vk::ImageUsageFlags::TRANSFER_SRC | vk::ImageUsageFlags::SAMPLED);
            let open = image(F::R32G32B32A32_SFLOAT, vk::ImageUsageFlags::TRANSFER_DST | vk::ImageUsageFlags::TRANSFER_SRC);
            let c = d.allocate_command_buffers(&vk::CommandBufferAllocateInfo::default().command_pool(pool).command_buffer_count(1)).unwrap()[0];
            d.begin_command_buffer(c, &Default::default()).unwrap();
            let all = vk::ImageSubresourceRange { aspect_mask: vk::ImageAspectFlags::COLOR, base_mip_level: 0, level_count: 1, base_array_layer: 0, layer_count: 2 };
            let layers = vk::ImageSubresourceLayers { aspect_mask: vk::ImageAspectFlags::COLOR, mip_level: 0, base_array_layer: 0, layer_count: 2 };
            use vk::ImageLayout as L;
            let turn = |x, a, b| d.cmd_pipeline_barrier(c, vk::PipelineStageFlags::ALL_COMMANDS, vk::PipelineStageFlags::ALL_COMMANDS, Default::default(), &[], &[],
                &[vk::ImageMemoryBarrier::default().image(x).old_layout(a).new_layout(b).src_access_mask(vk::AccessFlags::MEMORY_WRITE).dst_access_mask(vk::AccessFlags::MEMORY_READ | vk::AccessFlags::MEMORY_WRITE).subresource_range(all)]);
            turn(packed, L::UNDEFINED, L::TRANSFER_DST_OPTIMAL);
            turn(open, L::UNDEFINED, L::TRANSFER_DST_OPTIMAL);
            let extent = vk::Extent3D { width: w, height: h, depth: 1 };
            d.cmd_copy_buffer_to_image(c, from, packed, L::TRANSFER_DST_OPTIMAL, &[vk::BufferImageCopy { buffer_offset: start as u64, buffer_row_length: line, buffer_image_height: 0, image_subresource: layers, image_offset: Default::default(), image_extent: extent }]);
            turn(packed, L::TRANSFER_DST_OPTIMAL, L::TRANSFER_SRC_OPTIMAL);
            let area = [vk::Offset3D::default(), vk::Offset3D { x: w as i32, y: h as i32, z: 1 }];
            d.cmd_blit_image(c, packed, L::TRANSFER_SRC_OPTIMAL, open, L::TRANSFER_DST_OPTIMAL, &[vk::ImageBlit { src_subresource: layers, src_offsets: area, dst_subresource: layers, dst_offsets: area }], vk::Filter::NEAREST);
            turn(open, L::TRANSFER_DST_OPTIMAL, L::TRANSFER_SRC_OPTIMAL);
            d.cmd_copy_image_to_buffer(c, open, L::TRANSFER_SRC_OPTIMAL, to, &[vk::BufferImageCopy { image_subresource: layers, image_extent: extent, ..Default::default() }]);
            d.end_command_buffer(c).unwrap();
            // Written after the game has told what to copy, as DirectX 12 allows.
            std::ptr::copy_nonoverlapping(data.as_ptr(), at.add(start), data.len());
            let began = std::time::Instant::now();
            d.queue_submit(q, &[vk::SubmitInfo::default().command_buffers(&[c])], vk::Fence::null()).unwrap();
            d.device_wait_idle().unwrap();
            let took = began.elapsed().as_secs_f32() * 1000.0;
            let got = std::slice::from_raw_parts(seen as *const [f32; 4], (w * h * 2) as usize);
            let mut error = 0.0f64;
            // Light has no upper end: twice as bright counts the same everywhere.
            let light = f == F::BC6H_UFLOAT_BLOCK;
            let mut most = 0.0f32;
            for l in 0..2usize {
                let want = crate::textures::points(f, &data[l * row * rows..], row, w as usize, h as usize);
                for (a, b) in got[l * (w * h) as usize..].iter().zip(&want) { for k in 0..b.len() { let e = if light { (1.0 + a[k].abs()).log2() / 16.0 - (1.0 + b[k].abs()).log2() / 16.0 } else { a[k] - b[k] }; error += (e * e) as f64; most = most.max(e.abs()); } }
            }
            let db = -10.0 * (error / (w * h * 2 * 4) as f64).max(1e-12).log10();
            println!("{f:?}: {db:.1} dB, at most {most:.3} away, {took:.1} ms");
            assert!(db > 30.0, "{f:?}");
        }
        d.destroy_device(None);
    }
}
