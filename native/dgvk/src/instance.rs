//! Instance and device creation: hides the driver's own window extensions and adds what our screen
//! buffers need.

use crate::{api, driver, fill, log, memory, shaders, swapchain, textures, timing};
use ash::vk::{self, Handle};
use std::collections::HashMap;
use std::ffi::{c_char, CStr};
use std::sync::{Arc, Mutex, OnceLock};

pub struct Instance {
    pub raw: ash::Instance,
    /// What draws through it, as far as it says so itself, see api.rs.
    pub api: i32,
}

pub struct Device {
    pub instance: Arc<Instance>,
    pub raw: ash::Device,
    pub buffers: ash::android::external_memory_android_hardware_buffer::Device,
    pub semaphore_fd: ash::khr::external_semaphore_fd::Device,
    pub fence_fd: ash::khr::external_fence_fd::Device,
    pub memory_fd: ash::khr::external_memory_fd::Device,
    /// The kinds of memory this driver has.
    kinds: Vec<vk::MemoryPropertyFlags>,
    /// Set when we map memory for a 32-bit game, see memory.rs.
    pub placed: Option<memory::Way>,
    /// Set when we unpack textures, see textures.rs.
    pub textures: bool,
    /// The graphics chip converts them.
    pub convert: Option<crate::convert::Convert>,
    pub submit2: Option<vk::PFN_vkQueueSubmit2>,
    pub buffer_needs: Option<vk::PFN_vkGetDeviceBufferMemoryRequirements>,
    /// The driver's own way to put memory at a given address.
    pub map2: Option<vk::PFN_vkMapMemory2KHR>,
    pub unmap2: Option<vk::PFN_vkUnmapMemory2KHR>,
    /// Names the driver and chip that finished shaders belong to.
    pub cache_id: [u8; 16],
    /// A family of queues the game uses.
    pub family: u32,
    /// What draws with it, see api.rs.
    pub api: i32,
    /// Screen buffers in plain rows, see swapchain.rs.
    pub plain: bool,
    pub turnip: bool,
}

/// The app has a display that can show HDR, and the user wants it.
pub fn hdr() -> bool {
    static HDR: OnceLock<bool> = OnceLock::new();
    *HDR.get_or_init(|| std::env::var("DG_HDR").is_ok_and(|v| v == "1"))
}

impl Device {
    pub fn kind(&self, kind: u32) -> vk::MemoryPropertyFlags { self.kinds.get(kind as usize).copied().unwrap_or_default() }

    /// Whether the processor can use memory of this kind.
    pub fn visible(&self, kind: u32) -> bool { self.kind(kind).contains(vk::MemoryPropertyFlags::HOST_VISIBLE) }
}

/// Whether we have to place memory ourselves because the driver cannot.
pub fn places(i: &Instance, gpu: vk::PhysicalDevice) -> bool {
    static PLACES: OnceLock<bool> = OnceLock::new();
    *PLACES.get_or_init(|| unsafe {
        let have = i.raw.enumerate_device_extension_properties(gpu).unwrap_or_default();
        !have.iter().any(|x| x.extension_name_as_c_str() == Ok(memory::OURS[0]))
    })
}

static INSTANCES: Mutex<Vec<Arc<Instance>>> = Mutex::new(Vec::new());
static DEVICES: Mutex<Option<HashMap<u64, Arc<Device>>>> = Mutex::new(None);

pub fn device(d: vk::Device) -> Option<Arc<Device>> {
    DEVICES.lock().unwrap().as_ref()?.get(&d.as_raw()).cloned()
}

pub fn latest() -> Option<Arc<Instance>> {
    INSTANCES.lock().unwrap().last().cloned()
}

/// The device of a command buffer. Games have one; with several of the same driver any will do, as
/// only its functions are used.
pub fn any_device() -> Option<Arc<Device>> {
    DEVICES.lock().unwrap().as_ref()?.values().find(|d| d.textures).cloned()
}

/// Instance extensions we answer ourselves.
const INSTANCE_OURS: [&CStr; 4] = [c"VK_KHR_surface", c"VK_EXT_headless_surface", c"VK_KHR_get_surface_capabilities2", c"VK_EXT_swapchain_colorspace"];

/// Anything that belongs to a driver's own window system.
fn window_extension(name: &CStr) -> bool {
    let n = name.to_bytes();
    INSTANCE_OURS.contains(&name)
        || n.ends_with(b"_surface")
        || [&b"swapchain"[..], b"surface_maintenance", b"surface_protected", b"present_id", b"present_wait", b"present_mode",
            b"present_timing", b"presentable_image", b"incremental_present", b"display_timing", b"native_buffer", b"KHR_display",
            b"display_control", b"display_surface", b"surface_counter", b"get_surface", b"latency", b"hdr_metadata"]
            .iter().any(|w| n.windows(w.len()).any(|x| x == *w))
}

/// Driver features the user wants games not to see: DG_HIDE, their names with commas between them.
fn hidden(name: &CStr) -> bool {
    static NAMES: std::sync::OnceLock<Vec<String>> = std::sync::OnceLock::new();
    NAMES.get_or_init(|| std::env::var("DG_HIDE").unwrap_or_default().split(',').filter(|n| !n.is_empty()).map(String::from).collect()).iter().any(|n| n.as_bytes() == name.to_bytes())
}

const DEVICE_NEEDS: [&CStr; 4] = [
    c"VK_ANDROID_external_memory_android_hardware_buffer",
    c"VK_EXT_queue_family_foreign",
    c"VK_KHR_external_semaphore_fd",
    c"VK_KHR_external_fence_fd",
];

fn property(name: &CStr, version: u32) -> vk::ExtensionProperties {
    vk::ExtensionProperties::default().extension_name(name).expect("short name").spec_version(version)
}

unsafe fn names<'a>(list: *const *const c_char, count: u32) -> Vec<&'a CStr> {
    if count == 0 { return Vec::new(); }
    std::slice::from_raw_parts(list, count as usize).iter().map(|&p| CStr::from_ptr(p)).collect()
}

fn entry() -> Option<ash::Entry> {
    let gipa = driver()?.gipa;
    // SAFETY: the entry point comes from an open driver.
    Some(unsafe { ash::Entry::from_static_fn(ash::StaticFn { get_instance_proc_addr: gipa }) })
}

pub unsafe extern "system" fn instance_version(version: *mut u32) -> vk::Result {
    *version = entry().and_then(|e| e.try_enumerate_instance_version().ok().flatten()).unwrap_or(vk::API_VERSION_1_1);
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn instance_layers(count: *mut u32, _: *mut vk::LayerProperties) -> vk::Result {
    *count = 0;
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn instance_extensions(layer: *const c_char, count: *mut u32, out: *mut vk::ExtensionProperties) -> vk::Result {
    if !layer.is_null() { return vk::Result::ERROR_LAYER_NOT_PRESENT; }
    let Some(e) = entry() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let mut list = e.enumerate_instance_extension_properties(None).unwrap_or_default();
    list.retain(|x| !x.extension_name_as_c_str().is_ok_and(window_extension));
    list.extend(INSTANCE_OURS.iter().map(|n| property(n, 1)));
    fill(&list, count, out)
}

pub unsafe extern "system" fn create_instance(info: *const vk::InstanceCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Instance) -> vk::Result {
    let Some(e) = entry() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let mut list: Vec<*const c_char> = names((*info).pp_enabled_extension_names, (*info).enabled_extension_count)
        .into_iter().filter(|n| !window_extension(n)).map(CStr::as_ptr).collect();
    let mut copy = *info;
    // We need Vulkan 1.1 ourselves, and a driver hides those functions from a program that asks for
    // 1.0 or names no version. Asking for more takes nothing away.
    let mut app = (*info).p_application_info.as_ref().copied().unwrap_or_default();
    app.api_version = app.api_version.max(vk::API_VERSION_1_1);
    copy.p_application_info = &app;
    copy.pp_enabled_extension_names = list.as_mut_ptr();
    copy.enabled_extension_count = list.len() as u32;
    copy.enabled_layer_count = 0;
    match e.create_instance(&copy, None) {
        Ok(raw) => {
            *out = raw.handle();
            INSTANCES.lock().unwrap().push(Arc::new(Instance { raw, api: api::of(&app) }));
            vk::Result::SUCCESS
        }
        Err(r) => { log!("driver refuses an instance: {r:?}"); r }
    }
}

pub unsafe extern "system" fn destroy_instance(instance: vk::Instance, _: *const vk::AllocationCallbacks) {
    let mut all = INSTANCES.lock().unwrap();
    if let Some(i) = all.iter().position(|x| x.raw.handle() == instance) {
        all.remove(i).raw.destroy_instance(None);
    }
}

pub unsafe extern "system" fn device_extensions(gpu: vk::PhysicalDevice, layer: *const c_char, count: *mut u32, out: *mut vk::ExtensionProperties) -> vk::Result {
    if !layer.is_null() { return vk::Result::ERROR_LAYER_NOT_PRESENT; }
    let Some(i) = latest() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    match i.raw.enumerate_device_extension_properties(gpu) {
        Ok(mut list) => {
            list.retain(|x| !x.extension_name_as_c_str().is_ok_and(|n| window_extension(n) || hidden(n)));
            list.push(property(c"VK_KHR_swapchain", 70));
            // Our screen buffers can be seen in their plain and their sRGB form (swapchain.rs).
            list.push(property(c"VK_KHR_swapchain_mutable_format", 1));
            if hdr() { list.push(property(c"VK_EXT_hdr_metadata", 2)); }
            if timing::on() { for n in timing::OURS { list.push(property(n, 1)); } }
            if places(&i, gpu) {
                for n in memory::OURS { if !list.iter().any(|x| x.extension_name_as_c_str() == Ok(n)) { list.push(property(n, 1)); } }
            }
            fill(&list, count, out)
        }
        Err(r) => r,
    }
}

unsafe fn named(raw: &ash::Device, i: &Instance, name: &CStr, before: &CStr) -> vk::PFN_vkVoidFunction {
    let ask = i.raw.fp_v1_0().get_device_proc_addr;
    ask(raw.handle(), name.as_ptr()).or_else(|| ask(raw.handle(), before.as_ptr()))
}

/// DXVK asks for several output streams of geometry shaders without looking whether the driver has them, and
/// PanVK then refuses the whole device: no DirectX 10 and 11. Hardly a game uses them.
unsafe fn without_streams(i: &Instance, gpu: vk::PhysicalDevice, info: &mut vk::DeviceCreateInfo) {
    let Some(asked) = memory::find_mut::<vk::PhysicalDeviceTransformFeedbackFeaturesEXT>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_TRANSFORM_FEEDBACK_FEATURES_EXT) else { return };
    if asked.geometry_streams == vk::FALSE { return; }
    let mut has = vk::PhysicalDeviceTransformFeedbackFeaturesEXT::default();
    i.raw.get_physical_device_features2(gpu, &mut vk::PhysicalDeviceFeatures2::default().push_next(&mut has));
    if has.geometry_streams == vk::FALSE {
        asked.geometry_streams = vk::FALSE;
        log!("this driver has no geometry streams, going on without");
    }
}

pub unsafe extern "system" fn create_device(gpu: vk::PhysicalDevice, info: *const vk::DeviceCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Device) -> vk::Result {
    let Some(instance) = latest() else { return vk::Result::ERROR_INITIALIZATION_FAILED };
    let have = instance.raw.enumerate_device_extension_properties(gpu).unwrap_or_default();
    let mut list: Vec<&CStr> = names((*info).pp_enabled_extension_names, (*info).enabled_extension_count)
        .into_iter().filter(|n| !window_extension(n)).collect();
    for n in DEVICE_NEEDS {
        if list.contains(&n) { continue; }
        if have.iter().any(|x| x.extension_name_as_c_str() == Ok(n)) { list.push(n); } else { log!("driver has no {n:?}"); }
    }
    let mut copy = *info;
    without_streams(&instance, gpu, &mut copy);
    timing::take_features(&mut copy);
    let mut placed = false;
    if places(&instance, gpu) {
        placed = memory::take_feature(&mut copy);
        list.retain(|n| !memory::OURS.contains(n));
        const FILE: &CStr = c"VK_KHR_external_memory_fd";
        if placed && !list.contains(&FILE) && have.iter().any(|x| x.extension_name_as_c_str() == Ok(FILE)) { list.push(FILE); }
    }
    let unpack = textures::needed(&instance, gpu);
    let mut features = vk::PhysicalDeviceFeatures::default();
    if unpack { textures::take_feature(&mut copy, &mut features); }
    let pointers: Vec<*const c_char> = list.iter().map(|n| n.as_ptr()).collect();
    copy.pp_enabled_extension_names = pointers.as_ptr();
    copy.enabled_extension_count = pointers.len() as u32;
    let raw = match instance.raw.create_device(gpu, &copy, None) {
        Ok(d) => d,
        Err(r) => { log!("driver refuses a device: {r:?}"); return r; }
    };
    let all = instance.raw.get_physical_device_memory_properties(gpu);
    let mut driver = vk::PhysicalDeviceDriverProperties::default();
    instance.raw.get_physical_device_properties2(gpu, &mut vk::PhysicalDeviceProperties2::default().push_next(&mut driver));
    if swapchain::plain(driver.driver_id) { log!("screen buffers in plain rows for {:?}", driver.driver_id); }
    let mut d = Device {
        buffers: ash::android::external_memory_android_hardware_buffer::Device::new(&instance.raw, &raw),
        semaphore_fd: ash::khr::external_semaphore_fd::Device::new(&instance.raw, &raw),
        fence_fd: ash::khr::external_fence_fd::Device::new(&instance.raw, &raw),
        memory_fd: ash::khr::external_memory_fd::Device::new(&instance.raw, &raw),
        kinds: all.memory_types_as_slice().iter().map(|t| t.property_flags).collect(),
        placed: None,
        textures: unpack,
        convert: None,
        submit2: named(&raw, &instance, c"vkQueueSubmit2", c"vkQueueSubmit2KHR").map(|f| std::mem::transmute::<unsafe extern "system" fn(), vk::PFN_vkQueueSubmit2>(f)),
        buffer_needs: named(&raw, &instance, c"vkGetDeviceBufferMemoryRequirements", c"vkGetDeviceBufferMemoryRequirementsKHR").map(|f| std::mem::transmute::<unsafe extern "system" fn(), vk::PFN_vkGetDeviceBufferMemoryRequirements>(f)),
        map2: named(&raw, &instance, c"vkMapMemory2KHR", c"vkMapMemory2").map(|f| std::mem::transmute::<unsafe extern "system" fn(), vk::PFN_vkMapMemory2KHR>(f)),
        unmap2: named(&raw, &instance, c"vkUnmapMemory2KHR", c"vkUnmapMemory2").map(|f| std::mem::transmute::<unsafe extern "system" fn(), vk::PFN_vkUnmapMemory2KHR>(f)),
        plain: swapchain::plain(driver.driver_id),
        turnip: driver.driver_id == vk::DriverId::MESA_TURNIP,
        family: (*info).p_queue_create_infos.as_ref().map_or(0, |q| q.queue_family_index),
        // Now, because libraries stay loaded: a program that has tried DirectX 10 once is not one for ever.
        api: api::exact(instance.api),
        cache_id: instance.raw.get_physical_device_properties(gpu).pipeline_cache_uuid,
        instance,
        raw,
    };
    if placed {
        d.placed = memory::choose(&d);
        match d.placed { Some(w) => log!("memory for a 32-bit game by {w:?}"), None => log!("this driver has no way to give memory to a 32-bit game") }
    }
    if unpack { d.convert = textures::converter(&d.instance, gpu, &d.raw); }
    let d = Arc::new(d);
    *out = d.raw.handle();
    DEVICES.lock().unwrap().get_or_insert_with(HashMap::new).insert(d.raw.handle().as_raw(), d.clone());
    shaders::start(&d);
    textures::warm(&d);
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn destroy_device(d: vk::Device, _: *const vk::AllocationCallbacks) {
    let found = DEVICES.lock().unwrap().as_mut().and_then(|m| m.remove(&d.as_raw()));
    if let Some(d) = found {
        shaders::stop(&d);
        if d.textures { textures::forget(&d); }
        d.raw.destroy_device(None);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn window_extensions_are_told_apart() {
        for n in [c"VK_KHR_swapchain", c"VK_KHR_android_surface", c"VK_KHR_present_wait2", c"VK_EXT_swapchain_maintenance1",
                  c"VK_ANDROID_native_buffer", c"VK_GOOGLE_display_timing", c"VK_EXT_hdr_metadata", c"VK_EXT_swapchain_colorspace", c"VK_KHR_get_surface_capabilities2"] {
            assert!(window_extension(n), "{n:?}");
        }
        for n in [c"VK_KHR_external_memory_fd", c"VK_EXT_external_memory_host", c"VK_KHR_maintenance5",
                  c"VK_ANDROID_external_memory_android_hardware_buffer", c"VK_EXT_map_memory_placed"] {
            assert!(!window_extension(n), "{n:?}");
        }
    }
}
