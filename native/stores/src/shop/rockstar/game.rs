//! What a game says about itself to Rockstar's launcher: title.rgl.

use aes::cipher::{block_padding::NoPadding, BlockDecryptMut, KeyIvInit};
use serde_json::Value;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, PartialEq)]
pub struct Game { /// Rockstar's short name ("gta5") and number.
    pub id: String, pub number: u32, /// Which of Rockstar's platforms it is made for: a pass for another one is good for nothing.
    pub platform: u32, /// The program itself, not the one that calls the launcher.
    pub exe: PathBuf, /// Below SOFTWARE\.
    pub key: String, pub folder: PathBuf }

fn text(b: &[u8]) -> Option<Value> {
    let n = |at: usize| b.get(at..at + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize);
    if b.len() < 112 || b.len() > 1 << 20 || !b.starts_with(b"RGLM") || n(4)? != 1 || n(8)? != b.len() - 80 { return None; }
    // Not a secret: the key is all zeros.
    let mut data = b[96..].to_vec();
    let clear = cbc::Decryptor::<aes::Aes256>::new(&[0u8; 32].into(), b[80..96].into()).decrypt_padded_mut::<NoPadding>(&mut data).ok()?;
    let end = clear.iter().rposition(|&c| c == b'}')? + 1;
    serde_json::from_str(std::str::from_utf8(&clear[..end]).ok()?.trim_start_matches('\u{feff}')).ok()
}

/// The numbers of these names, as Rockstar's own part (socialclub.dll) has them: the second is for games that are on
/// the PC twice, such as GTA V Enhanced beside the older GTA V.
fn platform(name: &str) -> u32 { if name.eq_ignore_ascii_case("pcrosalt") { 22 } else { 8 } }

fn read(file: &Path) -> Option<Game> {
    let v = text(&fs::read(file).ok()?)?;
    let folder = file.parent()?.to_path_buf();
    let id = v["titleId"].as_str().filter(|i| !i.is_empty() && i.len() < 65 && i.starts_with(|c: char| c.is_ascii_lowercase()) && i.bytes().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == b'_'))?.to_string();
    let number = v["rosTitleId"].as_u64().or_else(|| v["rosTitleId"].as_str()?.parse().ok()).filter(|n| (1..=65535).contains(n))? as u32;
    let exe = super::super::find(&folder, v["principalFileName"].as_str().filter(|e| !e.is_empty() && !e.contains(':') && !e.contains(".."))?)?;
    Some(Game { id, number, platform: platform(v["rosPlatform"].as_str().unwrap_or_default()), exe, key: v["installFolderRegKey"].as_str().unwrap_or_default().replace('/', "\\"), folder })
}

/// Looks beside `exe` and in the folders above it, as far as `root`.
pub fn look(root: &Path, exe: &Path) -> Option<Game> {
    let mut at = exe.parent()?;
    loop {
        if let Some(g) = super::super::find(at, "title.rgl").and_then(|f| read(&f)) { return Some(g); }
        if at == root || !at.starts_with(root) { return None; }
        at = at.parent()?;
    }
}

#[cfg(test)]
pub fn seal(v: &Value) -> Vec<u8> {
    use aes::cipher::BlockEncryptMut;
    let mut data = v.to_string().into_bytes();
    let n = data.len();
    data.resize(n + 16 - n % 16, 0);
    let all = data.len();
    let body = cbc::Encryptor::<aes::Aes256>::new(&[0u8; 32].into(), &[7u8; 16].into()).encrypt_padded_mut::<NoPadding>(&mut data, all).unwrap().to_vec();
    let mut b = b"RGLM".to_vec();
    b.extend(1u32.to_le_bytes());
    b.extend(((body.len() + 16) as u32).to_le_bytes());
    b.resize(80, 1);
    b.extend([7u8; 16]);
    b.extend(body);
    b
}
