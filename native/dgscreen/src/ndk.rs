//! The few Android display functions we use, with small owners for what they hand out.

use std::ffi::{c_char, c_void, CStr};
use std::os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd};
use std::sync::OnceLock;

#[repr(C)]
#[derive(Clone, Copy, Default)]
pub struct Rect { pub left: i32, pub top: i32, pub right: i32, pub bottom: i32 }

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct BufferDesc { width: u32, height: u32, layers: u32, format: u32, usage: u64, stride: u32, rfu0: u32, rfu1: u64 }

/// Corners of the colours and brightness of the screen a picture was made on.
#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Mastering { red: [f32; 2], green: [f32; 2], blue: [f32; 2], white: [f32; 2], max: f32, min: f32 }

/// The brightest point and the brightest average, in nits.
#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Brightness { point: f32, average: f32 }

type OnTransaction = unsafe extern "C" fn(*mut c_void, *mut c_void);

extern "C" {
    fn ANativeWindow_acquire(w: *mut c_void);
    fn ANativeWindow_release(w: *mut c_void);
    fn ASurfaceControl_createFromWindow(parent: *mut c_void, name: *const c_char) -> *mut c_void;
    fn ASurfaceControl_release(sc: *mut c_void);
    fn ASurfaceTransaction_create() -> *mut c_void;
    fn ASurfaceTransaction_delete(t: *mut c_void);
    fn ASurfaceTransaction_apply(t: *mut c_void);
    fn ASurfaceTransaction_reparent(t: *mut c_void, sc: *mut c_void, parent: *mut c_void);
    fn ASurfaceTransaction_setVisibility(t: *mut c_void, sc: *mut c_void, v: i8);
    fn ASurfaceTransaction_setZOrder(t: *mut c_void, sc: *mut c_void, z: i32);
    fn ASurfaceTransaction_setBuffer(t: *mut c_void, sc: *mut c_void, buffer: *mut c_void, fence: i32);
    fn ASurfaceTransaction_setBufferTransparency(t: *mut c_void, sc: *mut c_void, mode: i8);
    fn ASurfaceTransaction_setGeometry(t: *mut c_void, sc: *mut c_void, from: *const Rect, to: *const Rect, transform: i32);
    fn ASurfaceTransaction_setDesiredPresentTime(t: *mut c_void, when: i64);
    fn ASurfaceTransaction_setBufferDataSpace(t: *mut c_void, sc: *mut c_void, space: i32);
    fn ASurfaceTransaction_setHdrMetadata_smpte2086(t: *mut c_void, sc: *mut c_void, m: *const Mastering);
    fn ASurfaceTransaction_setHdrMetadata_cta861_3(t: *mut c_void, sc: *mut c_void, m: *const Brightness);
    fn ASurfaceTransaction_setOnComplete(t: *mut c_void, context: *mut c_void, f: OnTransaction);
    fn ASurfaceTransactionStats_getLatchTime(stats: *mut c_void) -> i64;
    fn ASurfaceTransactionStats_getPresentFenceFd(stats: *mut c_void) -> i32;
    fn ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats: *mut c_void, sc: *mut c_void) -> i32;
    fn AHardwareBuffer_allocate(desc: *const BufferDesc, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_describe(b: *mut c_void, out: *mut BufferDesc);
    fn AHardwareBuffer_acquire(b: *mut c_void);
    fn AHardwareBuffer_release(b: *mut c_void);
    fn AHardwareBuffer_lock(b: *mut c_void, usage: u64, fence: i32, rect: *const c_void, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_unlock(b: *mut c_void, fence: *mut i32) -> i32;
    fn AHardwareBuffer_recvHandleFromUnixSocket(socket: i32, out: *mut *mut c_void) -> i32;
    fn __android_log_write(priority: i32, tag: *const c_char, text: *const c_char) -> i32;
}

/// The game's log file; what comes before it is known waits.
static LOG: std::sync::Mutex<(Option<std::fs::File>, Vec<String>)> = std::sync::Mutex::new((None, Vec::new()));

pub fn log_to(file: &str) {
    use std::io::Write;
    let Ok(mut l) = LOG.lock() else { return };
    l.0 = std::fs::OpenOptions::new().append(true).create(true).open(file).ok();
    for t in std::mem::take(&mut l.1) { if let Some(f) = &mut l.0 { let _ = f.write_all(t.as_bytes()); } }
}

/// The next game writes to its own file.
pub fn log_ends() { if let Ok(mut l) = LOG.lock() { *l = (None, Vec::new()); } }

pub fn log(text: &str) {
    if let Ok(mut l) = LOG.lock() {
        use std::io::Write;
        let line = format!("screen: {text}\n");
        let (file, early) = &mut *l;
        if let Some(f) = file { let _ = f.write_all(line.as_bytes()); }
        else if early.len() < 200 { early.push(line); }
    }
    if std::env::var_os("DG_TRACE").is_some() { println!("{text}"); }
    if let Ok(c) = std::ffi::CString::new(text) {
        // SAFETY: NUL-terminated strings.
        unsafe { __android_log_write(4, c"dgscreen".as_ptr(), c.as_ptr()) };
    }
}

/// A system property, for tests.
pub fn property(name: &CStr) -> Option<String> {
    let mut v = [0u8; 92];
    // SAFETY: the value never takes more than these 92 bytes (PROP_VALUE_MAX).
    let n = unsafe { libc::__system_property_get(name.as_ptr(), v.as_mut_ptr() as *mut _) };
    (n > 0).then(|| String::from_utf8_lossy(&v[..n as usize]).into_owned())
}

/// A function newer than Android 11, or None on this phone.
fn newer(name: &CStr) -> Option<*mut c_void> {
    // SAFETY: looks a name up in the libraries already loaded.
    let f = unsafe { libc::dlsym(libc::RTLD_DEFAULT, name.as_ptr()) };
    (!f.is_null()).then_some(f)
}

struct Newer {
    on_commit: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, OnTransaction)>,
    frame_rate: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, f32, i8)>,
}

fn newer_functions() -> &'static Newer {
    static N: OnceLock<Newer> = OnceLock::new();
    // SAFETY: the NDK gives these two functions exactly these signatures.
    N.get_or_init(|| unsafe {
        Newer {
            on_commit: newer(c"ASurfaceTransaction_setOnCommit").map(|f| std::mem::transmute(f)),
            frame_rate: newer(c"ASurfaceTransaction_setFrameRate").map(|f| std::mem::transmute(f)),
        }
    })
}

/// The app's surface.
pub struct Window(*mut c_void);
// SAFETY: Android's window objects may be used from any thread.
unsafe impl Send for Window {}

impl Window {
    /// Takes over one reference (as ANativeWindow_fromSurface gives).
    ///
    /// # Safety
    /// `w` must be a valid window.
    pub unsafe fn from_raw(w: *mut c_void) -> Self { Window(w) }
}

impl Clone for Window {
    fn clone(&self) -> Self {
        // SAFETY: valid while self lives.
        unsafe { ANativeWindow_acquire(self.0) };
        Window(self.0)
    }
}

impl Drop for Window {
    // SAFETY: one reference is ours.
    fn drop(&mut self) { unsafe { ANativeWindow_release(self.0) } }
}

pub struct Buffer(*mut c_void);
// SAFETY: hardware buffers may be used from any thread.
unsafe impl Send for Buffer {}

impl Buffer {
    /// A buffer the processor writes and the display shows. Bytes are red, green, blue, alpha.
    pub fn drawable(width: u32, height: u32) -> Option<Self> {
        const CPU_WRITE_OFTEN: u64 = 3 << 4;
        const GPU_READ: u64 = 1 << 8;
        const DISPLAY: u64 = 1 << 11;
        let d = BufferDesc { width, height, layers: 1, format: 1, usage: CPU_WRITE_OFTEN | GPU_READ | DISPLAY, ..Default::default() };
        let mut b = std::ptr::null_mut();
        // SAFETY: valid description and place for the result.
        (unsafe { AHardwareBuffer_allocate(&d, &mut b) } == 0).then_some(Buffer(b))
    }

    /// A buffer the graphics chip draws and the display shows; [plain]: in plain rows, see dgdriver::plain.
    pub fn rendered(width: u32, height: u32, plain: bool) -> Option<Self> {
        const GPU: u64 = 1 << 8 | 1 << 9;
        const DISPLAY: u64 = 1 << 11;
        const CPU_READ_SOMETIMES: u64 = 2;
        let more = if std::env::var_os("DG_SHOTS").is_some() { 3 } else if plain { CPU_READ_SOMETIMES } else { 0 };
        let make = |more| {
            let d = BufferDesc { width, height, layers: 1, format: 1, usage: GPU | DISPLAY | more, ..Default::default() };
            let mut b = std::ptr::null_mut();
            // SAFETY: valid description and place for the result.
            (unsafe { AHardwareBuffer_allocate(&d, &mut b) } == 0).then_some(Buffer(b))
        };
        make(more).or_else(|| if more == 0 { None } else { make(0) })
    }

    pub fn raw(&self) -> *mut c_void { self.0 }

    /// One more owner for a buffer of somebody else.
    ///
    /// # Safety
    /// `b` must be a valid buffer.
    pub unsafe fn share(b: *mut c_void) -> Self { AHardwareBuffer_acquire(b); Buffer(b) }

    /// A buffer for a game that cannot make its own (dglink, MAKE), with the file behind it, its row length
    /// in bytes and whether it is laid out compressed. Such a game draws with Turnip.
    pub fn for_game(width: u32, height: u32, format: u32) -> Option<(Self, i32, u32, bool)> {
        use dgdriver::buffers;
        let b = Buffer(buffers::red_first(true, false, width, height, format).or_else(|| buffers::allocate(width, height, format, false))?);
        let (file, row, packed) = buffers::file(b.0)?;
        Some((b, file, row, packed))
    }

    /// Width, height and Android's format.
    pub fn kind(&self) -> (u32, u32, u32) {
        let mut d = BufferDesc::default();
        // SAFETY: valid buffer.
        unsafe { AHardwareBuffer_describe(self.0, &mut d) };
        (d.width, d.height, d.format)
    }

    /// Reads the buffer another process sends right after a BUFFER message.
    pub fn receive(socket: i32) -> Option<Self> {
        let mut b = std::ptr::null_mut();
        // SAFETY: valid socket and place for the result.
        (unsafe { AHardwareBuffer_recvHandleFromUnixSocket(socket, &mut b) } == 0 && !b.is_null()).then_some(Buffer(b))
    }

    pub fn size(&self) -> (i32, i32) {
        let mut d = BufferDesc::default();
        // SAFETY: valid buffer.
        unsafe { AHardwareBuffer_describe(self.0, &mut d) };
        (d.width as i32, d.height as i32)
    }

    /// Writes the picture to a file, for tests: width, height, line length in points, Android's
    /// format, then the points. The game's part must have made it readable (DG_SHOTS there too).
    pub fn save(&self, path: &str) {
        let mut d = BufferDesc::default();
        let mut p = std::ptr::null_mut();
        // SAFETY: the memory is ours between lock and unlock.
        unsafe {
            AHardwareBuffer_describe(self.0, &mut d);
            if AHardwareBuffer_lock(self.0, 3, -1, std::ptr::null(), &mut p) != 0 { return; }
            let mut out: Vec<u8> = [d.width, d.height, d.stride, d.format].iter().flat_map(|v| v.to_le_bytes()).collect();
            let size = if d.format == 0x16 { 8 } else { 4 };
            out.extend_from_slice(std::slice::from_raw_parts(p as *const u8, (d.stride * d.height * size) as usize));
            AHardwareBuffer_unlock(self.0, std::ptr::null_mut());
            let _ = std::fs::write(path, out);
        }
    }

    /// Lets `draw` fill the pixels, given the row length in pixels.
    pub fn paint(&self, draw: impl FnOnce(&mut [u32], usize)) -> bool {
        let mut d = BufferDesc::default();
        let mut p = std::ptr::null_mut();
        // SAFETY: the memory is ours between lock and unlock and holds stride * height pixels.
        unsafe {
            AHardwareBuffer_describe(self.0, &mut d);
            if AHardwareBuffer_lock(self.0, 3 << 4, -1, std::ptr::null(), &mut p) != 0 { return false; }
            draw(std::slice::from_raw_parts_mut(p as *mut u32, (d.stride * d.height) as usize), d.stride as usize);
            AHardwareBuffer_unlock(self.0, std::ptr::null_mut()) == 0
        }
    }
}

impl Clone for Buffer {
    fn clone(&self) -> Self {
        // SAFETY: valid while self lives.
        unsafe { AHardwareBuffer_acquire(self.0) };
        Buffer(self.0)
    }
}

impl Drop for Buffer {
    // SAFETY: one reference is ours.
    fn drop(&mut self) { unsafe { AHardwareBuffer_release(self.0) } }
}

/// One layer of the display.
pub struct Layer(*mut c_void);
// SAFETY: display layers may be used from any thread.
unsafe impl Send for Layer {}

impl Layer {
    pub fn new(parent: &Window, name: &CStr) -> Option<Self> {
        // SAFETY: valid window and name.
        let sc = unsafe { ASurfaceControl_createFromWindow(parent.0, name.as_ptr()) };
        (!sc.is_null()).then_some(Layer(sc))
    }
}

impl Drop for Layer {
    fn drop(&mut self) {
        // SAFETY: valid layer; taking it off its parent removes it from the display.
        unsafe {
            let t = Change::new();
            ASurfaceTransaction_reparent(t.0, self.0, std::ptr::null_mut());
            t.apply();
            ASurfaceControl_release(self.0);
        }
    }
}

/// What the display reports about one change.
pub enum Report {
    /// The change was taken up; the next one may follow.
    Taken,
    /// The change is on screen.
    Shown {
        /// When Android took it up, by its own account.
        latched: u64,
        /// Ends when the picture appeared.
        appeared: Option<OwnedFd>,
        /// Ends when the display no longer needs the picture before this one.
        previous: Option<OwnedFd>,
    },
}

struct Context { layer: *mut c_void, tell: Box<dyn Fn(Report) + Send> }

fn fence(fd: i32) -> Option<OwnedFd> {
    // SAFETY: Android gives us this descriptor.
    (fd >= 0).then(|| unsafe { OwnedFd::from_raw_fd(fd) })
}

unsafe extern "C" fn taken(context: *mut c_void, _: *mut c_void) {
    let c = Box::from_raw(context as *mut Context);
    (c.tell)(Report::Taken);
}

unsafe extern "C" fn shown(context: *mut c_void, stats: *mut c_void) {
    let c = Box::from_raw(context as *mut Context);
    (c.tell)(Report::Shown {
        latched: ASurfaceTransactionStats_getLatchTime(stats).max(0) as u64,
        appeared: fence(ASurfaceTransactionStats_getPresentFenceFd(stats)),
        previous: fence(ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, c.layer)),
    });
}

/// A set of changes that take effect together.
pub struct Change(*mut c_void);

impl Change {
    // SAFETY (whole block): `self.0` is a live transaction, layers and buffers are live objects.
    pub fn new() -> Self { Change(unsafe { ASurfaceTransaction_create() }) }
    pub fn visible(&mut self, l: &Layer, on: bool) { unsafe { ASurfaceTransaction_setVisibility(self.0, l.0, on as i8) } }
    pub fn order(&mut self, l: &Layer, z: i32) { unsafe { ASurfaceTransaction_setZOrder(self.0, l.0, z) } }
    pub fn opaque(&mut self, l: &Layer, on: bool) { unsafe { ASurfaceTransaction_setBufferTransparency(self.0, l.0, if on { 2 } else { 1 }) } }
    pub fn place(&mut self, l: &Layer, from: Rect, to: Rect, turn: i32) { unsafe { ASurfaceTransaction_setGeometry(self.0, l.0, &from, &to, turn) } }
    pub fn buffer(&mut self, l: &Layer, b: &Buffer, ready: Option<OwnedFd>) {
        unsafe { ASurfaceTransaction_setBuffer(self.0, l.0, b.0, ready.map_or(-1, IntoRawFd::into_raw_fd)) }
    }
    /// Not before this time of the monotonic clock, in nanoseconds.
    pub fn when(&mut self, ns: u64) { unsafe { ASurfaceTransaction_setDesiredPresentTime(self.0, ns as i64) } }
    /// HDR10 (the wide colours of BT.2020 with real brightness), or ordinary colours. [hdr] is what
    /// the game says about its picture, as in dglink's HDR message.
    pub fn colours(&mut self, l: &Layer, on: bool, hdr: Option<&[i32; 12]>) {
        const UNKNOWN: i32 = 0;
        const BT2020_PQ: i32 = 163_971_072;
        let hdr = hdr.filter(|_| on);
        let c = |v: i32| v as f32 / 50_000.0;
        let m = hdr.filter(|v| v[0] > 0 && v[8] > 0).map(|v| Mastering {
            red: [c(v[0]), c(v[1])], green: [c(v[2]), c(v[3])], blue: [c(v[4]), c(v[5])], white: [c(v[6]), c(v[7])], max: v[8] as f32, min: v[9] as f32 / 10_000.0,
        });
        let b = hdr.filter(|v| v[10] > 0).map(|v| Brightness { point: v[10] as f32, average: v[11] as f32 });
        let (m, b) = (m.as_ref().map_or(std::ptr::null(), |m| m as *const _), b.as_ref().map_or(std::ptr::null(), |b| b as *const _));
        unsafe {
            ASurfaceTransaction_setBufferDataSpace(self.0, l.0, if on { BT2020_PQ } else { UNKNOWN });
            ASurfaceTransaction_setHdrMetadata_smpte2086(self.0, l.0, m);
            ASurfaceTransaction_setHdrMetadata_cta861_3(self.0, l.0, b);
        }
    }
    pub fn rate(&mut self, l: &Layer, hz: f32) {
        if let Some(f) = newer_functions().frame_rate { unsafe { f(self.0, l.0, hz, 0) } }
    }
    /// Reports back: `Taken` first (at once with `Shown` where Android has no such message).
    pub fn report(&mut self, l: &Layer, tell: impl Fn(Report) + Send + Clone + 'static) {
        let boxed = |tell| Box::into_raw(Box::new(Context { layer: l.0, tell })) as *mut c_void;
        unsafe {
            match newer_functions().on_commit {
                Some(f) => {
                    f(self.0, boxed(Box::new(tell.clone())), taken);
                    ASurfaceTransaction_setOnComplete(self.0, boxed(Box::new(tell)), shown);
                }
                None => {
                    let both = move |r| { tell(Report::Taken); tell(r) };
                    ASurfaceTransaction_setOnComplete(self.0, boxed(Box::new(both)), shown);
                }
            }
        }
    }
    /// Hands the changes to Android, in the order they were made. That is a call into another process
    /// and can take half a millisecond, in which a game would wait for its next buffer; so a thread
    /// of its own does it.
    pub fn apply(self) {
        static LINE: std::sync::OnceLock<Option<std::sync::mpsc::Sender<Change>>> = std::sync::OnceLock::new();
        let line = LINE.get_or_init(|| {
            let (to, from) = std::sync::mpsc::channel::<Change>();
            std::thread::Builder::new().name("dghand".into()).spawn(move || {
                hurry();
                for c in from { c.now(); }
            }).ok().map(|_| to)
        });
        match line {
            Some(l) => if let Err(e) = l.send(self) { e.0.now(); },
            None => self.now(),
        }
    }
    fn now(self) { unsafe { ASurfaceTransaction_apply(self.0) } }
}
// SAFETY: a transaction belongs to whoever holds it; it holds on to its layers and buffers itself.
unsafe impl Send for Change {}

/// Puts the calling thread before ordinary ones, as Android does with threads that feed the display.
pub fn hurry() {
    // SAFETY: only changes this thread's priority; where that is not allowed nothing happens.
    unsafe { libc::setpriority(libc::PRIO_PROCESS, 0, -8); }
}

impl Drop for Change {
    // SAFETY: live transaction, applied or not.
    fn drop(&mut self) { unsafe { ASurfaceTransaction_delete(self.0) } }
}

/// The moment a fence ended, in nanoseconds of the monotonic clock.
pub fn fence_time(f: &OwnedFd) -> Option<u64> {
    #[repr(C)]
    #[derive(Default)]
    struct FenceInfo { obj: [u8; 32], driver: [u8; 32], status: i32, flags: u32, time: u64 }
    #[repr(C)]
    struct FileInfo { name: [u8; 32], status: i32, flags: u32, count: u32, pad: u32, fences: u64 }
    const SYNC_IOC_FILE_INFO: u32 = 0xc038_3e04;
    let mut one = [0u64; 10 * 8];
    let mut info = FileInfo { name: [0; 32], status: 0, flags: 0, count: 8, pad: 0, fences: one.as_mut_ptr() as u64 };
    // SAFETY: the structures match linux/sync_file.h; there is room for 8 fences of 80 bytes.
    unsafe {
        if libc::ioctl(f.as_raw_fd(), SYNC_IOC_FILE_INFO as _, &mut info) != 0 || info.status != 1 { return None; }
        let list = std::slice::from_raw_parts(one.as_ptr() as *const FenceInfo, info.count.min(8) as usize);
        list.iter().map(|x| x.time).max().filter(|&t| t > 0)
    }
}
