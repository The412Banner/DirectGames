//! Graphics memory where a 32-bit game can reach it.
//!
//! Such a game sees only addresses below 4 GB, and phone makers' drivers map their memory far above.
//! Newer drivers can be told where to map (VK_EXT_map_memory_placed); for the others we do it here:
//! memory the game will touch is made so that Android has a file for it, and we map that file at the
//! wanted place ourselves. Only 32-bit games switch this on; all others use the driver directly.

use crate::instance::{self, Device};
use crate::{log, textures};
use ash::vk::{self, Handle};
use std::collections::HashMap;
use std::ffi::{c_void, CStr};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
use std::sync::Mutex;

/// How a driver lets us have the file behind its memory.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Way {
    /// The driver hands out the file of its own memory.
    Export,
    /// Android makes the memory and the driver takes it in.
    Buffer,
    /// The same, for chips that do not watch the processor's cache: slower to read, always right.
    PlainBuffer,
}

/// `at`: where we mapped it; `theirs`: where the driver did.
struct Block { size: usize, at: Option<usize>, theirs: Option<usize>, buffer: Option<Buffer> }

/// Where the processor can read this memory now, and how much of it.
pub fn mapped(memory: u64) -> Option<(usize, usize)> {
    blocks(|b| b.get(&memory).and_then(|b| b.at.or(b.theirs).map(|at| (at, b.size))))
}

static BLOCKS: Mutex<Option<HashMap<u64, Block>>> = Mutex::new(None);

fn blocks<T>(f: impl FnOnce(&mut HashMap<u64, Block>) -> T) -> T {
    f(BLOCKS.lock().unwrap_or_else(|e| e.into_inner()).get_or_insert_with(HashMap::new))
}

pub fn page() -> usize { (unsafe { libc::sysconf(libc::_SC_PAGESIZE) }).max(4096) as usize }
fn whole_pages(size: usize) -> usize { size.next_multiple_of(page()) }

// ---- memory Android makes

#[repr(C)]
struct BufferDesc { width: u32, height: u32, layers: u32, format: u32, usage: u64, stride: u32, rfu0: u32, rfu1: u64 }

#[link(name = "nativewindow")]
extern "C" {
    fn AHardwareBuffer_allocate(desc: *const BufferDesc, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_release(buffer: *mut c_void);
}

const BLOB: u32 = 0x21;
/// Read and written by the processor often, used by the graphics chip as plain data.
const DATA: u64 = 3 | 3 << 4 | 1 << 24;
/// The same, used by the processor rarely: such memory goes past its cache.
const PLAIN_DATA: u64 = 2 | 2 << 4 | 1 << 24;

struct Buffer(*mut c_void);
unsafe impl Send for Buffer {}
impl Drop for Buffer { fn drop(&mut self) { unsafe { AHardwareBuffer_release(self.0) } } }

impl Buffer {
    fn new(size: u64, usage: u64) -> Option<Buffer> {
        let desc = BufferDesc { width: size.try_into().ok()?, height: 1, layers: 1, format: BLOB, usage, stride: 0, rfu0: 0, rfu1: 0 };
        let mut b = std::ptr::null_mut();
        (unsafe { AHardwareBuffer_allocate(&desc, &mut b) } == 0 && !b.is_null()).then_some(Buffer(b))
    }

    /// The file behind the buffer: the first of its files that is large enough.
    fn file(&self, size: usize) -> Option<OwnedFd> {
        type GetHandle = unsafe extern "C" fn(*const c_void) -> *const i32;
        unsafe {
            let f = libc::dlsym(libc::RTLD_DEFAULT, c"AHardwareBuffer_getNativeHandle".as_ptr());
            if f.is_null() { return None; }
            // Version, number of files, number of numbers, then the files.
            let h = std::mem::transmute::<*mut c_void, GetHandle>(f)(self.0);
            if h.is_null() { return None; }
            let files = std::slice::from_raw_parts(h.add(3), (*h.add(1)).clamp(0, 64) as usize);
            let fd = files.iter().copied().find(|&fd| libc::lseek(fd, 0, libc::SEEK_END) >= size as i64).or(files.first().copied())?;
            let own = libc::fcntl(fd, libc::F_DUPFD_CLOEXEC, 0);
            (own >= 0).then(|| OwnedFd::from_raw_fd(own))
        }
    }
}

// ---- making memory

/// The entry of a list of Vulkan structures with the given type.
pub unsafe fn find<T>(mut next: *const c_void, kind: vk::StructureType) -> Option<&'static T> {
    while !next.is_null() {
        let s = next as *const vk::BaseInStructure;
        if (*s).s_type == kind { return Some(&*(next as *const T)); }
        next = (*s).p_next as *const c_void;
    }
    None
}

/// The same, to change what is in it. Wine makes these lists anew for every call.
pub unsafe fn find_mut<T>(next: *const c_void, kind: vk::StructureType) -> Option<&'static mut T> {
    let mut next = next as *mut vk::BaseOutStructure;
    while !next.is_null() {
        if (*next).s_type == kind { return Some(&mut *(next as *mut T)); }
        next = (*next).p_next;
    }
    None
}

unsafe fn make(d: &Device, way: Way, info: &vk::MemoryAllocateInfo) -> Result<(vk::DeviceMemory, Option<Buffer>), vk::Result> {
    match way {
        Way::Export => {
            let mut export = vk::ExportMemoryAllocateInfo::default().handle_types(vk::ExternalMemoryHandleTypeFlags::OPAQUE_FD);
            export.p_next = info.p_next;
            let mut copy = *info;
            copy.p_next = &export as *const _ as *const c_void;
            d.raw.allocate_memory(&copy, None).map(|m| (m, None))
        }
        Way::Buffer | Way::PlainBuffer => {
            let buffer = Buffer::new(whole_pages(info.allocation_size as usize) as u64, if way == Way::Buffer { DATA } else { PLAIN_DATA }).ok_or(vk::Result::ERROR_OUT_OF_DEVICE_MEMORY)?;
            let mut p = vk::AndroidHardwareBufferPropertiesANDROID::default();
            d.buffers.get_android_hardware_buffer_properties(buffer.0 as *const _, &mut p)?;
            let wanted = info.memory_type_index;
            let kind = if p.memory_type_bits & (1 << wanted) != 0 { wanted } else {
                (0..32).find(|&i| p.memory_type_bits & (1 << i) != 0 && d.visible(i)).ok_or(vk::Result::ERROR_OUT_OF_DEVICE_MEMORY)?
            };
            let mut import = vk::ImportAndroidHardwareBufferInfoANDROID::default().buffer(buffer.0 as *mut _);
            // Of what else was asked, only the use by address matters for such memory.
            let mut flags = vk::MemoryAllocateFlagsInfo::default();
            if let Some(f) = find::<vk::MemoryAllocateFlagsInfo>(info.p_next, vk::StructureType::MEMORY_ALLOCATE_FLAGS_INFO) {
                (flags.flags, flags.device_mask) = (f.flags, f.device_mask);
                import.p_next = &flags as *const _ as *const c_void;
            }
            let mut copy = vk::MemoryAllocateInfo::default().allocation_size(p.allocation_size).memory_type_index(kind);
            copy.p_next = &import as *const _ as *const c_void;
            d.raw.allocate_memory(&copy, None).map(|m| (m, Some(buffer)))
        }
    }
}

unsafe fn file(d: &Device, memory: vk::DeviceMemory, buffer: Option<&Buffer>, size: usize) -> Option<OwnedFd> {
    match buffer {
        Some(b) => b.file(size),
        None => {
            let info = vk::MemoryGetFdInfoKHR::default().memory(memory).handle_type(vk::ExternalMemoryHandleTypeFlags::OPAQUE_FD);
            d.memory_fd.get_memory_fd(&info).ok().filter(|&fd| fd >= 0).map(|fd| OwnedFd::from_raw_fd(fd))
        }
    }
}

/// Maps the memory's file at [at], or anywhere when that is None.
unsafe fn map_file(fd: &OwnedFd, size: usize, at: Option<usize>) -> Option<usize> {
    let p = libc::mmap(at.unwrap_or(0) as *mut c_void, whole_pages(size), libc::PROT_READ | libc::PROT_WRITE,
        libc::MAP_SHARED | if at.is_some() { libc::MAP_FIXED } else { 0 }, fd.as_raw_fd(), 0);
    (p != libc::MAP_FAILED).then_some(p as usize)
}

/// Has the graphics chip copy one half of the memory to the other and looks whether it saw what the
/// processor wrote, and the processor what the chip wrote, with nobody cleaning a cache.
unsafe fn chip_agrees(d: &Device, memory: vk::DeviceMemory, at: usize, size: usize) -> Result<bool, vk::Result> {
    let r = &d.raw;
    let half = size / 2;
    let words = std::slice::from_raw_parts_mut(at as *mut u32, size / 4);
    for (i, w) in words.iter_mut().enumerate() { *w = if i < half / 4 { i as u32 ^ 0x5a5a_1234 } else { 0 }; }
    let buffer = r.create_buffer(&vk::BufferCreateInfo::default().size(size as u64).usage(vk::BufferUsageFlags::TRANSFER_SRC | vk::BufferUsageFlags::TRANSFER_DST), None)?;
    let pool = r.create_command_pool(&vk::CommandPoolCreateInfo::default().queue_family_index(d.family), None);
    let fence = r.create_fence(&vk::FenceCreateInfo::default(), None);
    let done = (|| {
        r.bind_buffer_memory(buffer, memory, 0)?;
        let c = r.allocate_command_buffers(&vk::CommandBufferAllocateInfo::default().command_pool(pool?).command_buffer_count(1))?[0];
        r.begin_command_buffer(c, &vk::CommandBufferBeginInfo::default().flags(vk::CommandBufferUsageFlags::ONE_TIME_SUBMIT))?;
        r.cmd_copy_buffer(c, buffer, buffer, &[vk::BufferCopy { src_offset: 0, dst_offset: half as u64, size: half as u64 }]);
        r.cmd_pipeline_barrier(c, vk::PipelineStageFlags::TRANSFER, vk::PipelineStageFlags::HOST, vk::DependencyFlags::empty(),
            &[vk::MemoryBarrier::default().src_access_mask(vk::AccessFlags::TRANSFER_WRITE).dst_access_mask(vk::AccessFlags::HOST_READ)], &[], &[]);
        r.end_command_buffer(c)?;
        r.queue_submit(r.get_device_queue(d.family, 0), &[vk::SubmitInfo::default().command_buffers(&[c])], fence?)?;
        r.wait_for_fences(&[fence?], true, 2_000_000_000)?;
        Ok((0..half / 4).all(|i| std::ptr::read_volatile(&words[half / 4 + i]) == i as u32 ^ 0x5a5a_1234))
    })();
    if let Ok(f) = fence { r.destroy_fence(f, None); }
    if let Ok(p) = pool { r.destroy_command_pool(p, None); }
    r.destroy_buffer(buffer, None);
    done
}

/// Tries which way works with this driver.
pub unsafe fn choose(d: &Device) -> Option<Way> {
    let good = vk::MemoryPropertyFlags::HOST_VISIBLE | vk::MemoryPropertyFlags::HOST_COHERENT;
    let kind = (0..32).find(|&i| d.kind(i).contains(good | vk::MemoryPropertyFlags::HOST_CACHED)).or((0..32).find(|&i| d.kind(i).contains(good)))?;
    const SIZE: usize = 1 << 20;
    for way in [Way::Export, Way::Buffer, Way::PlainBuffer] {
        let info = vk::MemoryAllocateInfo::default().allocation_size(SIZE as u64).memory_type_index(kind);
        let (memory, buffer) = match make(d, way, &info) { Ok(m) => m, Err(e) => { log!("memory by {way:?}: {e:?}"); continue; } };
        let ours = file(d, memory, buffer.as_ref(), SIZE).and_then(|fd| map_file(&fd, SIZE, None));
        let good = ours.map(|at| chip_agrees(d, memory, at, SIZE));
        if let Some(at) = ours { libc::munmap(at as *mut c_void, whole_pages(SIZE)); }
        d.raw.free_memory(memory, None);
        match good {
            Some(Ok(true)) => return Some(way),
            other => log!("memory by {way:?} does not do: {other:?}"),
        }
    }
    None
}

// ---- the functions a 32-bit game's Wine calls

pub unsafe extern "system" fn allocate(device: vk::Device, info: *const vk::MemoryAllocateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::DeviceMemory) -> vk::Result {
    let (Some(d), info) = (instance::device(device), &*info) else { return vk::Result::ERROR_DEVICE_LOST };
    use vk::StructureType as S;
    // Memory that comes from elsewhere, or that others will ask the file of, stays as it is.
    let foreign = [S::IMPORT_MEMORY_FD_INFO_KHR, S::IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID, S::IMPORT_MEMORY_HOST_POINTER_INFO_EXT]
        .iter().any(|&k| find::<vk::BaseInStructure>(info.p_next, k).is_some());
    let shared = find::<vk::ExportMemoryAllocateInfo>(info.p_next, S::EXPORT_MEMORY_ALLOCATE_INFO).is_some();
    let made = match d.placed {
        Some(way) if d.visible(info.memory_type_index) && !foreign && !shared => make(&d, way, info),
        _ => d.raw.allocate_memory(info, None).map(|m| (m, None)),
    };
    match made {
        Ok((memory, buffer)) => {
            blocks(|b| b.insert(memory.as_raw(), Block { size: info.allocation_size as usize, at: None, theirs: None, buffer }));
            *out = memory;
            vk::Result::SUCCESS
        }
        Err(e) => {
            log!("no memory: {} bytes of kind {} ({:?}): {e:?}", info.allocation_size, info.memory_type_index, d.kind(info.memory_type_index));
            e
        }
    }
}

/// Gives the addresses back, but keeps them reserved, as Wine wants it.
unsafe fn leave(at: usize, size: usize) {
    libc::mmap(at as *mut c_void, whole_pages(size), libc::PROT_NONE, libc::MAP_PRIVATE | libc::MAP_ANONYMOUS | libc::MAP_NORESERVE | libc::MAP_FIXED, -1, 0);
}

pub unsafe extern "system" fn free(device: vk::Device, memory: vk::DeviceMemory, _: *const vk::AllocationCallbacks) {
    let Some(d) = instance::device(device) else { return };
    let block = blocks(|b| b.remove(&memory.as_raw()));
    if let Some(Block { at: Some(at), size, .. }) = &block { leave(*at, *size); }
    d.raw.free_memory(memory, None);
}

pub unsafe extern "system" fn map(device: vk::Device, info: *const vk::MemoryMapInfoKHR, out: *mut *mut c_void) -> vk::Result {
    let (Some(d), info) = (instance::device(device), &*info) else { return vk::Result::ERROR_DEVICE_LOST };
    let place = find::<vk::MemoryMapPlacedInfoEXT>(info.p_next, vk::StructureType::MEMORY_MAP_PLACED_INFO_EXT)
        .filter(|_| info.flags.contains(vk::MemoryMapFlags::PLACED_EXT)).map(|p| p.p_placed_address as usize);
    let Some(place) = place else {
        return map1(device, info.memory, info.offset, info.size, vk::MemoryMapFlags::empty(), out);
    };
    // The driver does it by itself; we only want to know where the memory is.
    if let (None, Some(f)) = (d.placed, d.map2) {
        let r = f(device, info, out);
        if r == vk::Result::SUCCESS { let at = *out as usize - info.offset as usize; blocks(|b| if let Some(b) = b.get_mut(&info.memory.as_raw()) { b.theirs = Some(at); }); }
        return r;
    }
    let done = blocks(|b| {
        let block = b.get_mut(&info.memory.as_raw())?;
        let fd = file(&d, info.memory, block.buffer.as_ref(), block.size)?;
        block.at = Some(map_file(&fd, block.size, Some(place))?);
        block.at
    });
    match done {
        Some(at) => { *out = (at + info.offset as usize) as *mut c_void; vk::Result::SUCCESS }
        None => { log!("memory cannot be mapped at {place:#x}: {}", std::io::Error::last_os_error()); vk::Result::ERROR_MEMORY_MAP_FAILED }
    }
}

pub unsafe extern "system" fn map1(device: vk::Device, memory: vk::DeviceMemory, offset: u64, size: u64, flags: vk::MemoryMapFlags, out: *mut *mut c_void) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    match d.raw.map_memory(memory, offset, size, flags) {
        Ok(p) => {
            blocks(|b| if let Some(b) = b.get_mut(&memory.as_raw()) { b.theirs = Some(p as usize - offset as usize); });
            *out = p;
            vk::Result::SUCCESS
        }
        Err(e) => e,
    }
}

pub unsafe extern "system" fn unmap1(device: vk::Device, memory: vk::DeviceMemory) {
    let _ = unmap(device, &vk::MemoryUnmapInfoKHR::default().memory(memory));
}

pub unsafe extern "system" fn unmap(device: vk::Device, info: *const vk::MemoryUnmapInfoKHR) -> vk::Result {
    let (Some(d), memory) = (instance::device(device), (*info).memory) else { return vk::Result::ERROR_DEVICE_LOST };
    match blocks(|b| b.get_mut(&memory.as_raw()).and_then(|b| { b.theirs = None; b.at.take().map(|at| (at, b.size)) })) {
        Some((at, size)) => leave(at, size),
        None => match d.unmap2.filter(|_| !(*info).flags.is_empty()) { Some(f) => return f(device, info), None => d.raw.unmap_memory(memory) },
    }
    vk::Result::SUCCESS
}

/// Writes the processor's cache out and drops it, for memory the graphics chip does not watch.
unsafe fn clean(at: usize, size: usize) {
    #[cfg(target_arch = "aarch64")]
    {
        let kind: u64;
        std::arch::asm!("mrs {}, ctr_el0", out(reg) kind);
        let line = 4usize << ((kind >> 16) & 15);
        let mut p = at & !(line - 1);
        while p < at + size { std::arch::asm!("dc civac, {}", in(reg) p); p += line; }
        std::arch::asm!("dsb sy");
    }
    #[cfg(not(target_arch = "aarch64"))]
    let _ = (at, size);
}

/// Splits ranges into ours, which are done here, and the driver's.
unsafe fn ranges(count: u32, list: *const vk::MappedMemoryRange) -> Vec<vk::MappedMemoryRange<'static>> {
    let mut rest = Vec::new();
    for r in std::slice::from_raw_parts(list, count as usize) {
        match blocks(|b| b.get(&r.memory.as_raw()).and_then(|b| b.at.map(|at| (at, b.size)))) {
            Some((at, size)) => {
                let from = (r.offset as usize).min(size);
                clean(at + from, if r.size == vk::WHOLE_SIZE { size - from } else { (r.size as usize).min(size - from) });
            }
            None => rest.push(vk::MappedMemoryRange { p_next: r.p_next, ..vk::MappedMemoryRange::default().memory(r.memory).offset(r.offset).size(r.size) }),
        }
    }
    rest
}

pub unsafe extern "system" fn flush(device: vk::Device, count: u32, list: *const vk::MappedMemoryRange) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let rest = ranges(count, list);
    if rest.is_empty() { return vk::Result::SUCCESS; }
    d.raw.flush_mapped_memory_ranges(&rest).err().unwrap_or(vk::Result::SUCCESS)
}

pub unsafe extern "system" fn invalidate(device: vk::Device, count: u32, list: *const vk::MappedMemoryRange) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let rest = ranges(count, list);
    if rest.is_empty() { return vk::Result::SUCCESS; }
    d.raw.invalidate_mapped_memory_ranges(&rest).err().unwrap_or(vk::Result::SUCCESS)
}

// ---- telling Wine about it

/// The two extensions Wine looks for.
pub const OURS: [&CStr; 2] = [c"VK_EXT_map_memory_placed", c"VK_KHR_map_memory2"];

pub unsafe extern "system" fn features(gpu: vk::PhysicalDevice, out: *mut vk::PhysicalDeviceFeatures2) {
    let Some(i) = instance::latest() else { return };
    (i.raw.fp_v1_1().get_physical_device_features2)(gpu, out);
    if textures::needed(&i, gpu) { (*out).features.texture_compression_bc = vk::TRUE; }
    crate::timing::tell_features((*out).p_next);
    if !instance::places(&i, gpu) { return; }
    if let Some(f) = find_mut::<vk::PhysicalDeviceMapMemoryPlacedFeaturesEXT>((*out).p_next, vk::StructureType::PHYSICAL_DEVICE_MAP_MEMORY_PLACED_FEATURES_EXT) {
        (f.memory_map_placed, f.memory_map_range_placed, f.memory_unmap_reserve) = (vk::TRUE, vk::FALSE, vk::TRUE);
    }
}

pub unsafe extern "system" fn properties(gpu: vk::PhysicalDevice, out: *mut vk::PhysicalDeviceProperties2) {
    let Some(i) = instance::latest() else { return };
    (i.raw.fp_v1_1().get_physical_device_properties2)(gpu, out);
    if !instance::places(&i, gpu) { return; }
    if let Some(p) = find_mut::<vk::PhysicalDeviceMapMemoryPlacedPropertiesEXT>((*out).p_next, vk::StructureType::PHYSICAL_DEVICE_MAP_MEMORY_PLACED_PROPERTIES_EXT) {
        p.min_placed_memory_map_alignment = page() as u64;
    }
}

/// The graphics memory games are told of: DG_MEMORY in MB, or what the driver says.
fn told(list: &mut [vk::MemoryHeap], most: Option<u64>) {
    let Some(most) = most else { return };
    for h in list.iter_mut().filter(|h| h.flags.contains(vk::MemoryHeapFlags::DEVICE_LOCAL)) { h.size = h.size.min(most); }
}

fn most() -> Option<u64> {
    static MOST: std::sync::OnceLock<Option<u64>> = std::sync::OnceLock::new();
    *MOST.get_or_init(|| std::env::var("DG_MEMORY").ok()?.parse::<u64>().ok().filter(|&m| m >= 256).map(|m| m << 20))
}

pub unsafe extern "system" fn sizes1(gpu: vk::PhysicalDevice, out: *mut vk::PhysicalDeviceMemoryProperties) {
    let Some(i) = instance::latest() else { return };
    (i.raw.fp_v1_0().get_physical_device_memory_properties)(gpu, out);
    let out = &mut *out;
    told(&mut out.memory_heaps[..out.memory_heap_count as usize], most());
}

pub unsafe extern "system" fn sizes2(gpu: vk::PhysicalDevice, out: *mut vk::PhysicalDeviceMemoryProperties2) {
    let Some(i) = instance::latest() else { return };
    (i.raw.fp_v1_1().get_physical_device_memory_properties2)(gpu, out);
    let p = &mut (*out).memory_properties;
    let n = p.memory_heap_count as usize;
    told(&mut p.memory_heaps[..n], most());
    if let Some(b) = find_mut::<vk::PhysicalDeviceMemoryBudgetPropertiesEXT>((*out).p_next, vk::StructureType::PHYSICAL_DEVICE_MEMORY_BUDGET_PROPERTIES_EXT) {
        for (b, h) in b.heap_budget.iter_mut().zip(&p.memory_heaps[..n]) { *b = (*b).min(h.size); }
    }
}

/// Takes the feature the driver does not know out of the list and says whether it was switched on.
pub unsafe fn take_feature(info: &mut vk::DeviceCreateInfo) -> bool {
    let mut from = &mut info.p_next as *mut *const c_void;
    while !(*from).is_null() {
        let s = *from as *mut vk::BaseOutStructure;
        if (*s).s_type == vk::StructureType::PHYSICAL_DEVICE_MAP_MEMORY_PLACED_FEATURES_EXT {
            let on = (*(s as *const vk::PhysicalDeviceMapMemoryPlacedFeaturesEXT)).memory_map_placed == vk::TRUE;
            *from = (*s).p_next as *const c_void;
            return on;
        }
        from = &mut (*s).p_next as *mut *mut vk::BaseOutStructure as *mut *const c_void;
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn less_memory_is_told_when_asked() {
        let mut h = [vk::MemoryHeap { size: 8 << 30, flags: vk::MemoryHeapFlags::DEVICE_LOCAL }, vk::MemoryHeap { size: 4 << 30, flags: vk::MemoryHeapFlags::empty() }];
        told(&mut h, None);
        assert_eq!(h[0].size, 8 << 30);
        told(&mut h, Some(1 << 30));
        assert_eq!((h[0].size, h[1].size), (1 << 30, 4 << 30));
    }

    #[test]
    fn the_feature_leaves_the_list() {
        let mut last = vk::PhysicalDevice16BitStorageFeatures::default();
        let mut placed = vk::PhysicalDeviceMapMemoryPlacedFeaturesEXT::default().memory_map_placed(true);
        let mut first = vk::PhysicalDeviceTimelineSemaphoreFeatures::default();
        placed.p_next = &mut last as *mut _ as *mut c_void;
        first.p_next = &mut placed as *mut _ as *mut c_void;
        let mut info = vk::DeviceCreateInfo::default();
        info.p_next = &first as *const _ as *const c_void;
        unsafe {
            assert!(take_feature(&mut info));
            assert!(find::<vk::BaseInStructure>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_MAP_MEMORY_PLACED_FEATURES_EXT).is_none());
            assert!(find::<vk::BaseInStructure>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_16BIT_STORAGE_FEATURES).is_some());
            assert!(!take_feature(&mut info));
        }
    }

    #[test]
    fn pages() { assert_eq!(whole_pages(1), page()); assert_eq!(whole_pages(page()), page()); }
}
