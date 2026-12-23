//! One controller place: a small file the app writes and everybody reads straight from memory.
//! The format is Bannerlator's Direct controller (BANNERIN, format 1): four copies of the state,
//! each guarded by a sequence number, and the number of the newest one.

use std::fs::File;
use std::os::fd::AsRawFd;
use std::sync::atomic::{AtomicU32, Ordering::*};

const SIZE: usize = 4096;
const PUBLISHED: usize = 0x44;
const RETIRED: usize = 0x30;
const COPIES: usize = 0x100;

/// A, B, X, Y, L1, R1, Select, Start, Guide, left stick, right stick.
pub const BUTTONS: usize = 11;
/// Left X and Y, right X and Y (-32768 to 32767), triggers (0 to 255), cross X and Y (-1 to 1).
pub const AXES: usize = 8;

#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub struct State {
    pub connected: bool,
    /// How often each button changed; odd means pressed.
    pub changes: [u32; BUTTONS],
    pub axes: [i32; AXES],
}

pub struct Place {
    path: String,
    at: *const u8,
}

unsafe impl Send for Place {}

impl Place {
    pub fn new(path: &str) -> Place { Place { path: path.into(), at: std::ptr::null() } }

    fn word(&self, offset: usize) -> &AtomicU32 { unsafe { &*(self.at.add(offset) as *const AtomicU32) } }

    fn close(&mut self) {
        if !self.at.is_null() { unsafe { libc::munmap(self.at as *mut _, SIZE) }; self.at = std::ptr::null(); }
    }

    fn open(&mut self) -> bool {
        let Ok(f) = File::open(&self.path) else { return false };
        if f.metadata().map_or(true, |m| m.len() < SIZE as u64) { return false; }
        let p = unsafe { libc::mmap(std::ptr::null_mut(), SIZE, libc::PROT_READ, libc::MAP_SHARED, f.as_raw_fd(), 0) };
        if p == libc::MAP_FAILED { return false; }
        self.at = p as *const u8;
        let magic = [self.word(0).load(Acquire).to_le_bytes(), self.word(4).load(Relaxed).to_le_bytes()].concat();
        if magic != b"BANNERIN" || self.word(8).load(Relaxed) != 1 { self.close(); return false; }
        true
    }

    /// The newest state; unplugged when there is no usable file.
    pub fn read(&mut self) -> State {
        if !self.at.is_null() && self.word(RETIRED).load(Acquire) != 0 { self.close(); }
        if self.at.is_null() && !self.open() { return State::default(); }
        for _ in 0..64 {
            let newest = self.word(PUBLISHED).load(Acquire);
            let copy = COPIES + (newest as usize % 4) * 128;
            let before = self.word(copy).load(Acquire);
            if before & 1 == 1 { std::hint::spin_loop(); continue; }
            let mut w = [0u32; 23];
            for (i, w) in w.iter_mut().enumerate() { *w = self.word(copy + 4 + 4 * i).load(Acquire); }
            if self.word(copy).load(Relaxed) != before || w[0] != newest { std::hint::spin_loop(); continue; }
            let mut s = State { connected: w[1] & 1 != 0, ..Default::default() };
            s.changes.copy_from_slice(&w[4..15]);
            for (a, w) in s.axes.iter_mut().zip(&w[15..]) { *a = *w as i32; }
            return s;
        }
        State::default()
    }
}

impl Drop for Place { fn drop(&mut self) { self.close(); } }

/// "0=/path/pad0;1=/path/pad1", as the app hands it to the game.
pub fn places(text: &str) -> Vec<(i32, Place)> {
    text.split(';').filter_map(|p| { let (n, path) = p.split_once('=')?; Some((n.trim().parse().ok()?, Place::new(path))) }).collect()
}
