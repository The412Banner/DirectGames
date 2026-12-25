//! Draws the game's pictures into the app's own surface, the way most apps show theirs. The usual
//! way, a layer of the display that shows the game's buffer itself, saves this copy; but there are
//! phones on which Android answers for such layers very late.

use crate::desktop::Area;
use crate::ndk::{fence, log, Buffer, Window};
use std::ffi::{c_char, c_void, CStr};
use std::os::fd::{IntoRawFd, OwnedFd};
use std::sync::mpsc;
use std::time::Duration;

type P = *mut c_void;

extern "C" {
    fn eglGetDisplay(native: P) -> P;
    fn eglInitialize(d: P, major: *mut i32, minor: *mut i32) -> u32;
    fn eglChooseConfig(d: P, wish: *const i32, out: *mut P, size: i32, n: *mut i32) -> u32;
    fn eglCreateContext(d: P, config: P, share: P, wish: *const i32) -> P;
    fn eglCreateWindowSurface(d: P, config: P, window: P, wish: *const i32) -> P;
    fn eglMakeCurrent(d: P, draw: P, read: P, context: P) -> u32;
    fn eglSwapInterval(d: P, n: i32) -> u32;
    fn eglSwapBuffers(d: P, s: P) -> u32;
    fn eglDestroySurface(d: P, s: P) -> u32;
    fn eglDestroyContext(d: P, c: P) -> u32;
    fn eglGetError() -> i32;
    fn eglGetProcAddress(name: *const c_char) -> P;

    fn glCreateShader(kind: u32) -> u32;
    fn glShaderSource(s: u32, n: i32, text: *const *const c_char, sizes: *const i32);
    fn glCompileShader(s: u32);
    fn glCreateProgram() -> u32;
    fn glAttachShader(p: u32, s: u32);
    fn glLinkProgram(p: u32);
    fn glGetProgramiv(p: u32, what: u32, out: *mut i32);
    fn glUseProgram(p: u32);
    fn glGenTextures(n: i32, out: *mut u32);
    fn glDeleteTextures(n: i32, t: *const u32);
    fn glBindTexture(kind: u32, t: u32);
    fn glTexParameteri(kind: u32, what: u32, v: i32);
    fn glViewport(x: i32, y: i32, w: i32, h: i32);
    fn glClearColor(r: f32, g: f32, b: f32, a: f32);
    fn glClear(what: u32);
    fn glDrawArrays(kind: u32, first: i32, n: i32);
    fn glFlush();
}

/// One picture. `tell` hears when it has been handed to Android, with the fence that ends when the
/// buffer has been read; false: it could not be drawn.
pub struct Show { pub buffer: Buffer, pub ready: Option<OwnedFd>, pub to: Area, pub tell: Box<dyn FnOnce(bool, Option<OwnedFd>) + Send> }

pub struct Canvas { send: Option<mpsc::Sender<Option<Show>>>, ended: mpsc::Receiver<()> }

impl Canvas {
    pub fn start(window: &Window, size: (i32, i32)) -> Self {
        let (send, get) = mpsc::channel();
        let (end, ended) = mpsc::channel();
        let window = window.clone();
        let _ = std::thread::Builder::new().name("canvas".into()).spawn(move || {
            work(&window, size, get);
            let _ = end.send(());
        });
        Canvas { send: Some(send), ended }
    }
    /// None: black, the game is over.
    pub fn show(&self, s: Option<Show>) { if let Some(c) = &self.send { let _ = c.send(s); } }
}

impl Drop for Canvas {
    // The surface has to be free before the next one draws on it. A display that is off may keep
    // the thread waiting; it ends by itself later.
    fn drop(&mut self) { self.send = None; let _ = self.ended.recv_timeout(Duration::from_millis(300)); }
}

const VERTEX: &CStr = c"#version 300 es
out vec2 p;
void main() { p = vec2(gl_VertexID & 1, gl_VertexID >> 1); gl_Position = vec4(p.x * 2.0 - 1.0, 1.0 - p.y * 2.0, 0.0, 1.0); }";
const FRAGMENT: &CStr = c"#version 300 es
precision highp float;
uniform sampler2D t;
in vec2 p;
out vec4 c;
void main() { c = vec4(texture(t, p).rgb, 1.0); }";

fn work(window: &Window, size: (i32, i32), get: mpsc::Receiver<Option<Show>>) {
    let mut gl = Gl::new(window, size);
    if let Err(e) = &gl { log(&format!("the app cannot draw the pictures itself: {e}")); } else { log("the app draws the pictures itself now"); }
    while let Ok(next) = get.recv() {
        match (next, &mut gl) {
            (Some(s), Ok(g)) => {
                let (done, fence) = g.draw(&s.buffer, s.ready, s.to);
                (s.tell)(done, fence);
            }
            (Some(s), Err(_)) => (s.tell)(false, s.ready),
            (None, Ok(g)) => g.black(),
            (None, Err(_)) => {}
        }
    }
}

type NativeBuffer = unsafe extern "C" fn(P) -> P;
type CreateImage = unsafe extern "C" fn(P, P, u32, P, *const i32) -> P;
type DestroyImage = unsafe extern "C" fn(P, P) -> u32;
type ImageTexture = unsafe extern "C" fn(u32, P);
type CreateSync = unsafe extern "C" fn(P, u32, *const i32) -> P;
type WaitSync = unsafe extern "C" fn(P, P, i32) -> i32;
type DestroySync = unsafe extern "C" fn(P, P) -> u32;
type SyncFence = unsafe extern "C" fn(P, P) -> i32;

struct Gl {
    display: P,
    surface: P,
    context: P,
    height: i32,
    native_buffer: NativeBuffer,
    create_image: CreateImage,
    destroy_image: DestroyImage,
    image_texture: ImageTexture,
    create_sync: CreateSync,
    wait_sync: WaitSync,
    destroy_sync: DestroySync,
    sync_fence: SyncFence,
    /// The buffers seen so far with their textures; a game has two to five of them.
    known: Vec<(Buffer, P, u32)>,
}

const TEXTURE_2D: u32 = 0x0DE1;
const NATIVE_FENCE: u32 = 0x3144;
const FENCE_FD: i32 = 0x3145;
const NONE: i32 = 0x3038;

impl Gl {
    fn new(window: &Window, size: (i32, i32)) -> Result<Self, String> {
        // SAFETY: plain EGL and GL calls with valid arguments, on one thread; the functions looked up have these signatures.
        unsafe {
            let wrong = |what: &str| format!("{what} ({:#x})", eglGetError());
            let find = |name: &CStr| { let f = eglGetProcAddress(name.as_ptr()); if f.is_null() { Err(format!("{} is missing", name.to_string_lossy())) } else { Ok(f) } };
            let (native_buffer, create_image, destroy_image, image_texture) = (find(c"eglGetNativeClientBufferANDROID")?, find(c"eglCreateImageKHR")?, find(c"eglDestroyImageKHR")?, find(c"glEGLImageTargetTexture2DOES")?);
            let (create_sync, wait_sync, destroy_sync, sync_fence) = (find(c"eglCreateSyncKHR")?, find(c"eglWaitSyncKHR")?, find(c"eglDestroySyncKHR")?, find(c"eglDupNativeFenceFDANDROID")?);
            let none = std::ptr::null_mut();
            let display = eglGetDisplay(none);
            if eglInitialize(display, &mut 0, &mut 0) == 0 { return Err(wrong("no display")); }
            // Red, green and blue with 8 bits each, for a window, OpenGL ES 3.
            let wish = [0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3033, 4, 0x3040, 0x40, NONE];
            let (mut config, mut n) = (none, 0);
            if eglChooseConfig(display, wish.as_ptr(), &mut config, 1, &mut n) == 0 || n < 1 { return Err(wrong("no configuration")); }
            let context = eglCreateContext(display, config, none, [0x3098, 3, NONE].as_ptr());
            if context.is_null() { return Err(wrong("no context")); }
            let surface = eglCreateWindowSurface(display, config, window.raw(), [NONE].as_ptr());
            if surface.is_null() { let e = wrong("no surface"); eglDestroyContext(display, context); return Err(e); }
            let gl = Gl {
                display, surface, context, height: size.1,
                native_buffer: std::mem::transmute::<P, NativeBuffer>(native_buffer), create_image: std::mem::transmute::<P, CreateImage>(create_image),
                destroy_image: std::mem::transmute::<P, DestroyImage>(destroy_image), image_texture: std::mem::transmute::<P, ImageTexture>(image_texture),
                create_sync: std::mem::transmute::<P, CreateSync>(create_sync), wait_sync: std::mem::transmute::<P, WaitSync>(wait_sync),
                destroy_sync: std::mem::transmute::<P, DestroySync>(destroy_sync), sync_fence: std::mem::transmute::<P, SyncFence>(sync_fence),
                known: Vec::new(),
            };
            if eglMakeCurrent(display, surface, surface, context) == 0 { return Err(wrong("the surface cannot be used")); }
            eglSwapInterval(display, 1);
            let program = glCreateProgram();
            for (kind, text) in [(0x8B31, VERTEX), (0x8B30, FRAGMENT)] {
                let s = glCreateShader(kind);
                glShaderSource(s, 1, &text.as_ptr(), std::ptr::null());
                glCompileShader(s);
                glAttachShader(program, s);
            }
            glLinkProgram(program);
            let mut linked = 0;
            glGetProgramiv(program, 0x8B82, &mut linked);
            if linked == 0 { return Err("the shaders do not work".into()); }
            glUseProgram(program);
            glClearColor(0.0, 0.0, 0.0, 1.0);
            Ok(gl)
        }
    }

    /// The buffer's texture.
    unsafe fn texture(&mut self, b: &Buffer) -> Option<u32> {
        if let Some(k) = self.known.iter().find(|k| k.0.raw() == b.raw()) { return Some(k.2); }
        // A new window size brings new buffers; the oldest go.
        while self.known.len() >= 12 { let k = self.known.remove(0); self.forget(k); }
        let image = (self.create_image)(self.display, std::ptr::null_mut(), 0x3140, (self.native_buffer)(b.raw()), [0x30D2, 1, NONE].as_ptr());
        if image.is_null() { log(&format!("a picture cannot be drawn ({:#x})", eglGetError())); return None; }
        let mut t = 0;
        glGenTextures(1, &mut t);
        glBindTexture(TEXTURE_2D, t);
        (self.image_texture)(TEXTURE_2D, image);
        // Smooth when enlarged, and nothing from beyond the edge.
        for (what, v) in [(0x2801, 0x2601), (0x2800, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)] { glTexParameteri(TEXTURE_2D, what, v); }
        self.known.push((b.clone(), image, t));
        Some(t)
    }

    unsafe fn forget(&self, k: (Buffer, P, u32)) { glDeleteTextures(1, &k.2); (self.destroy_image)(self.display, k.1); }

    fn draw(&mut self, b: &Buffer, ready: Option<OwnedFd>, to: Area) -> (bool, Option<OwnedFd>) {
        // SAFETY: our context is current on this thread; EGL takes over the fence it is given.
        unsafe {
            let Some(t) = self.texture(b) else { return (false, ready) };
            if let Some(f) = ready {
                let fd = f.into_raw_fd();
                let s = (self.create_sync)(self.display, NATIVE_FENCE, [FENCE_FD, fd, NONE].as_ptr());
                if s.is_null() { libc::close(fd); } else { (self.wait_sync)(self.display, s, 0); (self.destroy_sync)(self.display, s); }
            }
            glClear(0x4000);
            glViewport(to.x, self.height - to.y - to.h, to.w, to.h);
            glBindTexture(TEXTURE_2D, t);
            glDrawArrays(5, 0, 4);
            let s = (self.create_sync)(self.display, NATIVE_FENCE, [NONE].as_ptr());
            glFlush();
            let done = if s.is_null() { None } else { let f = fence((self.sync_fence)(self.display, s)); (self.destroy_sync)(self.display, s); f };
            (eglSwapBuffers(self.display, self.surface) != 0, done)
        }
    }

    // SAFETY: as above.
    fn black(&mut self) { unsafe { glClear(0x4000); eglSwapBuffers(self.display, self.surface); } }
}

impl Drop for Gl {
    fn drop(&mut self) {
        let none = std::ptr::null_mut();
        // SAFETY: on the thread that made them, once.
        unsafe {
            for k in std::mem::take(&mut self.known) { self.forget(k); }
            eglMakeCurrent(self.display, none, none, none);
            eglDestroySurface(self.display, self.surface);
            eglDestroyContext(self.display, self.context);
        }
    }
}
