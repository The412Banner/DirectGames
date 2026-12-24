//! Epic's cloud saves. A save there is a file list ("manifests/2026.12.23-18.00.00.manifest", the
//! time being the save's) with chunks beside it, the same as a game's. Every upload adds a new,
//! complete one; nothing is taken away. The format is Legendary's `savegame_helper.py` (GPL-3.0).
//!
//! Bannerlator puts plain files there. They are read, and count when they are newer than the list.

use super::files::note;
use super::library::text;
use super::start::user;
use super::{date, hold, now, time, Epic};
use crate::shop::http::{client, refusal, send};
use crate::shop::sync::matches;
use crate::shop::{find, says, Cloud, CloudFile, Place, Res, Start};
use crate::store_dl::epic::chunk::{open, pack, CHUNK_SIZE};
use crate::store_dl::epic::manifest::{parse_manifest, write_manifest, ChunkPart, FileInfo, Manifest};
use serde_json::{json, Value};
use sha1::{Digest, Sha1};
use std::collections::{BTreeMap, HashMap};
use std::path::{Component, Path, PathBuf};
use std::sync::Arc;

const CLOUD: &str = "https://datastorage-public-service-liveegs.live.use1a.on.epicgames.com/api/v1/access/egstore/savesync";

/// What is known of the games' saves since they were last looked at.
#[derive(Default)]
pub struct Known { rules: HashMap<String, Rules>, skies: HashMap<String, Arc<Sky>>, last: Option<([u32; 4], Arc<Vec<u8>>)> }
#[derive(Default, Clone)]
struct Rules { folder: String, never: Vec<String> }

/// A game's corner of the cloud: addresses by name, the newest whole save, and plain files.
struct Sky { links: HashMap<String, String>, list: Manifest, at: i64, plain: BTreeMap<String, i64> }

fn patterns(v: &str) -> Vec<String> { v.split(',').map(|p| p.trim().replace('\\', "/")).filter(|p| !p.is_empty()).collect() }

/// Legendary's idea of Epic's filters: a folder ("logs/"), an ending, or a name with * and ?.
fn filtered(name: &str, by: &[String]) -> bool {
    by.iter().any(|p| (p.ends_with('/') && name.to_lowercase().starts_with(&p.to_lowercase())) || name.to_lowercase().ends_with(&p.to_lowercase()) || matches(p, name))
}

/// "savesync/<account>/<app>/manifests/..." without its beginning.
fn below(key: &str, app: &str) -> String {
    let mark = format!("/{app}/");
    key.find(&mark).map(|n| &key[n + mark.len()..]).or_else(|| key.strip_prefix(&mark[1..])).unwrap_or(key).to_string()
}

/// The folder Epic's pattern means, e.g. "{AppData}/../LocalLow/Studio/Game/{EpicID}".
fn folder(start: &Start, pattern: &str, app: &str, me: &str) -> Option<PathBuf> {
    let clean = pattern.trim().replace('\\', "/");
    let mut parts = clean.split('/').filter(|p| !p.is_empty() && *p != ".");
    let home = user(&start.drive_c());
    let (bound, at) = match parts.next()?.to_lowercase().as_str() {
        "{installdir}" => (start.folder.clone(), start.folder.clone()),
        "{userprofile}" => (home.clone(), home),
        "{userdir}" => (home.clone(), home.join("Documents")),
        "{usersavedgames}" => (home.clone(), home.join("Saved Games")),
        "{appdata}" | "{localappdata}" => (home.clone(), home.join("AppData/Local")),
        "{roamingappdata}" => (home.clone(), home.join("AppData/Roaming")),
        _ => return None,
    };
    let mut at = at;
    for p in parts {
        if p == ".." { at.pop(); continue; }
        let p = match p.to_lowercase().as_str() { "{epicid}" => me.to_string(), "{appname}" => app.to_string(), _ => p.to_string() };
        // Games write some folders a little differently than Epic's catalog has them ("amanita-design").
        let bare = |s: &str| s.chars().filter(|c| c.is_alphanumeric()).flat_map(char::to_lowercase).collect::<String>();
        let near = || { let mut n = std::fs::read_dir(&at).ok()?.flatten().filter(|e| !bare(&p).is_empty() && bare(&e.file_name().to_string_lossy()) == bare(&p)); n.next().filter(|_| n.next().is_none()).map(|e| e.path()) };
        at = find(&at, &p).or_else(near).unwrap_or_else(|| at.join(&p));
    }
    // It must stay in there, by its name and by where it really is.
    if !at.starts_with(&bound) || at.components().any(|c| c == Component::ParentDir) { return None; }
    let real = at.ancestors().find_map(|a| a.canonicalize().ok())?;
    let home = bound.canonicalize().ok();
    home.map_or(true, |h| real.starts_with(h)).then_some(at)
}

fn stamp(ms: i64) -> String {
    let (y, m, d) = date(ms.div_euclid(86_400_000));
    let s = ms.rem_euclid(86_400_000) / 1000;
    format!("{y:04}.{m:02}.{d:02}-{:02}.{:02}.{:02}", s / 3600, s / 60 % 60, s % 60)
}

fn load(url: &str) -> Res<Vec<u8>> {
    let a = send(client().get(url))?.map_err(|r| refusal(&r))?;
    Ok(a.bytes().map_err(|_| says("The connection broke off"))?.to_vec())
}

impl Epic {
    fn sky(&self, app: &str) -> Res<Arc<Sky>> {
        let v = match self.json(|c, me| c.get(self.url(&format!("{CLOUD}/{me}/{app}/"))))? { Ok(v) => v, Err(r) if r.code == 404 => Value::Null, Err(r) => return Err(refusal(&r)) };
        let mut sky = Sky { links: HashMap::new(), list: Manifest::default(), at: 0, plain: BTreeMap::new() };
        let (mut lists, mut plain) = (vec![], vec![]);
        for (key, e) in v["files"].as_object().into_iter().flatten() {
            let name = below(key, app);
            match name.strip_prefix("manifests/").and_then(|n| n.strip_suffix(".manifest")) {
                Some(t) => lists.push((time(t).or_else(|| time(&text(e, "lastModified"))).unwrap_or(0), name.clone())),
                None if name.starts_with("Chunks") => {}
                None => plain.push((name.clone(), time(&text(e, "lastModified")).unwrap_or(0))),
            }
            sky.links.insert(name, text(e, "readLink"));
        }
        // The newest save with all its chunks; an upload may have been cut off.
        lists.sort();
        for (at, name) in lists.into_iter().rev() {
            let Ok(list) = parse_manifest(&load(&sky.links[&name])?) else { continue };
            if list.encrypted || !list.unique_chunks.iter().all(|c| sky.links.contains_key(&c.path(&list.chunk_dir))) { continue; }
            (sky.at, sky.list) = (at, list);
            break;
        }
        sky.plain = plain.into_iter().filter(|p| p.1 > sky.at).collect();
        let sky = Arc::new(sky);
        hold(&self.saves).skies.insert(app.into(), sky.clone());
        Ok(sky)
    }

    fn contents(&self, sky: &Sky, name: &str) -> Res<Vec<u8>> {
        if sky.plain.contains_key(name) { return load(&sky.links[name]); }
        let f = sky.list.files.iter().find(|f| f.filename.replace('\\', "/") == name).ok_or_else(|| says("This save is not in the cloud any more"))?;
        let mut out = Vec::new();
        for p in &f.parts {
            let kept = hold(&self.saves).last.clone().filter(|l| l.0 == p.guid);
            let data = match kept {
                Some(l) => l.1,
                None => {
                    let c = sky.list.unique_chunks.iter().find(|c| c.guid == p.guid).ok_or_else(|| says("The save in the cloud is damaged"))?;
                    let d = Arc::new(open(&load(&sky.links[&c.path(&sky.list.chunk_dir)])?, c.verifiable_sha1()).map_err(|_| says("The save in the cloud is damaged"))?);
                    hold(&self.saves).last = Some((p.guid, d.clone()));
                    d
                }
            };
            let from = p.offset as u32 as usize;
            out.extend(data.get(from..from + p.size as u32 as usize).ok_or_else(|| says("The save in the cloud is damaged"))?);
        }
        if f.sha1.is_some_and(|s| s != [0; 20] && Sha1::digest(&out).as_slice() != s) { return Err(says("The save in the cloud is damaged")); }
        Ok(out)
    }
}

/// A whole save as Epic keeps it: names and contents, the list last.
fn wrap(app: &str, me: &str, pattern: &str, at: i64, files: &BTreeMap<String, Vec<u8>>) -> Vec<(String, Vec<u8>)> {
    let mut m = Manifest { app: format!("{app}{me}"), version: stamp(at), chunk_dir: "ChunksV4".into(), ..Default::default() };
    let (mut out, mut buf, mut guid) = (vec![], Vec::with_capacity(CHUNK_SIZE), rand::random::<[u32; 4]>());
    let mut close = |buf: &mut Vec<u8>, guid: &mut [u32; 4], m: &mut Manifest| {
        let (info, body) = pack(*guid, buf);
        out.push((info.path(&m.chunk_dir), body));
        m.unique_chunks.push(info);
        buf.clear();
        *guid = rand::random();
    };
    for (name, data) in files {
        let mut f = FileInfo { filename: name.clone(), sha1: Some(Sha1::digest(data).into()), ..Default::default() };
        let mut rest = &data[..];
        while !rest.is_empty() {
            let (now, then) = rest.split_at(rest.len().min(CHUNK_SIZE - buf.len()));
            f.parts.push(ChunkPart { guid, offset: buf.len() as i32, size: now.len() as i32 });
            buf.extend(now);
            rest = then;
            if buf.len() == CHUNK_SIZE { close(&mut buf, &mut guid, &mut m); }
        }
        m.files.push(f);
    }
    if !buf.is_empty() { close(&mut buf, &mut guid, &mut m); }
    out.push((format!("manifests/{}.manifest", stamp(at)), write_manifest(&m, &[("CloudSaveFolder", pattern)])));
    out
}

impl Cloud for Epic {
    fn places(&self, start: &Start) -> Res<Vec<Place>> {
        let n = note(&start.folder).filter(|n| n["app"] == start.app.as_str()).unwrap_or_default();
        let pattern = text(&n["game"], "saves");
        if pattern.is_empty() { return Ok(vec![]); }
        let Some(folder) = folder(start, &pattern, &start.app, &text(&self.vault.read(), "id")) else { return Ok(vec![]) };
        hold(&self.saves).rules.insert(start.app.clone(), Rules { folder: pattern, never: patterns(&text(&n["game"], "saves_out")) });
        // A place knows names only, and Epic's plain endings are patterns with a * before them.
        let only = patterns(&text(&n["game"], "saves_in"));
        let patterns = if only.iter().any(|p| p.ends_with('/')) { vec![] } else { only.iter().map(|p| p.rsplit('/').next().unwrap_or_default()).map(|p| if p.contains(['*', '?']) { p.into() } else { format!("*{p}") }).collect() };
        Ok(vec![Place { name: String::new(), folder, patterns, deep: true }])
    }

    fn list(&self, app: &str) -> Res<Vec<CloudFile>> {
        let sky = self.sky(app)?;
        let whole = sky.list.files.iter().map(|f| CloudFile { name: f.filename.replace('\\', "/"), modified: sky.at, bytes: f.file_size() }).filter(|f| !sky.plain.contains_key(&f.name));
        Ok(whole.chain(sky.plain.iter().map(|(n, at)| CloudFile { name: n.clone(), modified: *at, bytes: 0 })).collect())
    }

    fn get(&self, app: &str, file: &CloudFile, to: &Path) -> Res<()> {
        let known = hold(&self.saves).skies.get(app).cloned();
        let sky = match known { Some(s) => s, None => self.sky(app)? };
        Ok(std::fs::write(to, self.contents(&sky, &file.name)?)?)
    }

    fn put(&self, app: &str, files: &[(String, PathBuf)]) -> Res<()> {
        let rules = hold(&self.saves).rules.get(app).cloned().unwrap_or_default();
        let mut all = BTreeMap::new();
        for (name, path) in files.iter().filter(|f| !filtered(&f.0, &rules.never)) { all.insert(name.clone(), std::fs::read(path)?); }
        if all.is_empty() { return Ok(()); }
        // What else belongs to the save comes along, so that the new one is whole.
        let sky = self.sky(app)?;
        for f in self.list(app)?.iter().map(|f| &f.name) { if !all.keys().any(|n| n.eq_ignore_ascii_case(f)) { all.insert(f.clone(), self.contents(&sky, f)?); } }
        let at = now().max(sky.at + 1000).max(sky.plain.values().max().map_or(0, |p| p + 1000));
        let me = text(&self.vault.read(), "id");
        let new = wrap(app, &me, &rules.folder, at, &all);
        let names: Vec<&String> = new.iter().map(|n| &n.0).collect();
        let v = self.json(|c, me| c.post(self.url(&format!("{CLOUD}/{me}/{app}/"))).header("Content-Type", "application/json").body(json!({ "files": names }).to_string()))?.map_err(|r| refusal(&r))?;
        let links: HashMap<String, String> = v["files"].as_object().into_iter().flatten().map(|(k, e)| (below(k, app), text(e, "writeLink"))).collect();
        // The list goes last: without it the chunks mean nothing.
        for (name, body) in new {
            let to = links.get(&name).filter(|l| !l.is_empty()).ok_or_else(|| says("Epic's cloud does not take the save"))?;
            send(client().put(to).header("Content-Type", "application/octet-stream").body(body))?.map_err(|r| refusal(&r))?;
        }
        Ok(())
    }
}

#[cfg(test)]
mod unit {
    use super::*;
    use crate::shop::testing;
    use std::fs;

    #[test]
    fn times() {
        for (s, ms) in [("1970-01-01T00:00:00.000Z", 0), ("2026-12-23T18:05:09.250Z", 1_798_049_109_250), ("2024.02.29-23.59.59", 1_709_251_199_000), ("2026-12-23T18:05:09Z", 1_798_049_109_000)] { assert_eq!(time(s), Some(ms), "{s}"); }
        assert_eq!(stamp(1_798_049_109_250), "2026.12.23-18.05.09");
        assert_eq!(stamp(1_709_251_199_000), "2024.02.29-23.59.59");
        assert_eq!(time("soon"), None);
    }

    #[test]
    fn epics_folders() {
        let d = testing::folder("epic-folders");
        let home = d.join("drive_c/users/xuser");
        fs::create_dir_all(home.join("AppData/LocalLow/amanita-design.bird")).unwrap();
        fs::create_dir_all(d.join("drive_c/users/Public")).unwrap();
        fs::create_dir_all(d.join("game/SAVE")).unwrap();
        let s = Start { prefix: d.clone(), folder: d.join("game"), ..Default::default() };
        let f = |p: &str| folder(&s, p, "Bird", "42");
        assert_eq!(f("{AppData}/../LocalLow/AmanitaDesign.Bird/{EpicID}/"), Some(home.join("AppData/LocalLow/amanita-design.bird/42")));
        assert_eq!(f("{UserDir}\\My Games\\{AppName}"), Some(home.join("Documents/My Games/Bird")));
        assert_eq!(f("{InstallDir}/save"), Some(d.join("game/SAVE")));
        for bad in ["{InstallDir}/../other", "{UserProfile}/../../x", "{Else}/x", "", "C:/x"] { assert_eq!(f(bad), None, "{bad}"); }
        std::os::unix::fs::symlink("/tmp", home.join("Documents")).unwrap();
        assert_eq!(f("{UserDir}/x"), None, "a link leads out");
    }

    #[test]
    fn filters() {
        let p = patterns("logs/, .tmp,*.bak");
        assert!(filtered("logs/a.txt", &p) && filtered("x/a.TMP", &p) && filtered("x/b.bak", &p) && !filtered("save.dat", &p));
        assert_eq!((below("savesync/9/Bird/manifests/x", "Bird").as_str(), below("a.sav", "Bird").as_str()), ("manifests/x", "a.sav"));
    }
}
