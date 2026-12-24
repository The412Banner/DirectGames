//! Finished shaders, kept from one start of a game to the next.
//!
//! Turnip keeps them in files by itself. Phone makers' drivers leave that to Android's own apps, so
//! for them the driver's cache is saved here (DG_SHADERS names the folder). In both cases the app
//! hears how much is being built, so that its loading screen can stay until the bulk is done:
//! DXVK rebuilds everything a game has used before as soon as the game starts.

use crate::instance::{self, Device};
use crate::log;
use ash::vk::{self, Handle};
use std::os::fd::AsRawFd;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU64, Ordering::Relaxed};
use std::sync::{Mutex, Once};
use std::time::{Duration, Instant};

static ACTIVE: AtomicI32 = AtomicI32::new(0);
static DONE: AtomicI32 = AtomicI32::new(0);
/// The first cache the game makes for this device; it starts with what we saved.
static THEIRS: AtomicU64 = AtomicU64::new(0);
static DEVICE: AtomicU64 = AtomicU64::new(0);
/// Used where the game brings none.
static OURS: AtomicU64 = AtomicU64::new(0);

/// The file for exactly this driver on this chip.
fn file(d: &Device) -> Option<PathBuf> {
    let folder = std::env::var_os("DG_SHADERS").filter(|f| !f.is_empty())?;
    let hex: String = d.cache_id.iter().map(|b| format!("{b:02x}")).collect();
    Some(PathBuf::from(folder).join(format!("driver-{hex}.bin")))
}

/// The cache for shaders of our own, where we keep one.
pub fn own() -> vk::PipelineCache { vk::PipelineCache::from_raw(OURS.load(Relaxed)) }

pub unsafe fn start(d: &Device) {
    if let Some(f) = file(d) {
        let data = std::fs::read(&f).unwrap_or_default();
        let info = vk::PipelineCacheCreateInfo::default().initial_data(&data);
        // A driver refuses or empties a file that is not its own.
        if let Ok(c) = d.raw.create_pipeline_cache(&info, None).or_else(|_| d.raw.create_pipeline_cache(&Default::default(), None)) {
            OURS.store(c.as_raw(), Relaxed);
            log!("{} KB of finished shaders loaded", data.len() / 1024);
        }
    }
    // Games often make a device to try, drop it and make another.
    DEVICE.store(d.raw.handle().as_raw(), Relaxed);
    static REPORT: Once = Once::new();
    REPORT.call_once(|| { std::thread::Builder::new().name("shaders".into()).spawn(report).ok(); });
}

static SEEDED: AtomicBool = AtomicBool::new(false);

pub unsafe fn stop(d: &Device) {
    save(d);
    let ours = vk::PipelineCache::from_raw(OURS.swap(0, Relaxed));
    if ours != vk::PipelineCache::null() { d.raw.destroy_pipeline_cache(ours, None); }
    THEIRS.store(0, Relaxed);
    SEEDED.store(false, Relaxed);
}

static SAVING: Mutex<()> = Mutex::new(());

unsafe fn save(d: &Device) {
    let (Some(f), ours) = (file(d), vk::PipelineCache::from_raw(OURS.load(Relaxed))) else { return };
    if ours == vk::PipelineCache::null() { return; }
    let _one = SAVING.lock();
    let theirs = vk::PipelineCache::from_raw(THEIRS.load(Relaxed));
    if theirs != vk::PipelineCache::null() { let _ = d.raw.merge_pipeline_caches(ours, &[theirs]); }
    let Ok(data) = d.raw.get_pipeline_cache_data(ours) else { return };
    if std::fs::metadata(&f).is_ok_and(|m| m.len() == data.len() as u64) { return; }
    // Beside the old file first: a game may end at any moment.
    let next = f.with_extension("new");
    if std::fs::write(&next, &data).is_ok() { let _ = std::fs::rename(&next, &f); }
}

/// Tells the app every fifth of a second how many are being built, and saves them now and then.
fn report() {
    let link = std::env::var("DG_SOCKET").ok().and_then(|n| dglink::connect(&n).ok());
    if let Some(l) = &link {
        let _ = dglink::send(l.as_raw_fd(), &dglink::Message::new(dglink::kind::HELLO, &[dglink::VERSION, dglink::ROLE_SHADERS, std::process::id() as i32]), None);
    }
    let (mut told, mut saved, mut news) = ((0, 0), 0, Instant::now());
    loop {
        std::thread::sleep(Duration::from_millis(200));
        let now = (ACTIVE.load(Relaxed), DONE.load(Relaxed));
        if now != told {
            if now.1 != told.1 { news = Instant::now(); }
            told = now;
            if let Some(l) = &link { let _ = dglink::send(l.as_raw_fd(), &dglink::Message::new(dglink::kind::SHADERS, &[now.0, now.1]), None); }
        }
        // Three quiet seconds after new ones, or half a minute of steady building.
        if now.1 > saved && (news.elapsed() > Duration::from_secs(3) || now.1 - saved > 500) {
            saved = now.1;
            if let Some(d) = instance::device(vk::Device::from_raw(DEVICE.load(Relaxed))) { unsafe { save(&d) }; }
        }
    }
}

fn count<T>(n: u32, build: impl FnOnce() -> T) -> T {
    ACTIVE.fetch_add(1, Relaxed);
    let r = build();
    ACTIVE.fetch_sub(1, Relaxed);
    DONE.fetch_add(n as i32, Relaxed);
    r
}

fn or_ours(cache: vk::PipelineCache) -> vk::PipelineCache {
    if cache == vk::PipelineCache::null() { vk::PipelineCache::from_raw(OURS.load(Relaxed)) } else { cache }
}

pub unsafe extern "system" fn graphics(device: vk::Device, cache: vk::PipelineCache, n: u32, infos: *const vk::GraphicsPipelineCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Pipeline) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    count(n, || (d.raw.fp_v1_0().create_graphics_pipelines)(device, or_ours(cache), n, infos, std::ptr::null(), out))
}

pub unsafe extern "system" fn compute(device: vk::Device, cache: vk::PipelineCache, n: u32, infos: *const vk::ComputePipelineCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::Pipeline) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    count(n, || (d.raw.fp_v1_0().create_compute_pipelines)(device, or_ours(cache), n, infos, std::ptr::null(), out))
}

pub unsafe extern "system" fn create_cache(device: vk::Device, info: *const vk::PipelineCacheCreateInfo, _: *const vk::AllocationCallbacks, out: *mut vk::PipelineCache) -> vk::Result {
    let Some(d) = instance::device(device) else { return vk::Result::ERROR_DEVICE_LOST };
    let mut copy = *info;
    let data;
    // DXVK makes one empty cache at the start; vkd3d makes many small ones later, which stay as they are.
    let first = copy.initial_data_size == 0 && OURS.load(Relaxed) != 0 && THEIRS.load(Relaxed) == 0 && !SEEDED.swap(true, Relaxed);
    if first {
        data = d.raw.get_pipeline_cache_data(vk::PipelineCache::from_raw(OURS.load(Relaxed))).unwrap_or_default();
        (copy.initial_data_size, copy.p_initial_data) = (data.len(), data.as_ptr() as *const _);
    }
    match d.raw.create_pipeline_cache(&copy, None) {
        Ok(c) => { if first { THEIRS.store(c.as_raw(), Relaxed); } *out = c; vk::Result::SUCCESS }
        Err(e) => e,
    }
}

pub unsafe extern "system" fn destroy_cache(device: vk::Device, cache: vk::PipelineCache, _: *const vk::AllocationCallbacks) {
    let Some(d) = instance::device(device) else { return };
    if cache != vk::PipelineCache::null() && THEIRS.load(Relaxed) == cache.as_raw() {
        save(&d);
        THEIRS.store(0, Relaxed);
    }
    d.raw.destroy_pipeline_cache(cache, None);
}
