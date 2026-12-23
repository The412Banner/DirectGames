//! Shows our controllers to Wine's own controller service, for everything that does not use XInput:
//! DirectInput, the old joystick functions, raw input. Wine expects SDL there; this library carries
//! SDL's name and just the functions Wine's service (winebus.sys, bus_sdl.c) calls, and answers them
//! from the app's controller files. There is no SDL inside.

#![allow(non_snake_case)]

mod pad;

use pad::{Place, State, BUTTONS};
use std::collections::VecDeque;
use std::ffi::{c_char, c_int, c_void, CStr};
use std::net::UdpSocket;
use std::sync::{Mutex, MutexGuard};
use std::time::{Duration, Instant};

const DEVICE_ADDED: u32 = 0x605;
const DEVICE_REMOVED: u32 = 0x606;
const AXIS: u32 = 0x650;
const BUTTON_DOWN: u32 = 0x651;
const BUTTON_UP: u32 = 0x652;
const USER_EVENT: u32 = 0x8000;

/// SDL_Event: 56 bytes; the parts used here lie in the first 20.
#[repr(C, align(8))]
#[derive(Clone, Copy)]
pub struct Event {
    kind: u32,
    time: u32,
    which: i32,
    /// Axis or button number, then for a button whether it is pressed.
    part: u8,
    down: u8,
    _pad: [u8; 2],
    value: i16,
    _rest: [u8; 38],
}

const NOTHING: Event = Event { kind: 0, time: 0, which: 0, part: 0, down: 0, _pad: [0; 2], value: 0, _rest: [0; 38] };
const _: () = assert!(std::mem::size_of::<Event>() == 56 && std::mem::offset_of!(Event, value) == 16);

/// SDL's numbers for our buttons, and its four cross buttons (up, down, left, right).
const BUTTON: [u8; BUTTONS] = [0, 1, 2, 3, 9, 10, 4, 6, 5, 7, 8];
const CROSS: [u8; 4] = [11, 12, 13, 14];

fn cross(s: &State) -> [bool; 4] { [s.axes[7] < 0, s.axes[7] > 0, s.axes[6] < 0, s.axes[6] > 0] }

fn axis(s: &State, n: usize) -> i16 {
    if n < 4 { s.axes[n].clamp(-32768, 32767) as i16 } else { (s.axes[n].clamp(0, 255) * 32767 / 255) as i16 }
}

/// What happened between two states of controller `which`, in SDL's words.
fn changes(which: i32, old: &State, new: &State, out: &mut VecDeque<Event>) {
    let button = |part: u8, down: bool| Event { kind: if down { BUTTON_DOWN } else { BUTTON_UP }, which, part, down: down as u8, ..NOTHING };
    for i in 0..BUTTONS {
        let n = new.changes[i].wrapping_sub(old.changes[i]);
        let down = new.changes[i] & 1 == 1;
        // A tap shorter than our interval still counts.
        if n >= 2 && n & 1 == 0 { out.push_back(button(BUTTON[i], !down)); }
        if n > 0 { out.push_back(button(BUTTON[i], down)); }
    }
    let (a, b) = (cross(old), cross(new));
    for i in 0..4 { if a[i] != b[i] { out.push_back(button(CROSS[i], b[i])); } }
    for i in 0..6 {
        let v = axis(new, i);
        if axis(old, i) != v { out.push_back(Event { kind: AXIS, which, part: i as u8, value: v, ..NOTHING }); }
    }
}

struct Pads {
    places: Vec<(i32, Place, State)>,
    events: VecDeque<Event>,
    looked: Option<Instant>,
}

static PADS: Mutex<Option<Pads>> = Mutex::new(None);

fn pads() -> MutexGuard<'static, Option<Pads>> { PADS.lock().unwrap_or_else(|e| e.into_inner()) }

impl Pads {
    fn look(&mut self) {
        for (n, place, last) in &mut self.places {
            let now = place.read();
            match (last.connected, now.connected) {
                (false, true) => {
                    self.events.push_back(Event { kind: DEVICE_ADDED, which: *n, ..NOTHING });
                    // Whatever is held already follows as news.
                    changes(*n, &State::default(), &State { changes: now.changes.map(|c| c & 1), ..now }, &mut self.events);
                }
                (true, false) => self.events.push_back(Event { kind: DEVICE_REMOVED, which: *n, ..NOTHING }),
                (true, true) => changes(*n, last, &now, &mut self.events),
                _ => {}
            }
            *last = now;
        }
        self.looked = Some(Instant::now());
    }

    fn plugged(&self) -> bool { self.places.iter().any(|p| p.2.connected) }
}

/// The place behind a joystick or controller handle: handles are the place's number + 1.
fn state(handle: *mut c_void) -> State {
    let n = handle as isize as i32 - 1;
    pads().as_ref().and_then(|p| p.places.iter().find(|p| p.0 == n)).map_or(State::default(), |p| p.2)
}

/// A vibration message as the app expects it, for the place behind `handle`.
fn vibration(handle: *mut c_void, strong: u16, weak: u16, ms: u32) -> [u8; 12] {
    let mut m = [0; 12];
    m[0] = 14;
    m[1..5].copy_from_slice(b"BXR1");
    m[5] = (handle as isize - 1) as u8;
    m[6..8].copy_from_slice(&strong.to_le_bytes());
    m[8..10].copy_from_slice(&weak.to_le_bytes());
    m[10..12].copy_from_slice(&(ms.min(65535) as u16).to_le_bytes());
    m
}

// ---- the functions Wine calls

type Handle = *mut c_void;

#[no_mangle] pub extern "C" fn SDL_Init(_what: u32) -> c_int {
    let places = std::env::var("FAKE_EVDEV_MEMFD_PATHS").map(|t| pad::places(&t)).unwrap_or_default();
    *pads() = Some(Pads { places: places.into_iter().map(|(n, p)| (n, p, State::default())).collect(), events: VecDeque::new(), looked: None });
    0
}

#[no_mangle] pub unsafe extern "C" fn SDL_WaitEventTimeout(out: *mut Event, ms: c_int) -> c_int {
    let end = Instant::now() + Duration::from_millis(ms.max(0) as u64);
    loop {
        let mut plugged = false;
        if let Some(p) = pads().as_mut() {
            if p.events.is_empty() && p.looked.map_or(true, |t| t.elapsed() >= Duration::from_millis(3)) { p.look(); }
            if let Some(e) = p.events.pop_front() { *out = e; return 1; }
            plugged = p.plugged();
        }
        let left = end.saturating_duration_since(Instant::now());
        // Wine looks at the event's kind even when there was none.
        if left.is_zero() { *out = NOTHING; return 0; }
        std::thread::sleep(if plugged { left.min(Duration::from_millis(4)) } else { left });
    }
}

#[no_mangle] pub unsafe extern "C" fn SDL_PushEvent(e: *const Event) -> c_int {
    // Only the kind of our caller's own event is set.
    let kind = (*e).kind;
    match pads().as_mut() { Some(p) => { p.events.push_back(Event { kind, ..NOTHING }); 1 } None => -1 }
}

#[no_mangle] pub extern "C" fn SDL_RegisterEvents(_n: c_int) -> u32 { USER_EVENT }
#[no_mangle] pub extern "C" fn SDL_GetError() -> *const c_char { c"no controller".as_ptr() }
#[no_mangle] pub extern "C" fn SDL_GetTicks() -> u32 {
    let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut t) };
    (t.tv_sec as u64 * 1000 + t.tv_nsec as u64 / 1_000_000) as u32
}
#[no_mangle] pub extern "C" fn SDL_LogSetPriority(_category: c_int, _priority: c_int) {}
#[no_mangle] pub extern "C" fn SDL_SetHintWithPriority(_name: *const c_char, _value: *const c_char, _priority: c_int) -> c_int { 1 }

#[no_mangle] pub extern "C" fn SDL_JoystickOpen(index: c_int) -> Handle { (index as isize + 1) as Handle }
#[no_mangle] pub extern "C" fn SDL_JoystickClose(_j: Handle) {}
#[no_mangle] pub extern "C" fn SDL_JoystickEventState(_s: c_int) -> c_int { 1 }
#[no_mangle] pub extern "C" fn SDL_JoystickInstanceID(j: Handle) -> i32 { j as isize as i32 - 1 }
#[no_mangle] pub extern "C" fn SDL_JoystickName(_j: Handle) -> *const c_char { NAME.as_ptr() }
#[no_mangle] pub extern "C" fn SDL_JoystickNumAxes(_j: Handle) -> c_int { 6 }
#[no_mangle] pub extern "C" fn SDL_JoystickNumButtons(_j: Handle) -> c_int { BUTTONS as c_int }
#[no_mangle] pub extern "C" fn SDL_JoystickNumBalls(_j: Handle) -> c_int { 0 }
#[no_mangle] pub extern "C" fn SDL_JoystickNumHats(_j: Handle) -> c_int { 1 }
#[no_mangle] pub extern "C" fn SDL_JoystickGetAxis(j: Handle, n: c_int) -> i16 { if (0..6).contains(&n) { axis(&state(j), n as usize) } else { 0 } }
#[no_mangle] pub extern "C" fn SDL_JoystickGetHat(j: Handle, _n: c_int) -> u8 {
    let c = cross(&state(j));
    c[0] as u8 | (c[3] as u8) << 1 | (c[1] as u8) << 2 | (c[2] as u8) << 3
}
#[repr(C)] pub struct Guid([u8; 16]);
#[no_mangle] pub extern "C" fn SDL_JoystickGetGUID(_j: Handle) -> Guid { Guid(*b"\x03\0\0\0\x5e\x04\0\0\x8e\x02\0\0\x14\x01\0\0") }
#[no_mangle] pub unsafe extern "C" fn SDL_JoystickGetGUIDString(_g: Guid, out: *mut c_char, size: c_int) {
    let text = c"030000005e0400008e02000014010000";
    if size > 32 { std::ptr::copy_nonoverlapping(text.as_ptr(), out, 33); } else if size > 0 { *out = 0; }
}
/// An Xbox 360 controller, which every game that knows controllers at all knows.
const NAME: &CStr = c"Controller (XBOX 360 For Windows)";
#[no_mangle] pub extern "C" fn SDL_JoystickGetVendor(_j: Handle) -> u16 { 0x045e }
#[no_mangle] pub extern "C" fn SDL_JoystickGetProduct(_j: Handle) -> u16 { 0x028e }
#[no_mangle] pub extern "C" fn SDL_JoystickGetProductVersion(_j: Handle) -> u16 { 0x0114 }
#[no_mangle] pub extern "C" fn SDL_JoystickGetType(_j: Handle) -> c_int { 1 }
/// Tells the players apart; our DirectInput part looks for exactly this form.
#[no_mangle] pub extern "C" fn SDL_JoystickGetSerial(j: Handle) -> *const c_char {
    [c"000000000000", c"000000000001", c"000000000002", c"000000000003"].get((j as usize).wrapping_sub(1)).map_or(std::ptr::null(), |s| s.as_ptr())
}

#[no_mangle] pub extern "C" fn SDL_JoystickRumble(j: Handle, strong: u16, weak: u16, ms: u32) -> c_int {
    // The first call only asks whether there is vibration at all.
    let port = std::env::var("BANNERIN_XINPUT_RUMBLE_PORT").ok().and_then(|p| p.parse::<u16>().ok());
    if let (Some(port), Ok(s)) = (port, UdpSocket::bind("127.0.0.1:0")) { let _ = s.send_to(&vibration(j, strong, weak, ms), ("127.0.0.1", port)); }
    0
}

#[no_mangle] pub extern "C" fn SDL_IsGameController(_index: c_int) -> c_int { 1 }
#[no_mangle] pub extern "C" fn SDL_GameControllerOpen(index: c_int) -> Handle { SDL_JoystickOpen(index) }
#[no_mangle] pub extern "C" fn SDL_GameControllerClose(_c: Handle) {}
#[no_mangle] pub extern "C" fn SDL_GameControllerEventState(_s: c_int) -> c_int { 1 }
#[no_mangle] pub extern "C" fn SDL_GameControllerName(_c: Handle) -> *const c_char { NAME.as_ptr() }
#[no_mangle] pub extern "C" fn SDL_GameControllerAddMapping(_m: *const c_char) -> c_int { 0 }
#[no_mangle] pub extern "C" fn SDL_GameControllerGetAxis(c: Handle, n: c_int) -> i16 { SDL_JoystickGetAxis(c, n) }
#[no_mangle] pub extern "C" fn SDL_GameControllerGetButton(c: Handle, n: c_int) -> u8 {
    let s = state(c);
    if let Some(i) = BUTTON.iter().position(|&b| b as c_int == n) { return (s.changes[i] & 1) as u8; }
    CROSS.iter().position(|&b| b as c_int == n).map_or(0, |i| cross(&s)[i] as u8)
}

// Vibration goes through SDL_JoystickRumble; Wine never gets a "haptic" device from us.
macro_rules! no_haptic { ($($name:ident($($a:ident: $t:ty),*) -> $r:expr;)*) => { $(#[no_mangle] pub extern "C" fn $name($($a: $t),*) -> c_int { $(let _ = $a;)* $r })* } }
no_haptic! {
    SDL_JoystickIsHaptic(j: Handle) -> 0;
    SDL_HapticDestroyEffect(h: Handle, e: c_int) -> -1;
    SDL_HapticGetEffectStatus(h: Handle, e: c_int) -> -1;
    SDL_HapticNewEffect(h: Handle, e: Handle) -> -1;
    SDL_HapticNumAxes(h: Handle) -> -1;
    SDL_HapticPause(h: Handle) -> -1;
    SDL_HapticQuery(h: Handle) -> 0;
    SDL_HapticRumbleInit(h: Handle) -> -1;
    SDL_HapticRumblePlay(h: Handle, s: f32, l: u32) -> -1;
    SDL_HapticRumbleStop(h: Handle) -> -1;
    SDL_HapticRumbleSupported(h: Handle) -> 0;
    SDL_HapticRunEffect(h: Handle, e: c_int, n: u32) -> -1;
    SDL_HapticSetGain(h: Handle, g: c_int) -> -1;
    SDL_HapticSetAutocenter(h: Handle, a: c_int) -> -1;
    SDL_HapticStopAll(h: Handle) -> -1;
    SDL_HapticStopEffect(h: Handle, e: c_int) -> -1;
    SDL_HapticUnpause(h: Handle) -> -1;
    SDL_HapticUpdateEffect(h: Handle, e: c_int, d: Handle) -> -1;
    SDL_HapticClose(h: Handle) -> 0;
}
#[no_mangle] pub extern "C" fn SDL_HapticOpenFromJoystick(_j: Handle) -> Handle { std::ptr::null_mut() }

#[cfg(test)]
mod tests {
    use super::*;

    fn file(name: &str, newest: u32, words: &[(usize, u32)]) -> String {
        let mut b = vec![0u8; 4096];
        b[..8].copy_from_slice(b"BANNERIN");
        b[8] = 1;
        b[0x44..0x48].copy_from_slice(&newest.to_le_bytes());
        let at = 0x104 + (newest as usize % 4) * 128;
        for &(i, v) in [(0, newest)].iter().chain(words) { b[at + 4 * i..at + 4 * i + 4].copy_from_slice(&v.to_le_bytes()); }
        let path = std::env::temp_dir().join(format!("dgpads-{}-{name}", std::process::id()));
        std::fs::write(&path, b).unwrap();
        path.to_str().unwrap().into()
    }

    #[test]
    fn reads_the_newest_state() {
        let p = file("a", 6, &[(1, 1), (4, 3), (15, -5i32 as u32), (19, 255), (22, -1i32 as u32)]);
        let s = pad::places(&format!("0={p}"))[0].1.read();
        assert!(s.connected && s.changes[0] == 3 && s.axes[0] == -5);
        assert_eq!((axis(&s, 4), cross(&s)), (32767, [true, false, false, false]));
        std::fs::remove_file(p).unwrap();
        assert_eq!(Place::new("/nowhere").read(), State::default());
    }

    #[test]
    fn a_short_tap_is_not_lost() {
        let mut out = VecDeque::new();
        let old = State { connected: true, ..Default::default() };
        let mut new = old;
        new.changes[7] = 2;
        new.axes[6] = 1;
        changes(0, &old, &new, &mut out);
        let got: Vec<_> = out.iter().map(|e| (e.kind, e.part)).collect();
        assert_eq!(got, [(BUTTON_DOWN, 6), (BUTTON_UP, 6), (BUTTON_DOWN, 14)]);
    }

    #[test]
    fn vibration_message() {
        assert_eq!(vibration(2 as Handle, 0x1234, 1, 1_000_000), [14, b'B', b'X', b'R', b'1', 1, 0x34, 0x12, 1, 0, 255, 255]);
    }
}
