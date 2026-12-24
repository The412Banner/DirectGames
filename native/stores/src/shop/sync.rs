//! Saves between the phone and a store's cloud. Nothing is ever deleted, on either side; before
//! anything here is overwritten the app makes a backup.
//!
//! The app remembers, per game, what both sides looked like after the last exchange (`seen`). With
//! that it is clear who has changed since: one side only, then that one wins; both, then the user
//! is asked.

use super::{inside, says, Cloud, CloudFile, Place, Res, Start, Task};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::time::{Duration, UNIX_EPOCH};

#[derive(Debug, Clone, PartialEq)]
pub struct Local { pub path: PathBuf, pub modified: i64, pub bytes: u64 }

/// * and ? as in Windows, any case.
pub fn matches(pattern: &str, name: &str) -> bool {
    fn go(p: &[char], n: &[char]) -> bool {
        match (p.first(), n.first()) {
            (None, None) => true,
            (Some('*'), _) => go(&p[1..], n) || (!n.is_empty() && go(p, &n[1..])),
            (Some('?'), Some(_)) => go(&p[1..], &n[1..]),
            (Some(a), Some(b)) => a.eq_ignore_ascii_case(b) && go(&p[1..], &n[1..]),
            _ => false,
        }
    }
    go(&pattern.chars().collect::<Vec<_>>(), &name.chars().collect::<Vec<_>>())
}

fn belongs(place: &Place, below: &str) -> bool {
    if !place.deep && below.contains('/') { return false; }
    // Steam's own note, new at every start; a save it is not.
    if below.rsplit('/').next().is_some_and(|n| n.eq_ignore_ascii_case("steam_autocloud.vdf")) { return false; }
    place.patterns.is_empty() || place.patterns.iter().any(|p| *p == "*" || *p == "*.*" || matches(p, below.rsplit('/').next().unwrap_or(below)))
}

/// All saves on the phone by their names in the cloud. Links are not followed.
pub fn local(places: &[Place]) -> BTreeMap<String, Local> {
    fn walk(place: &Place, dir: &Path, below: &str, out: &mut BTreeMap<String, Local>) {
        for e in std::fs::read_dir(dir).into_iter().flatten().flatten() {
            let Ok(kind) = e.file_type() else { continue };
            let name = format!("{below}{}", e.file_name().to_string_lossy());
            if kind.is_dir() { if place.deep { walk(place, &e.path(), &format!("{name}/"), out); } }
            else if kind.is_file() && belongs(place, &name) {
                let Ok(m) = e.metadata() else { continue };
                let modified = m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_millis() as i64);
                out.insert(format!("{}{name}", place.name), Local { path: e.path(), modified, bytes: m.len() });
            }
        }
    }
    let mut out = BTreeMap::new();
    for p in places { walk(p, &p.folder, "", &mut out); }
    out
}

/// Where a file of the cloud belongs on the phone; None when no place wants it.
pub fn target(places: &[Place], name: &str) -> Option<PathBuf> {
    // The most exact beginning wins.
    let place = places.iter().filter(|p| name.starts_with(&p.name) && belongs(p, &name[p.name.len()..].replace('\\', "/"))).max_by_key(|p| p.name.len())?;
    let below = &name[place.name.len()..];
    super::find(&place.folder, below).or_else(|| inside(&place.folder, below).ok())
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Verdict { Same, Down, Up, Ask }

fn mark<'a>(files: impl Iterator<Item = (&'a String, i64, u64)>) -> Value { Value::Object(files.map(|(n, m, b)| (n.clone(), json!([m, b]))).collect()) }

/// Compares both sides with what was seen last.
pub fn decide(here: &Value, there: &Value, seen: &Value) -> Verdict {
    let empty = |v: &Value| v.as_object().map_or(true, |o| o.is_empty());
    if empty(here) && empty(there) { return Verdict::Same; }
    if empty(there) { return Verdict::Up; }
    if empty(here) { return Verdict::Down; }
    if seen.is_null() {
        // Never exchanged: only the same sizes under the same names count as the same.
        let sizes = |v: &Value| v.as_object().map(|o| o.iter().map(|(k, x)| (k.clone(), x[1].as_u64())).collect::<BTreeMap<_, _>>());
        return if sizes(here) == sizes(there) { Verdict::Same } else { Verdict::Ask };
    }
    match (here != &seen["here"], there != &seen["there"]) { (false, false) => Verdict::Same, (true, false) => Verdict::Up, (false, true) => Verdict::Down, (true, true) => Verdict::Ask }
}

fn newest(v: &Value) -> i64 { v.as_object().map_or(0, |o| o.values().filter_map(|x| x[0].as_i64()).max().unwrap_or(0)) }

/// "cloud_look" compares; "cloud_down" and "cloud_up" do it. Args: a start, and `seen` from last time.
pub fn call(cloud: &dyn Cloud, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
    let start = Start::read(args);
    let places = cloud.places(&start)?;
    if places.is_empty() { return Ok(json!({ "verdict": "none" })); }
    let look = |there: &[CloudFile]| -> (BTreeMap<String, Local>, Value, Value) {
        let mine = local(&places);
        let here = mark(mine.iter().map(|(n, l)| (n, l.modified, l.bytes)));
        // Files no place wants (other systems) are left out of the comparison.
        let there = mark(there.iter().filter(|f| target(&places, &f.name).is_some()).map(|f| (&f.name, f.modified, f.bytes)));
        (mine, here, there)
    };
    let mut list = cloud.list(&start.app)?;
    match what {
        "cloud_look" => {}
        "cloud_down" => {
            let total: u64 = list.iter().map(|f| f.bytes).sum();
            let mut done = 0;
            for f in &list {
                task.check()?;
                let Some(to) = target(&places, &f.name) else { continue };
                if let Some(dir) = to.parent() { std::fs::create_dir_all(dir)?; }
                // Written beside it first; a broken connection leaves the old save alone.
                let next = to.with_file_name(format!("{}.dgnew", to.file_name().and_then(|n| n.to_str()).unwrap_or("save")));
                let got = cloud.get(&start.app, f, &next);
                if got.is_err() { let _ = std::fs::remove_file(&next); }
                got?;
                if let Ok(h) = std::fs::File::options().write(true).open(&next) { let _ = h.set_modified(UNIX_EPOCH + Duration::from_millis(f.modified.max(0) as u64)); }
                std::fs::rename(&next, &to)?;
                done += f.bytes;
                task.at(done, total);
            }
        }
        _ => {
            let (mine, ..) = look(&list);
            if mine.is_empty() { return Err(says("There are no saves here yet")); }
            let known: BTreeMap<&str, &CloudFile> = list.iter().map(|f| (f.name.as_str(), f)).collect();
            let send: Vec<(String, PathBuf)> = mine.iter().filter(|(n, l)| known.get(n.as_str()).map_or(true, |f| f.bytes != l.bytes || f.modified != l.modified)).map(|(n, l)| (n.clone(), l.path.clone())).collect();
            task.check()?;
            if !send.is_empty() { cloud.put(&start.app, &send)?; list = cloud.list(&start.app)?; }
        }
    }
    let (_, here, there) = look(&list);
    let verdict = if what == "cloud_look" { decide(&here, &there, &args["seen"]) } else { Verdict::Same };
    Ok(json!({
        "verdict": match verdict { Verdict::Same => "same", Verdict::Down => "down", Verdict::Up => "up", Verdict::Ask => "ask" },
        "here": newest(&here), "there": newest(&there), "files": there.as_object().map_or(0, |o| o.len()), "seen": { "here": here, "there": there },
    }))
}

#[cfg(test)]
mod tests {
    use super::super::testing::{folder, Quiet};
    use super::*;
    use std::sync::Mutex;

    struct Sky { place: Place, files: Mutex<BTreeMap<String, (i64, Vec<u8>)>> }
    impl Cloud for Sky {
        fn places(&self, _: &Start) -> Res<Vec<Place>> { Ok(vec![self.place.clone()]) }
        fn list(&self, _: &str) -> Res<Vec<CloudFile>> { Ok(self.files.lock().unwrap().iter().map(|(n, (m, b))| CloudFile { name: n.clone(), modified: *m, bytes: b.len() as u64 }).collect()) }
        fn get(&self, _: &str, f: &CloudFile, to: &Path) -> Res<()> { std::fs::write(to, &self.files.lock().unwrap()[&f.name].1)?; Ok(()) }
        fn put(&self, _: &str, files: &[(String, PathBuf)]) -> Res<()> { for (n, p) in files { let m = std::fs::metadata(p)?.modified()?.duration_since(UNIX_EPOCH).unwrap().as_millis() as i64; self.files.lock().unwrap().insert(n.clone(), (m, std::fs::read(p)?)); } Ok(()) }
    }

    #[test]
    fn saves_go_both_ways_and_the_user_is_asked_when_both_changed() {
        let d = folder("sync");
        let sky = Sky { place: Place { name: "%Saves%/".into(), folder: d.clone(), patterns: vec!["*.sav".into()], deep: true }, files: Default::default() };
        sky.files.lock().unwrap().insert("%Saves%/a/one.sav".into(), (5_000, b"cloud".to_vec()));
        sky.files.lock().unwrap().insert("%Mac%/x.sav".into(), (9_000, b"mac".to_vec()));
        let t = Quiet::default();
        let go = |what: &str, seen: &Value| call(&sky, what, &json!({ "app": "1", "seen": seen }), &t).unwrap();
        // Nothing here yet: down.
        assert_eq!(go("cloud_look", &Value::Null)["verdict"], "down");
        let seen = go("cloud_down", &Value::Null)["seen"].clone();
        assert_eq!(std::fs::read(d.join("a/one.sav")).unwrap(), b"cloud");
        assert_eq!(go("cloud_look", &seen)["verdict"], "same");
        // Played here: up; other files stay out.
        std::fs::write(d.join("a/one.sav"), "played").unwrap();
        std::fs::write(d.join("log.txt"), "no save").unwrap();
        assert_eq!(go("cloud_look", &seen)["verdict"], "up");
        let seen = go("cloud_up", &seen)["seen"].clone();
        assert_eq!(sky.files.lock().unwrap()["%Saves%/a/one.sav"].1, b"played");
        assert!(!sky.files.lock().unwrap().contains_key("%Saves%/log.txt"));
        assert_eq!(go("cloud_look", &seen)["verdict"], "same");
        // Both sides: the user decides.
        std::fs::write(d.join("a/one.sav"), "here again").unwrap();
        sky.files.lock().unwrap().insert("%Saves%/a/one.sav".into(), (99_000, b"other phone".to_vec()));
        assert_eq!(go("cloud_look", &seen)["verdict"], "ask");
    }

    #[test]
    fn wrong_names_from_the_cloud_go_nowhere() {
        let p = [Place { name: "".into(), folder: "/saves".into(), patterns: vec![], deep: true }];
        assert_eq!(target(&p, "a\\b.sav"), Some("/saves/a/b.sav".into()));
        assert_eq!(target(&p, "../../etc/x"), None);
    }

    #[test]
    fn the_note_of_steam_is_no_save() {
        let d = folder("note");
        for f in ["steam_autocloud.vdf", "one.sav"] { std::fs::write(d.join(f), "x").unwrap(); }
        let p = Place { folder: d.clone(), name: "%A%".into(), patterns: vec!["*".into()], deep: true };
        assert_eq!(local(&[p.clone()]).keys().collect::<Vec<_>>(), ["%A%one.sav"]);
        assert!(target(&[p], "%A%7/steam_autocloud.vdf").is_none());
    }

    #[test]
    fn patterns() {
        assert!(matches("save*.dat", "Save01.DAT") && matches("?.sav", "a.sav") && !matches("?.sav", "ab.sav") && !matches("*.sav", "a.txt"));
    }
}
