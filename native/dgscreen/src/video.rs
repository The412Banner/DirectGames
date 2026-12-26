//! A video as if a game had drawn it: the phone's decoder draws into a surface of ours, each picture
//! becomes one with ordinary colours in a buffer that the engine takes like a game's, so that all it
//! can do with a game's frames works for a stream, too. Only used while something of that is on;
//! otherwise the decoder draws straight onto the screen.

use crate::ndk::{hurry, log, Buffer, Rect};
use dglink::{kind, Message, RecvError};
use std::collections::HashMap;
use std::ffi::{c_char, c_void, CStr};
use std::os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd};
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicBool, Ordering::SeqCst};
use std::sync::{mpsc, Arc};
use std::time::{Duration, Instant};

/// The window number a video goes by; no Windows window has it.
pub const WINDOW: i32 = -7;

/// Buffers with the finished pictures: one is worked on, one waits, the display may hold two.
const BUFFERS: usize = 6;

type Ptr = *mut c_void;

#[repr(C)]
struct Listener { context: Ptr, call: unsafe extern "C" fn(Ptr, Ptr) }

#[link(name = "mediandk")]
extern "C" {
    fn AImageReader_newWithUsage(w: i32, h: i32, format: i32, usage: u64, most: i32, out: *mut Ptr) -> i32;
    fn AImageReader_delete(r: Ptr);
    fn AImageReader_getWindow(r: Ptr, out: *mut Ptr) -> i32;
    fn AImageReader_setImageListener(r: Ptr, l: *const Listener) -> i32;
    fn AImageReader_acquireLatestImageAsync(r: Ptr, out: *mut Ptr, fence: *mut i32) -> i32;
    fn AImage_getHardwareBuffer(i: Ptr, out: *mut Ptr) -> i32;
    fn AImage_getCropRect(i: Ptr, out: *mut Rect) -> i32;
    fn AImage_deleteAsync(i: Ptr, fence: i32);
}

extern "C" { fn AHardwareBuffer_sendHandleToUnixSocket(b: *const c_void, socket: i32) -> i32; }

#[link(name = "EGL")]
extern "C" {
    fn eglGetDisplay(native: Ptr) -> Ptr;
    fn eglInitialize(d: Ptr, major: *mut i32, minor: *mut i32) -> u32;
    fn eglChooseConfig(d: Ptr, wanted: *const i32, out: *mut Ptr, size: i32, count: *mut i32) -> u32;
    fn eglCreateContext(d: Ptr, config: Ptr, share: Ptr, attributes: *const i32) -> Ptr;
    fn eglCreatePbufferSurface(d: Ptr, config: Ptr, attributes: *const i32) -> Ptr;
    fn eglDestroySurface(d: Ptr, s: Ptr) -> u32;
    fn eglDestroyContext(d: Ptr, c: Ptr) -> u32;
    fn eglMakeCurrent(d: Ptr, draw: Ptr, read: Ptr, c: Ptr) -> u32;
    fn eglGetProcAddress(name: *const c_char) -> Ptr;
    fn eglGetError() -> i32;
}

#[link(name = "GLESv3")]
extern "C" {
    fn glCreateShader(kind: u32) -> u32;
    fn glShaderSource(s: u32, count: i32, text: *const *const c_char, length: *const i32);
    fn glCompileShader(s: u32);
    fn glCreateProgram() -> u32;
    fn glAttachShader(p: u32, s: u32);
    fn glLinkProgram(p: u32);
    fn glGetProgramiv(p: u32, what: u32, out: *mut i32);
    fn glGetProgramInfoLog(p: u32, size: i32, length: *mut i32, out: *mut c_char);
    fn glUseProgram(p: u32);
    fn glGetUniformLocation(p: u32, name: *const c_char) -> i32;
    fn glUniform4f(at: i32, a: f32, b: f32, c: f32, d: f32);
    fn glGenTextures(n: i32, out: *mut u32);
    fn glDeleteTextures(n: i32, t: *const u32);
    fn glBindTexture(kind: u32, t: u32);
    fn glTexParameteri(kind: u32, what: u32, v: i32);
    fn glGenFramebuffers(n: i32, out: *mut u32);
    fn glDeleteFramebuffers(n: i32, f: *const u32);
    fn glBindFramebuffer(kind: u32, f: u32);
    fn glFramebufferTexture2D(kind: u32, at: u32, texture: u32, t: u32, level: i32);
    fn glCheckFramebufferStatus(kind: u32) -> u32;
    fn glGenVertexArrays(n: i32, out: *mut u32);
    fn glBindVertexArray(a: u32);
    fn glViewport(x: i32, y: i32, w: i32, h: i32);
    fn glInvalidateFramebuffer(kind: u32, n: i32, what: *const u32);
    fn glDrawArrays(mode: u32, first: i32, count: i32);
    fn glFlush();
    fn glFinish();
    fn glGetError() -> u32;
}

const EGL_NONE: i32 = 0x3038;
const TEXTURE_2D: u32 = 0x0DE1;
const EXTERNAL: u32 = 0x8D65;
const FRAMEBUFFER: u32 = 0x8D40;
const COLOR: u32 = 0x8CE0;
const NATIVE_FENCE: u32 = 0x3144;
const NATIVE_FENCE_FD: i32 = 0x3145;

const VERTEX: &CStr = c"#version 300 es
uniform vec4 part;
out highp vec2 at;
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    at = part.xy + p * part.zw;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}";
const FRAGMENT: &CStr = c"#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES video;
in highp vec2 at;
out vec4 colour;
void main() { colour = vec4(texture(video, at).rgb, 1.0); }";

/// EGL's newer functions.
struct Extra {
    client_buffer: unsafe extern "C" fn(*const c_void) -> Ptr,
    create_image: unsafe extern "C" fn(Ptr, Ptr, u32, Ptr, *const i32) -> Ptr,
    destroy_image: unsafe extern "C" fn(Ptr, Ptr) -> u32,
    create_sync: unsafe extern "C" fn(Ptr, u32, *const i32) -> Ptr,
    destroy_sync: unsafe extern "C" fn(Ptr, Ptr) -> u32,
    wait_sync: unsafe extern "C" fn(Ptr, Ptr, i32) -> i32,
    fence_of: unsafe extern "C" fn(Ptr, Ptr) -> i32,
    into_texture: unsafe extern "C" fn(u32, Ptr),
}

impl Extra {
    unsafe fn load() -> Option<Extra> {
        macro_rules! f { ($n:expr) => {{ let p = eglGetProcAddress($n.as_ptr()); if p.is_null() { log(&format!("video: no {:?}", $n)); return None; } std::mem::transmute(p) }} }
        Some(Extra {
            client_buffer: f!(c"eglGetNativeClientBufferANDROID"), create_image: f!(c"eglCreateImageKHR"), destroy_image: f!(c"eglDestroyImageKHR"),
            create_sync: f!(c"eglCreateSyncKHR"), destroy_sync: f!(c"eglDestroySyncKHR"), wait_sync: f!(c"eglWaitSyncKHR"), fence_of: f!(c"eglDupNativeFenceFDANDROID"),
            into_texture: f!(c"glEGLImageTargetTexture2DOES"),
        })
    }
}

/// A buffer as a texture.
struct Picture { buffer: Buffer, image: Ptr, texture: u32 }

struct Target { picture: Picture, frame: u32, free: bool, fence: Option<OwnedFd> }

/// OpenGL ES of the phone's own driver: it alone knows how the decoder lays its pictures out.
struct Gl { display: Ptr, surface: Ptr, context: Ptr, egl: Extra, part: i32 }

impl Gl {
    unsafe fn open() -> Result<Gl, String> {
        let e = |what: &str| format!("{what} ({:#x})", eglGetError());
        let display = eglGetDisplay(null_mut());
        if eglInitialize(display, null_mut(), null_mut()) == 0 { return Err(e("no EGL")); }
        let (mut config, mut n) = (null_mut(), 0);
        // Red, green, blue 8 bits each; OpenGL ES 3; for a surface that is never seen.
        let wanted = [0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3040, 0x40, 0x3033, 1, EGL_NONE];
        if eglChooseConfig(display, wanted.as_ptr(), &mut config, 1, &mut n) == 0 || n < 1 { return Err(e("no configuration")); }
        let context = eglCreateContext(display, config, null_mut(), [0x3098, 3, EGL_NONE].as_ptr());
        if context.is_null() { return Err(e("no context")); }
        let surface = eglCreatePbufferSurface(display, config, [0x3057, 1, 0x3056, 1, EGL_NONE].as_ptr());
        let mut gl = Gl { display, surface, context, egl: match Extra::load() { Some(x) => x, None => { eglDestroyContext(display, context); return Err("this OpenGL is too old".into()) } }, part: -1 };
        if eglMakeCurrent(display, surface, surface, context) == 0 { return Err(e("the context cannot be used")); }
        let program = glCreateProgram();
        for (kind, text) in [(0x8B31, VERTEX), (0x8B30, FRAGMENT)] {
            let s = glCreateShader(kind);
            glShaderSource(s, 1, &text.as_ptr(), null());
            glCompileShader(s);
            glAttachShader(program, s);
        }
        glLinkProgram(program);
        let mut good = 0;
        glGetProgramiv(program, 0x8B82, &mut good);
        if good == 0 {
            let mut why = [0u8; 400];
            glGetProgramInfoLog(program, 399, null_mut(), why.as_mut_ptr() as *mut _);
            return Err(format!("shader: {}", String::from_utf8_lossy(&why).trim_end_matches('\0')));
        }
        glUseProgram(program);
        gl.part = glGetUniformLocation(program, c"part".as_ptr());
        let mut a = 0;
        glGenVertexArrays(1, &mut a);
        glBindVertexArray(a);
        Ok(gl)
    }

    unsafe fn picture(&self, buffer: Buffer, kind: u32) -> Option<Picture> {
        let image = (self.egl.create_image)(self.display, null_mut(), 0x3140, (self.egl.client_buffer)(buffer.raw()), [0x30D2, 1, EGL_NONE].as_ptr());
        if image.is_null() { log(&format!("video: a buffer cannot be used ({:#x})", eglGetError())); return None; }
        let mut texture = 0;
        glGenTextures(1, &mut texture);
        glBindTexture(kind, texture);
        for (what, v) in [(0x2801, 0x2601), (0x2800, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)] { glTexParameteri(kind, what, v); }
        (self.egl.into_texture)(kind, image);
        Some(Picture { buffer, image, texture })
    }

    unsafe fn forget(&self, p: Picture) {
        glDeleteTextures(1, &p.texture);
        (self.egl.destroy_image)(self.display, p.image);
    }

    unsafe fn target(&self, w: u32, h: u32) -> Option<Target> {
        let picture = self.picture(Buffer::rendered(w, h, true)?, TEXTURE_2D)?;
        let mut frame = 0;
        glGenFramebuffers(1, &mut frame);
        glBindFramebuffer(FRAMEBUFFER, frame);
        glFramebufferTexture2D(FRAMEBUFFER, COLOR, TEXTURE_2D, picture.texture, 0);
        let s = glCheckFramebufferStatus(FRAMEBUFFER);
        if s != 0x8CD5 { log(&format!("video: a buffer cannot be drawn into ({s:#x})")); return None; }
        Some(Target { picture, frame, free: true, fence: None })
    }

    /// What is drawn from now on waits for `fence`.
    unsafe fn after(&self, fence: OwnedFd) {
        let fd = fence.into_raw_fd();
        let s = (self.egl.create_sync)(self.display, NATIVE_FENCE, [NATIVE_FENCE_FD, fd, EGL_NONE].as_ptr());
        if s.is_null() { let f = OwnedFd::from_raw_fd(fd); dglink::wait_readable(f.as_raw_fd(), 100); return; }
        (self.egl.wait_sync)(self.display, s, 0);
        (self.egl.destroy_sync)(self.display, s);
    }

    /// Sends the drawing off; the fence ends when it is done.
    unsafe fn send(&self) -> Option<OwnedFd> {
        let s = (self.egl.create_sync)(self.display, NATIVE_FENCE, [EGL_NONE].as_ptr());
        glFlush();
        if s.is_null() { glFinish(); return None; }
        let fd = (self.egl.fence_of)(self.display, s);
        (self.egl.destroy_sync)(self.display, s);
        if fd < 0 { glFinish(); return None; }
        Some(OwnedFd::from_raw_fd(fd))
    }
}

impl Drop for Gl {
    fn drop(&mut self) {
        // SAFETY: made by us and current only on this thread. The display is the whole app's and stays.
        unsafe {
            eglMakeCurrent(self.display, null_mut(), null_mut(), null_mut());
            if !self.surface.is_null() { eglDestroySurface(self.display, self.surface); }
            eglDestroyContext(self.display, self.context);
        }
    }
}

/// The running video. The surface it gave must no longer be drawn into when it goes.
pub struct Video { stop: Arc<AtomicBool>, wake: Arc<OwnedFd>, thread: Option<std::thread::JoinHandle<()>>, window: Ptr }
// SAFETY: the window is only handed to Android, which allows that from any thread.
unsafe impl Send for Video {}

impl Video {
    /// Starts it for the engine that listens at `name`.
    pub fn start(name: &str, w: i32, h: i32) -> Option<Video> {
        // SAFETY: a new descriptor.
        let wake = Arc::new(unsafe { OwnedFd::from_raw_fd(libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK)) });
        let (stop, name) = (Arc::new(AtomicBool::new(false)), name.to_string());
        let (send, ready) = mpsc::channel();
        let (s, k) = (stop.clone(), wake.clone());
        let thread = std::thread::Builder::new().name("dgvideo".into()).spawn(move || {
            hurry();
            // SAFETY: everything made in there stays on this thread.
            if let Err(e) = unsafe { run(&name, w, h, &s, &k, &send) } { log(&format!("the video cannot be worked on: {e}")); let _ = send.send(0); }
        }).ok()?;
        match ready.recv_timeout(Duration::from_secs(3)) {
            Ok(window) if window != 0 => Some(Video { stop, wake, thread: Some(thread), window: window as Ptr }),
            _ => { stop.store(true, SeqCst); poke(&wake); None }
        }
    }

    /// Where the decoder is to draw, as Android's window.
    pub fn window(&self) -> Ptr { self.window }
}

impl Drop for Video {
    fn drop(&mut self) {
        self.stop.store(true, SeqCst);
        poke(&self.wake);
        if let Some(t) = self.thread.take() { let _ = t.join(); }
    }
}

fn poke(wake: &OwnedFd) {
    let one = 1u64;
    // SAFETY: eventfd takes 8 bytes.
    unsafe { libc::write(wake.as_raw_fd(), &one as *const u64 as *const _, 8) };
}

/// Android's word that the decoder has a picture.
unsafe extern "C" fn arrived(context: Ptr, _: Ptr) {
    let one = 1u64;
    libc::write(context as usize as i32, &one as *const u64 as *const _, 8);
}

struct Reader(Ptr);
impl Drop for Reader {
    // SAFETY: ours; its listener is taken off first.
    fn drop(&mut self) { unsafe { AImageReader_setImageListener(self.0, null()); AImageReader_delete(self.0) } }
}

/// The connection to the engine and the buffers it knows.
struct Way { link: OwnedFd, size: (u32, u32), targets: Vec<Target> }

impl Way {
    unsafe fn open(gl: &Gl, name: &str, w: u32, h: u32) -> Option<Way> {
        let link = dglink::connect(name).ok()?;
        let targets: Vec<Target> = (0..BUFFERS).map_while(|_| gl.target(w, h)).collect();
        let s = link.as_raw_fd();
        let mut sent = targets.len() == BUFFERS
            && dglink::send(s, &Message::new(kind::HELLO, &[dglink::VERSION, dglink::ROLE_FRAMES, libc::getpid(), WINDOW, 0]), None).is_ok()
            && dglink::send(s, &Message::new(kind::SWAPCHAIN, &[w as i32, h as i32, BUFFERS as i32, 0]), None).is_ok();
        for (n, t) in targets.iter().enumerate() {
            sent = sent && dglink::send(s, &Message::new(kind::BUFFER, &[n as i32]), None).is_ok() && AHardwareBuffer_sendHandleToUnixSocket(t.picture.buffer.raw(), s) == 0;
        }
        let way = Way { link, size: (w, h), targets };
        if !sent { log("video: the buffers were not taken"); way.close(gl); return None; }
        log(&format!("video {w}x{h}"));
        Some(way)
    }

    unsafe fn close(self, gl: &Gl) {
        for t in self.targets { glDeleteFramebuffers(1, &t.frame); gl.forget(t.picture); }
    }

    /// Takes back what the engine is done with; false when it is gone.
    fn listen(&mut self) -> bool {
        loop {
            match dglink::recv(self.link.as_raw_fd(), false) {
                Ok((m, fence)) if m.kind == kind::RELEASED => if let Some(t) = self.targets.get_mut(m.v[0] as usize) { (t.free, t.fence) = (true, fence); },
                Ok(_) => {}
                Err(RecvError::Empty) => return true,
                Err(_) => return false,
            }
        }
    }
}

unsafe fn run(name: &str, w: i32, h: i32, stop: &AtomicBool, wake: &OwnedFd, ready: &mpsc::Sender<usize>) -> Result<(), String> {
    let gl = Gl::open()?;
    let (mut reader, mut window) = (null_mut(), null_mut());
    const PRIVATE: i32 = 0x22;
    const SAMPLED: u64 = 1 << 8;
    let r = AImageReader_newWithUsage(w.max(16), h.max(16), PRIVATE, SAMPLED, 4, &mut reader);
    if r != 0 || reader.is_null() { return Err(format!("no surface for the decoder ({r})")); }
    let reader = Reader(reader);
    AImageReader_setImageListener(reader.0, &Listener { context: wake.as_raw_fd() as usize as Ptr, call: arrived });
    if AImageReader_getWindow(reader.0, &mut window) != 0 || window.is_null() { return Err("no window for the decoder".into()); }
    let _ = ready.send(window as usize);

    // The decoder uses the same few buffers over and over.
    let mut seen: HashMap<usize, Picture> = HashMap::new();
    let mut way: Option<Way> = None;
    let mut again = Instant::now();
    let (mut left_out, mut told) = (0u32, Instant::now());
    while !stop.load(SeqCst) {
        let mut fds = vec![libc::pollfd { fd: wake.as_raw_fd(), events: libc::POLLIN, revents: 0 }];
        if let Some(w) = &way { fds.push(libc::pollfd { fd: w.link.as_raw_fd(), events: libc::POLLIN, revents: 0 }); }
        libc::poll(fds.as_mut_ptr(), fds.len() as _, 500);
        let mut n = 0u64;
        libc::read(wake.as_raw_fd(), &mut n as *mut u64 as *mut _, 8);
        if way.as_mut().is_some_and(|w| !w.listen()) { if let Some(w) = way.take() { w.close(&gl); } }
        if left_out > 0 && told.elapsed() > Duration::from_secs(10) { log(&format!("video: {left_out} pictures were left out in 10 s")); (left_out, told) = (0, Instant::now()); }

        let (mut image, mut fence) = (null_mut(), -1);
        if AImageReader_acquireLatestImageAsync(reader.0, &mut image, &mut fence) != 0 || image.is_null() { continue; }
        let fence = (fence >= 0).then(|| OwnedFd::from_raw_fd(fence));
        let done = |f: Option<OwnedFd>| AImage_deleteAsync(image, f.map_or(-1, IntoRawFd::into_raw_fd));
        let (mut raw, mut cut) = (null_mut(), Rect::default());
        if AImage_getHardwareBuffer(image, &mut raw) != 0 || raw.is_null() { done(fence); continue; }
        AImage_getCropRect(image, &mut cut);
        let key = raw as usize;
        if !seen.contains_key(&key) {
            if seen.len() >= 24 { for (_, p) in seen.drain() { gl.forget(p); } }
            match gl.picture(Buffer::share(raw), EXTERNAL) { Some(p) => { seen.insert(key, p); } None => { done(fence); continue; } }
        }
        let (bw, bh) = seen[&key].buffer.size();
        if cut.right <= cut.left || cut.bottom <= cut.top || cut.right > bw || cut.bottom > bh { cut = Rect { left: 0, top: 0, right: bw, bottom: bh }; }
        let size = ((cut.right - cut.left) as u32, (cut.bottom - cut.top) as u32);
        if way.as_ref().is_some_and(|w| w.size != size) { if let Some(w) = way.take() { w.close(&gl); } }
        if way.is_none() && Instant::now() >= again {
            way = Way::open(&gl, name, size.0, size.1);
            again = Instant::now() + Duration::from_secs(1);
        }
        let Some(w) = &mut way else { done(fence); continue };
        let Some(n) = w.targets.iter().position(|t| t.free) else { left_out += 1; done(fence); continue };
        if let Some(f) = fence { gl.after(f); }
        if let Some(f) = w.targets[n].fence.take() { gl.after(f); }
        glBindFramebuffer(FRAMEBUFFER, w.targets[n].frame);
        glInvalidateFramebuffer(FRAMEBUFFER, 1, &COLOR);
        glViewport(0, 0, size.0 as i32, size.1 as i32);
        let p = &seen[&key];
        glBindTexture(EXTERNAL, p.texture);
        // The picture may have changed since the texture was made.
        (gl.egl.into_texture)(EXTERNAL, p.image);
        glUniform4f(gl.part, cut.left as f32 / bw as f32, cut.top as f32 / bh as f32, size.0 as f32 / bw as f32, size.1 as f32 / bh as f32);
        glDrawArrays(4, 0, 3);
        let drawn = gl.send();
        let e = glGetError();
        if e != 0 { log(&format!("video: OpenGL says {e:#x}")); }
        done(drawn.as_ref().and_then(|f| f.try_clone().ok()));
        w.targets[n].free = false;
        if dglink::send(w.link.as_raw_fd(), &Message::new(kind::PRESENT, &[n as i32, 0, 0]), drawn.as_ref().map(AsRawFd::as_raw_fd)).is_err() {
            if let Some(w) = way.take() { w.close(&gl); }
        }
    }
    for (_, p) in seen.drain() { gl.forget(p); }
    if let Some(w) = way { w.close(&gl); }
    Ok(())
}
