//! EA's licences are for one machine. Game and licence have to count the same things of it, so Windows
//! itself is asked once how it describes the phone, and a small program what an x86 program sees of the
//! processor.

use super::code::{hex, sha1};
use super::game::{windows, words};
use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};

const ASKED: [(&str, &str, &str); 7] = [
    ("board", "Win32_BaseBoard", "Manufacturer"), ("board_serial", "Win32_BaseBoard", "SerialNumber"), ("bios", "Win32_BIOS", "Manufacturer"), ("bios_serial", "Win32_BIOS", "SerialNumber"),
    ("installed", "Win32_OperatingSystem", "InstallDate"), ("system", "Win32_OperatingSystem", "SerialNumber"), ("graphics", "Win32_VideoController", "PNPDeviceID"),
];
const NEEDED: [&str; 10] = ["board", "bios", "installed", "system", "volume", "host", "vendor", "eax", "edx", "ecx"];

fn kept(prefix: &Path) -> PathBuf { prefix.join("ea-machine.json") }
fn place(prefix: &Path) -> PathBuf { prefix.join("ea-asked") }

/// What is known for `key` (Wine and translator); None: Windows has to be asked.
pub fn known(prefix: &Path, key: &str) -> Option<Value> {
    let v: Value = serde_json::from_slice(&std::fs::read(kept(prefix)).ok()?).ok()?;
    (v["key"] == key && NEEDED.iter().all(|n| v[n].as_str().is_some_and(|s| !s.is_empty()))).then_some(v)
}

/// Writes the questions; gives the file for cmd.exe.
pub fn questions(prefix: &Path) -> std::io::Result<PathBuf> {
    let d = place(prefix);
    std::fs::create_dir_all(&d)?;
    let at = |n: &str| windows(&d.join(n));
    let mut t = "@echo off\r\n".to_string();
    for (name, class, what) in ASKED { t += &format!("wmic path {class} get {what} > \"{}\"\r\n", at(name)); }
    t += &format!("vol C: > \"{}\"\r\nhostname > \"{}\"\r\n\"{}\" > \"{}\"\r\n", at("volume"), at("host"), at("cpu.exe"), at("cpu"));
    std::fs::write(d.join("cpu.exe"), processor())?;
    let ask = d.join("ask.bat");
    std::fs::write(&ask, t)?;
    Ok(ask)
}

/// Reads the answers and keeps them when they are all there.
pub fn answers(prefix: &Path, key: &str) -> Value {
    let d = place(prefix);
    let read = |n: &str| std::fs::read(d.join(n)).unwrap_or_default();
    let mut v = Map::new();
    v.insert("key".into(), key.into());
    for (name, ..) in ASKED { v.insert(name.into(), words(&read(name)).split(['\r', '\n']).map(str::trim).filter(|l| !l.is_empty()).nth(1).unwrap_or_default().into()); }
    v.insert("volume".into(), volume(&words(&read("volume"))).into());
    v.insert("host".into(), words(&read("host")).trim().into());
    v.extend(registers(&read("cpu")));
    // Only the files made here, one by one.
    for n in ASKED.iter().map(|a| a.0).chain(["volume", "host", "cpu", "cpu.exe", "ask.bat"]) { let _ = std::fs::remove_file(d.join(n)); }
    let _ = std::fs::remove_dir(&d);
    let v = Value::Object(v);
    if missing(&v).is_empty() { let _ = std::fs::write(kept(prefix), v.to_string()); }
    v
}
pub fn missing(v: &Value) -> Vec<&'static str> { NEEDED.iter().copied().filter(|n| v[n].as_str().unwrap_or_default().is_empty()).collect() }

/// "1234-ABCD" out of a sentence in any language.
fn volume(t: &str) -> String {
    t.split_whitespace().rev().find_map(|w| w.trim_end_matches('.').split_once('-').filter(|(a, b)| [a, b].iter().all(|p| p.len() == 4 && p.bytes().all(|c| c.is_ascii_hexdigit()))).map(|(a, b)| format!("{a}{b}").to_lowercase())).unwrap_or_default()
}

fn registers(b: &[u8]) -> Map<String, Value> {
    if b.len() < 80 { return Map::new(); }
    let n = |leaf: usize, r: usize| &b[leaf * 16 + r * 4..leaf * 16 + r * 4 + 4];
    let number = |leaf, r| u32::from_le_bytes(n(leaf, r).try_into().unwrap());
    let text = |b: Vec<u8>| b.split(|&c| c == 0).next().unwrap_or_default().iter().map(|&c| c as char).collect::<String>();
    json!({
        "vendor": text([n(0, 1), n(0, 3), n(0, 2)].concat()), "brand": text(b[32..80].to_vec()),
        "eax": format!("{:08X}", number(1, 0)), "edx": format!("{:08X}", number(1, 3)), "ecx": format!("{:08x}", number(1, 2)),
    }).as_object().cloned().unwrap_or_default()
}

/// The checksum of the machine as the game's activation counts it; each generation counts other things.
pub fn hash(v: &Value, version: u32) -> String {
    let t = |k: &str| v[k].as_str().unwrap_or_default().trim().to_string();
    let or_none = |k: &str| Some(t(k)).filter(|s| !s.is_empty()).unwrap_or_else(|| "None".into());
    let graphics = or_none("graphics");
    let short = graphics.rsplit_once('\\').map_or(graphics.clone(), |g| g.0.into());
    let (edx, eax) = (t("edx").to_uppercase(), t("eax").to_uppercase());
    let mut p = vec![t("board"), or_none("board_serial")];
    let bios = [t("bios"), or_none("bios_serial")];
    if version <= 1 { p.push(t("host")); }
    p.extend(bios);
    if version <= 2 { p.extend([t("installed"), t("system")]); }
    match version {
        0 | 1 => {}
        2 | 3 => p.extend([t("volume"), short, t("vendor"), edx.to_lowercase(), t("ecx").to_lowercase()]),
        _ => p.extend([t("volume"), graphics, t("vendor"), edx + &eax]),
    }
    let mut all = p.join(";") + ";";
    // The name fills 47 places.
    if version >= 2 { let brand: String = v["brand"].as_str().unwrap_or_default().chars().take(47).collect(); all += &brand; all.extend(std::iter::repeat('\0').take(47 - brand.chars().count())); all.push(';'); }
    let sum = sha1(&all.chars().map(|c| if (c as u32) < 256 { c as u8 } else { b'?' }).collect::<Vec<_>>());
    // The older ones leave out zeros at the front of each byte.
    if version < 4 { sum.iter().map(|b| format!("{b:x}")).collect() } else { hex(&sum) }
}

// ---- two tiny 32-bit programs

const BASE: u32 = 0x400000;
const CODE: u32 = 0x1000;

fn program(code: &[u8], names: &[(usize, &str)], window: bool) -> Vec<u8> {
    let mut s = vec![0u8; 0x200];
    let mut put = |at: usize, b: &[u8]| s[at..at + b.len()].copy_from_slice(b);
    let word = |v: u32| v.to_le_bytes();
    put(0, code);
    put(0x100, &[word(CODE + 0x128), word(0), word(0), word(CODE + 0x172), word(CODE + 0x138)].concat());
    for (i, (at, name)) in names.iter().enumerate() {
        put(0x128 + 4 * i, &word(CODE + *at as u32));
        put(0x138 + 4 * i, &word(CODE + *at as u32));
        put(at + 2, name.as_bytes());
    }
    put(0x172, b"KERNEL32.dll");
    let mut h = vec![0u8; 0x200];
    let mut put = |at: usize, b: &[u8]| h[at..at + b.len()].copy_from_slice(b);
    let half = |v: u16| v.to_le_bytes();
    put(0, b"MZ");
    put(0x3c, &word(0x40));
    put(0x40, b"PE\0\0");
    put(0x44, &[&half(0x14c)[..], &half(1), &[0; 12], &half(0xe0), &half(0x103)].concat());
    // The optional header of a program for Windows 4 and later, with sixteen directories.
    let o = [&half(0x10b)[..], &[0, 0], &word(0x200), &word(0), &word(0), &word(CODE), &word(CODE), &word(CODE), &word(BASE), &word(0x1000), &word(0x200), &half(4), &half(0), &half(0), &half(0), &half(4), &half(0), &word(0), &word(0x2000), &word(0x200), &word(0),
        &half(if window { 2 } else { 3 }), &half(0), &word(0x100000), &word(0x1000), &word(0x100000), &word(0x1000), &word(0), &word(16)].concat();
    put(0x58, &o);
    put(0x58 + 96 + 8, &[word(CODE + 0x100), word(40)].concat());
    put(0x58 + 96 + 96, &[word(CODE + 0x138), word(16)].concat());
    put(0x138, &[&b".text\0\0\0"[..], &word(0x1000), &word(CODE), &word(0x200), &word(0x200), &[0; 12], &word(0xe000_0060)].concat());
    [h, s].concat()
}

/// Writes what CPUID says at 0, 1 and 80000002 to 80000004: 80 bytes.
fn processor() -> Vec<u8> {
    let (buffer, written, table) = (BASE + CODE + 0x180, BASE + CODE + 0x1d0, BASE + CODE + 0x138);
    let w = |v: u32| v.to_le_bytes();
    let mut c = [&b"\x53\x57\xbf"[..], &w(buffer)].concat();
    for leaf in [0u32, 1, 0x8000_0002, 0x8000_0003, 0x8000_0004] { c.extend([&b"\xb8"[..], &w(leaf), b"\x31\xc9\x0f\xa2\x89\x07\x89\x5f\x04\x89\x4f\x08\x89\x57\x0c\x83\xc7\x10"].concat()); }
    c.extend([&b"\x6a\xf5\xff\x15"[..], &w(table), b"\x6a\x00\x68", &w(written), b"\x6a\x50\x68", &w(buffer), b"\x50\xff\x15", &w(table + 4), b"\x6a\x00\xff\x15", &w(table + 8)].concat());
    program(&c, &[(0x148, "GetStdHandle"), (0x158, "WriteFile"), (0x164, "ExitProcess")], false)
}

/// Sleeps until it is ended.
pub fn sleeper() -> Vec<u8> { program(&[&b"\x6a\xff\xff\x15"[..], &(BASE + CODE + 0x138).to_le_bytes(), b"\xeb\xf6"].concat(), &[(0x148, "Sleep")], true) }

#[cfg(test)]
mod tests {
    use super::*;
    use super::super::code::sha256;

    fn wine() -> Value {
        json!({ "board": "Wine", "board_serial": "", "bios": "The Wine Project", "bios_serial": "0", "installed": "20240101000000.000000+000", "system": "12345-OEM", "volume": "43000000", "host": "myhost",
            "graphics": "PCI\\VEN_5143&DEV_0001&SUBSYS_00000000&REV_00\\0&DEADBEEF&0&DEAD", "vendor": "GenuineIntel", "edx": "BFEBFBFF", "eax": "000906EA", "ecx": "7ffafbbf", "brand": "FEX CPU" })
    }

    #[test]
    fn the_checksums_are_known() {
        assert_eq!(hash(&wine(), 4), "01804062be939efcd4462c65de292af3a56359b5");
        assert_eq!(hash(&wine(), 3), "41fa9c614390c5a82534becd338b798197cc5b");
        assert_ne!(hash(&wine(), 1), hash(&wine(), 2));
    }

    #[test]
    fn the_answers_are_read_and_kept() {
        let p = super::super::super::testing::folder("ea-machine");
        assert_eq!(known(&p, "w/f"), None);
        let bat = std::fs::read_to_string(questions(&p).unwrap()).unwrap();
        assert!(bat.contains("wmic path Win32_BIOS get SerialNumber > \"Z:\\") && bat.contains("\\ea-asked\\cpu.exe\" > \""));
        let d = place(&p);
        for (n, ..) in ASKED { std::fs::write(d.join(n), "Name  \r\r\nWine Value  \r\r\n\r\r\n").unwrap(); }
        std::fs::write(d.join("volume"), " Volume in drive C has no label.\r\n Volume Serial Number is 4300-00AB\r\n").unwrap();
        std::fs::write(d.join("host"), "localhost\r\n").unwrap();
        let mut cpu = vec![];
        for r in [[22u32, 0x756e_6547, 0x6c65_746e, 0x4965_6e69], [0x906ea, 0, 0x7ffafbbf, 0xbfebfbff]] { cpu.extend(r.iter().flat_map(|v| v.to_le_bytes())); }
        cpu.extend(b"FEX CPU"); cpu.resize(80, 0);
        std::fs::write(d.join("cpu"), &cpu).unwrap();
        let v = answers(&p, "w/f");
        assert_eq!((v["bios"].as_str(), v["volume"].as_str(), v["host"].as_str(), v["vendor"].as_str(), v["brand"].as_str()), (Some("Wine Value"), Some("430000ab"), Some("localhost"), Some("GenuineIntel"), Some("FEX CPU")));
        assert_eq!((v["eax"].as_str(), v["edx"].as_str(), v["ecx"].as_str()), (Some("000906EA"), Some("BFEBFBFF"), Some("7ffafbbf")));
        assert_eq!((known(&p, "w/f"), known(&p, "w/other"), d.exists()), (Some(v), None, false));
        questions(&p).unwrap();
        assert_eq!(missing(&answers(&p, "x")), NEEDED);
    }

    /// Byte for byte the programs that DroidDeck has proven.
    #[test]
    fn the_programs_are_the_proven_ones() {
        assert_eq!((processor().len(), sleeper().len()), (1024, 1024));
        assert_eq!(hex(&sha256(&processor())), "d07a3fb8b97b1165272b0d023c5a4fe36e5a4c0e7166fc4354a01f42dc4fba64");
        assert_eq!(hex(&sha256(&sleeper())), "825dbdbfa1e2ceeb56ba2990144548aefa0d4e7721cc318ab3256191502168ba");
    }
}
