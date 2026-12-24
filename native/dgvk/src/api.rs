//! Which Windows graphics interface a game draws with. DXVK, vkd3d and Zink say who they are; the
//! rest is read from the Windows libraries the game has loaded. The way to find them is
//! Bannerlator's (banner-gfx-layer).

use ash::vk;
use std::ffi::CStr;
use std::io::{BufRead, BufReader};
use std::os::unix::fs::FileExt;

// The numbers the app knows them by.
pub const VULKAN: i32 = 0;
pub const OPENGL: i32 = 1;
pub const D3D12: i32 = 12;
/// DXVK before 2.4 does not say which one.
pub const D3D: i32 = 2;
/// Wine's own DirectX on OpenGL: these plus the version.
pub const WINE: i32 = 100;
const DDRAW: i32 = 7;

/// What draws through a Vulkan instance, by what it says about itself.
pub fn of(app: &vk::ApplicationInfo) -> i32 {
    if app.p_engine_name.is_null() { return VULKAN; }
    // SAFETY: a name the program gave.
    match unsafe { CStr::from_ptr(app.p_engine_name) }.to_bytes() {
        b"mesa zink" => OPENGL,
        b"DXVK" => {
            let v = (vk::api_version_major(app.engine_version), vk::api_version_minor(app.engine_version));
            // From 2.4 on the lowest bit stands for its DirectX 9 part.
            if v < (2, 4) { D3D } else if app.application_version & 1 != 0 { 9 } else { 11 }
        }
        n if n.starts_with(b"DXVK") => D3D,
        n if n.starts_with(b"vkd3d") => D3D12,
        _ => VULKAN,
    }
}

#[derive(Default, Debug, PartialEq, Eq, Clone, Copy)]
struct Loaded { wined3d: bool, ddraw: bool, /** DXVK's libraries. */ d8: bool, d9: bool, d10: bool, d11: bool, /** The same names, but Wine's own. */ wine: [bool; 4], /** The program itself names DirectX 11. */ program11: bool }

impl Loaded {
    fn library(&mut self, name: &str, wines: bool) {
        let n = match name.to_ascii_lowercase().as_str() {
            "wined3d.dll" => { self.wined3d = true; return }
            "ddraw.dll" => { self.ddraw = true; return }
            "d3d8.dll" => 0,
            "d3d9.dll" => 1,
            "d3d10core.dll" => 2,
            "d3d11.dll" => 3,
            _ => return,
        };
        if wines { self.wine[n] = true } else { *[&mut self.d8, &mut self.d9, &mut self.d10, &mut self.d11][n] = true }
    }
}

/// [`of`] made exact by the loaded libraries, and by `ten`: whether DirectX 10 is what is
/// making the device, where that can be seen. Some games load 10 beside the 11 they draw with.
fn refine(base: i32, l: Loaded, ten: Option<bool>) -> i32 {
    match base {
        // DXVK's DirectX 8 draws through its DirectX 9, its 10 through its 11.
        9 if l.d8 => 8,
        // D7VK is made from it.
        9 if l.ddraw && !l.d9 => DDRAW,
        11 if l.d10 && ten.unwrap_or(!l.program11) => 10,
        D3D => if l.d11 || l.d10 { refine(11, l, ten) } else if l.d9 || l.d8 { refine(9, l, ten) } else { D3D },
        OPENGL if l.wined3d => {
            // The newest first: 10 brings 11 along, 8 may bring 9.
            match l.wine { [_, _, true, _] => WINE + 10, [_, _, _, true] => WINE + 11, [true, ..] => WINE + 8, [_, true, ..] => WINE + 9, _ if l.ddraw => WINE + DDRAW, _ => OPENGL }
        }
        _ => base,
    }
}

/// Reads an image of a Windows file in memory. Parts that cannot be read count as missing.
struct Image<F: Fn(u64, &mut [u8]) -> bool> { read: F, base: u64 }

impl<F: Fn(u64, &mut [u8]) -> bool> Image<F> {
    fn bytes<const N: usize>(&self, at: u64) -> Option<[u8; N]> { let mut b = [0; N]; (self.read)(self.base + at, &mut b).then_some(b) }
    fn u32(&self, at: u64) -> Option<u32> { self.bytes(at).map(u32::from_le_bytes) }
    fn u16(&self, at: u64) -> Option<u16> { self.bytes(at).map(u16::from_le_bytes) }
    /// A name at an address inside the image; one near the end of what can be read may be cut.
    fn name(&self, at: u32) -> Option<String> {
        if at == 0 || at > 0x1000_0000 { return None; }
        let b: [u8; 24] = self.bytes(at as u64)?;
        Some(String::from_utf8_lossy(&b[..b.iter().position(|&c| c == 0).unwrap_or(24)]).into_owned())
    }

    fn size(&self) -> Option<u32> { self.u32(self.u32(0x3c)? as u64 + 24 + 56) }

    fn look(&self, l: &mut Loaded) -> Option<()> {
        if &self.bytes::<2>(0)? != b"MZ" { return None; }
        let head = self.u32(0x3c)? as u64;
        if !(64..=0x1000).contains(&head) || &self.bytes::<4>(head)? != b"PE\0\0" { return None; }
        let library = self.u16(head + 22)? & 0x2000 != 0;
        let tables = head + 24 + match self.u16(head + 24)? { 0x20b => 112, 0x10b => 96, _ => return None };
        if library {
            let exports = self.u32(tables)?;
            // Wine marks what it brought itself.
            let wines = self.bytes::<12>(0x40).is_some_and(|b| &b == b"Wine builtin");
            if exports != 0 { l.library(&self.name(self.u32(exports as u64 + 12)?)?, wines); }
        } else {
            let imports = self.u32(tables + 8)?;
            if imports == 0 { return None; }
            for i in 0..200 {
                let at = self.u32(imports as u64 + i * 20 + 12)?;
                if at == 0 { break; }
                if self.name(at)?.eq_ignore_ascii_case("d3d11.dll") { l.program11 = true; }
            }
        }
        Some(())
    }
}

/// Wine keeps Windows libraries in memory that has no name, so each piece is looked at. Takes a few
/// milliseconds; done once for each device.
/// Also gives where DirectX 10's library lies.
fn loaded() -> (Loaded, std::ops::Range<u64>) {
    let mut l = Loaded::default();
    let mut ten = 0..0;
    let (Ok(maps), Ok(memory)) = (std::fs::File::open("/proc/self/maps"), std::fs::File::open("/proc/self/mem")) else { return (l, ten) };
    for line in BufReader::new(maps).lines().map_while(Result::ok) {
        let mut parts = line.split_ascii_whitespace();
        let (Some(range), Some(rights)) = (parts.next(), parts.next()) else { continue };
        let path = parts.nth(3).unwrap_or("");
        if !rights.starts_with('r') { continue; }
        if path.starts_with('/') { l.library(line.rsplit('/').next().unwrap_or(""), path.contains("/lib/wine/")); continue; }
        if !path.is_empty() && !path.starts_with("[anon:") { continue; }
        let Some(base) = range.split('-').next().and_then(|b| u64::from_str_radix(b, 16).ok()) else { continue };
        Image { read: |at, b: &mut [u8]| memory.read_exact_at(b, at).is_ok(), base }.look(&mut l);
        if l.d10 && ten.is_empty() { let size = Image { read: |at, b: &mut [u8]| memory.read_exact_at(b, at).is_ok(), base }.size().unwrap_or(0); ten = base..base + size as u64; }
    }
    (l, ten)
}

/// The exact interface behind an instance that says it is `base`.
pub fn exact(base: i32) -> i32 {
    if !matches!(base, 9 | 11 | D3D | OPENGL) { return base; }
    let (l, ten) = loaded();
    let ten = if l.d10 && matches!(base, 11 | D3D) { callers().map(|words| words.iter().any(|w| ten.contains(w))) } else { None };
    refine(base, l, ten)
}

/// The Windows side's stack of this thread, from where it called on us upwards: every function on
/// the way is there with its way back. None where it cannot be found, as in 32-bit programs.
fn callers() -> Option<Vec<u64>> {
    // SAFETY: Wine's own function; without Wine it is not there.
    let teb = unsafe {
        let wine = libc::dlopen(c"ntdll.so".as_ptr(), libc::RTLD_NOW | libc::RTLD_NOLOAD);
        if wine.is_null() { return None; }
        let f = libc::dlsym(wine, c"NtCurrentTeb".as_ptr());
        if f.is_null() { return None; }
        std::mem::transmute::<*mut libc::c_void, extern "C" fn() -> u64>(f)()
    };
    let memory = std::fs::File::open("/proc/self/mem").ok()?;
    let word = |at: u64| { let mut b = [0u8; 8]; memory.read_exact_at(&mut b, at).ok().map(|_| u64::from_le_bytes(b)) };
    let (top, bottom) = (word(teb + 8)?, word(teb + 16)?);
    // Wine keeps the registers of a call in a frame; 0x378 and 0xf8 are its places for the frame and the stack in it.
    let at = word(word(teb + 0x378)? + 0xf8)?;
    if at % 8 != 0 || !(bottom..top).contains(&at) { return None; }
    let mut b = vec![0u8; (top - at).min(1 << 17) as usize];
    memory.read_exact_at(&mut b, at).ok()?;
    Some(b.chunks_exact(8).map(|c| u64::from_le_bytes(c.try_into().unwrap())).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn who_draws() {
        let app = |engine: &'static CStr, version, own| of(&vk::ApplicationInfo::default().engine_name(engine).engine_version(version).application_version(own));
        let new = vk::make_api_version(0, 2, 4, 1);
        assert_eq!([app(c"DXVK", new, 0), app(c"DXVK", new, 1), app(c"DXVK", vk::make_api_version(0, 1, 11, 0), 1)], [11, 9, D3D]);
        assert_eq!([app(c"mesa zink", 0, 0), app(c"vkd3d", 0, 0), app(c"idTech", 0, 0)], [OPENGL, D3D12, VULKAN]);
    }

    #[test]
    fn libraries_make_it_exact() {
        let l = |names: &[&str]| { let mut l = Loaded::default(); for n in names { l.library(n.trim_start_matches('~'), n.starts_with('~')); } l };
        let plain = |base, l| refine(base, l, None);
        assert_eq!(plain(9, l(&["d3d9.dll"])), 9);
        assert_eq!(plain(9, l(&["D3D8.dll", "d3d9.dll"])), 8);
        assert_eq!([plain(9, l(&["ddraw.dll"])), plain(9, l(&["ddraw.dll", "d3d9.dll"]))], [7, 9]);
        assert_eq!(plain(11, l(&["d3d11.dll"])), 11);
        assert_eq!(plain(11, l(&["~d3d10.dll", "d3d10core.dll", "d3d11.dll"])), 10);
        assert_eq!(plain(11, Loaded { program11: true, ..l(&["d3d10core.dll", "d3d11.dll"]) }), 11);
        assert_eq!(refine(11, l(&["d3d10core.dll", "d3d11.dll"]), Some(false)), 11);
        assert_eq!(plain(D3D, l(&["d3d8.dll", "d3d9.dll"])), 8);
        assert_eq!(plain(OPENGL, l(&["ddraw.dll"])), OPENGL);
        let l = |own: [bool; 4], dxvk| Loaded { wined3d: true, ddraw: true, d9: dxvk, d11: dxvk, wine: own, ..Default::default() };
        assert_eq!(plain(OPENGL, l([false; 4], true)), WINE + 7, "DXVK's libraries beside it do not count");
        assert_eq!(plain(OPENGL, l([false, true, false, false], false)), WINE + 9);
        assert_eq!(plain(OPENGL, l([false, false, true, true], false)), WINE + 10);
    }

    /// A Windows file as small as it can be: head, one table, names.
    fn file(library: bool, table: impl Fn(&mut Vec<u8>)) -> Vec<u8> {
        let mut f = vec![0u8; 0x400];
        f[..2].copy_from_slice(b"MZ");
        f[0x3c] = 0x80;
        f[0x80..0x84].copy_from_slice(b"PE\0\0");
        f[0x80 + 23] = if library { 0x20 } else { 0 };
        f[0x98..0x9a].copy_from_slice(&0x20bu16.to_le_bytes());
        table(&mut f);
        f
    }

    #[test]
    fn names_are_read_from_memory() {
        let put = |f: &mut Vec<u8>, at: usize, v: u32| f[at..at + 4].copy_from_slice(&v.to_le_bytes());
        let tables = 0x98 + 112;
        let look = |f: Vec<u8>| { let mut l = Loaded::default(); Image { read: |at, b: &mut [u8]| f.get(at as usize..at as usize + b.len()).map(|s| b.copy_from_slice(s)).is_some(), base: 0 }.look(&mut l); l };
        let d9 = look(file(true, |f| { put(f, tables, 0x200); put(f, 0x20c, 0x300); f[0x300..0x308].copy_from_slice(b"d3d9.dll"); }));
        assert!(d9.d9 && !d9.program11);
        let exe = look(file(false, |f| { put(f, tables + 8, 0x200); put(f, 0x20c, 0x300); put(f, 0x220, 0x320); f[0x300..0x308].copy_from_slice(b"user.dll"); f[0x320..0x329].copy_from_slice(b"D3D11.dll"); }));
        assert!(exe.program11 && !exe.d11);
        assert_eq!(look(vec![0; 64]), Loaded::default());
        assert_eq!(look(b"MZ".to_vec()), Loaded::default());
    }

    #[test]
    fn our_own_process_can_be_looked_through() { assert_eq!(loaded().0, Loaded::default()); }
}
