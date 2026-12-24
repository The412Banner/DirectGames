//! Compressed textures of PC games (BC1 to BC7) on graphics chips that cannot read them, as most
//! Mali ones. Such an image is made in a plain format instead, and when the game copies its packed
//! data into it, the data is converted first, by the graphics chip itself where it can (convert.rs):
//! into packed formats it does know, or into plain points. The processor does it for the rest. The
//! game notices nothing.

use crate::convert::{self, Convert, Job, Work};
use crate::instance::{self, Device, Instance};
use crate::{log, memory};
use ash::vk::{self, Handle};
use std::collections::{HashMap, HashSet};

use std::sync::{Mutex, OnceLock};

/// How textures are helped along. `Small` keeps them packed, with `hdr` those of BC6H as well.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Help { None, Processor, Plain, Small { hdr: bool } }

static HELP: OnceLock<Help> = OnceLock::new();

/// Whether this driver needs our help, and which. DG_TEXTURES asks for one way: small, plain or cpu.
pub fn help(i: &Instance, gpu: vk::PhysicalDevice) -> Help {
    *HELP.get_or_init(|| {
        let f = unsafe { i.raw.get_physical_device_features(gpu) };
        let asked = std::env::var("DG_TEXTURES").unwrap_or_default();
        if f.texture_compression_bc == vk::TRUE && asked.is_empty() { return Help::None; }
        let reads = |x| unsafe { i.raw.get_physical_device_format_properties(gpu, x) }.optimal_tiling_features.contains(vk::FormatFeatureFlags::SAMPLED_IMAGE_FILTER_LINEAR | vk::FormatFeatureFlags::TRANSFER_DST);
        let small = f.texture_compression_astc_ldr == vk::TRUE && f.texture_compression_etc2 == vk::TRUE && reads(vk::Format::ASTC_4X4_UNORM_BLOCK) && reads(vk::Format::EAC_R11G11_UNORM_BLOCK);
        let computes = unsafe { i.raw.get_physical_device_queue_family_properties(gpu) }.iter().all(|q| q.queue_flags.contains(vk::QueueFlags::COMPUTE) || !q.queue_flags.intersects(vk::QueueFlags::GRAPHICS | vk::QueueFlags::TRANSFER));
        let h = match asked.as_str() {
            "cpu" => Help::Processor,
            _ if !computes => Help::Processor,
            "plain" => Help::Plain,
            _ if small => Help::Small { hdr: reads(vk::Format::ASTC_4X4_SFLOAT_BLOCK) },
            _ => Help::Plain,
        };
        log!("compressed textures are converted here: {h:?}");
        h
    })
}

pub fn needed(i: &Instance, gpu: vk::PhysicalDevice) -> bool { help(i, gpu) != Help::None }

/// The number of a packed format's shader and what it is told.
fn shader(f: vk::Format) -> Option<(usize, u32)> {
    use vk::Format as F;
    Some(match f {
        F::BC1_RGB_UNORM_BLOCK | F::BC1_RGB_SRGB_BLOCK => (0, convert::OPAQUE),
        F::BC1_RGBA_UNORM_BLOCK | F::BC1_RGBA_SRGB_BLOCK => (0, 0),
        F::BC2_UNORM_BLOCK | F::BC2_SRGB_BLOCK => (1, 0),
        F::BC3_UNORM_BLOCK | F::BC3_SRGB_BLOCK => (2, 0),
        F::BC4_UNORM_BLOCK => (3, 0),
        F::BC4_SNORM_BLOCK => (3, convert::SIGNED),
        F::BC5_UNORM_BLOCK => (4, 0),
        F::BC5_SNORM_BLOCK => (4, convert::SIGNED),
        F::BC6H_UFLOAT_BLOCK => (5, 0),
        F::BC6H_SFLOAT_BLOCK => (5, convert::SIGNED),
        F::BC7_UNORM_BLOCK | F::BC7_SRGB_BLOCK => (6, 0),
        _ => return None,
    })
}

/// The packed format that stands in for one of a PC. Theirs and ours have blocks of 4x4 points.
/// BC1 goes over almost as it is, two colours and a choice for each point, which takes no search.
///
/// Games with DirectX 12 lay their textures out themselves and know how much room BC1 takes, half
/// of ASTC. For them it becomes ETC2 (`tight`), which is as small but takes a search.
fn tight(f: vk::Format) -> Option<vk::Format> {
    use vk::Format as F;
    Some(match f {
        F::BC1_RGB_UNORM_BLOCK => F::ETC2_R8G8B8_UNORM_BLOCK,
        F::BC1_RGB_SRGB_BLOCK => F::ETC2_R8G8B8_SRGB_BLOCK,
        F::BC1_RGBA_UNORM_BLOCK => F::ETC2_R8G8B8A1_UNORM_BLOCK,
        F::BC1_RGBA_SRGB_BLOCK => F::ETC2_R8G8B8A1_SRGB_BLOCK,
        _ => return None,
    })
}

fn small(f: vk::Format, hdr: bool) -> Option<vk::Format> {
    use vk::Format as F;
    Some(match f {
        F::BC1_RGB_UNORM_BLOCK | F::BC1_RGBA_UNORM_BLOCK | F::BC2_UNORM_BLOCK | F::BC3_UNORM_BLOCK | F::BC7_UNORM_BLOCK => F::ASTC_4X4_UNORM_BLOCK,
        F::BC1_RGB_SRGB_BLOCK | F::BC1_RGBA_SRGB_BLOCK | F::BC2_SRGB_BLOCK | F::BC3_SRGB_BLOCK | F::BC7_SRGB_BLOCK => F::ASTC_4X4_SRGB_BLOCK,
        F::BC4_UNORM_BLOCK => F::EAC_R11_UNORM_BLOCK,
        F::BC4_SNORM_BLOCK => F::EAC_R11_SNORM_BLOCK,
        F::BC5_UNORM_BLOCK => F::EAC_R11G11_UNORM_BLOCK,
        F::BC5_SNORM_BLOCK => F::EAC_R11G11_SNORM_BLOCK,
        F::BC6H_UFLOAT_BLOCK | F::BC6H_SFLOAT_BLOCK if hdr => F::ASTC_4X4_SFLOAT_BLOCK,
        _ => return None,
    })
}

/// What an image is made of instead.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Made { Plain, Packed, Tight }

/// What stands in for `f` in an image of this kind. `api` is what draws, see api.rs.
fn stand_in(h: Help, api: i32, f: vk::Format, kind: vk::ImageType) -> Option<(vk::Format, Made)> {
    if let Help::Small { hdr } = h {
        // Packed formats of our own exist for flat pictures only.
        if kind == vk::ImageType::TYPE_2D {
            if let Some(t) = tight(f).filter(|_| api % 100 == 12) { return Some((t, Made::Tight)); }
            if let Some(s) = small(f, hdr) { return Some((s, Made::Packed)); }
        }
    }
    plain(f).map(|p| (p.0, Made::Plain))
}

/// The plain format that stands in for a packed one, and the bytes of a packed block of 4x4 points.
pub fn plain(f: vk::Format) -> Option<(vk::Format, usize)> {
    use vk::Format as F;
    Some(match f {
        F::BC1_RGB_UNORM_BLOCK | F::BC1_RGBA_UNORM_BLOCK => (F::R8G8B8A8_UNORM, 8),
        F::BC1_RGB_SRGB_BLOCK | F::BC1_RGBA_SRGB_BLOCK => (F::R8G8B8A8_SRGB, 8),
        F::BC2_UNORM_BLOCK | F::BC3_UNORM_BLOCK | F::BC7_UNORM_BLOCK => (F::R8G8B8A8_UNORM, 16),
        F::BC2_SRGB_BLOCK | F::BC3_SRGB_BLOCK | F::BC7_SRGB_BLOCK => (F::R8G8B8A8_SRGB, 16),
        F::BC4_UNORM_BLOCK => (F::R8_UNORM, 8),
        F::BC4_SNORM_BLOCK => (F::R8_SNORM, 8),
        F::BC5_UNORM_BLOCK => (F::R8G8_UNORM, 16),
        F::BC5_SNORM_BLOCK => (F::R8G8_SNORM, 16),
        F::BC6H_UFLOAT_BLOCK | F::BC6H_SFLOAT_BLOCK => (F::R16G16B16A16_SFLOAT, 16),
        _ => return None,
    })
}

fn or_plain(f: vk::Format) -> vk::Format { plain(f).map_or(f, |p| p.0) }

/// What a view of an image shows that has been made in this way.
fn viewed(f: vk::Format, made: Made) -> vk::Format {
    match made { Made::Tight => tight(f).or_else(|| small(f, true)).unwrap_or(f), Made::Packed => small(f, true).unwrap_or(f), Made::Plain => or_plain(f) }
}

/// Bytes of one unpacked point.
fn point(f: vk::Format) -> usize {
    match or_plain(f) {
        vk::Format::R8_UNORM | vk::Format::R8_SNORM => 1,
        vk::Format::R8G8_UNORM | vk::Format::R8G8_SNORM => 2,
        vk::Format::R16G16B16A16_SFLOAT => 8,
        _ => 4,
    }
}

/// Unpacks one block to `out`, whose lines are `pitch` bytes apart.
fn block(f: vk::Format, b: &[u8], out: &mut [u8], pitch: usize) {
    use vk::Format as F;
    match f {
        F::BC1_RGB_UNORM_BLOCK | F::BC1_RGB_SRGB_BLOCK => {
            bcdec_rs::bc1(b, out, pitch);
            // This kind has no see-through points.
            for y in 0..4 { for x in 0..4 { out[y * pitch + x * 4 + 3] = 255; } }
        }
        F::BC1_RGBA_UNORM_BLOCK | F::BC1_RGBA_SRGB_BLOCK => bcdec_rs::bc1(b, out, pitch),
        F::BC2_UNORM_BLOCK | F::BC2_SRGB_BLOCK => bcdec_rs::bc2(b, out, pitch),
        F::BC3_UNORM_BLOCK | F::BC3_SRGB_BLOCK => bcdec_rs::bc3(b, out, pitch),
        F::BC4_UNORM_BLOCK => bcdec_rs::bc4(b, out, pitch, false),
        F::BC4_SNORM_BLOCK => bcdec_rs::bc4(b, out, pitch, true),
        F::BC5_UNORM_BLOCK => bcdec_rs::bc5(b, out, pitch, false),
        F::BC5_SNORM_BLOCK => bcdec_rs::bc5(b, out, pitch, true),
        F::BC6H_UFLOAT_BLOCK | F::BC6H_SFLOAT_BLOCK => {
            let mut half = [0u16; 48];
            bcdec_rs::bc6h_half(b, &mut half, 12, f == F::BC6H_SFLOAT_BLOCK);
            for y in 0..4 { for x in 0..4 {
                let at = y * pitch + x * 8;
                for c in 0..3 { out[at + c * 2..at + c * 2 + 2].copy_from_slice(&half[(y * 4 + x) * 3 + c].to_le_bytes()); }
                out[at + 6..at + 8].copy_from_slice(&0x3c00u16.to_le_bytes());
            } }
        }
        _ => bcdec_rs::bc7(b, out, pitch),
    }
}

/// Unpacks a picture of `w` x `h` points; `stride` is the distance of two lines of blocks.
fn unpack(f: vk::Format, from: &[u8], stride: usize, w: usize, h: usize, out: &mut [u8]) {
    let (size, p) = (plain(f).map_or(16, |p| p.1), point(f));
    let line = w * p;
    let one = |y: usize, out: &mut [u8]| {
        let mut edge = [0u8; 128];
        for x in 0..w.div_ceil(4) {
            let at = y * stride + x * size;
            let Some(b) = from.get(at..at + size) else { return };
            if (x + 1) * 4 <= w && out.len() >= 4 * line { block(f, b, &mut out[x * 4 * p..], line); continue; }
            // At the edge only a part of the block belongs to the picture.
            block(f, b, &mut edge, 4 * p);
            for (i, l) in out.chunks_mut(line).take(4).enumerate() {
                let n = (w - x * 4).min(4) * p;
                l[x * 4 * p..x * 4 * p + n].copy_from_slice(&edge[i * 4 * p..i * 4 * p + n]);
            }
        }
    };
    let rows = h.div_ceil(4);
    let out = &mut out[..line * h];
    if w * h < 256 * 256 {
        for (y, o) in out.chunks_mut(4 * line).enumerate() { one(y, o); }
        return;
    }
    // Large pictures by several cores.
    let part = rows.div_ceil(4);
    std::thread::scope(|s| for (n, o) in out.chunks_mut(part * 4 * line).enumerate() {
        let one = &one;
        s.spawn(move || for (y, o) in o.chunks_mut(4 * line).enumerate() { one(n * part + y, o); });
    });
}

/// What the processor makes of a packed picture, as numbers.
#[cfg(test)]
pub fn points(f: vk::Format, from: &[u8], stride: usize, w: usize, h: usize) -> Vec<[f32; 4]> {
    let p = point(f);
    let mut out = vec![0u8; w * h * p];
    unpack(f, from, stride, w, h, &mut out);
    let signed = matches!(f, vk::Format::BC4_SNORM_BLOCK | vk::Format::BC5_SNORM_BLOCK);
    let half = |b: &[u8]| { let v = u16::from_le_bytes([b[0], b[1]]) as u32; let (e, m) = (v >> 10 & 31, v & 1023); if e == 0 { m as f32 / 16777216.0 } else { f32::from_bits((e + 112) << 23 | m << 13) } };
    out.chunks(p).map(|c| {
        let mut o = [0.0, 0.0, 0.0, 1.0];
        if p == 8 { for k in 0..4 { o[k] = half(&c[k * 2..]); } } else { for k in 0..p { o[k] = if signed { (c[k] as i8 as f32 / 127.0).max(-1.0) } else { c[k] as f32 / 255.0 }; } }
        o
    }).collect()
}

// ---- memory for unpacked data, kept until the command buffer that uses it starts anew

/// `at` is null where only the graphics chip writes.
struct Room { buffer: vk::Buffer, memory: vk::DeviceMemory, at: *mut u8, size: usize, used: usize }
unsafe impl Send for Room {}

/// An image the game believes to be packed in a PC's format.
#[derive(Clone, Copy)]
struct Image { format: vk::Format, made: Made }

#[derive(Default)]
struct State {
    images: HashMap<u64, Image>,
    /// Buffer to memory and place in it.
    buffers: HashMap<u64, (u64, u64)>,
    pools: HashMap<u64, Vec<u64>>,
    rooms: HashMap<u64, Vec<Room>>,
    free: Vec<Room>,
    /// What the graphics chip has to convert before a command buffer runs, and ours that do it.
    jobs: HashMap<u64, Vec<Job>>,
    works: HashMap<u64, Work>,
    idle: Vec<Work>,
    /// Command buffers that are run by others, and the kind of queue the rest are for.
    inner: HashSet<u64>,
    families: HashMap<u64, u32>,
}

static STATE: Mutex<Option<State>> = Mutex::new(None);

fn state<T>(f: impl FnOnce(&mut State) -> T) -> T {
    f(STATE.lock().unwrap_or_else(|e| e.into_inner()).get_or_insert_with(State::default))
}

const ROOM: usize = 16 << 20;

unsafe fn new_room(d: &Device, size: usize, chip: bool) -> Option<Room> {
    let size = size.max(ROOM);
    if chip { return chip_room(d, size); }
    let buffer = d.raw.create_buffer(&vk::BufferCreateInfo::default().size(size as u64).usage(vk::BufferUsageFlags::TRANSFER_SRC), None).ok()?;
    let need = d.raw.get_buffer_memory_requirements(buffer);
    let good = vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
    let kind = (0..32).find(|&i| need.memory_type_bits & (1 << i) != 0 && d.kind(i).contains(good));
    let memory = kind.and_then(|k| d.raw.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(need.size).memory_type_index(k), None).ok());
    let at = memory.filter(|&m| d.raw.bind_buffer_memory(buffer, m, 0).is_ok()).and_then(|m| d.raw.map_memory(m, 0, vk::WHOLE_SIZE, vk::MemoryMapFlags::empty()).ok());
    match (memory, at) {
        (Some(memory), Some(at)) => Some(Room { buffer, memory, at: at as *mut u8, size, used: 0 }),
        _ => {
            d.raw.destroy_buffer(buffer, None);
            if let Some(m) = memory { d.raw.free_memory(m, None); }
            log!("no memory to unpack textures");
            None
        }
    }
}

unsafe fn chip_room(d: &Device, size: usize) -> Option<Room> {
    let usage = vk::BufferUsageFlags::TRANSFER_SRC | vk::BufferUsageFlags::STORAGE_BUFFER;
    let buffer = d.raw.create_buffer(&vk::BufferCreateInfo::default().size(size as u64).usage(usage), None).ok()?;
    let need = d.raw.get_buffer_memory_requirements(buffer);
    let kind = (0..32).filter(|&i| need.memory_type_bits & (1 << i) != 0).max_by_key(|&i| d.kind(i).contains(vk::MemoryPropertyFlags::DEVICE_LOCAL));
    let memory = kind.and_then(|k| d.raw.allocate_memory(&vk::MemoryAllocateInfo::default().allocation_size(need.size).memory_type_index(k), None).ok());
    if let Some(memory) = memory {
        if d.raw.bind_buffer_memory(buffer, memory, 0).is_ok() { return Some(Room { buffer, memory, at: std::ptr::null_mut(), size, used: 0 }); }
        d.raw.free_memory(memory, None);
    }
    d.raw.destroy_buffer(buffer, None);
    log!("no memory to convert textures");
    None
}

/// `size` bytes that `command` may copy from, written by the processor or by the graphics chip.
unsafe fn room(d: &Device, command: u64, size: usize, chip: bool) -> Option<(vk::Buffer, u64, *mut u8)> {
    let step = d.convert.as_ref().map_or(256, |c| c.align as usize);
    let take = |r: &mut Room| {
        let from = r.used.next_multiple_of(step);
        (from + size <= r.size).then(|| { r.used = from + size; (r.buffer, from as u64, if chip { r.at } else { r.at.add(from) }) })
    };
    if let Some(x) = state(|s| s.rooms.entry(command).or_default().iter_mut().rev().find(|r| r.at.is_null() == chip).and_then(take)) { return Some(x); }
    let mut new = match state(|s| s.free.iter().position(|r| r.size >= size && r.at.is_null() == chip).map(|i| s.free.swap_remove(i))) { Some(r) => r, None => new_room(d, size, chip)? };
    new.used = 0;
    let got = take(&mut new);
    state(|s| s.rooms.entry(command).or_default().push(new));
    got
}

/// The command buffer starts anew or is gone: what it copied from can be used again.
unsafe fn done(d: &Device, command: u64) {
    let old = state(|s| {
        s.jobs.remove(&command);
        if let Some(w) = s.works.remove(&command) { s.idle.push(w); }
        s.free.extend(s.rooms.remove(&command).unwrap_or_default());
        // A loading screen needs much, play afterwards little.
        let keep = s.free.len().min(4);
        s.free.split_off(keep)
    });
    for r in old { d.raw.destroy_buffer(r.buffer, None); d.raw.free_memory(r.memory, None); }
}

pub unsafe fn forget(d: &Device) {
    for r in state(|s| { let mut all = std::mem::take(&mut s.free); all.extend(s.rooms.drain().flat_map(|(_, r)| r)); all }) {
        d.raw.destroy_buffer(r.buffer, None);
        d.raw.free_memory(r.memory, None);
    }
    for w in state(|s| { s.jobs.clear(); let mut all = std::mem::take(&mut s.idle); all.extend(s.works.drain().map(|w| w.1)); all }) { w.free(&d.raw); }
    if let Some(c) = &d.convert { c.free(&d.raw); }
}

/// What converts on the graphics chip, for a new device whose queues can all do it.
pub unsafe fn converter(i: &Instance, gpu: vk::PhysicalDevice, raw: &ash::Device) -> Option<Convert> {
    if !matches!(help(i, gpu), Help::Plain | Help::Small { .. }) { return None; }
    Convert::new(raw, &i.raw.get_physical_device_properties(gpu).limits)
}

/// Builds the shaders before the first texture comes.
pub fn warm(d: &std::sync::Arc<Device>) {
    let Some(c) = &d.convert else { return };
    let (d, first) = (d.clone(), if matches!(HELP.get(), Some(Help::Small { .. })) { 0 } else { 7 });
    // The usual ones first.
    let order = [if first == 0 && d.instance.api % 100 == 12 { convert::TIGHT } else { first }, first + 2, first + 4, first + 6, first + 3, first + 5, first + 1];
    let t = std::thread::Builder::new().name("textures".into()).spawn(move || for n in order {
        let Some(c) = d.convert.as_ref().filter(|c| !c.over.load(std::sync::atomic::Ordering::Relaxed)) else { break };
        unsafe { c.pipeline(&d.raw, n); }
    });
    *c.ahead.lock().unwrap() = t.ok();
}

// ---- what Wine asks about the driver

pub unsafe extern "system" fn features1(gpu: vk::PhysicalDevice, out: *mut vk::PhysicalDeviceFeatures) {
    let Some(i) = instance::latest() else { return };
    (i.raw.fp_v1_0().get_physical_device_features)(gpu, out);
    if needed(&i, gpu) { (*out).texture_compression_bc = vk::TRUE; }
}

const USES: vk::FormatFeatureFlags = vk::FormatFeatureFlags::from_raw(vk::FormatFeatureFlags::SAMPLED_IMAGE.as_raw() | vk::FormatFeatureFlags::SAMPLED_IMAGE_FILTER_LINEAR.as_raw()
    | vk::FormatFeatureFlags::BLIT_SRC.as_raw() | vk::FormatFeatureFlags::TRANSFER_SRC.as_raw() | vk::FormatFeatureFlags::TRANSFER_DST.as_raw());

fn only_uses(p: &mut vk::FormatProperties) {
    p.linear_tiling_features = vk::FormatFeatureFlags::empty();
    p.optimal_tiling_features &= USES;
    p.buffer_features = vk::FormatFeatureFlags::empty();
}

pub unsafe extern "system" fn format1(gpu: vk::PhysicalDevice, f: vk::Format, out: *mut vk::FormatProperties) {
    let Some(i) = instance::latest() else { return };
    let ask = i.raw.fp_v1_0().get_physical_device_format_properties;
    match stand_in(help(&i, gpu), i.api, f, vk::ImageType::TYPE_2D).filter(|_| needed(&i, gpu)) {
        Some((p, _)) => { ask(gpu, p, out); only_uses(&mut *out); }
        None => ask(gpu, f, out),
    }
}

pub unsafe extern "system" fn format2(gpu: vk::PhysicalDevice, f: vk::Format, out: *mut vk::FormatProperties2) {
    let Some(i) = instance::latest() else { return };
    let ask = i.raw.fp_v1_1().get_physical_device_format_properties2;
    let Some((p, _)) = stand_in(help(&i, gpu), i.api, f, vk::ImageType::TYPE_2D).filter(|_| needed(&i, gpu)) else { return ask(gpu, f, out) };
    ask(gpu, p, out);
    only_uses(&mut (*out).format_properties);
    if let Some(l) = memory::find_mut::<vk::FormatProperties3>((*out).p_next, vk::StructureType::FORMAT_PROPERTIES_3) {
        l.linear_tiling_features = vk::FormatFeatureFlags2::empty();
        l.optimal_tiling_features &= vk::FormatFeatureFlags2::from_raw(USES.as_raw() as u64);
        l.buffer_features = vk::FormatFeatureFlags2::empty();
    }
}

/// An image that shall be looked at block by block in another format does not exist here.
const NOT_OURS: vk::ImageCreateFlags = vk::ImageCreateFlags::BLOCK_TEXEL_VIEW_COMPATIBLE;

pub unsafe extern "system" fn image_format1(gpu: vk::PhysicalDevice, f: vk::Format, kind: vk::ImageType, tiling: vk::ImageTiling, usage: vk::ImageUsageFlags,
                                            flags: vk::ImageCreateFlags, out: *mut vk::ImageFormatProperties) -> vk::Result {
    let Some(i) = instance::latest() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let ask = i.raw.fp_v1_0().get_physical_device_image_format_properties;
    match stand_in(help(&i, gpu), i.api, f, kind).filter(|_| needed(&i, gpu)) {
        Some((p, _)) if tiling == vk::ImageTiling::OPTIMAL => ask(gpu, p, kind, tiling, usage, flags & !NOT_OURS, out),
        Some(_) => vk::Result::ERROR_FORMAT_NOT_SUPPORTED,
        None => ask(gpu, f, kind, tiling, usage, flags, out),
    }
}

pub unsafe extern "system" fn image_format2(gpu: vk::PhysicalDevice, info: *const vk::PhysicalDeviceImageFormatInfo2, out: *mut vk::ImageFormatProperties2) -> vk::Result {
    let Some(i) = instance::latest() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let ask = i.raw.fp_v1_1().get_physical_device_image_format_properties2;
    let Some((p, _)) = stand_in(help(&i, gpu), i.api, (*info).format, (*info).ty).filter(|_| needed(&i, gpu)) else { return ask(gpu, info, out) };
    if (*info).tiling != vk::ImageTiling::OPTIMAL { return vk::Result::ERROR_FORMAT_NOT_SUPPORTED; }
    let mut copy = *info;
    copy.format = p;
    copy.flags &= !NOT_OURS;
    ask(gpu, &copy, out)
}

/// Takes the feature back out of what a new device shall have, and puts in those of the stand-ins.
pub unsafe fn take_feature(info: &mut vk::DeviceCreateInfo, own: &mut vk::PhysicalDeviceFeatures) {
    let small = matches!(HELP.get(), Some(Help::Small { .. }));
    let change = |f: &mut vk::PhysicalDeviceFeatures| {
        f.texture_compression_bc = vk::FALSE;
        if small { (f.texture_compression_astc_ldr, f.texture_compression_etc2) = (vk::TRUE, vk::TRUE); }
    };
    if let Some(f) = memory::find_mut::<vk::PhysicalDeviceFeatures2>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_FEATURES_2) {
        change(&mut f.features);
    } else {
        if !info.p_enabled_features.is_null() { *own = *info.p_enabled_features; }
        change(own);
        info.p_enabled_features = own;
    }
    if matches!(HELP.get(), Some(Help::Small { hdr: true })) {
        if let Some(f) = memory::find_mut::<vk::PhysicalDeviceVulkan13Features>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_VULKAN_1_3_FEATURES) { f.texture_compression_astc_hdr = vk::TRUE; }
    }
}

// ---- images

pub unsafe extern "system" fn create_image(device: vk::Device, info: *const vk::ImageCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Image) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let mut copy = *info;
    let stand = stand_in(HELP.get().copied().unwrap_or(Help::Processor), d.instance.api, copy.format, copy.image_type);
    let mut names: Vec<vk::Format> = Vec::new();
    if let Some((p, made)) = stand {
        copy.format = p;
        copy.flags &= !NOT_OURS;
        // The list of formats it will be looked at with.
        if let Some(l) = memory::find_mut::<vk::ImageFormatListCreateInfo>(copy.p_next, vk::StructureType::IMAGE_FORMAT_LIST_CREATE_INFO) {
            names.extend(std::slice::from_raw_parts(l.p_view_formats, l.view_format_count as usize).iter().map(|&f| viewed(f, made)));
            l.p_view_formats = names.as_ptr();
        }
    }
    match d.raw.create_image(&copy, None) {
        Ok(i) => {
            if let Some((_, made)) = stand { state(|s| s.images.insert(i.as_raw(), Image { format: (*info).format, made })); }
            *out = i;
            vk::Result::SUCCESS
        }
        Err(e) => e,
    }
}

pub unsafe extern "system" fn destroy_image(device: vk::Device, image: vk::Image, _: *const vk::AllocationCallbacks) {
    let Some(d) = instance::device(device) else { return };
    state(|s| s.images.remove(&image.as_raw()));
    d.raw.destroy_image(image, None);
}

pub unsafe extern "system" fn create_view(device: vk::Device, info: *const vk::ImageViewCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::ImageView) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let mut copy = *info;
    copy.format = viewed(copy.format, state(|s| s.images.get(&copy.image.as_raw()).map_or(Made::Plain, |i| i.made)));
    match d.raw.create_image_view(&copy, None) { Ok(v) => { *out = v; vk::Result::SUCCESS } Err(e) => e }
}

// ---- buffers: our shaders read the game's, and the processor's way needs to know their memory

fn readable(usage: &mut vk::BufferUsageFlags) {
    if usage.contains(vk::BufferUsageFlags::TRANSFER_SRC) { *usage |= vk::BufferUsageFlags::STORAGE_BUFFER; }
}

/// The usage may also be given in a structure of its own, which then counts alone.
unsafe fn readable_buffer(info: &mut vk::BufferCreateInfo) {
    readable(&mut info.usage);
    if let Some(u) = memory::find_mut::<vk::BufferUsageFlags2CreateInfoKHR>(info.p_next, vk::StructureType::BUFFER_USAGE_FLAGS_2_CREATE_INFO_KHR) {
        if u.usage.contains(vk::BufferUsageFlags2KHR::TRANSFER_SRC) { u.usage |= vk::BufferUsageFlags2KHR::STORAGE_BUFFER; }
    }
}

pub unsafe extern "system" fn create_buffer(device: vk::Device, info: *const vk::BufferCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Buffer) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let mut copy = *info;
    if d.convert.is_some() { readable_buffer(&mut copy); }
    match d.raw.create_buffer(&copy, None) { Ok(b) => { *out = b; vk::Result::SUCCESS } Err(e) => e }
}

/// What a buffer will need has to be answered for the buffer we really make.
pub unsafe extern "system" fn buffer_needs(device: vk::Device, info: *const vk::DeviceBufferMemoryRequirements, out: *mut vk::MemoryRequirements2) {
    let Some(d) = instance::device(device) else { return };
    let mut buffer = *(*info).p_create_info;
    if d.convert.is_some() { readable_buffer(&mut buffer); }
    let mut copy = *info;
    copy.p_create_info = &buffer;
    if let Some(f) = d.buffer_needs { f(device, &copy, out); }
}

pub unsafe extern "system" fn bind(device: vk::Device, buffer: vk::Buffer, memory: vk::DeviceMemory, offset: u64) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    state(|s| s.buffers.insert(buffer.as_raw(), (memory.as_raw(), offset)));
    d.raw.bind_buffer_memory(buffer, memory, offset).err().unwrap_or(vk::Result::SUCCESS)
}

pub unsafe extern "system" fn bind2(device: vk::Device, count: u32, list: *const vk::BindBufferMemoryInfo) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    state(|s| for b in std::slice::from_raw_parts(list, count as usize) { s.buffers.insert(b.buffer.as_raw(), (b.memory.as_raw(), b.memory_offset)); });
    (d.raw.fp_v1_1().bind_buffer_memory2)(device, count, list)
}

pub unsafe extern "system" fn destroy_buffer(device: vk::Device, buffer: vk::Buffer, _: *const vk::AllocationCallbacks) {
    let Some(d) = instance::device(device) else { return };
    state(|s| s.buffers.remove(&buffer.as_raw()));
    d.raw.destroy_buffer(buffer, None);
}

// ---- copying packed data in

/// Unpacks what `r` would copy and says what to copy instead.
unsafe fn unpack_region(d: &Device, command: vk::CommandBuffer, source: vk::Buffer, f: vk::Format, r: &vk::BufferImageCopy) -> Option<(vk::Buffer, vk::BufferImageCopy)> {
    let (size, p) = (plain(f)?.1, point(f));
    let (memory, offset) = state(|s| s.buffers.get(&source.as_raw()).copied())?;
    let (at, length) = memory::mapped(memory)?;
    let (w, h) = (r.image_extent.width as usize, r.image_extent.height as usize);
    let layers = r.image_subresource.layer_count as usize * r.image_extent.depth as usize;
    let stride = (if r.buffer_row_length == 0 { w } else { r.buffer_row_length as usize }).div_ceil(4) * size;
    let picture = stride * (if r.buffer_image_height == 0 { h } else { r.buffer_image_height as usize }).div_ceil(4);
    let from = (offset + r.buffer_offset) as usize;
    let data = std::slice::from_raw_parts(at as *const u8, length).get(from..)?;
    let data = &data[..data.len().min(picture * layers)];
    let one = w * h * p;
    let (buffer, place, at) = room(d, command.as_raw(), one * layers, false)?;
    let out = std::slice::from_raw_parts_mut(at, one * layers);
    for i in 0..layers { unpack(f, data.get(i * picture..)?, stride, w, h, &mut out[i * one..(i + 1) * one]); }
    Some((buffer, vk::BufferImageCopy { buffer_offset: place, buffer_row_length: 0, buffer_image_height: 0, ..*r }))
}

/// Has the graphics chip convert what `r` would copy, and copies the result.
unsafe fn convert_region(d: &Device, c: &Convert, command: vk::CommandBuffer, source: vk::Buffer, image: vk::Image, layout: vk::ImageLayout, i: Image, r: &vk::BufferImageCopy) -> Option<()> {
    let ((n, mut flags), block) = (shader(i.format)?, plain(i.format)?.1 as u32);
    // Bytes that 4x4 points take afterwards.
    let (n, result) = match i.made {
        Made::Plain => (n + 7, 16 * point(i.format) as u64),
        Made::Packed => (n, if n == 3 { 8 } else { 16 }),
        Made::Tight => {
            if flags & convert::OPAQUE == 0 { flags |= convert::HOLES; }
            (convert::TIGHT, 8)
        }
    };
    let (w, h) = (r.image_extent.width, r.image_extent.height);
    let (across, down) = (w.div_ceil(4), h.div_ceil(4));
    let row = if r.buffer_row_length == 0 { across } else { r.buffer_row_length.div_ceil(4) };
    let layer = row * if r.buffer_image_height == 0 { down } else { r.buffer_image_height.div_ceil(4) };
    let one = across as u64 * down as u64 * result;
    let all = r.image_subresource.layer_count * r.image_extent.depth;
    // As many layers at once as a shader can see.
    let step = (c.most / one.max(layer as u64 * block as u64 + c.align)).min(all as u64) as u32;
    if step == 0 { return None; }
    let mut done = 0;
    while done < all {
        let layers = step.min(all - done);
        let bytes = one * layers as u64;
        let (to, place, _) = room(d, command.as_raw(), bytes as usize, true)?;
        let job = Job { shader: n, flags, from: source, offset: r.buffer_offset + done as u64 * layer as u64 * block as u64, row, layer, block, size: (w, h), layers, to, place, bytes };
        state(|s| s.jobs.entry(command.as_raw()).or_default().push(job));
        let mut copy = vk::BufferImageCopy { buffer_offset: place, buffer_row_length: 0, buffer_image_height: 0, ..*r };
        if i.made == Made::Plain { (copy.buffer_row_length, copy.buffer_image_height) = (across * 4, down * 4); }
        if r.image_extent.depth > 1 { copy.image_offset.z += done as i32; copy.image_extent.depth = layers; }
        else { copy.image_subresource.base_array_layer += done; copy.image_subresource.layer_count = layers; }
        d.raw.cmd_copy_buffer_to_image(command, to, image, layout, &[copy]);
        done += layers;
    }
    Some(())
}

unsafe fn copy_in(command: vk::CommandBuffer, source: vk::Buffer, image: vk::Image, layout: vk::ImageLayout, regions: &[vk::BufferImageCopy]) -> bool {
    let Some(i) = state(|s| s.images.get(&image.as_raw()).copied()) else { return false };
    let Some(d) = instance::any_device() else { return false };
    let f = i.format;
    let chip = d.convert.as_ref().filter(|_| !state(|s| s.inner.contains(&command.as_raw())));
    for r in regions {
        if let Some(c) = chip { if convert_region(&d, c, command, source, image, layout, i, r).is_some() { continue; } }
        // The processor makes plain points only.
        if i.made != Made::Plain { log!("a texture could not be converted"); continue; }
        match unpack_region(&d, command, source, f, r) {
            Some((buffer, r)) => d.raw.cmd_copy_buffer_to_image(command, buffer, image, layout, &[r]),
            None => {
                static SAID: OnceLock<()> = OnceLock::new();
                SAID.get_or_init(|| log!("a texture could not be unpacked: its data is not where the processor can read it"));
            }
        }
    }
    true
}

pub unsafe extern "system" fn copy(command: vk::CommandBuffer, source: vk::Buffer, image: vk::Image, layout: vk::ImageLayout, count: u32, regions: *const vk::BufferImageCopy) {
    let regions = std::slice::from_raw_parts(regions, count as usize);
    if copy_in(command, source, image, layout, regions) { return; }
    if let Some(d) = instance::any_device() { d.raw.cmd_copy_buffer_to_image(command, source, image, layout, regions); }
}

pub unsafe extern "system" fn copy2(command: vk::CommandBuffer, info: *const vk::CopyBufferToImageInfo2) {
    let i = &*info;
    let regions: Vec<vk::BufferImageCopy> = std::slice::from_raw_parts(i.p_regions, i.region_count as usize).iter().map(|r| vk::BufferImageCopy {
        buffer_offset: r.buffer_offset, buffer_row_length: r.buffer_row_length, buffer_image_height: r.buffer_image_height,
        image_subresource: r.image_subresource, image_offset: r.image_offset, image_extent: r.image_extent,
    }).collect();
    copy(command, i.src_buffer, i.dst_image, i.dst_image_layout, regions.len() as u32, regions.as_ptr());
}

/// What we hold is not what the game believes, and larger than the room it has for it.
fn ours_out(image: vk::Image) -> bool {
    let ours = state(|s| s.images.contains_key(&image.as_raw()));
    static SAID: OnceLock<()> = OnceLock::new();
    if ours { SAID.get_or_init(|| log!("the game wants a compressed texture back: left out")); }
    ours
}

pub unsafe extern "system" fn copy_out(command: vk::CommandBuffer, image: vk::Image, layout: vk::ImageLayout, to: vk::Buffer, count: u32, regions: *const vk::BufferImageCopy) {
    if ours_out(image) { return; }
    if let Some(d) = instance::any_device() { d.raw.cmd_copy_image_to_buffer(command, image, layout, to, std::slice::from_raw_parts(regions, count as usize)); }
}

pub unsafe extern "system" fn copy_out2(command: vk::CommandBuffer, info: *const vk::CopyImageToBufferInfo2) {
    let i = &*info;
    let regions: Vec<vk::BufferImageCopy> = std::slice::from_raw_parts(i.p_regions, i.region_count as usize).iter().map(|r| vk::BufferImageCopy {
        buffer_offset: r.buffer_offset, buffer_row_length: r.buffer_row_length, buffer_image_height: r.buffer_image_height,
        image_subresource: r.image_subresource, image_offset: r.image_offset, image_extent: r.image_extent,
    }).collect();
    copy_out(command, i.src_image, i.src_image_layout, i.dst_buffer, regions.len() as u32, regions.as_ptr());
}

// ---- when a command buffer is done with its data

pub unsafe extern "system" fn begin(command: vk::CommandBuffer, info: *const vk::CommandBufferBeginInfo) -> vk::Result {
    let Some(d) = instance::any_device() else { return vk::Result::ERROR_DEVICE_LOST };
    done(&d, command.as_raw());
    d.raw.begin_command_buffer(command, &*info).err().unwrap_or(vk::Result::SUCCESS)
}

/// The game has told everything: now ours is written that runs before it.
pub unsafe extern "system" fn end(command: vk::CommandBuffer) -> vk::Result {
    let Some(d) = instance::any_device() else { return vk::Result::ERROR_DEVICE_LOST };
    if let (Some(c), Some(mut jobs)) = (&d.convert, state(|s| s.jobs.remove(&command.as_raw()))) {
        let (family, old) = state(|s| {
            let f = s.pools.iter().find(|(_, l)| l.contains(&command.as_raw())).and_then(|(p, _)| s.families.get(p)).copied().unwrap_or(d.family);
            (f, s.idle.iter().position(|w| w.holds(f, jobs.len())).map(|i| s.idle.swap_remove(i)))
        });
        match c.record(&d.raw, family, old, &mut jobs) {
            Ok(w) => state(|s| { s.works.insert(command.as_raw(), w); }),
            Err(e) => log!("textures could not be converted: {e:?}"),
        }
    }
    d.raw.end_command_buffer(command).err().unwrap_or(vk::Result::SUCCESS)
}

/// `commands` with ours before those that need them, or None if none does.
fn joined(commands: impl Iterator<Item = u64> + Clone) -> Option<Vec<vk::CommandBuffer>> {
    state(|s| commands.clone().any(|c| s.works.contains_key(&c)).then(|| commands.flat_map(|c| s.works.get(&c).map(|w| w.command).into_iter().chain([vk::CommandBuffer::from_raw(c)])).collect()))
}

pub unsafe extern "system" fn submit(queue: vk::Queue, count: u32, infos: *const vk::SubmitInfo, fence: vk::Fence) -> vk::Result {
    let Some(d) = instance::any_device() else { return vk::Result::ERROR_DEVICE_LOST };
    let mut all = if count == 0 { Vec::new() } else { std::slice::from_raw_parts(infos, count as usize).to_vec() };
    let mut keep = Vec::new();
    for i in all.iter_mut().filter(|i| i.command_buffer_count > 0) {
        if let Some(l) = joined(std::slice::from_raw_parts(i.p_command_buffers, i.command_buffer_count as usize).iter().map(|c| c.as_raw())) {
            (i.p_command_buffers, i.command_buffer_count) = (l.as_ptr(), l.len() as u32);
            keep.push(l);
        }
    }
    d.raw.queue_submit(queue, &all, fence).err().unwrap_or(vk::Result::SUCCESS)
}

pub unsafe extern "system" fn submit2(queue: vk::Queue, count: u32, infos: *const vk::SubmitInfo2, fence: vk::Fence) -> vk::Result {
    let Some(d) = instance::any_device() else { return vk::Result::ERROR_DEVICE_LOST };
    let mut all = if count == 0 { Vec::new() } else { std::slice::from_raw_parts(infos, count as usize).to_vec() };
    let mut keep = Vec::new();
    for i in all.iter_mut().filter(|i| i.command_buffer_info_count > 0) {
        let theirs = std::slice::from_raw_parts(i.p_command_buffer_infos, i.command_buffer_info_count as usize);
        if let Some(l) = joined(theirs.iter().map(|c| c.command_buffer.as_raw())) {
            let l: Vec<vk::CommandBufferSubmitInfo> = l.into_iter().map(|c| theirs.iter().find(|t| t.command_buffer == c).copied().unwrap_or(vk::CommandBufferSubmitInfo::default().command_buffer(c))).collect();
            (i.p_command_buffer_infos, i.command_buffer_info_count) = (l.as_ptr(), l.len() as u32);
            keep.push(l);
        }
    }
    let Some(f) = d.submit2 else { return vk::Result::ERROR_UNKNOWN };
    f(queue, all.len() as u32, all.as_ptr(), fence)
}

pub unsafe extern "system" fn create_pool(device: vk::Device, info: *const vk::CommandPoolCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::CommandPool) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    match d.raw.create_command_pool(&*info, None) {
        Ok(p) => { state(|s| s.families.insert(p.as_raw(), (*info).queue_family_index)); *out = p; vk::Result::SUCCESS }
        Err(e) => e,
    }
}

pub unsafe extern "system" fn allocate_commands(device: vk::Device, info: *const vk::CommandBufferAllocateInfo, out: *mut vk::CommandBuffer) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let r = (d.raw.fp_v1_0().allocate_command_buffers)(device, info, out);
    if r == vk::Result::SUCCESS {
        let new = std::slice::from_raw_parts(out, (*info).command_buffer_count as usize);
        state(|s| {
            s.pools.entry((*info).command_pool.as_raw()).or_default().extend(new.iter().map(|c| c.as_raw()));
            for c in new { if (*info).level == vk::CommandBufferLevel::SECONDARY { s.inner.insert(c.as_raw()); } else { s.inner.remove(&c.as_raw()); } }
        });
    }
    r
}

pub unsafe extern "system" fn free_commands(device: vk::Device, pool: vk::CommandPool, count: u32, list: *const vk::CommandBuffer) {
    let Some(d) = instance::device(device) else { return };
    let gone: Vec<u64> = std::slice::from_raw_parts(list, count as usize).iter().map(|c| c.as_raw()).collect();
    state(|s| if let Some(p) = s.pools.get_mut(&pool.as_raw()) { p.retain(|c| !gone.contains(c)); });
    for c in gone { done(&d, c); }
    (d.raw.fp_v1_0().free_command_buffers)(device, pool, count, list);
}

pub unsafe extern "system" fn reset_pool(device: vk::Device, pool: vk::CommandPool, flags: vk::CommandPoolResetFlags) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    for c in state(|s| s.pools.get(&pool.as_raw()).cloned().unwrap_or_default()) { done(&d, c); }
    d.raw.reset_command_pool(pool, flags).err().unwrap_or(vk::Result::SUCCESS)
}

pub unsafe extern "system" fn destroy_pool(device: vk::Device, pool: vk::CommandPool, _: *const vk::AllocationCallbacks) {
    let Some(d) = instance::device(device) else { return };
    for c in state(|s| { s.families.remove(&pool.as_raw()); s.pools.remove(&pool.as_raw()).unwrap_or_default() }) { done(&d, c); }
    d.raw.destroy_command_pool(pool, None);
}


#[cfg(test)]
mod tests {
    use super::*;
    use vk::Format as F;

    /// Red above, blue below, by a block whose colours are red and blue.
    const RED_BLUE: [u8; 8] = [0x00, 0xf8, 0x1f, 0x00, 0x00, 0x00, 0x55, 0x55];

    #[test]
    fn a_block_comes_out_right() {
        let mut out = [0u8; 64];
        unpack(F::BC1_RGBA_UNORM_BLOCK, &RED_BLUE, 8, 4, 4, &mut out);
        assert_eq!((&out[..4], &out[60..]), (&[255, 0, 0, 255][..], &[0, 0, 255, 255][..]));
    }

    #[test]
    fn odd_sizes_keep_to_the_picture() {
        // 5 x 6 points need 2 x 2 blocks; nothing beyond the 5 x 6 may be written.
        let from: Vec<u8> = RED_BLUE.iter().copied().cycle().take(32).collect();
        let mut out = vec![7u8; 5 * 6 * 4 + 16];
        unpack(F::BC1_RGB_UNORM_BLOCK, &from, 16, 5, 6, &mut out);
        assert_eq!(&out[4 * 4..5 * 4], [255, 0, 0, 255]);
        assert_eq!(&out[5 * 5 * 4..5 * 5 * 4 + 4], [255, 0, 0, 255], "second line of the lower blocks");
        assert!(out[5 * 6 * 4..].iter().all(|&b| b == 7));
    }

    #[test]
    fn large_and_small_agree() {
        let from: Vec<u8> = (0..512 * 512 / 16 * 16).map(|i| (i * 7 + i / 13) as u8).collect();
        let mut large = vec![0u8; 512 * 512 * 4];
        unpack(F::BC7_UNORM_BLOCK, &from, 128 * 16, 512, 512, &mut large);
        let mut line = vec![0u8; 512 * 4 * 4];
        unpack(F::BC7_UNORM_BLOCK, &from[100 * 128 * 16..], 128 * 16, 512, 4, &mut line);
        assert_eq!(&large[400 * 512 * 4..404 * 512 * 4], &line[..]);
    }

    #[test]
    fn half_numbers_get_a_full_alpha() {
        let mut out = [0u8; 128];
        unpack(F::BC6H_UFLOAT_BLOCK, &[0; 16], 16, 4, 4, &mut out);
        assert_eq!(&out[6..8], 0x3c00u16.to_le_bytes());
    }
}
