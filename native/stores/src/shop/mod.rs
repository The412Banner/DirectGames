//! The game stores as the app sees them: one trait, one door ([`call`]). Everything a store does is
//! in here; the Android side draws, keeps the sign-ins encrypted and passes text along.
//!
//! No Android parts, so all of it runs and is tested on any machine (`cargo test`).

pub mod amazon;
pub mod disk;
pub mod door;
pub mod ea;
pub mod epic;
pub mod gog;
mod gog_social;
pub mod http;
pub mod parts;
pub mod qr;
pub mod steam;
mod ubisoft;
pub mod steam_start;
pub mod sync;
#[cfg(test)]
pub mod web;
pub mod xbox;

use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

/// What went wrong, in a short plain sentence for the user.
#[derive(Debug, Clone, PartialEq)]
pub enum Wrong {
    /// The user has to sign in again.
    SignedOut,
    /// The user stopped it.
    Stopped,
    Says(String),
}

impl std::fmt::Display for Wrong {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self { Wrong::SignedOut => write!(f, "Sign in again"), Wrong::Stopped => write!(f, "Stopped"), Wrong::Says(s) => write!(f, "{s}") }
    }
}
impl std::error::Error for Wrong {}
impl From<std::io::Error> for Wrong {
    fn from(e: std::io::Error) -> Self {
        Wrong::Says(match e.raw_os_error() { Some(28) => "There is not enough space".into(), Some(30) | Some(13) => "The folder cannot be written".into(), _ => format!("A file could not be read or written ({})", e.kind()) })
    }
}
impl From<serde_json::Error> for Wrong { fn from(_: serde_json::Error) -> Self { says("The store gave an answer we do not understand") } }
pub fn says(s: impl Into<String>) -> Wrong { Wrong::Says(s.into()) }
pub type Res<T> = Result<T, Wrong>;

/// Where a store keeps what it needs to sign in again. The app encrypts it.
pub trait Vault: Send + Sync {
    fn read(&self) -> Value;
    fn write(&self, v: &Value);
}

/// One long job: how far it is, and whether the user has stopped it.
pub trait Task: Send + Sync {
    fn stop(&self) -> &AtomicBool;
    /// Bytes on disk, done and in all.
    fn at(&self, done: u64, total: u64);
    /// Something else than loading ("Checking files"); None: loading again.
    fn says(&self, _what: Option<&str>) {}
    fn check(&self) -> Res<()> { if self.stop().load(Ordering::Relaxed) { Err(Wrong::Stopped) } else { Ok(()) } }
}

/// A language or an extra (DLC and the like).
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Part { pub id: String, pub name: String, pub bytes: u64, pub on: bool }

/// A game of the account. `data` is for the store alone and comes back with every request.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Owned { pub app: String, pub title: String, pub cover: Option<String>, pub wide: Option<String>, pub logo: Option<String>, pub steam: Option<u32>, pub data: Value }

/// What an installation would be: bytes on disk and over the net, without the extras.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Offer { pub version: String, pub bytes: u64, pub download: u64, pub languages: Vec<Part>, pub extras: Vec<Part> }

/// What the user wants.
#[derive(Debug, Clone, Default)]
pub struct Wish { pub folder: PathBuf, pub language: Option<String>, pub extras: Vec<String> }

/// What came of it. `exe` and `folder` (to start in) are relative to the game's folder, with '/'.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Installed { pub version: String, pub exe: Option<String>, pub arguments: String, pub options: Map<String, Value> }

pub enum SignIn {
    /// The store's own page in a panel of the app; [`Shop::signed`] sees every address, and the page's text when `reads`.
    Web { url: String, agent: Option<String>, reads: bool },
    /// The same, but it is a script of ours that says what the page holds.
    Asked { url: String, script: &'static str },
    /// Steam: name and password, or a code for the phone app; see `more`.
    Steam,
    /// Xbox: pages that talk with the engine while they are shown; see `xbox`.
    Pages,
}

/// What a game is started with. The store may change all of it.
#[derive(Debug, Clone, Default)]
pub struct Start {
    pub app: String,
    /// The installed version and the user's choices for this game (`Origin.options`).
    pub version: String,
    pub options: Map<String, Value>,
    /// The game's folder, its program, and drive_c's parent (the Wine prefix).
    pub folder: PathBuf,
    pub exe: PathBuf,
    pub prefix: PathBuf,
    /// The folder of files the app loads on demand and shares between games.
    pub parts: PathBuf,
    /// The language of the phone ("en-US").
    pub language: String,
    pub arguments: Vec<String>,
    pub env: Vec<(String, String)>,
    /// A program to start instead: its Windows path and its arguments.
    pub instead: Option<Vec<String>>,
    /// DLLs that have to be the game's own ("steam_api64=n,b").
    pub overrides: Vec<String>,
    /// Registry values: file ("user" or "system"), key, name (None = the key's own), value as it stands in Wine's file.
    pub registry: Vec<(String, String, Option<String>, String)>,
}

/// One saved file in the cloud, by its name there. Time in milliseconds since 1970.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct CloudFile { pub name: String, pub modified: i64, pub bytes: u64 }

/// A store that keeps saves.
pub trait Cloud {
    /// Folders of the game's Windows with the beginning of the names in the cloud ("" = none), and which files count.
    fn places(&self, start: &Start) -> Res<Vec<Place>>;
    fn list(&self, app: &str) -> Res<Vec<CloudFile>>;
    fn get(&self, app: &str, file: &CloudFile, to: &Path) -> Res<()>;
    fn put(&self, app: &str, files: &[(String, PathBuf)]) -> Res<()>;
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Place { pub name: String, pub folder: PathBuf, /// File name patterns with * and ?; empty = all.
    pub patterns: Vec<String>, pub deep: bool }

/// One store.
pub trait Shop: Send + Sync {
    /// The account's name; None while nobody is signed in. Quick, no net.
    fn account(&self) -> Option<String>;
    fn sign_in(&self) -> SignIn;
    /// True once signed in with what this address (or page) holds.
    fn signed(&self, _url: &str, _page: Option<&str>) -> Res<bool> { Ok(false) }
    fn sign_out(&self);
    fn owned(&self) -> Res<Vec<Owned>>;
    fn offer(&self, game: &Owned, language: Option<&str>) -> Res<Offer>;
    /// New installation, going on after a stop, update and repair in one.
    fn install(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed>;
    fn newest(&self, game: &Owned) -> Res<Option<String>>;
    fn prepare(&self, _start: &mut Start, _task: &dyn Task) -> Res<()> { Ok(()) }
    fn cloud(&self) -> Option<&dyn Cloud> { None }
    /// What only this store has (friends, achievements, guides ...).
    fn more(&self, _what: &str, _args: &Value, _task: &dyn Task) -> Res<Value> { Err(says("This store does not have that")) }
}

// ---- text in, text out

fn text(v: &Value, k: &str) -> String { v[k].as_str().unwrap_or_default().to_string() }
fn some(v: &Value, k: &str) -> Option<String> { v[k].as_str().filter(|s| !s.is_empty()).map(Into::into) }

impl Owned {
    pub fn read(v: &Value) -> Owned {
        Owned { app: text(v, "app"), title: text(v, "title"), cover: some(v, "cover"), wide: some(v, "wide"), logo: some(v, "logo"), steam: v["steam"].as_u64().filter(|&n| n > 0).map(|n| n as u32), data: v.get("data").cloned().unwrap_or(Value::Null) }
    }
    pub fn write(&self) -> Value { json!({ "app": self.app, "title": self.title, "cover": self.cover, "wide": self.wide, "logo": self.logo, "steam": self.steam, "data": self.data }) }
}

fn parts(p: &[Part]) -> Value { p.iter().map(|p| json!({ "id": p.id, "name": p.name, "bytes": p.bytes, "on": p.on })).collect() }

impl Start {
    pub fn read(v: &Value) -> Start {
        Start {
            app: text(v, "app"), version: text(v, "version"), options: v["options"].as_object().cloned().unwrap_or_default(), folder: text(v, "folder").into(), exe: text(v, "exe").into(),
            prefix: text(v, "prefix").into(), parts: text(v, "parts").into(), language: text(v, "language"), arguments: strings(&v["arguments"]), ..Default::default()
        }
    }
    pub fn write(&self) -> Value {
        json!({
            "exe": self.exe, "arguments": self.arguments, "env": self.env.iter().map(|(k, v)| json!([k, v])).collect::<Vec<_>>(), "instead": self.instead, "overrides": self.overrides,
            "registry": self.registry.iter().map(|(f, k, n, v)| json!([f, k, n, v])).collect::<Vec<_>>(), "options": self.options,
        })
    }
    /// A choice of the user; `usual` when he made none.
    pub fn on(&self, option: &str, usual: bool) -> bool { match self.options.get(option).and_then(Value::as_str) { Some("on") => true, Some("off") => false, _ => usual } }
    pub fn drive_c(&self) -> PathBuf { self.prefix.join("drive_c") }
}

pub fn strings(v: &Value) -> Vec<String> { v.as_array().map(|a| a.iter().filter_map(|x| x.as_str().map(Into::into)).collect()).unwrap_or_default() }

/// A name from a store, below `root`; it can never lead out of there.
pub fn inside(root: &Path, name: &str) -> Res<PathBuf> {
    let clean = name.replace('\\', "/");
    let parts: Vec<&str> = clean.split('/').filter(|p| !p.is_empty() && *p != ".").collect();
    if parts.is_empty() || parts.iter().any(|p| *p == ".." || p.contains('\0') || p.contains(':')) { return Err(says("The store named a wrong file")); }
    Ok(parts.iter().fold(root.to_path_buf(), |a, p| a.join(p)))
}

/// `name` below `root` as it is spelled on disk (Windows does not care, Linux does); None when it is not there.
pub fn find(root: &Path, name: &str) -> Option<PathBuf> {
    let mut at = root.to_path_buf();
    for part in name.replace('\\', "/").split('/').filter(|p| !p.is_empty() && *p != ".") {
        let exact = at.join(part);
        if exact.symlink_metadata().is_ok() { at = exact; continue; }
        at = std::fs::read_dir(&at).ok()?.flatten().find(|e| e.file_name().to_string_lossy().eq_ignore_ascii_case(part))?.path();
    }
    Some(at)
}

/// The door from the app: a store, what to do and its arguments, all as text.
pub fn call(shop: &dyn Shop, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
    let game = || Owned::read(&args["game"]);
    Ok(match what {
        "account" => json!(shop.account()),
        "sign_in" => match shop.sign_in() { SignIn::Web { url, agent, reads } => json!({ "url": url, "agent": agent, "reads": reads }), SignIn::Asked { url, script } => json!({ "url": url, "agent": null, "reads": true, "script": script }), SignIn::Steam => json!({}), SignIn::Pages => json!({ "pages": true }) },
        "signed" => json!(shop.signed(&text(args, "url"), args["page"].as_str())?),
        "sign_out" => { shop.sign_out(); Value::Null }
        "owned" => shop.owned()?.iter().map(Owned::write).collect(),
        "offer" => { let o = shop.offer(&game(), args["language"].as_str())?; json!({ "version": o.version, "bytes": o.bytes, "download": o.download, "languages": parts(&o.languages), "extras": parts(&o.extras) }) }
        "install" => {
            let wish = Wish { folder: text(args, "folder").into(), language: some(args, "language"), extras: strings(&args["extras"]) };
            let i = shop.install(&game(), &wish, task)?;
            json!({ "version": i.version, "exe": i.exe, "arguments": i.arguments, "options": i.options })
        }
        "newest" => json!(shop.newest(&game())?),
        "prepare" => { let mut s = Start::read(args); shop.prepare(&mut s, task)?; s.write() }
        "cloud" => json!(shop.cloud().is_some()),
        "cloud_look" | "cloud_down" | "cloud_up" => sync::call(shop.cloud().ok_or_else(|| says("This store keeps no saves"))?, what, args, task)?,
        _ => shop.more(what, args, task)?,
    })
}

#[cfg(test)]
pub mod testing {
    use super::*;
    use std::sync::Mutex;
    #[derive(Default)]
    pub struct Box(pub Mutex<Value>);
    impl Vault for Box { fn read(&self) -> Value { self.0.lock().unwrap().clone() } fn write(&self, v: &Value) { *self.0.lock().unwrap() = v.clone(); } }
    #[derive(Default)]
    pub struct Quiet(pub AtomicBool, pub Mutex<(u64, u64)>);
    impl Task for Quiet { fn stop(&self) -> &AtomicBool { &self.0 } fn at(&self, d: u64, t: u64) { *self.1.lock().unwrap() = (d, t); } }
    pub fn folder(name: &str) -> PathBuf { let d = std::env::temp_dir().join(format!("dgstores-{}-{name}", std::process::id())); let _ = std::fs::remove_dir_all(&d); std::fs::create_dir_all(&d).unwrap(); d }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_never_lead_out() {
        let r = Path::new("/games/a");
        assert_eq!(inside(r, "bin\\x64/./game.exe").unwrap(), r.join("bin/x64/game.exe"));
        for bad in ["../b", "a/../../b", "", "C:\\x", "a\0b", "/"] { assert!(inside(r, bad).is_err(), "{bad}"); }
    }

    #[test]
    fn names_are_found_in_any_spelling() {
        let d = testing::folder("find");
        std::fs::create_dir_all(d.join("Bin/Win64")).unwrap();
        std::fs::write(d.join("Bin/Win64/Game.EXE"), "x").unwrap();
        assert_eq!(find(&d, "bin\\win64\\game.exe"), Some(d.join("Bin/Win64/Game.EXE")));
        assert_eq!(find(&d, "bin/none"), None);
    }

    #[test]
    fn a_start_survives_the_door() {
        let mut s = Start::read(&json!({ "app": "1", "folder": "/g", "exe": "/g/a.exe", "prefix": "/p", "options": { "eos": "off" }, "arguments": ["-x"] }));
        assert!(!s.on("eos", true) && s.on("other", true));
        s.env.push(("A".into(), "1".into()));
        assert_eq!(s.write()["env"], json!([["A", "1"]]));
    }
}
