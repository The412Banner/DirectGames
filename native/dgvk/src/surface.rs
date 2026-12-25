//! A game's window as Vulkan sees it. The size is left open: Wine fills in the real window size.

use crate::{fill, instance, swapchain};
use ash::vk::{self, Handle};

/// The largest picture a side of the display part takes.
pub const LARGEST: u32 = 8192;

pub struct Surface {
    pub window: u32,
}

/// # Safety
/// `s` must be a surface made by [`create`] that is still alive.
pub unsafe fn get<'a>(s: vk::SurfaceKHR) -> &'a Surface {
    &*(s.as_raw() as *const Surface)
}

pub unsafe extern "system" fn create(_: vk::Instance, info: *const vk::HeadlessSurfaceCreateInfoEXT, _: *const vk::AllocationCallbacks, out: *mut vk::SurfaceKHR) -> vk::Result {
    // Our Wine display part puts the window number here.
    let s = Box::new(Surface { window: (*info).flags.as_raw() });
    *out = vk::SurfaceKHR::from_raw(Box::into_raw(s) as u64);
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn destroy(_: vk::Instance, s: vk::SurfaceKHR, _: *const vk::AllocationCallbacks) {
    if !s.is_null() { drop(Box::from_raw(s.as_raw() as *mut Surface)); }
}

pub unsafe extern "system" fn support(_: vk::PhysicalDevice, _: u32, _: vk::SurfaceKHR, out: *mut vk::Bool32) -> vk::Result {
    *out = vk::TRUE;
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn capabilities(_: vk::PhysicalDevice, _: vk::SurfaceKHR, out: *mut vk::SurfaceCapabilitiesKHR) -> vk::Result {
    *out = vk::SurfaceCapabilitiesKHR {
        min_image_count: 3,
        max_image_count: 10,
        current_extent: vk::Extent2D { width: u32::MAX, height: u32::MAX },
        min_image_extent: vk::Extent2D { width: 1, height: 1 },
        max_image_extent: vk::Extent2D { width: LARGEST, height: LARGEST },
        max_image_array_layers: 1,
        supported_transforms: vk::SurfaceTransformFlagsKHR::IDENTITY,
        current_transform: vk::SurfaceTransformFlagsKHR::IDENTITY,
        supported_composite_alpha: vk::CompositeAlphaFlagsKHR::OPAQUE | vk::CompositeAlphaFlagsKHR::INHERIT,
        supported_usage_flags: swapchain::USAGE,
    };
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn capabilities2(gpu: vk::PhysicalDevice, info: *const vk::PhysicalDeviceSurfaceInfo2KHR, out: *mut vk::SurfaceCapabilities2KHR) -> vk::Result {
    capabilities(gpu, (*info).surface, &mut (*out).surface_capabilities)
}

fn format_list() -> Vec<vk::SurfaceFormatKHR> {
    let mut list: Vec<_> = swapchain::formats().iter().map(|&format| vk::SurfaceFormatKHR { format, color_space: vk::ColorSpaceKHR::SRGB_NONLINEAR }).collect();
    // Told to everyone: DXVK does not switch the extension on that this belongs to, but looks for it.
    let ten = vk::Format::A2B10G10R10_UNORM_PACK32;
    if instance::hdr() && swapchain::formats().contains(&ten) { list.push(vk::SurfaceFormatKHR { format: ten, color_space: vk::ColorSpaceKHR::HDR10_ST2084_EXT }); }
    list
}

pub unsafe extern "system" fn formats(_: vk::PhysicalDevice, _: vk::SurfaceKHR, count: *mut u32, out: *mut vk::SurfaceFormatKHR) -> vk::Result {
    fill(&format_list(), count, out)
}

pub unsafe extern "system" fn formats2(_: vk::PhysicalDevice, _: *const vk::PhysicalDeviceSurfaceInfo2KHR, count: *mut u32, out: *mut vk::SurfaceFormat2KHR) -> vk::Result {
    let list = format_list();
    if out.is_null() {
        *count = list.len() as u32;
        return vk::Result::SUCCESS;
    }
    let n = (*count as usize).min(list.len());
    for (i, f) in list[..n].iter().enumerate() { (*out.add(i)).surface_format = *f; }
    *count = n as u32;
    if n < list.len() { vk::Result::INCOMPLETE } else { vk::Result::SUCCESS }
}

pub unsafe extern "system" fn present_modes(_: vk::PhysicalDevice, _: vk::SurfaceKHR, count: *mut u32, out: *mut vk::PresentModeKHR) -> vk::Result {
    fill(&[vk::PresentModeKHR::FIFO, vk::PresentModeKHR::MAILBOX, vk::PresentModeKHR::IMMEDIATE], count, out)
}

pub unsafe extern "system" fn rectangles(_: vk::PhysicalDevice, _: vk::SurfaceKHR, count: *mut u32, out: *mut vk::Rect2D) -> vk::Result {
    fill(&[vk::Rect2D { offset: vk::Offset2D::default(), extent: vk::Extent2D { width: LARGEST, height: LARGEST } }], count, out)
}

pub unsafe extern "system" fn group_capabilities(_: vk::Device, out: *mut vk::DeviceGroupPresentCapabilitiesKHR) -> vk::Result {
    (*out).present_mask = [0; vk::MAX_DEVICE_GROUP_SIZE];
    (*out).present_mask[0] = 1;
    (*out).modes = vk::DeviceGroupPresentModeFlagsKHR::LOCAL;
    vk::Result::SUCCESS
}

pub unsafe extern "system" fn group_modes(_: vk::Device, _: vk::SurfaceKHR, out: *mut vk::DeviceGroupPresentModeFlagsKHR) -> vk::Result {
    *out = vk::DeviceGroupPresentModeFlagsKHR::LOCAL;
    vk::Result::SUCCESS
}
