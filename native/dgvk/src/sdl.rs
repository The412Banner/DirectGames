//! SDL 3 turns down a graphics driver without certain features, whether the game needs them or not. Most Mali
//! drivers have no clip distances and some cannot write from the vertex stage, so such games end at their start.
//! They are told that both are there; the driver is not asked for them.

use crate::{log, memory};
use ash::vk;
use std::ffi::CStr;

/// Whether a program draws through SDL's own graphics interface, by what it says about itself.
pub fn is(app: &vk::ApplicationInfo) -> bool {
    // SAFETY: a name the program gave.
    !app.p_engine_name.is_null() && unsafe { CStr::from_ptr(app.p_engine_name) } == c"SDLGPU"
}

fn insisted(f: &mut vk::PhysicalDeviceFeatures) -> [&mut vk::Bool32; 2] {
    [&mut f.shader_clip_distance, &mut f.vertex_pipeline_stores_and_atomics]
}

pub fn tell(f: &mut vk::PhysicalDeviceFeatures) {
    for x in insisted(f) { *x = vk::FALSE; }
    log!("PROOF: SDL asks, fix {}", !std::path::Path::new("/sdcard/0sdltest/off").exists());
    if std::path::Path::new("/sdcard/0sdltest/off").exists() { return; }
    for x in insisted(f) { *x = vk::TRUE; }
}

/// Takes those the driver does not have back out of what a new device shall have.
pub unsafe fn take(info: &mut vk::DeviceCreateInfo, own: &mut vk::PhysicalDeviceFeatures, mut has: vk::PhysicalDeviceFeatures) {
    let asked = match memory::find_mut::<vk::PhysicalDeviceFeatures2>(info.p_next, vk::StructureType::PHYSICAL_DEVICE_FEATURES_2) {
        Some(f) => &mut f.features,
        None if info.p_enabled_features.is_null() => return,
        None => {
            *own = *info.p_enabled_features;
            info.p_enabled_features = own;
            own
        }
    };
    for x in insisted(&mut has) { *x = vk::FALSE; }
    let mut without = false;
    for (a, h) in insisted(asked).into_iter().zip(insisted(&mut has)) { if *a != vk::FALSE && *h == vk::FALSE { *a = vk::FALSE; without = true; } }
    if without { log!("SDL insists on features this driver does not have, going on without"); }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_sdl_is_told() {
        assert!(is(&vk::ApplicationInfo::default().engine_name(c"SDLGPU")));
        for n in [c"DXVK", c"vkd3d", c"mesa zink", c"SDL"] { assert!(!is(&vk::ApplicationInfo::default().engine_name(n)), "{n:?}"); }
        assert!(!is(&vk::ApplicationInfo::default()));
    }

    #[test]
    fn the_driver_is_asked_for_what_it_has() {
        let mali = vk::PhysicalDeviceFeatures::default().depth_clamp(true).independent_blend(true);
        let mut told = mali;
        tell(&mut told);
        assert_eq!((told.shader_clip_distance, told.vertex_pipeline_stores_and_atomics, told.depth_clamp), (1, 1, 1));

        // As SDL 3.2 asks, and as later ones do for more.
        let mut own = vk::PhysicalDeviceFeatures::default();
        let mut info = vk::DeviceCreateInfo::default().enabled_features(&told);
        unsafe { take(&mut info, &mut own, mali) };
        let got = unsafe { *info.p_enabled_features };
        assert_eq!((got.shader_clip_distance, got.vertex_pipeline_stores_and_atomics, got.depth_clamp, got.independent_blend), (0, 0, 1, 1));
        assert_eq!(told.shader_clip_distance, 1, "the game's own list stays");

        let mut list = vk::PhysicalDeviceFeatures2::default().features(told);
        let mut info = vk::DeviceCreateInfo::default().push_next(&mut list);
        unsafe { take(&mut info, &mut own, mali.shader_clip_distance(true)) };
        assert_eq!((list.features.shader_clip_distance, list.features.vertex_pipeline_stores_and_atomics), (1, 0));

        let mut none = vk::DeviceCreateInfo::default();
        unsafe { take(&mut none, &mut own, mali) };
        assert!(none.p_enabled_features.is_null());
    }
}
