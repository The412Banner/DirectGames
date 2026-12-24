//! What an installation remembers, in one small file in the game's folder (`.directgames.json`):
//! the names of its files and what was in them. So an update leaves alone what has not changed,
//! deletes only what the store itself had brought, and a stopped one can go on.

use super::{inside, says, Res};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};

const NAME: &str = ".directgames.json";

#[derive(Debug, Default)]
pub struct Notes {
    file: PathBuf,
    store: String,
    app: String,
    /// What is installed, and with which language and extras; empty while nothing is.
    pub version: String,
    pub choice: String,
    /// Name -> what was in it (a checksum).
    pub files: HashMap<String, String>,
    /// Names a stopped installation may have left.
    coming: Vec<String>,
}

/// One file of the wanted version.
pub struct Want<'a> { pub name: &'a str, pub mark: &'a str, pub bytes: u64 }

impl Notes {
    pub fn read(folder: &Path, store: &str, app: &str) -> Res<Notes> {
        let mut n = Notes { file: folder.join(NAME), store: store.into(), app: app.into(), ..Default::default() };
        let Ok(text) = std::fs::read_to_string(&n.file) else { return Ok(n) };
        // A broken file is the same as none: everything is checked again, nothing deleted.
        let Ok(v) = serde_json::from_str::<Value>(&text) else { return Ok(n) };
        if v["store"] != store || v["app"] != app { return Err(says("There is another game in this folder")); }
        n.version = super::text(&v, "version");
        n.choice = super::text(&v, "choice");
        n.files = v["files"].as_object().into_iter().flatten().map(|(k, x)| (k.clone(), x.as_str().unwrap_or_default().into())).collect();
        n.coming = super::strings(&v["coming"]);
        Ok(n)
    }

    fn write(&self) -> Res<()> {
        let files: Map<String, Value> = self.files.iter().map(|(k, v)| (k.clone(), json!(v))).collect();
        let next = self.file.with_extension("new");
        std::fs::write(&next, json!({ "store": self.store, "app": self.app, "version": self.version, "choice": self.choice, "files": files, "coming": self.coming }).to_string())?;
        Ok(std::fs::rename(next, &self.file)?)
    }

    /// Gives the names the spelling they have here already, and folders one spelling only: for
    /// Windows "Data" and "data" are the same, for Linux they are two.
    pub fn spell<'a>(&self, names: impl Iterator<Item = &'a mut String>) {
        let mut known: HashMap<String, String> = HashMap::new();
        let mut learn = |name: &str| {
            let mut out = String::new();
            for part in name.split('/').filter(|p| !p.is_empty() && *p != ".") {
                if !out.is_empty() { out.push('/'); }
                let key = format!("{}{}", out.to_lowercase(), part.to_lowercase());
                out = known.entry(key).or_insert_with(|| format!("{out}{part}")).clone();
            }
            out
        };
        let mut old: Vec<&String> = self.files.keys().chain(&self.coming).collect();
        old.sort();
        for n in old { learn(n); }
        for n in names { *n = learn(&n.replace('\\', "/")); }
    }

    /// Whether everything wanted is installed already; then the user wants it checked.
    pub fn is(&self, version: &str, choice: &str) -> bool { !self.version.is_empty() && self.version == version && self.choice == choice && self.coming.is_empty() }

    /// Whether this file is the same as in the version that is here. A game may have changed it
    /// since (settings), so an update does not look into it.
    pub fn same(&self, w: &Want) -> bool {
        !w.mark.is_empty() && self.files.get(w.name).is_some_and(|m| m == w.mark) && self.path(w.name).is_some_and(|p| p.symlink_metadata().is_ok_and(|m| m.is_file()))
    }

    fn folder(&self) -> &Path { self.file.parent().unwrap_or(Path::new("/")) }
    fn path(&self, name: &str) -> Option<PathBuf> { inside(self.folder(), name).ok() }

    /// Before the first byte: is there room, and which names may appear from now on.
    pub fn begin(&mut self, load: &[Want]) -> Res<()> {
        std::fs::create_dir_all(self.folder())?;
        let size = |p: PathBuf| p.symlink_metadata().map_or(0, |m| m.len());
        let (mut more, mut most) = (0i64, 0);
        for w in load {
            let Some(p) = self.path(w.name) else { return Err(says("The store named a wrong file")) };
            let here = size(p.clone());
            // The old file goes when the new one is whole, so its room is needed for a while.
            most = most.max(here);
            more += w.bytes as i64 - here as i64 - room_on_disk(&with_part(&p)) as i64;
        }
        let need = (more.max(0) as u64).saturating_add(most);
        if let Some(free) = free(self.folder()) { if need > free { return Err(says(format!("There is not enough space: {} more needed", megabytes(need - free)))); } }
        let known: HashSet<&str> = self.files.keys().map(String::as_str).collect();
        let mut coming: HashSet<String> = self.coming.drain(..).collect();
        coming.extend(load.iter().filter(|w| !known.contains(w.name)).map(|w| w.name.into()));
        self.coming = coming.into_iter().collect();
        // From now on nobody knows what is in them until all is done.
        for w in load { if let Some(m) = self.files.get_mut(w.name) { m.clear(); } }
        self.write()
    }

    /// All files are whole: those the new version does not have any more go.
    pub fn finish(mut self, version: &str, choice: &str, all: &[Want]) -> Res<()> {
        let keep: HashSet<String> = all.iter().map(|w| w.name.to_lowercase()).collect();
        let old: Vec<String> = self.files.keys().cloned().chain(self.coming.drain(..)).collect();
        for name in old {
            if !keep.contains(&name.to_lowercase()) { self.delete(&name); }
            self.delete(&format!("{name}{}", crate::store_dl::PART));
        }
        self.files = all.iter().map(|w| (w.name.into(), w.mark.into())).collect();
        self.version = version.into();
        self.choice = choice.into();
        self.write()
    }

    /// One file, never through a link, and the folders that are empty after it.
    fn delete(&self, name: &str) {
        let Some(p) = self.path(name) else { return };
        let root = self.folder();
        let real = p.ancestors().skip(1).take_while(|a| *a != root).all(|a| a.symlink_metadata().is_ok_and(|m| m.is_dir()));
        if !real || !p.symlink_metadata().is_ok_and(|m| m.is_file()) || std::fs::remove_file(&p).is_err() { return; }
        for a in p.ancestors().skip(1).take_while(|a| *a != root) { if std::fs::remove_dir(a).is_err() { break; } }
    }
}

fn with_part(p: &Path) -> PathBuf { let mut n = p.as_os_str().to_owned(); n.push(crate::store_dl::PART); n.into() }
/// What a file takes; one written out of order has holes.
fn room_on_disk(p: &Path) -> u64 { use std::os::unix::fs::MetadataExt; p.symlink_metadata().map_or(0, |m| (m.blocks() * 512).min(m.len())) }

fn megabytes(n: u64) -> String { if n >= 1 << 30 { format!("{:.1} GB", n as f64 / (1u64 << 30) as f64) } else { format!("{} MB", (n >> 20) + 1) } }

/// Free bytes where `p` is.
pub fn free(p: &Path) -> Option<u64> {
    use std::os::unix::ffi::OsStrExt;
    let c = std::ffi::CString::new(p.as_os_str().as_bytes()).ok()?;
    let mut s: libc::statvfs = unsafe { std::mem::zeroed() };
    // SAFETY: both pointers are valid for the call.
    if unsafe { libc::statvfs(c.as_ptr(), &mut s) } != 0 { return None; }
    #[allow(clippy::unnecessary_cast)]
    Some(s.f_bavail as u64 * s.f_frsize as u64)
}

/// The user's folder of the game's Windows.
pub fn profile(prefix: &Path) -> PathBuf {
    let users = prefix.join("drive_c/users");
    let mut all: Vec<_> = std::fs::read_dir(&users).into_iter().flatten().flatten().map(|e| e.file_name().to_string_lossy().into_owned()).filter(|n| !n.eq_ignore_ascii_case("public")).collect();
    all.sort_by_key(|n| (n != "player", n.clone()));
    users.join(all.first().map_or("player", String::as_str))
}

/// The engine's words for the user; `code` is the web's answer in them, if there was one.
pub fn broken(error: &str) -> (super::Wrong, Option<u16>) {
    let code = crate::store_dl::gog::engine::http_status_in(error);
    let full = error.contains("os error 28") || error.contains("No space");
    (match code {
        _ if full => says("There is not enough space"),
        Some(c) => super::http::refusal(&super::http::Refused { code: if c == 401 { 403 } else { c }, body: String::new() }),
        None if error.contains("os error") && ["create", "write", "rename", "folder", "open"].iter().any(|w| error.contains(w)) => says("A file could not be written"),
        None => says("The connection broke off"),
    }, code)
}

/// Hands on how far it is, but not more often than a screen can show.
pub struct Pace<'a> { pub task: &'a dyn super::Task, pub total: u64, last: std::sync::Mutex<Option<std::time::Instant>> }
impl<'a> Pace<'a> {
    pub fn new(task: &'a dyn super::Task, total: u64) -> Self { Pace { task, total, last: Default::default() } }
    pub fn at(&self, done: u64) {
        let Ok(mut last) = self.last.lock() else { return };
        if done < self.total && last.is_some_and(|t| t.elapsed().as_millis() < 250) { return; }
        *last = Some(std::time::Instant::now());
        drop(last);
        self.task.at(done.min(self.total), self.total);
    }
}

#[cfg(test)]
mod tests {
    use super::super::testing::folder;
    use super::*;

    fn w<'a>(name: &'a str, mark: &'a str) -> Want<'a> { Want { name, mark, bytes: 1 } }

    #[test]
    fn only_what_the_store_brought_goes_and_never_through_a_link() {
        let (d, other) = (folder("notes"), folder("notes-other"));
        std::fs::write(other.join("x"), "mine").unwrap();
        for f in ["Data/a", "Data/old/b", "save"] { let p = d.join(f); std::fs::create_dir_all(p.parent().unwrap()).unwrap(); std::fs::write(p, "1").unwrap(); }
        std::os::unix::fs::symlink(&other, d.join("link")).unwrap();
        let mut n = Notes::read(&d, "GOG", "1").unwrap();
        n.begin(&[w("Data/a", "1"), w("Data/old/b", "2"), w("link/x", "3")]).unwrap();
        // Stopped; a new start knows the names.
        let n = Notes::read(&d, "GOG", "1").unwrap();
        assert!(n.coming.len() == 3 && !n.is("", ""));
        n.finish("v1", "en", &[w("Data/a", "1"), w("Data/old/b", "2"), w("link/x", "3")]).unwrap();
        let n = Notes::read(&d, "GOG", "1").unwrap();
        assert!(n.is("v1", "en") && !n.is("v2", "en") && n.same(&w("Data/a", "1")) && !n.same(&w("Data/a", "9")));
        let mut names = ["data/A".to_string(), "DATA\\new/c".into()];
        n.spell(names.iter_mut());
        assert_eq!(names, ["Data/a", "Data/new/c"]);
        n.finish("v2", "en", &[w("data/A", "1")]).unwrap();
        assert!(d.join("Data/a").exists() && d.join("save").exists() && !d.join("Data/old").exists());
        assert_eq!(std::fs::read(other.join("x")).unwrap(), b"mine");
        assert!(Notes::read(&d, "GOG", "2").is_err());
    }

    #[test]
    fn too_big_is_said_before_the_first_byte() {
        let d = folder("notes-big");
        let e = Notes::read(&d, "GOG", "1").unwrap().begin(&[Want { name: "a", mark: "", bytes: 1 << 60 }]).unwrap_err();
        assert!(e.to_string().contains("not enough space"), "{e}");
        assert!(!d.join(NAME).exists());
    }
}
