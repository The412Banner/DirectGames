//! The picture of everything that is not a game: Wine's ordinary windows, drawn over the game with
//! holes where a game shows through. Pure drawing, no Android parts.

use std::collections::HashMap;
use std::sync::Arc;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Area { pub x: i32, pub y: i32, pub w: i32, pub h: i32 }

/// Where a window of this size belongs so that all of it can be seen; when it is too large, at least
/// its title bar. None: it is well where it is.
pub fn inside(a: Area, w: i32, h: i32) -> Option<(i32, i32)> {
    let to = |at: i32, size: i32, room: i32| at.min(room - size).max(0);
    Some((to(a.x, a.w, w), to(a.y, a.h, h))).filter(|&p| p != (a.x, a.y))
}

impl Area {
    pub fn from(v: &[i32]) -> Self { Area { x: v[0], y: v[1], w: v[2].max(0), h: v[3].max(0) } }
    /// The point inside that is nearest to `x`, `y`.
    pub fn nearest(self, x: i32, y: i32) -> (i32, i32) { (x.clamp(self.x, self.x + self.w.max(1) - 1), y.clamp(self.y, self.y + self.h.max(1) - 1)) }
    fn cut(self, w: i32, h: i32) -> Option<Area> {
        let (x, y) = (self.x.max(0), self.y.max(0));
        let (r, b) = (self.x.saturating_add(self.w).min(w), self.y.saturating_add(self.h).min(h));
        (r > x && b > y).then_some(Area { x, y, w: r - x, h: b - y })
    }
}

/// Pixels a Wine process shares with us, 32 bits each: blue, green, red, alpha.
pub struct Pixels { map: *const u32, pub w: i32, pub h: i32 }
// SAFETY: shared read-only memory.
unsafe impl Send for Pixels {}
unsafe impl Sync for Pixels {}

impl Pixels {
    pub fn open(fd: &std::os::fd::OwnedFd, w: i32, h: i32) -> Option<Self> {
        use std::os::fd::AsRawFd;
        if !(1..=16384).contains(&w) || !(1..=16384).contains(&h) { return None; }
        let size = w as usize * h as usize * 4;
        // SAFETY: the file is checked to be large enough before it is mapped.
        unsafe {
            let mut st: libc::stat = std::mem::zeroed();
            if libc::fstat(fd.as_raw_fd(), &mut st) != 0 || (st.st_size as usize) < size { return None; }
            let p = libc::mmap(std::ptr::null_mut(), size, libc::PROT_READ, libc::MAP_SHARED, fd.as_raw_fd(), 0);
            (p != libc::MAP_FAILED).then_some(Pixels { map: p as *const u32, w, h })
        }
    }

    pub fn row(&self, y: i32) -> &[u32] {
        debug_assert!((0..self.h).contains(&y));
        // SAFETY: inside the mapping; 32-bit values from another process may change but stay valid.
        unsafe { std::slice::from_raw_parts(self.map.add(y as usize * self.w as usize), self.w as usize) }
    }
}

impl Drop for Pixels {
    // SAFETY: our own mapping.
    fn drop(&mut self) { unsafe { libc::munmap(self.map as *mut _, self.w as usize * self.h as usize * 4) }; }
}

#[derive(Clone)]
pub struct WindowInfo { pub area: Area, pub visible: bool, /** Its edges can be pulled. */ pub pulls: bool, /** It has been looked at once whether it opened on the desktop. */ pub settled: bool, pub pixels: Option<Arc<Pixels>>, pub alpha: u32, pub blend: bool }

impl Default for WindowInfo {
    fn default() -> Self { WindowInfo { area: Area::default(), visible: false, pulls: false, settled: false, pixels: None, alpha: 255, blend: false } }
}

/// A game's place inside a window.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Game { pub area: Area, pub visible: bool, pub top: i32 }

#[derive(Clone, Default)]
pub struct Desktop {
    pub w: i32,
    pub h: i32,
    pub windows: HashMap<i32, WindowInfo>,
    pub games: HashMap<i32, Game>,
    /// Topmost first.
    pub order: Vec<i32>,
}

/// Swaps red and blue: Wine has blue first, the display buffer red first.
fn swap(p: u32) -> u32 { (p & 0xff00_ff00) | (p & 0xff) << 16 | (p >> 16 & 0xff) }

/// All four parts of a pixel times a / 255.
fn scale(p: u32, a: u32) -> u32 {
    let a = a + (a >> 7); // 0-255 to 0-256, so that a shift can stand for the division
    let low = (p & 0x00ff_00ff) * a + 0x0080_0080 >> 8 & 0x00ff_00ff;
    let high = (p >> 8 & 0x00ff_00ff) * a + 0x0080_0080 & 0xff00_ff00;
    high | low
}

/// How far beside a window its edge can still be taken, and how thick the edge itself is.
const REACH: i32 = 16;
const EDGE: i32 = 4;

impl Desktop {
    /// The point on a window's edge that is meant by a press at `x`, `y` just beside it: Windows'
    /// edges are far too thin for a finger. None: the press is meant as it is.
    pub fn grip(&self, x: i32, y: i32) -> Option<(i32, i32)> {
        for id in &self.order {
            let Some(w) = self.windows.get(id).filter(|w| w.visible) else { continue };
            let a = w.area;
            let (r, b) = (a.x + a.w, a.y + a.h);
            let inside = x >= a.x && x < r && y >= a.y && y < b;
            if !w.pulls || a.w < 3 * REACH || a.h < 3 * REACH { if inside { return None } else { continue } }
            if x < a.x - REACH || x >= r + REACH || y < a.y - REACH || y >= b + REACH { continue; }
            if x >= a.x + EDGE && x < r - EDGE && y >= a.y + EDGE && y < b - EDGE { return None; }
            // Near a corner both edges are meant.
            let to = |v: i32, from: i32, end: i32, off: bool| {
                let near = if off { REACH } else { EDGE };
                if v < from + near { from + 1 } else if v >= end - near { end - 2 } else { v }
            };
            let (off_x, off_y) = (x < a.x || x >= r, y < a.y || y >= b);
            return Some((to(x, a.x, r, off_y), to(y, a.y, b, off_x)));
        }
        None
    }

    /// Draws all windows. Returns false when nothing but holes came out, so no layer is needed.
    pub fn draw(&self, out: &mut [u32], stride: usize, live: impl Fn(i32) -> bool) -> bool {
        for row in out.chunks_mut(stride).take(self.h as usize) { row[..self.w as usize].fill(0); }
        for id in self.order.iter().rev() {
            let Some(win) = self.windows.get(id).filter(|w| w.visible) else { continue };
            if let (Some(p), Some(a)) = (&win.pixels, win.area.cut(self.w, self.h)) {
                let (sx, sy) = (a.x - win.area.x, a.y - win.area.y);
                let (w, h) = (a.w.min(p.w - sx), a.h.min(p.h - sy));
                for y in 0..h {
                    let src = &p.row(sy + y)[sx as usize..(sx + w.max(0)) as usize];
                    let at = (a.y + y) as usize * stride + a.x as usize;
                    let dst = &mut out[at..at + src.len()];
                    if win.blend || win.alpha < 255 {
                        for (d, &s) in dst.iter_mut().zip(src) {
                            let s = scale(swap(s), win.alpha);
                            *d = s.wrapping_add(scale(*d, 255 - (s >> 24)));
                        }
                    } else {
                        // Shaped windows mark their missing parts with alpha 0.
                        for (d, &s) in dst.iter_mut().zip(src) { if s >> 24 != 0 { *d = swap(s) } }
                    }
                }
            }
            for (hwnd, g) in &self.games {
                if g.top != *id || !g.visible || !live(*hwnd) { continue; }
                if let Some(a) = g.area.cut(self.w, self.h) {
                    for y in a.y..a.y + a.h {
                        let at = y as usize * stride + a.x as usize;
                        out[at..at + a.w as usize].fill(0);
                    }
                }
            }
        }
        out.chunks(stride).take(self.h as usize).any(|r| r[..self.w as usize].iter().any(|&p| p != 0))
    }
}

/// How a picture lies in its buffer. A phone's display stands upright; a picture for a phone held
/// sideways must be turned on its way there. The display does that with what the graphics chip draws,
/// but not with what we draw here: that would keep the graphics chip busy at every refresh, and the
/// game would have to wait. So ours is drawn turned already.
#[derive(Clone, Copy, Default, PartialEq, Eq, Debug)]
pub enum Turn { #[default] No, Right, Left }

impl Turn {
    /// From the quarters the picture is turned by to appear upright (Android's Display.getRotation).
    pub fn from_quarters(n: i32) -> Self { match n { 1 => Turn::Right, 3 => Turn::Left, _ => Turn::No } }
    /// What Android is to do with the buffer so that the picture is upright again (7 = a quarter to
    /// the left, 4 = to the right).
    pub fn undo(self) -> i32 { match self { Turn::No => 0, Turn::Right => 7, Turn::Left => 4 } }
    /// The size of the buffer for a picture of this size, and the other way round.
    pub fn size(self, (w, h): (i32, i32)) -> (i32, i32) { if self == Turn::No { (w, h) } else { (h, w) } }

    /// Puts a picture of `w` points a row into a buffer of `stride` points a row.
    pub fn put(self, from: &[u32], w: usize, to: &mut [u32], stride: usize) {
        let h = from.len() / w.max(1);
        if self == Turn::No {
            for (t, f) in to.chunks_mut(stride).zip(from.chunks_exact(w)) { t[..w].copy_from_slice(f); }
            return;
        }
        // Eight columns at a time, so that each row is fetched from memory once for all of them.
        let mut rows = vec![0u32; 8 * h];
        for x in (0..w).step_by(8) {
            let n = (w - x).min(8);
            for (y, f) in from.chunks_exact(w).enumerate() {
                for (i, &p) in f[x..x + n].iter().enumerate() { rows[i * h + if self == Turn::Right { h - 1 - y } else { y }] = p; }
            }
            for i in 0..n {
                let row = if self == Turn::Right { x + i } else { w - 1 - x - i };
                to[row * stride..][..h].copy_from_slice(&rows[i * h..][..h]);
            }
        }
    }
}

/// How the picture sits on the display: whole with its proportions kept, stretched over all of it,
/// or filling it with the edges cut off.
#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub enum Shape { #[default] Whole, Stretched, Filling }

/// Where the desktop lands on the display, centred.
pub fn fit(desktop: (i32, i32), display: (i32, i32), shape: Shape) -> Area {
    let (dw, dh, w, h) = (desktop.0.max(1) as i64, desktop.1.max(1) as i64, display.0 as i64, display.1 as i64);
    let (fw, fh) = if shape == Shape::Stretched { (w, h) } else if (w * dh <= h * dw) == (shape == Shape::Whole) { (w, w * dh / dw) } else { (h * dw / dh, h) };
    Area { x: ((w - fw) / 2) as i32, y: ((h - fh) / 2) as i32, w: fw as i32, h: fh as i32 }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};

    fn pixels(w: i32, h: i32, colour: u32) -> Pixels {
        // SAFETY: a new file, filled through one write of the right size.
        unsafe {
            let fd = OwnedFd::from_raw_fd(libc::syscall(libc::SYS_memfd_create, c"t".as_ptr(), 0) as i32);
            let data = vec![colour; (w * h) as usize];
            assert_eq!(libc::write(fd.as_raw_fd(), data.as_ptr() as *const _, data.len() * 4) as usize, data.len() * 4);
            assert!(Pixels::open(&fd, w, h + 1).is_none(), "a file that is too small is refused");
            Pixels::open(&fd, w, h).unwrap()
        }
    }

    fn desktop() -> Desktop {
        let mut d = Desktop { w: 8, h: 4, ..Default::default() };
        d.windows.insert(1, WindowInfo { area: Area { x: 0, y: 0, w: 8, h: 4 }, visible: true, pixels: Some(pixels(8, 4, 0xff11_2233).into()), ..Default::default() });
        d.windows.insert(2, WindowInfo { area: Area { x: 6, y: 2, w: 4, h: 4 }, visible: true, pixels: Some(pixels(4, 4, 0xffff_ffff).into()), ..Default::default() });
        d.order = vec![2, 1];
        d
    }

    #[test]
    fn pictures_are_turned() {
        // 1 2 3
        // 4 5 6
        let from = [1, 2, 3, 4, 5, 6];
        let run = |t: Turn| { let (w, h) = t.size((3, 2)); let mut to = vec![0; (w + 1) as usize * h as usize]; t.put(&from, 3, &mut to, w as usize + 1); to };
        assert_eq!(run(Turn::No), [1, 2, 3, 0, 4, 5, 6, 0]);
        assert_eq!(run(Turn::Right), [4, 1, 0, 5, 2, 0, 6, 3, 0]);
        assert_eq!(run(Turn::Left), [3, 6, 0, 2, 5, 0, 1, 4, 0]);
        // Wider than one step, and back again.
        let big: Vec<u32> = (0..19 * 11).collect();
        let (mut once, mut back) = (vec![0; big.len()], vec![0; big.len()]);
        Turn::Right.put(&big, 19, &mut once, 11);
        Turn::Left.put(&once, 11, &mut back, 19);
        assert_eq!(back, big);
        assert_eq!([0, 1, 2, 3].map(Turn::from_quarters), [Turn::No, Turn::Right, Turn::No, Turn::Left]);
    }

    #[test]
    fn windows_stack_and_are_cut_at_the_edge() {
        let mut out = vec![0; 40];
        assert!(desktop().draw(&mut out, 10, |_| true));
        assert_eq!(out[0], 0xff33_2211);
        assert_eq!(out[2 * 10 + 6], 0xffff_ffff);
        assert_eq!(out[2 * 10 + 8], 0, "outside the desktop stays untouched");
    }

    #[test]
    fn a_game_shows_through_only_below_windows_above_it() {
        let mut d = desktop();
        d.games.insert(7, Game { area: Area { x: 0, y: 0, w: 8, h: 4 }, visible: true, top: 1 });
        let mut out = vec![0; 40];
        assert!(d.draw(&mut out, 10, |_| true));
        assert_eq!((out[0], out[2 * 10 + 6]), (0, 0xffff_ffff));
        d.windows.get_mut(&2).unwrap().visible = false;
        assert!(!d.draw(&mut out, 10, |_| true), "a game alone needs no window layer");
        assert!(d.draw(&mut out, 10, |_| false), "before its first frame the window itself is shown");
    }

    #[test]
    fn half_clear_windows_mix() {
        let mut d = desktop();
        d.windows.get_mut(&2).unwrap().alpha = 128;
        let mut out = vec![0; 40];
        d.draw(&mut out, 10, |_| true);
        let p = out[2 * 10 + 6];
        assert_eq!(p >> 24, 0xff);
        assert!((0x80..0xa0).contains(&(p & 0xff)), "{p:x}");
    }

    #[test]
    fn windows_far_outside_do_no_harm() {
        let mut d = desktop();
        d.windows.get_mut(&2).unwrap().area = Area { x: i32::MAX - 1, y: -32000, w: 100, h: 100 };
        d.windows.get_mut(&1).unwrap().area.x = -4;
        let mut out = vec![0; 40];
        assert!(d.draw(&mut out, 10, |_| true));
        assert_eq!((out[3], out[4]), (0xff33_2211, 0));
    }

    #[test]
    fn an_edge_can_be_taken_beside_the_window() {
        let mut d = Desktop { w: 1280, h: 720, order: vec![2, 1], ..Default::default() };
        let w = |x, y, w, h, pulls| WindowInfo { area: Area { x, y, w, h }, visible: true, pulls, ..Default::default() };
        d.windows.insert(1, w(100, 100, 400, 300, true));
        assert_eq!(d.grip(510, 250), Some((498, 250)), "right edge");
        assert_eq!(d.grip(92, 250), Some((101, 250)), "left edge");
        assert_eq!(d.grip(300, 410), Some((300, 398)), "lower edge");
        assert_eq!(d.grip(510, 408), Some((498, 398)), "corner");
        assert_eq!(d.grip(510, 390), Some((498, 398)), "beside the corner");
        assert_eq!(d.grip(499, 250), Some((498, 250)), "on the edge itself");
        assert_eq!(d.grip(490, 250), None, "a scroll bar inside stays reachable");
        assert_eq!(d.grip(530, 250), None);
        d.windows.insert(2, w(505, 200, 300, 200, false));
        assert_eq!(d.grip(510, 250), None, "a window above has the press");
        d.windows.get_mut(&1).unwrap().pulls = false;
        assert_eq!(d.grip(92, 250), None);
    }

    #[test]
    fn windows_open_on_the_desktop() {
        let a = |x, y, w, h| Area { x, y, w, h };
        assert_eq!(inside(a(100, 100, 1180, 716), 1280, 720), Some((100, 4)));
        assert_eq!(inside(a(100, 100, 640, 480), 1280, 720), None);
        assert_eq!(inside(a(-20, 10, 1400, 900), 1280, 720), Some((0, 0)));
        assert_eq!(inside(a(0, 0, 1400, 900), 1280, 720), None);
    }

    #[test]
    fn the_desktop_keeps_its_shape() {
        assert_eq!(fit((1280, 720), (1920, 1080), Shape::Whole), Area { x: 0, y: 0, w: 1920, h: 1080 });
        assert_eq!(fit((1280, 720), (2688, 1216), Shape::Whole), Area { x: 263, y: 0, w: 2161, h: 1216 });
        assert_eq!(fit((1024, 768), (1080, 1920), Shape::Whole), Area { x: 0, y: 555, w: 1080, h: 810 });
        assert_eq!(fit((1024, 768), (1920, 1080), Shape::Stretched), Area { x: 0, y: 0, w: 1920, h: 1080 });
        assert_eq!(fit((1024, 768), (1920, 1080), Shape::Filling), Area { x: 0, y: -180, w: 1920, h: 1440 });
    }
}
