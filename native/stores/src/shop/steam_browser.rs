//! Steam's own browser (ISteamHTMLSurface), for the games that show pages in it: Halo Infinite signs in to Xbox there.
//! A game asks the steamwebhelper that was started for Steam; the agent starts it when WN_STEAM_BROWSER is set. It has to
//! be of the same release as the client, so SteamLite says which of Valve's packages that are (browser.json), and they
//! come from Valve. They are large: only a game that asks for the browser gets them.

use super::{http, inside, says, Res, Task};
use serde_json::{json, Value};
use sha2::Digest;
use std::fs;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;
use std::time::{Duration, UNIX_EPOCH};

const NAME: &[u8] = b"STEAMHTMLSURFACE_INTERFACE_VERSION";

/// Whether one of the game's programs asks for it. What was found is kept in `note`: some are half a gigabyte.
pub fn asked(programs: &[std::path::PathBuf], note: &Path) -> bool {
    let mut known: Value = fs::read(note).ok().and_then(|b| serde_json::from_slice(&b).ok()).filter(Value::is_object).unwrap_or_else(|| json!({}));
    let mut new = false;
    let mut yes = false;
    for p in programs {
        let Ok(m) = p.metadata() else { continue };
        let key = format!("{} {} {}", p.display(), m.len(), m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs()));
        let has = known[&key].as_bool().unwrap_or_else(|| { new = true; let h = holds(p).unwrap_or(false); known[&key] = json!(h); h });
        yes |= has;
    }
    if new { let _ = fs::write(note, known.to_string()); }
    yes
}

fn holds(p: &Path) -> std::io::Result<bool> {
    let (mut f, mut b, mut had) = (fs::File::open(p)?, vec![0u8; 1 << 20], 0usize);
    loop {
        let n = f.read(&mut b[had..])?;
        if n == 0 { return Ok(false); }
        let all = &b[..had + n];
        if all.windows(NAME.len()).any(|w| w[0] == b'S' && w == NAME) { return Ok(true); }
        let keep = all.len().min(NAME.len() - 1);
        let from = all.len() - keep;
        b.copy_within(from..from + keep, 0);
        had = keep;
    }
}

/// The folder with Valve's `bin`, loaded if it is not there. None: this SteamLite has none.
pub fn get(client: &Path, parts: &Path, task: &dyn Task) -> Res<Option<std::path::PathBuf>> {
    let Some(list) = fs::read(client.join("browser.json")).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { return Ok(None) };
    let files: Vec<(&str, &str, u64)> = list["files"].as_array().into_iter().flatten().filter_map(|f| Some((f["url"].as_str()?, f["sha256"].as_str()?, f["bytes"].as_u64()?))).collect();
    if files.is_empty() { return Ok(None); }
    let which = files.iter().map(|f| f.1).collect::<Vec<_>>().join(" ");
    let dir = parts.join("steambrowser");
    if fs::read_to_string(dir.join("ready")).ok().as_deref() == Some(&which) { return Ok(Some(dir)); }
    task.says(Some("Steam's browser"));
    let (next, zip) = (parts.join("steambrowser.new"), parts.join("steambrowser.part"));
    let done = (|| {
        let _ = fs::remove_dir_all(&next);
        fs::create_dir_all(&next)?;
        let (all, mut before) = (files.iter().map(|f| f.2).sum::<u64>(), 0);
        for (url, sum, bytes) in &files {
            let mut from = http::send(http::client().get(*url).timeout(Duration::from_secs(1800)))?.map_err(|r| http::refusal(&r))?;
            let (mut to, mut sha, mut got, mut b) = (fs::File::create(&zip)?, sha2::Sha256::new(), 0u64, vec![0u8; 1 << 16]);
            loop {
                task.check()?;
                let n = from.read(&mut b).map_err(|_| says("The connection broke off"))?;
                if n == 0 { break; }
                std::io::Write::write_all(&mut to, &b[..n])?;
                sha.update(&b[..n]);
                got += n as u64;
                task.at(before + got, all.max(before + got));
            }
            drop(to);
            if !sha.finalize().iter().map(|b| format!("{b:02x}")).collect::<String>().eq_ignore_ascii_case(sum) { return Err(says("The download is damaged. Try again")); }
            unzip(&zip, &next)?;
            before += bytes;
        }
        fs::write(next.join("ready"), &which)?;
        let _ = fs::remove_dir_all(&dir);
        fs::rename(&next, &dir)?;
        Ok(())
    })();
    let _ = fs::remove_file(&zip);
    let _ = fs::remove_dir_all(&next);
    done.map(|_| Some(dir))
}

/// Valve's packages: plain or deflated, with either slash in the names.
fn unzip(zip: &Path, to: &Path) -> Res<()> {
    let broken = || says("The download is damaged. Try again");
    let mut f = fs::File::open(zip)?;
    let len = f.metadata()?.len();
    let mut end = vec![0u8; len.min(66_000) as usize];
    f.seek(SeekFrom::Start(len - end.len() as u64))?;
    f.read_exact(&mut end)?;
    let u16_ = |b: &[u8], i: usize| b.get(i..i + 2).map(|x| u16::from_le_bytes([x[0], x[1]]) as usize);
    let u32_ = |b: &[u8], i: usize| b.get(i..i + 4).map(|x| u32::from_le_bytes([x[0], x[1], x[2], x[3]]) as u64);
    let e = end.windows(4).rposition(|w| w == b"PK\x05\x06").ok_or_else(broken)?;
    let (size, at) = (u32_(&end, e + 12).ok_or_else(broken)?, u32_(&end, e + 16).ok_or_else(broken)?);
    if at + size > len { return Err(broken()); }
    let mut list = vec![0u8; size as usize];
    f.seek(SeekFrom::Start(at))?;
    f.read_exact(&mut list)?;
    let mut i = 0;
    while list.get(i..i + 4) == Some(b"PK\x01\x02") {
        let (way, packed, plain) = (u16_(&list, i + 10), u32_(&list, i + 20).ok_or_else(broken)?, u32_(&list, i + 24).ok_or_else(broken)?);
        let (n, extra, note) = (u16_(&list, i + 28).ok_or_else(broken)?, u16_(&list, i + 30).ok_or_else(broken)?, u16_(&list, i + 32).ok_or_else(broken)?);
        let name = String::from_utf8_lossy(list.get(i + 46..i + 46 + n).ok_or_else(broken)?).replace('\\', "/");
        let head_at = u32_(&list, i + 42).ok_or_else(broken)?;
        i += 46 + n + extra + note;
        if name.ends_with('/') { continue; }
        let mut head = [0u8; 30];
        f.seek(SeekFrom::Start(head_at))?;
        f.read_exact(&mut head)?;
        f.seek(SeekFrom::Current((u16_(&head, 26).ok_or_else(broken)? + u16_(&head, 28).ok_or_else(broken)?) as i64))?;
        let at = inside(to, &name)?;
        if let Some(d) = at.parent() { fs::create_dir_all(d)?; }
        let mut out = std::io::BufWriter::new(fs::File::create(&at)?);
        let from = std::io::BufReader::with_capacity(1 << 17, (&mut f).take(packed));
        let wrote = match way { Some(0) => std::io::copy(&mut { from }, &mut out)?, Some(8) => std::io::copy(&mut flate2::bufread::DeflateDecoder::new(from).take(plain + 1), &mut out).map_err(|_| broken())?, _ => return Err(broken()) };
        std::io::Write::flush(&mut out)?;
        if wrote != plain { return Err(broken()); }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::super::testing::{folder, Quiet};
    use super::*;

    #[test]
    fn only_the_games_that_ask() {
        let d = folder("steam-browser-asks");
        let mut big = vec![b'S'; (1 << 20) - 10];
        big.extend(b"STEAMHTMLSURFACE_INTERFACE_VERSION_005\0");
        big.extend(vec![0; 100]);
        fs::write(d.join("a.exe"), &big).unwrap();
        fs::write(d.join("b.exe"), b"STEAMHTMLSURFACE_INTERFACE").unwrap();
        let note = d.join("note.json");
        assert!(!asked(&[d.join("b.exe"), d.join("none.exe")], &note));
        assert!(asked(&[d.join("b.exe"), d.join("a.exe")], &note));
        assert_eq!(serde_json::from_slice::<Value>(&fs::read(&note).unwrap()).unwrap().as_object().unwrap().len(), 2);
        assert!(asked(&[d.join("a.exe")], &note));
    }

    #[test]
    fn a_steamlite_without_the_list_has_no_browser() {
        let d = folder("steam-browser-none");
        assert!(get(&d, &d.join("parts"), &Quiet::default()).unwrap().is_none());
        fs::write(d.join("browser.json"), r#"{"files":[{"url":"http://127.0.0.1:9/a","sha256":"aa","bytes":1}]}"#).unwrap();
        fs::create_dir_all(d.join("parts/steambrowser")).unwrap();
        assert!(get(&d, &d.join("parts"), &Quiet::default()).is_err());
        fs::write(d.join("parts/steambrowser/ready"), "aa").unwrap();
        assert_eq!(get(&d, &d.join("parts"), &Quiet::default()).unwrap(), Some(d.join("parts/steambrowser")));
    }

    /// With Valve's two packages in DG_BROWSER (folder with cef.zip and wh.zip).
    #[test]
    fn valves_packages_come_apart() {
        let Ok(p) = std::env::var("DG_BROWSER") else { return };
        let d = folder("steam-browser-zip");
        for z in ["cef.zip", "wh.zip"] { unzip(&Path::new(&p).join(z), &d).unwrap(); }
        assert_eq!(fs::metadata(d.join("bin/cef/cef.win64/libcef.dll")).unwrap().len(), 219_859_608);
        assert_eq!(fs::metadata(d.join("bin/cef/cef.win64/steamwebhelper.exe")).unwrap().len(), 7_501_976);
        fs::remove_dir_all(d).unwrap();
    }
}
