//! Ubisoft's own files that a game loads from Ubisoft Connect's folder. They are taken one by one out of
//! the installer on Ubisoft's server, which is 263 MB large; these are 9 MB of it.

use super::super::{http, says, Res, Task};
use std::fs;
use std::io::Read;
use std::path::Path;

const INSTALLER: &str = "https://static3.cdn.ubi.com/orbit/launcher_installer/UbisoftConnectInstaller.exe";
pub const FILES: [&str; 16] = ["uplay_r1.dll", "uplay_r164.dll", "uplay_aux_r1.dll", "uplay_aux_r164.dll", "uplay_r2.dll", "uplay_r264.dll", "ubiorbitapi_r2.dll", "ubiorbitapi_r264.dll", "UbisoftGameLauncher.exe", "UbisoftGameLauncher64.exe",
    "discord-rpc.x86.dll", "discord-rpc.x64.dll", "steam_api.dll", "steam_api64.dll", "overlay.dll", "overlay64.dll"];

fn other() -> super::Wrong { says("Ubisoft's files have changed. This needs a newer version of this app") }
fn int(b: &[u8], at: usize) -> Option<u32> { b.get(at..at + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]])) }
fn inflate(b: &[u8], limit: u64) -> Option<Vec<u8>> { let mut out = vec![]; flate2::read::DeflateDecoder::new(b).take(limit).read_to_end(&mut out).ok()?; Some(out) }

/// Where in an NSIS installer the files lie: name and place of its length. `head` is its beginning.
fn list(head: &[u8]) -> Option<Vec<(String, u64)>> {
    let at = head.windows(16).position(|w| w == b"\xEF\xBE\xAD\xDENullsoftInst")? + 24;
    // The top bit says that it is packed.
    let n = int(head, at)?;
    if n >> 31 == 0 { return None; }
    let n = (n & 0x7fff_ffff) as usize;
    let h = inflate(head.get(at + 4..at + 4 + n)?, 64 << 20)?;
    let data = (at + 4 + n) as u64;
    // Eight tables with place and count; the third holds the steps, the fourth the texts.
    let (steps, count, texts) = (int(&h, 20)? as usize, int(&h, 24)? as usize, int(&h, 28)? as usize);
    let text = |n: usize| -> Option<String> { let b = h.get(texts.checked_add(n.checked_mul(2)?)?..)?; char::decode_utf16(b.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).take_while(|&c| c != 0).take(260)).collect::<Result<_, _>>().ok() };
    // Step 20 unpacks a file: its name is the second value, its place the third.
    Some((0..count).filter_map(|i| { let s = steps + 28 * i; (int(&h, s)? == 20).then_some(())?; Some((text(int(&h, s + 8)? as usize)?, data + int(&h, s + 12)? as u64)) }).collect())
}

fn piece(url: &str, from: u64, bytes: u64) -> Res<Vec<u8>> {
    let r = http::send(http::client().get(url).header("Range", format!("bytes={from}-{}", from + bytes - 1)))?.map_err(|r| http::refusal(&r))?;
    // Without this answer it would be the whole installer.
    if r.status().as_u16() != 206 { return Err(other()); }
    Ok(r.bytes().map_err(|_| says("The connection broke off"))?.to_vec())
}

/// Puts the files into `dir` once.
pub fn get(dir: &Path, task: &dyn Task) -> Res<()> { get_from(INSTALLER, dir, task) }

fn get_from(url: &str, dir: &Path, task: &dyn Task) -> Res<()> {
    if FILES.iter().all(|f| dir.join(f).is_file()) { return Ok(()); }
    task.says(Some("Ubisoft's files"));
    let head = piece(url, 0, 1 << 20)?;
    let all = list(&head).ok_or_else(other)?;
    fs::create_dir_all(dir)?;
    for (i, f) in FILES.iter().enumerate() {
        task.check()?;
        task.at(i as u64, FILES.len() as u64);
        if dir.join(f).is_file() { continue; }
        let at = all.iter().find(|(n, _)| n == f).ok_or_else(other)?.1;
        // Most are smaller than this, so that one question is enough.
        let mut b = piece(url, at, 1 << 20)?;
        let n = int(&b, 0).ok_or_else(other)?;
        let packed = n >> 31 == 1;
        let n = (n & 0x7fff_ffff) as usize;
        if n > 32 << 20 { return Err(other()); }
        if b.len() < 4 + n { b.extend(piece(url, at + b.len() as u64, (4 + n - b.len()) as u64)?); }
        let b = b.get(4..4 + n).ok_or_else(other)?;
        let b = if packed { inflate(b, 64 << 20).ok_or_else(other)? } else { b.to_vec() };
        if !b.starts_with(b"MZ") { return Err(other()); }
        let part = dir.join(format!("{f}.part"));
        fs::write(&part, b)?;
        fs::rename(part, dir.join(f))?;
    }
    task.at(1, 1);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    struct Quiet(std::sync::atomic::AtomicBool);
    impl Task for Quiet { fn stop(&self) -> &std::sync::atomic::AtomicBool { &self.0 } fn at(&self, _: u64, _: u64) {} }

    /// From Ubisoft's server: UBI=folder with the same files from 7z cargo test --lib ubisoft::runtime -- --ignored
    #[test] #[ignore]
    fn the_files_are_the_installers() {
        let dir = std::env::temp_dir().join(format!("ubi-{}", std::process::id()));
        get(&dir, &Quiet(Default::default())).unwrap();
        for f in FILES { assert!(fs::read(dir.join(f)).unwrap() == fs::read(Path::new(&std::env::var("UBI").unwrap()).join(f)).unwrap(), "{f}"); }
        fs::remove_dir_all(dir).unwrap();
    }
    #[test]
    fn other_files_are_refused() { assert!(list(b"MZ something else").is_none()); assert!(list(&[b"\xEF\xBE\xAD\xDENullsoftInst".as_slice(), &[0; 40]].concat()).is_none()); }
}
