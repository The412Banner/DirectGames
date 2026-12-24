//! The Vulkan library a game's Wine process loads (as `libvulkan.so.1`). It opens the real driver,
//! passes everything on to it, and answers the window part itself: a game's screen buffers are
//! Android display buffers that go to the app over one socket.

mod api;
mod convert;
mod instance;
mod memory;
mod shaders;
mod surface;
mod swapchain;
mod textures;
mod timing;

use ash::vk;
use std::ffi::{c_char, CStr, CString};
use std::sync::OnceLock;

macro_rules! log {
    ($($t:tt)*) => { eprintln!("dgvk: {}", format_args!($($t)*)) };
}
pub(crate) use log;

/// The real driver: the file in DG_DRIVER, or the phone's own.
pub(crate) fn driver() -> Option<&'static dgdriver::Driver> {
    static DRIVER: OnceLock<Option<dgdriver::Driver>> = OnceLock::new();
    DRIVER.get_or_init(|| {
        let phone = || match dgdriver::open(&dgdriver::Source::Phone) {
            Ok(d) => Some(d),
            Err(e) => { log!("{e}"); None }
        };
        let d = match std::env::var("DG_DRIVER") {
            Ok(p) if !p.is_empty() => match dgdriver::open(&dgdriver::Source::File(p.into())) {
                Ok(d) => Some(d),
                Err(e) => { log!("{e}; using the phone's driver"); phone() }
            },
            _ => phone(),
        };
        if let Some(d) = &d { log!("{}", d.how); }
        d
    }).as_ref()
}

type Function = unsafe extern "system" fn();

macro_rules! table {
    ($name:expr; $($n:literal => $f:path as $t:ty,)*) => {
        match $name.to_bytes() {
            // SAFETY: Vulkan hands out every function as this one pointer type.
            $($n => Some(unsafe { std::mem::transmute::<$t, Function>($f) }),)*
            _ => None,
        }
    };
}

/// What we answer only for a device whose memory we have to know: to place it, or to unpack textures.
fn placing(name: &CStr) -> Option<Function> {
    table! { name;
        b"vkAllocateMemory" => memory::allocate as vk::PFN_vkAllocateMemory,
        b"vkFreeMemory" => memory::free as vk::PFN_vkFreeMemory,
        b"vkMapMemory" => memory::map1 as vk::PFN_vkMapMemory,
        b"vkUnmapMemory" => memory::unmap1 as vk::PFN_vkUnmapMemory,
        b"vkMapMemory2KHR" => memory::map as vk::PFN_vkMapMemory2KHR,
        b"vkUnmapMemory2KHR" => memory::unmap as vk::PFN_vkUnmapMemory2KHR,
        b"vkFlushMappedMemoryRanges" => memory::flush as vk::PFN_vkFlushMappedMemoryRanges,
        b"vkInvalidateMappedMemoryRanges" => memory::invalidate as vk::PFN_vkInvalidateMappedMemoryRanges,
    }
}

/// What we answer for every device.
fn building(name: &CStr) -> Option<Function> {
    table! { name;
        b"vkCreateGraphicsPipelines" => shaders::graphics as vk::PFN_vkCreateGraphicsPipelines,
        b"vkCreateComputePipelines" => shaders::compute as vk::PFN_vkCreateComputePipelines,
        b"vkCreatePipelineCache" => shaders::create_cache as vk::PFN_vkCreatePipelineCache,
        b"vkDestroyPipelineCache" => shaders::destroy_cache as vk::PFN_vkDestroyPipelineCache,
    }
}

/// What we answer only where textures are unpacked.
fn unpacking(name: &CStr) -> Option<Function> {
    table! { name;
        b"vkCreateImage" => textures::create_image as vk::PFN_vkCreateImage,
        b"vkDestroyImage" => textures::destroy_image as vk::PFN_vkDestroyImage,
        b"vkCreateImageView" => textures::create_view as vk::PFN_vkCreateImageView,
        b"vkCreateBuffer" => textures::create_buffer as vk::PFN_vkCreateBuffer,
        b"vkGetDeviceBufferMemoryRequirements" => textures::buffer_needs as vk::PFN_vkGetDeviceBufferMemoryRequirements,
        b"vkGetDeviceBufferMemoryRequirementsKHR" => textures::buffer_needs as vk::PFN_vkGetDeviceBufferMemoryRequirements,
        b"vkEndCommandBuffer" => textures::end as vk::PFN_vkEndCommandBuffer,
        b"vkQueueSubmit" => textures::submit as vk::PFN_vkQueueSubmit,
        b"vkQueueSubmit2" => textures::submit2 as vk::PFN_vkQueueSubmit2,
        b"vkQueueSubmit2KHR" => textures::submit2 as vk::PFN_vkQueueSubmit2,
        b"vkBindBufferMemory" => textures::bind as vk::PFN_vkBindBufferMemory,
        b"vkBindBufferMemory2" => textures::bind2 as vk::PFN_vkBindBufferMemory2,
        b"vkBindBufferMemory2KHR" => textures::bind2 as vk::PFN_vkBindBufferMemory2,
        b"vkDestroyBuffer" => textures::destroy_buffer as vk::PFN_vkDestroyBuffer,
        b"vkCmdCopyBufferToImage" => textures::copy as vk::PFN_vkCmdCopyBufferToImage,
        b"vkCmdCopyBufferToImage2" => textures::copy2 as vk::PFN_vkCmdCopyBufferToImage2,
        b"vkCmdCopyBufferToImage2KHR" => textures::copy2 as vk::PFN_vkCmdCopyBufferToImage2,
        b"vkCmdCopyImageToBuffer" => textures::copy_out as vk::PFN_vkCmdCopyImageToBuffer,
        b"vkCmdCopyImageToBuffer2" => textures::copy_out2 as vk::PFN_vkCmdCopyImageToBuffer2,
        b"vkCmdCopyImageToBuffer2KHR" => textures::copy_out2 as vk::PFN_vkCmdCopyImageToBuffer2,
        b"vkCreateCommandPool" => textures::create_pool as vk::PFN_vkCreateCommandPool,
        b"vkBeginCommandBuffer" => textures::begin as vk::PFN_vkBeginCommandBuffer,
        b"vkAllocateCommandBuffers" => textures::allocate_commands as vk::PFN_vkAllocateCommandBuffers,
        b"vkFreeCommandBuffers" => textures::free_commands as vk::PFN_vkFreeCommandBuffers,
        b"vkResetCommandPool" => textures::reset_pool as vk::PFN_vkResetCommandPool,
        b"vkDestroyCommandPool" => textures::destroy_pool as vk::PFN_vkDestroyCommandPool,
    }
}

fn ours(name: &CStr) -> Option<Function> {
    table! { name;
        b"vkGetInstanceProcAddr" => vkGetInstanceProcAddr as vk::PFN_vkGetInstanceProcAddr,
        b"vkGetDeviceProcAddr" => vkGetDeviceProcAddr as vk::PFN_vkGetDeviceProcAddr,
        b"vkCreateInstance" => instance::create_instance as vk::PFN_vkCreateInstance,
        b"vkDestroyInstance" => instance::destroy_instance as vk::PFN_vkDestroyInstance,
        b"vkEnumerateInstanceExtensionProperties" => instance::instance_extensions as vk::PFN_vkEnumerateInstanceExtensionProperties,
        b"vkEnumerateInstanceLayerProperties" => instance::instance_layers as vk::PFN_vkEnumerateInstanceLayerProperties,
        b"vkEnumerateInstanceVersion" => instance::instance_version as vk::PFN_vkEnumerateInstanceVersion,
        b"vkEnumerateDeviceExtensionProperties" => instance::device_extensions as vk::PFN_vkEnumerateDeviceExtensionProperties,
        b"vkCreateDevice" => instance::create_device as vk::PFN_vkCreateDevice,
        b"vkDestroyDevice" => instance::destroy_device as vk::PFN_vkDestroyDevice,
        b"vkGetPhysicalDeviceFeatures2" => memory::features as vk::PFN_vkGetPhysicalDeviceFeatures2,
        b"vkGetPhysicalDeviceFeatures2KHR" => memory::features as vk::PFN_vkGetPhysicalDeviceFeatures2,
        b"vkGetPhysicalDeviceProperties2" => memory::properties as vk::PFN_vkGetPhysicalDeviceProperties2,
        b"vkGetPhysicalDeviceProperties2KHR" => memory::properties as vk::PFN_vkGetPhysicalDeviceProperties2,
        b"vkGetPhysicalDeviceMemoryProperties" => memory::sizes1 as vk::PFN_vkGetPhysicalDeviceMemoryProperties,
        b"vkGetPhysicalDeviceMemoryProperties2" => memory::sizes2 as vk::PFN_vkGetPhysicalDeviceMemoryProperties2,
        b"vkGetPhysicalDeviceMemoryProperties2KHR" => memory::sizes2 as vk::PFN_vkGetPhysicalDeviceMemoryProperties2,
        b"vkGetPhysicalDeviceFeatures" => textures::features1 as vk::PFN_vkGetPhysicalDeviceFeatures,
        b"vkGetPhysicalDeviceFormatProperties" => textures::format1 as vk::PFN_vkGetPhysicalDeviceFormatProperties,
        b"vkGetPhysicalDeviceFormatProperties2" => textures::format2 as vk::PFN_vkGetPhysicalDeviceFormatProperties2,
        b"vkGetPhysicalDeviceFormatProperties2KHR" => textures::format2 as vk::PFN_vkGetPhysicalDeviceFormatProperties2,
        b"vkGetPhysicalDeviceImageFormatProperties" => textures::image_format1 as vk::PFN_vkGetPhysicalDeviceImageFormatProperties,
        b"vkGetPhysicalDeviceImageFormatProperties2" => textures::image_format2 as vk::PFN_vkGetPhysicalDeviceImageFormatProperties2,
        b"vkGetPhysicalDeviceImageFormatProperties2KHR" => textures::image_format2 as vk::PFN_vkGetPhysicalDeviceImageFormatProperties2,
        b"vkCreateHeadlessSurfaceEXT" => surface::create as vk::PFN_vkCreateHeadlessSurfaceEXT,
        b"vkDestroySurfaceKHR" => surface::destroy as vk::PFN_vkDestroySurfaceKHR,
        b"vkGetPhysicalDeviceSurfaceSupportKHR" => surface::support as vk::PFN_vkGetPhysicalDeviceSurfaceSupportKHR,
        b"vkGetPhysicalDeviceSurfaceCapabilitiesKHR" => surface::capabilities as vk::PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR,
        b"vkGetPhysicalDeviceSurfaceCapabilities2KHR" => surface::capabilities2 as vk::PFN_vkGetPhysicalDeviceSurfaceCapabilities2KHR,
        b"vkGetPhysicalDeviceSurfaceFormatsKHR" => surface::formats as vk::PFN_vkGetPhysicalDeviceSurfaceFormatsKHR,
        b"vkGetPhysicalDeviceSurfaceFormats2KHR" => surface::formats2 as vk::PFN_vkGetPhysicalDeviceSurfaceFormats2KHR,
        b"vkGetPhysicalDeviceSurfacePresentModesKHR" => surface::present_modes as vk::PFN_vkGetPhysicalDeviceSurfacePresentModesKHR,
        b"vkGetPhysicalDevicePresentRectanglesKHR" => surface::rectangles as vk::PFN_vkGetPhysicalDevicePresentRectanglesKHR,
        b"vkGetDeviceGroupPresentCapabilitiesKHR" => surface::group_capabilities as vk::PFN_vkGetDeviceGroupPresentCapabilitiesKHR,
        b"vkGetDeviceGroupSurfacePresentModesKHR" => surface::group_modes as vk::PFN_vkGetDeviceGroupSurfacePresentModesKHR,
        b"vkCreateSwapchainKHR" => swapchain::create as vk::PFN_vkCreateSwapchainKHR,
        b"vkDestroySwapchainKHR" => swapchain::destroy as vk::PFN_vkDestroySwapchainKHR,
        b"vkGetSwapchainImagesKHR" => swapchain::images as vk::PFN_vkGetSwapchainImagesKHR,
        b"vkAcquireNextImageKHR" => swapchain::acquire as vk::PFN_vkAcquireNextImageKHR,
        b"vkAcquireNextImage2KHR" => swapchain::acquire2 as vk::PFN_vkAcquireNextImage2KHR,
        b"vkQueuePresentKHR" => swapchain::present as vk::PFN_vkQueuePresentKHR,
        b"vkSetHdrMetadataEXT" => swapchain::set_hdr as vk::PFN_vkSetHdrMetadataEXT,
        b"vkWaitForPresentKHR" => swapchain::wait_for_present as vk::PFN_vkWaitForPresentKHR,
    }
}

/// # Safety
/// Called by Vulkan users with the arguments the specification requires.
#[no_mangle]
pub unsafe extern "system" fn vkGetInstanceProcAddr(instance: vk::Instance, name: *const c_char) -> vk::PFN_vkVoidFunction {
    if name.is_null() { return None; }
    if let Some(f) = ours(CStr::from_ptr(name)) { return Some(f); }
    let gipa = driver()?.gipa;
    gipa(instance, name).or_else(|| gipa(instance, core_name(CStr::from_ptr(name))?.as_ptr()))
}

/// Many functions were extensions first and are part of Vulkan now. Wine still asks for them by the
/// old name, which a driver answers only when that extension was switched on.
fn core_name(name: &CStr) -> Option<CString> {
    CString::new(name.to_bytes().strip_suffix(b"KHR")?).ok()
}

/// # Safety
/// Called by Vulkan users with the arguments the specification requires.
#[no_mangle]
pub unsafe extern "system" fn vkGetDeviceProcAddr(device: vk::Device, name: *const c_char) -> vk::PFN_vkVoidFunction {
    if name.is_null() { return None; }
    if let Some(f) = ours(CStr::from_ptr(name)) { return Some(f); }
    let d = instance::device(device)?;
    let name_text = CStr::from_ptr(name);
    if let Some(f) = building(name_text) { return Some(f); }
    if d.placed.is_some() || d.textures { if let Some(f) = placing(name_text) { return Some(f); } }
    if d.textures { if let Some(f) = unpacking(name_text) { return Some(f); } }
    let gdpa = d.instance.raw.fp_v1_0().get_device_proc_addr;
    gdpa(device, name).or_else(|| gdpa(device, core_name(CStr::from_ptr(name))?.as_ptr()))
}

/// The usual Vulkan "ask for the count, then for the items" answer.
pub(crate) unsafe fn fill<T: Clone>(items: &[T], count: *mut u32, out: *mut T) -> vk::Result {
    if out.is_null() {
        *count = items.len() as u32;
        return vk::Result::SUCCESS;
    }
    let n = (*count as usize).min(items.len());
    for (i, item) in items[..n].iter().enumerate() { out.add(i).write(item.clone()); }
    *count = n as u32;
    if n < items.len() { vk::Result::INCOMPLETE } else { vk::Result::SUCCESS }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn old_names_find_the_core_function() {
        assert_eq!(core_name(c"vkGetPhysicalDeviceProperties2KHR").as_deref(), Some(c"vkGetPhysicalDeviceProperties2"));
        assert_eq!(core_name(c"vkCreateInstance"), None);
    }
}
