//! Compressed textures of PC games (BC1 to BC7) on graphics chips that cannot read them, as most
//! Mali ones. Such an image is made in a plain format instead, and when the game copies its packed
//! data into it, the data is unpacked here first. The game notices nothing; the picture is the same,
//! it only takes more memory.

use crate::instance::{self, Device, Instance};
use crate::{log, memory};
use ash::vk::{self, Handle};
use std::collections::HashMap;

use std::sync::{Mutex, OnceLock};

/// Whether this driver needs our help. DG_TEXTURES=1 asks for it anyway, for tests.
pub fn needed(i: &Instance, gpu: vk::PhysicalDevice) -> bool {
    static NEEDED: OnceLock<bool> = OnceLock::new();
    *NEEDED.get_or_init(|| {
        let own = unsafe { i.raw.get_physical_device_features(gpu) }.texture_compression_bc == vk::TRUE;
        let asked = std::env::var_os("DG_TEXTURES").is_some_and(|v| v == "1");
        if !own || asked { log!("compressed textures are unpacked here"); }
        !own || asked
    })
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

// ---- memory for unpacked data, kept until the command buffer that uses it starts anew

struct Room { buffer: vk::Buffer, memory: vk::DeviceMemory, at: *mut u8, size: usize, used: usize }
unsafe impl Send for Room {}

#[derive(Default)]
struct State {
    images: HashMap<u64, vk::Format>,
    /// Buffer to memory and place in it.
    buffers: HashMap<u64, (u64, u64)>,
    pools: HashMap<u64, Vec<u64>>,
    rooms: HashMap<u64, Vec<Room>>,
    free: Vec<Room>,
}

static STATE: Mutex<Option<State>> = Mutex::new(None);

fn state<T>(f: impl FnOnce(&mut State) -> T) -> T {
    f(STATE.lock().unwrap_or_else(|e| e.into_inner()).get_or_insert_with(State::default))
}

const ROOM: usize = 16 << 20;

unsafe fn new_room(d: &Device, size: usize) -> Option<Room> {
    let size = size.max(ROOM);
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

/// `size` bytes that `command` may copy from.
unsafe fn room(d: &Device, command: u64, size: usize) -> Option<(vk::Buffer, u64, &'static mut [u8])> {
    let take = |r: &mut Room| {
        let from = r.used.next_multiple_of(256);
        (from + size <= r.size).then(|| { r.used = from + size; (r.buffer, from as u64, std::slice::from_raw_parts_mut(r.at.add(from), size)) })
    };
    if let Some(x) = state(|s| s.rooms.entry(command).or_default().last_mut().and_then(take)) { return Some(x); }
    let mut new = match state(|s| s.free.iter().position(|r| r.size >= size).map(|i| s.free.swap_remove(i))) { Some(r) => r, None => new_room(d, size)? };
    new.used = 0;
    let got = take(&mut new);
    state(|s| s.rooms.entry(command).or_default().push(new));
    got
}

/// The command buffer starts anew or is gone: what it copied from can be used again.
unsafe fn done(d: &Device, command: u64) {
    let old = state(|s| {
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
    match plain(f).filter(|_| needed(&i, gpu)) {
        Some((p, _)) => { ask(gpu, p, out); only_uses(&mut *out); }
        None => ask(gpu, f, out),
    }
}

pub unsafe extern "system" fn format2(gpu: vk::PhysicalDevice, f: vk::Format, out: *mut vk::FormatProperties2) {
    let Some(i) = instance::latest() else { return };
    let ask = i.raw.fp_v1_1().get_physical_device_format_properties2;
    let Some((p, _)) = plain(f).filter(|_| needed(&i, gpu)) else { return ask(gpu, f, out) };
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
    match plain(f).filter(|_| needed(&i, gpu)) {
        Some((p, _)) if tiling == vk::ImageTiling::OPTIMAL => ask(gpu, p, kind, tiling, usage, flags & !NOT_OURS, out),
        Some(_) => vk::Result::ERROR_FORMAT_NOT_SUPPORTED,
        None => ask(gpu, f, kind, tiling, usage, flags, out),
    }
}

pub unsafe extern "system" fn image_format2(gpu: vk::PhysicalDevice, info: *const vk::PhysicalDeviceImageFormatInfo2, out: *mut vk::ImageFormatProperties2) -> vk::Result {
    let Some(i) = instance::latest() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let ask = i.raw.fp_v1_1().get_physical_device_image_format_properties2;
    let Some((p, _)) = plain((*info).format).filter(|_| needed(&i, gpu)) else { return ask(gpu, info, out) };
    if (*info).tiling != vk::ImageTiling::OPTIMAL { return vk::Result::ERROR_FORMAT_NOT_SUPPORTED; }
    let mut copy = *info;
    copy.format = p;
    copy.flags &= !NOT_OURS;
    ask(gpu, &copy, out)
}

/// Takes the feature back out of what a new device shall have.
pub unsafe fn take_feature(info: &mut vk::DeviceCreateInfo, plain: &mut vk::PhysicalDeviceFeatures) {
    if !info.p_enabled_features.is_null() {
        *plain = *info.p_enabled_features;
        plain.texture_compression_bc = vk::FALSE;
        info.p_enabled_features = plain;
    }
    if let Some(f) = memory::find_mut::<vk::PhysicalDeviceFeatures2>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_FEATURES_2) {
        f.features.texture_compression_bc = vk::FALSE;
    }
}

// ---- images

pub unsafe extern "system" fn create_image(device: vk::Device, info: *const vk::ImageCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Image) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let mut copy = *info;
    let packed = plain(copy.format);
    let mut names: Vec<vk::Format> = Vec::new();
    if let Some((p, _)) = packed {
        copy.format = p;
        copy.flags &= !NOT_OURS;
        // The list of formats it will be looked at with.
        if let Some(l) = memory::find_mut::<vk::ImageFormatListCreateInfo>(copy.p_next, vk::StructureType::IMAGE_FORMAT_LIST_CREATE_INFO) {
            names.extend(std::slice::from_raw_parts(l.p_view_formats, l.view_format_count as usize).iter().map(|&f| or_plain(f)));
            l.p_view_formats = names.as_ptr();
        }
    }
    match d.raw.create_image(&copy, None) {
        Ok(i) => {
            if packed.is_some() { state(|s| s.images.insert(i.as_raw(), (*info).format)); }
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
    copy.format = or_plain(copy.format);
    match d.raw.create_image_view(&copy, None) { Ok(v) => { *out = v; vk::Result::SUCCESS } Err(e) => e }
}

// ---- which memory a buffer lies in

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
    let (buffer, place, out) = room(d, command.as_raw(), one * layers)?;
    for i in 0..layers { unpack(f, data.get(i * picture..)?, stride, w, h, &mut out[i * one..(i + 1) * one]); }
    Some((buffer, vk::BufferImageCopy { buffer_offset: place, buffer_row_length: 0, buffer_image_height: 0, ..*r }))
}

unsafe fn copy_in(command: vk::CommandBuffer, source: vk::Buffer, image: vk::Image, layout: vk::ImageLayout, regions: &[vk::BufferImageCopy]) -> bool {
    let Some(f) = state(|s| s.images.get(&image.as_raw()).copied()) else { return false };
    let Some(d) = instance::any_device() else { return false };
    for r in regions {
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

// ---- when a command buffer is done with its data

pub unsafe extern "system" fn begin(command: vk::CommandBuffer, info: *const vk::CommandBufferBeginInfo) -> vk::Result {
    let Some(d) = instance::any_device() else { return vk::Result::ERROR_DEVICE_LOST };
    done(&d, command.as_raw());
    d.raw.begin_command_buffer(command, &*info).err().unwrap_or(vk::Result::SUCCESS)
}

pub unsafe extern "system" fn allocate_commands(device: vk::Device, info: *const vk::CommandBufferAllocateInfo, out: *mut vk::CommandBuffer) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let r = (d.raw.fp_v1_0().allocate_command_buffers)(device, info, out);
    if r == vk::Result::SUCCESS {
        let new = std::slice::from_raw_parts(out, (*info).command_buffer_count as usize);
        state(|s| s.pools.entry((*info).command_pool.as_raw()).or_default().extend(new.iter().map(|c| c.as_raw())));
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
    for c in state(|s| s.pools.remove(&pool.as_raw()).unwrap_or_default()) { done(&d, c); }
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
