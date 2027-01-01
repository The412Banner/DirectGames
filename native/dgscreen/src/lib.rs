//! The app's screen engine and its door to Kotlin (com.directgames.play.Screen).

mod desktop;
pub mod engine;
mod latch;
pub mod ndk;
pub mod post;
pub mod turn;
pub mod video;

use dglink::{kind, Message};
use engine::{Event, Handle};
use jni::objects::{JClass, JFloatArray, JObject, JString};
use jni::sys::{jboolean, jfloat, jint, jstring, JNIEnv as RawEnv, jobject};
use jni::JNIEnv;
use std::ffi::c_void;
use std::sync::Mutex;

static ENGINE: Mutex<Option<Handle>> = Mutex::new(None);

/// A stream's pictures on their way to the engine, and the name that one listens at.
static VIDEO: Mutex<Option<video::Video>> = Mutex::new(None);

extern "C" {
    fn ANativeWindow_fromSurface(env: *mut RawEnv, surface: jobject) -> *mut c_void;
    fn ANativeWindow_toSurface(env: *mut RawEnv, window: *mut c_void) -> jobject;
}

fn post(e: Event) {
    if let Some(h) = ENGINE.lock().unwrap().as_ref() { h.post(e); }
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_start(mut env: JNIEnv, _: JClass, name: JString, w: jint, h: jint, hz: jfloat, nits: JFloatArray) -> jboolean {
    let Ok(name) = env.get_string(&name).map(String::from) else { return 0 };
    let mut n = [0f32; 3];
    let _ = env.get_float_array_region(&nits, 0, &mut n);
    let mut slot = ENGINE.lock().unwrap();
    if let Some(old) = slot.take() { old.post(Event::Stop); }
    ndk::log_ends();
    match engine::start(&name, w, h, hz, [n[0].round() as i32, n[1].round() as i32, (n[2] * 10_000.0).round() as i32]) {
        Ok(handle) => { *slot = Some(handle); 1 }
        Err(e) => { ndk::log(&format!("screen does not start: {e}")); 0 }
    }
}

/// Starts taking a video in for the engine that runs, and gives the surface to draw it into; null when that cannot be.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_video(mut env: JNIEnv, _: JClass, name: JString, w: jint, h: jint) -> jobject {
    let Ok(name) = env.get_string(&name).map(String::from) else { return std::ptr::null_mut() };
    let mut slot = VIDEO.lock().unwrap();
    *slot = None;
    *slot = video::Video::start(&name, w, h);
    // SAFETY: a window that lives as long as the video.
    slot.as_ref().map_or(std::ptr::null_mut(), |v| unsafe { ANativeWindow_toSurface(env.get_raw(), v.window()) })
}

/// Nobody draws into that surface any more.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_endVideo(_: JNIEnv, _: JClass) { *VIDEO.lock().unwrap() = None; }

/// The file the engine writes its messages to.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_log(mut env: JNIEnv, _: JClass, file: JString) {
    if let Ok(f) = env.get_string(&file) { ndk::log_to(&String::from(f)); }
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_stop(_: JNIEnv, _: JClass) {
    if let Some(h) = ENGINE.lock().unwrap().take() { h.post(Event::Stop); }
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_surface(env: JNIEnv, _: JClass, surface: JObject, w: jint, h: jint) {
    let window = (!surface.is_null()).then(|| {
        // SAFETY: a valid surface object; the returned reference is handed to Window.
        unsafe {
            let p = ANativeWindow_fromSurface(env.get_raw(), surface.as_raw());
            (!p.is_null()).then(|| ndk::Window::from_raw(p))
        }
    }).flatten();
    post(Event::Surface(window.map(|x| (x, w, h))));
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_pointer(_: JNIEnv, _: JClass, flags: jint, x: jfloat, y: jfloat, wheel: jint) {
    post(Event::Pointer { flags, x, y, wheel });
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_key(_: JNIEnv, _: JClass, scan: jint, flags: jint) {
    post(Event::Send(Message::new(kind::KEY, &[scan, flags])));
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_text(_: JNIEnv, _: JClass, unit: jint) {
    post(Event::Send(Message::new(kind::TEXT, &[unit])));
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_close(_: JNIEnv, _: JClass) {
    post(Event::Send(Message::new(kind::CLOSE, &[])));
}

/// Brings a program's window to the front, also one that was made small.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_front(_: JNIEnv, _: JClass, pid: jint) {
    post(Event::Front(pid));
}

/// Whether the program has a window to switch to.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_windowed(_: JNIEnv, _: JClass, pid: jint) -> jboolean {
    ENGINE.lock().unwrap().as_ref().is_some_and(|h| h.stats.lock().unwrap().programs.contains(&pid)) as jboolean
}

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_limit(_: JNIEnv, _: JClass, fps: jfloat) {
    post(Event::Limit(fps));
}

/// 0 = whole picture, 1 = stretched, 2 = filling.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_enlarge(_: JNIEnv, _: JClass, on: jboolean) { post(Event::Enlarge(on != 0)); }

#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_shape(_: JNIEnv, _: JClass, shape: jint) {
    post(Event::Shape(match shape { 1 => desktop::Shape::Stretched, 2 => desktop::Shape::Filling, _ => desktop::Shape::Whole }));
}

/// How the phone is held, as Display.getRotation says.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_turn(_: JNIEnv, _: JClass, quarters: jint) { post(Event::Turn(quarters)); }

/// The phone's clipboard holds a text.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_offer(_: JNIEnv, _: JClass) { post(Event::Offer); }

/// The phone's text, after Windows wanted it.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_paste(mut env: JNIEnv, _: JClass, text: JString) {
    if let Ok(t) = env.get_string(&text) { post(Event::Paste(String::from(t))); }
}

/// The text copied last in Windows.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_copied(env: JNIEnv, _: JClass) -> jstring {
    let text = ENGINE.lock().unwrap().as_ref().map(|h| h.stats.lock().unwrap().copied.1.clone()).unwrap_or_default();
    env.new_string(text).map_or(std::ptr::null_mut(), JString::into_raw)
}

/// Vsync (0 = as the game wants, 1 = on, 2 = off) and OpenGL's own frame graph.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_options(_: JNIEnv, _: JClass, vsync: jint, graph: jboolean) {
    post(Event::Options([vsync, graph as i32]));
}

/// The display's refresh rate and the pictures a second that will be shown (0 = any number).
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_refresh(_: JNIEnv, _: JClass, hz: jfloat, shown: jfloat) {
    post(Event::Refresh { hz, shown });
}

/// The user's choices in the order of Look.kt, LSFG's shaders and the driver file (both may be null).
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_look(mut env: JNIEnv, _: JClass, values: JFloatArray, shaders: JString, driver: JString) {
    let mut v = [0f32; 17];
    if env.get_float_array_region(&values, 0, &mut v).is_err() { return; }
    let mut text = |s: &JString| if s.is_null() { None } else { env.get_string(s).ok().map(String::from) };
    let (shaders, driver) = (text(&shaders), text(&driver));
    post(Event::Look(post::Look::from(&v), shaders, driver));
}

/// Begins to find out how the game turns the view (turn.rs), 1 = by the stick, 2 = by the mouse; 0 ends it.
/// The choices of `look` have to be sent again after it, so that the pictures come by.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_turner(_: JNIEnv, _: JClass, how: jint) {
    *turn::WATCH.lock().unwrap() = (how > 0).then(|| turn::Turner::new(how == 2, post::now()));
}

/// Where the stick is to stand, how far it has come (0 to 1), 0 = at it, 1 = found, 2 = nothing turned,
/// 3 = lost its way, 4 = nothing to see; then the dead part, degrees a second, the curve, the spread, pictures seen.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_turning(env: JNIEnv, _: JClass, out: JFloatArray) {
    let mut v = [0f32; 8];
    if let Some(t) = turn::WATCH.lock().unwrap().as_ref() {
        (v[0], v[1], v[7]) = (t.stick(), t.progress(), t.pictures as f32);
        match t.done {
            Some(Ok(f)) => { v[2] = 1.0; (v[3], v[4], v[5], v[6]) = (f.dead, f.top, f.curve, f.spread); }
            Some(Err(w)) => v[2] = match w { turn::Why::Still => 2.0, turn::Why::Lost => 3.0, turn::Why::Blind => 4.0 },
            None => {}
        }
    }
    let _ = env.set_float_array_region(&out, 0, &v);
}

/// Fills: processes, games, frames per second, slowest 1 % in ms, frames, width, height, relative
/// pointer (0/1), ms to the first picture, ordinary windows on screen
/// (0/1), slowest 0.1 % and 0.01 % in ms, frames per second
/// that reached the display, shaders being built, shaders built, what the game draws with,
/// pictures are made in between (0/1), HDR (0/1), text boxes taken (negative: typing is over),
/// how often Windows wanted the phone's text, how often a text was copied.
#[no_mangle]
pub extern "system" fn Java_com_directgames_play_Screen_stats(env: JNIEnv, _: JClass, out: JFloatArray) {
    let Some(s) = ENGINE.lock().unwrap().as_ref().map(|h| h.stats.lock().unwrap().clone()) else { return };
    let v = [s.processes as f32, s.games as f32, s.fps, s.slow_ms[0], s.frames as f32, s.width as f32, s.height as f32, s.relative as i32 as f32, s.first_ms as f32, s.windows as i32 as f32, s.slow_ms[1], s.slow_ms[2], s.shown, s.building as f32, s.built as f32, s.api as f32, s.made as i32 as f32, s.hdr as i32 as f32, s.typing as f32, s.wanted as f32, s.copied.0 as f32, s.hidden as f32];
    let _ = env.set_float_array_region(&out, 0, &v);
}
