//! What a store needs beside the game and the app does not carry: loaded when it is first used,
//! shared by all games, looked after once a day. Lists and packages lie in our winlator-contents.

use super::{http, inside, says, Res, Task};
use crate::md5_small::{md5_hex, Md5};
use serde_json::{json, Value};
use sha2::Digest;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const LISTS: &str = "https://raw.githubusercontent.com/The412Banner/winlator-contents/main/";
const DAY: u64 = 24 * 3600;

fn now() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()) }

/// The folder of the package `name` ("steamlite"), newest version. An older one serves while there is no connection.
pub fn get(name: &str, title: &str, parts: &Path, task: &dyn Task) -> Res<PathBuf> { get_from(LISTS, name, title, parts, task) }

/// The next `get` looks for a newer one, however short ago that was.
pub fn look_again(name: &str, parts: &Path) {
    let mark = parts.join(format!("{name}.json"));
    if let Some(mut have) = fs::read(&mark).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()).filter(Value::is_object) { have["looked"] = json!(0); let _ = fs::write(&mark, have.to_string()); }
}

fn get_from(lists: &str, name: &str, title: &str, parts: &Path, task: &dyn Task) -> Res<PathBuf> {
    let dir = parts.join(name);
    let mark = parts.join(format!("{name}.json"));
    let have: Value = fs::read(&mark).ok().filter(|_| dir.is_dir()).and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
    if have["looked"].as_u64().is_some_and(|t| now().saturating_sub(t) < DAY) { return Ok(dir); }
    match load(lists, name, title, &dir, &have, task) {
        Ok(sum) => { fs::write(&mark, json!({ "sum": sum, "looked": now() }).to_string())?; Ok(dir) }
        Err(_) if have.is_object() && task.check().is_ok() => Ok(dir),
        Err(e) => Err(e),
    }
}

fn load(lists: &str, name: &str, title: &str, dir: &Path, have: &Value, task: &dyn Task) -> Res<String> {
    let list = http::json(http::client().get(format!("{lists}{name}.json")).timeout(Duration::from_secs(if have.is_null() { 30 } else { 5 })))?;
    let sum = list["file_checksum"].as_str().unwrap_or_default().to_lowercase();
    if sum.len() != 32 { return Err(says(format!("{title} cannot be loaded right now"))); }
    if have["sum"] == sum.as_str() { return Ok(sum); }
    fetch(list["url"].as_str().unwrap_or_default(), &Sum::Md5(sum.clone()), title, dir, task)?;
    Ok(sum)
}

pub enum Sum { Md5(String), Sha256(String) }

/// Loads a .tar.zst, checks it and puts what is in it at `dir`, in one step.
pub fn fetch(url: &str, sum: &Sum, title: &str, dir: &Path, task: &dyn Task) -> Res<()> {
    let parts = dir.parent().ok_or_else(|| says("Wrong folder"))?;
    let name = dir.file_name().unwrap_or_default().to_string_lossy();
    task.says(Some(title));
    let file = parts.join(format!("{name}.part"));
    let next = parts.join(format!("{name}.new"));
    let done = (|| {
        fs::create_dir_all(parts)?;
        // The app may have brought it along.
        let with = parts.join(format!("{name}.tar.zst"));
        let (mut from, total): (Box<dyn Read>, u64) = if with.is_file() { (Box::new(fs::File::open(&with)?), with.metadata()?.len()) } else {
            let r = http::send(http::client().get(url).timeout(Duration::from_secs(1800)))?.map_err(|r| http::refusal(&r))?;
            let n = r.content_length().unwrap_or(0);
            (Box::new(r), n)
        };
        let (mut to, mut md5, mut got, mut b) = (fs::File::create(&file)?, (Md5::new(), sha2::Sha256::new()), 0u64, vec![0u8; 1 << 16]);
        loop {
            task.check()?;
            let n = from.read(&mut b).map_err(|_| says("The connection broke off"))?;
            if n == 0 { break; }
            std::io::Write::write_all(&mut to, &b[..n])?;
            md5.0.update(&b[..n]);
            md5.1.update(&b[..n]);
            got += n as u64;
            task.at(got, got.max(total));
        }
        let right = match sum { Sum::Md5(s) => md5_hex(&md5.0.finalize()).eq_ignore_ascii_case(s), Sum::Sha256(s) => md5.1.finalize().iter().map(|b| format!("{b:02x}")).collect::<String>().eq_ignore_ascii_case(s) };
        let _ = fs::remove_file(&with);
        if !right { return Err(says("The download is damaged. Try again")); }
        let _ = fs::remove_dir_all(&next);
        let plain = ruzstd::StreamingDecoder::new(std::io::BufReader::new(fs::File::open(&file)?)).map_err(|_| says("The download is damaged. Try again"))?;
        untar(plain, &next)?;
        let _ = fs::remove_dir_all(dir);
        fs::rename(&next, dir)?;
        Ok(())
    })();
    let _ = fs::remove_file(&file);
    let _ = fs::remove_dir_all(&next);
    done
}

/// Files and folders of a .tar; anything else in it is passed over.
fn untar(mut from: impl Read, to: &Path) -> Res<()> {
    let broken = || says("The download is damaged. Try again");
    let mut head = [0u8; 512];
    fs::create_dir_all(to)?;
    while from.read_exact(&mut head).is_ok() && head[0] != 0 {
        let word = |a: usize, b: usize| String::from_utf8_lossy(&head[a..b]).split('\0').next().unwrap_or_default().trim().to_string();
        let size = u64::from_str_radix(&word(124, 136), 8).map_err(|_| broken())?;
        let first = if &head[257..262] == b"ustar" { word(345, 500) } else { String::new() };
        let name = if first.is_empty() { word(0, 100) } else { format!("{first}/{}", word(0, 100)) };
        let mut data = (&mut from).take(size);
        match head[156] {
            b'5' if name.trim_matches(['.', '/']).is_empty() => {}
            b'5' => fs::create_dir_all(inside(to, &name)?)?,
            b'0' | 0 => {
                let at = inside(to, &name)?;
                if let Some(d) = at.parent() { fs::create_dir_all(d)?; }
                if std::io::copy(&mut data, &mut fs::File::create(at)?)? != size { return Err(broken()); }
            }
            _ => {}
        }
        std::io::copy(&mut data, &mut std::io::sink())?;
        std::io::copy(&mut (&mut from).take((512 - size % 512) % 512), &mut std::io::sink())?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::super::testing::{folder, Quiet};
    use super::*;

    /// With the two real packages in DG_PACKAGES: they come apart as they should.
    #[test]
    fn real_packages() {
        let Ok(d) = std::env::var("DG_PACKAGES") else { return };
        for (f, inside, bytes) in [("s.tzst", "CommonFilesSteam/steamservice.dll", 3785368), ("g.tzst", "experimental/x86/steam_api.dll", 19801512)] {
            let to = folder(f);
            untar(ruzstd::StreamingDecoder::new(fs::File::open(Path::new(&d).join(f)).unwrap()).unwrap(), &to).unwrap();
            assert_eq!(fs::metadata(to.join(inside)).unwrap().len(), bytes);
            fs::remove_dir_all(to).unwrap();
        }
    }

    #[test]
    fn what_is_here_is_used_without_a_connection() {
        let p = folder("parts");
        fs::create_dir_all(p.join("x")).unwrap();
        fs::write(p.join("x.json"), r#"{"sum":"a","looked":5}"#).unwrap();
        assert_eq!(get_from("http://127.0.0.1:9/", "x", "X", &p, &Quiet::default()).unwrap(), p.join("x"));
        assert!(get_from("http://127.0.0.1:9/", "y", "Y", &p, &Quiet::default()).is_err());
        fs::write(p.join("x.json"), json!({ "sum": "a", "looked": now() }).to_string()).unwrap();
        look_again("x", &p);
        assert_eq!(serde_json::from_slice::<Value>(&fs::read(p.join("x.json")).unwrap()).unwrap(), json!({ "sum": "a", "looked": 0 }));
    }
}
