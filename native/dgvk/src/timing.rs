//! Tells a game when its frames appear (VK_KHR_present_id and VK_KHR_present_wait). DXVK and vkd3d
//! use it to start the next frame only when it will be needed, so that a button press is seen sooner.

use ash::vk;
use std::collections::VecDeque;
use std::ffi::{c_void, CStr};
use std::os::fd::{AsRawFd, OwnedFd};
use std::sync::OnceLock;

pub const OURS: [&CStr; 2] = [c"VK_KHR_present_id", c"VK_KHR_present_wait"];

/// DG_TIMING=0 leaves it out, for comparing.
pub fn on() -> bool {
    static ON: OnceLock<bool> = OnceLock::new();
    *ON.get_or_init(|| std::env::var("DG_TIMING").map_or(true, |v| v != "0"))
}

unsafe fn each(mut p: *const c_void, mut f: impl FnMut(*mut vk::BaseOutStructure)) {
    while !p.is_null() {
        let s = p as *mut vk::BaseOutStructure;
        f(s);
        p = (*s).p_next as *const c_void;
    }
}

pub unsafe fn tell_features(list: *const c_void) {
    if !on() { return; }
    each(list, |s| match (*s).s_type {
        vk::StructureType::PHYSICAL_DEVICE_PRESENT_ID_FEATURES_KHR => (*(s as *mut vk::PhysicalDevicePresentIdFeaturesKHR)).present_id = vk::TRUE,
        vk::StructureType::PHYSICAL_DEVICE_PRESENT_WAIT_FEATURES_KHR => (*(s as *mut vk::PhysicalDevicePresentWaitFeaturesKHR)).present_wait = vk::TRUE,
        _ => {}
    });
}

/// Takes both features out of a new device's list; the driver has never heard of them.
pub unsafe fn take_features(info: &mut vk::DeviceCreateInfo) {
    let mut from = &mut info.p_next as *mut *const c_void;
    while !(*from).is_null() {
        let s = *from as *mut vk::BaseOutStructure;
        if matches!((*s).s_type, vk::StructureType::PHYSICAL_DEVICE_PRESENT_ID_FEATURES_KHR | vk::StructureType::PHYSICAL_DEVICE_PRESENT_WAIT_FEATURES_KHR) {
            *from = (*s).p_next as *const c_void;
        } else {
            from = &mut (*s).p_next as *mut *mut vk::BaseOutStructure as *mut *const c_void;
        }
    }
}

/// The game's numbers for the frames of one present call, 0 = none.
pub unsafe fn ids<'a>(info: &vk::PresentInfoKHR) -> &'a [u64] {
    let mut found: &[u64] = &[];
    each(info.p_next, |s| if (*s).s_type == vk::StructureType::PRESENT_ID_KHR {
        let i = &*(s as *const vk::PresentIdKHR);
        if !i.p_present_ids.is_null() { found = std::slice::from_raw_parts(i.p_present_ids, i.swapchain_count as usize); }
    });
    found
}

pub enum Way {
    There,
    /// Ends when it is there.
    Coming(OwnedFd),
    Unknown,
}

/// The game counts with 64 bits, the app with our own small numbers.
#[derive(Default)]
pub struct Times {
    last: i32,
    /// Frames the app has not answered yet: our number, the game's.
    open: VecDeque<(i32, u64)>,
    /// Frames on their way to the display.
    coming: VecDeque<(u64, OwnedFd)>,
    there: u64,
}

impl Times {
    pub fn presented(&mut self, id: u64) -> i32 {
        self.last = self.last.checked_add(1).unwrap_or(1);
        self.open.push_back((self.last, id));
        self.last
    }

    /// Every frame up to this one appears when the fence ends; one that was left out counts, too.
    pub fn shown(&mut self, number: i32, fence: Option<OwnedFd>) {
        let Some(at) = self.open.iter().position(|o| o.0 == number) else { return };
        let Some((_, id)) = self.open.drain(..=at).last() else { return };
        match fence { Some(f) => self.coming.push_back((id, f)), None => self.there = self.there.max(id) }
    }

    pub fn way(&mut self, id: u64) -> Way {
        while self.coming.front().is_some_and(|(_, f)| dglink::wait_readable(f.as_raw_fd(), 0)) {
            if let Some((id, _)) = self.coming.pop_front() { self.there = self.there.max(id); }
        }
        if self.there >= id { return Way::There; }
        self.coming.iter().find(|c| c.0 >= id).and_then(|c| c.1.try_clone().ok()).map_or(Way::Unknown, Way::Coming)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::fd::FromRawFd;

    fn pipe() -> (OwnedFd, OwnedFd) {
        let mut p = [0; 2];
        unsafe { assert_eq!(libc::pipe(p.as_mut_ptr()), 0); (OwnedFd::from_raw_fd(p[0]), OwnedFd::from_raw_fd(p[1])) }
    }

    #[test]
    fn frames_appear_in_order() {
        let mut t = Times::default();
        assert!(matches!(t.way(0), Way::There));
        let n: Vec<i32> = [10, 11, 12, 13].map(|id| t.presented(id)).to_vec();
        assert!(matches!(t.way(10), Way::Unknown));
        // Frame 10 was replaced by 11, which is on its way.
        let (end, start) = pipe();
        t.shown(n[1], Some(end));
        assert!(matches!(t.way(10), Way::Coming(_)) && matches!(t.way(11), Way::Coming(_)) && matches!(t.way(12), Way::Unknown));
        unsafe { libc::write(start.as_raw_fd(), [0u8].as_ptr() as *const _, 1) };
        assert!(matches!(t.way(11), Way::There));
        t.shown(n[1], None);
        t.shown(n[3], None);
        assert!(matches!(t.way(13), Way::There) && matches!(t.way(14), Way::Unknown) && t.open.is_empty());
    }

    #[test]
    fn the_driver_does_not_see_our_features() {
        let mut id = vk::PhysicalDevicePresentIdFeaturesKHR::default();
        let mut wait = vk::PhysicalDevicePresentWaitFeaturesKHR::default();
        let mut own = vk::PhysicalDevice16BitStorageFeatures::default();
        own.p_next = &mut wait as *mut _ as *mut c_void;
        id.p_next = &mut own as *mut _ as *mut c_void;
        let mut info = vk::DeviceCreateInfo::default();
        info.p_next = &id as *const _ as *const c_void;
        unsafe {
            tell_features(info.p_next);
            assert_eq!((id.present_id, wait.present_wait), (vk::TRUE, vk::TRUE));
            take_features(&mut info);
            let mut left = vec![];
            each(info.p_next, |s| left.push((*s).s_type));
            assert_eq!(left, [vk::StructureType::PHYSICAL_DEVICE_16BIT_STORAGE_FEATURES]);
        }
    }

    #[test]
    fn numbers_of_a_present_call() {
        let list = [7u64, 0];
        let mut id = vk::PresentIdKHR::default().present_ids(&list);
        let info = vk::PresentInfoKHR::default().push_next(&mut id);
        unsafe {
            assert_eq!(ids(&info), [7, 0]);
            assert!(ids(&vk::PresentInfoKHR::default()).is_empty());
        }
    }
}
