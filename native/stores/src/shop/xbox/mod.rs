//! The Xbox store: PC games the account owns or has through Game Pass.
//!
//! Microsoft's sign-in, licences, the decryption of its packages and what a running game asks for are
//! the work of the Xodus backend (see [`backend`]): two programs and six Windows DLLs, loaded once
//! when the store is first used (`more("parts")`). Here is what drives them, and the public catalog.
//!
//! Beyond the trait:
//! - `more("parts", {"parts": folder})`: `[{name, bytes, url, sha256, ready, folder}]`. The app loads
//!   `url`, checks it, unpacks it into `folder` and then puts a file `ready` in there.
//! - Signing in: `more("log_in")` runs until it is done (true). Meanwhile the events "page" say what
//!   the app's panel does: `{session, open, headers, agent, script, hosts}` (a fresh page; `script`
//!   runs before the page's own; only `hosts` may be shown), `{session, run}` (JavaScript for the
//!   page), `{close: true}`. The script calls `dg.postMessage(text)`; that goes back with
//!   `more("page", {session, text})`. Closing the panel stops the job.
//! - `more("status")`: `{reached, outage}`. In an outage games stay black while they try to sign in.
//! - `more("saves", {prefix, folder, wine, env})` when the game has closed or shall close, while Wine
//!   still runs: brings its last saves to the cloud. `{left}`: how many did not make it.
//! - `more("ended")` when Wine is gone: ends what `prepare` started. Always call it.
//! - Options: `saves` (off): cloud saves; `runtime` (on): our Xbox DLL also where the game brings Microsoft's.

mod backend;
mod catalog;
mod launch;
mod manifest;
mod stream;

use super::{door, http, says, Installed, Offer, Owned, Res, Shop, SignIn, Start, Task, Vault, Wish, Wrong};
use backend::{Backend, Slots};
use serde_json::{json, Map, Value};
use std::path::{Path, PathBuf};
use std::sync::mpsc::{channel, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// The backend package (tools/xbox-package.sh makes it). A new one gets a new name.
const PACKAGE: (&str, &str, &str, u64) = ("xbox-1", "https://github.com/The412Banner/Nightlies/releases/download/directgames-parts/xbox-1.tar.zst", "2c6fe8aa5556ae9223f3ae61474529b8fc333edbc5c6f08eb956d2e4ea14a0db", 12_633_369);
/// The backend's own description of a finished installation, and its mark of an update that is not.
const COMPLETE: &str = ".xodus-streaming.msixvc";
const HALF: &str = ".nexus-update-incomplete-v1";
const OURS: &str = ".directgames.json";

const AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; MSAppHost/3.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/70.0.3538.102 Safari/537.36 Edge/18.26100";
const HOSTS: [&str; 6] = ["login.live.com", "account.live.com", "login.microsoftonline.com", "login.microsoft.com", "account.microsoft.com", "sisu.xboxlive.com"];
/// Microsoft's page thinks it runs inside Windows and reports there; the last page holds the result.
const SCRIPT: &str = "if(window===window.top){Object.defineProperty(globalThis.external,'notify',{value:p=>{if(typeof p==='string')dg.postMessage(p)}});\
if(location.host==='login.live.com'&&location.pathname==='/ppsecure/post.srf')addEventListener('load',()=>{if(globalThis.ServerData)dg.postMessage(JSON.stringify(globalThis.ServerData))})}";

type Tell = Box<dyn Fn(&str, &Value) + Send + Sync>;

pub struct Xbox {
    slots: Arc<Slots>,
    /// Our own folder for what the backend and running games need.
    home: PathBuf,
    parts: Mutex<PathBuf>,
    catalog: String,
    tell: Tell,
    page: Mutex<Option<Sender<(u64, String)>>>,
    game: Mutex<Option<launch::Running>>,
    /// The right to stream, and the console a streamed game runs on.
    pass: Mutex<Option<stream::Pass>>,
    stream: Mutex<Option<stream::Console>>,
}

impl Xbox {
    pub fn new(vault: Arc<dyn Vault>) -> Self {
        let files = Path::new(door::files());
        Xbox::at(vault, files.join("xbox"), files.join("parts"), catalog::CATALOG, Box::new(|what, data| door::event("XBOX", what, data)))
    }

    fn at(vault: Arc<dyn Vault>, home: PathBuf, parts: PathBuf, catalog: &str, tell: Tell) -> Self {
        Xbox { slots: Arc::new(Slots::new(vault)), home, parts: Mutex::new(parts), catalog: catalog.into(), tell, page: Mutex::new(None), game: Mutex::new(None), pass: Mutex::new(None), stream: Mutex::new(None) }
    }

    fn package(&self) -> PathBuf { self.parts.lock().unwrap().join(PACKAGE.0) }
    /// The app may keep its shared parts elsewhere.
    fn parts_at(&self, folder: &Path) { if !folder.as_os_str().is_empty() { *self.parts.lock().unwrap() = folder.into(); } }
    fn backend(&self) -> Res<Backend> {
        let package = self.package();
        if !package.join("ready").is_file() { return Err(says("Xbox needs its download first")); }
        Ok(Backend { slots: self.slots.clone(), package, home: self.home.clone() })
    }
    /// Gets the backend when it is not here yet.
    fn load_package(&self, task: &dyn Task) -> Res<()> {
        let dir = self.package();
        if dir.join("ready").is_file() { return Ok(()); }
        super::parts::fetch(PACKAGE.1, &super::parts::Sum::Sha256(PACKAGE.2.into()), "Xbox", &dir, task)?;
        std::fs::write(dir.join("ready"), "1")?;
        task.says(None);
        Ok(())
    }
    /// The backend, for someone who is signed in.
    fn account_backend(&self) -> Res<Backend> { if self.account().is_none() { return Err(Wrong::SignedOut); } self.backend() }

    /// The newest package of a game.
    fn newest_package(&self, game: &Owned) -> Res<catalog::Package> {
        let (language, _) = locale();
        let Some(content) = game.data["content"].as_str() else { return Err(says("This game can only be streamed")) };
        let all = catalog::products(&self.catalog, &[game.app.clone()], &market(&game.data), &language)?;
        all.iter().find_map(catalog::package).filter(|p| p.content == content).ok_or_else(|| says("Microsoft no longer offers this game for the PC"))
    }

    /// Drives the backend through Microsoft's sign-in pages, which the app shows.
    fn log_in(&self, task: &dyn Task) -> Res<()> {
        self.load_package(task)?;
        let backend = self.backend()?;
        let (send, texts) = channel();
        *self.page.lock().unwrap() = Some(send);
        let mut c = backend.start(false, &["--external-webview-stdio", "login"], &self.home.join("run"), &self.home.join("tmp"))?;
        let end = Instant::now() + Duration::from_secs(600);
        let (mut session, mut pages) = (0, 0);
        loop {
            task.check()?;
            if Instant::now() > end { return Err(says("Signing in took too long")); }
            while let Ok((from, text)) = texts.try_recv() {
                if from == session && session != 0 && text.len() <= 65_536 { c.send(&json!({ "type": "ipc", "session": session, "payload": text }))?; }
            }
            let line = match c.lines.recv_timeout(Duration::from_millis(50)) {
                Ok(l) => l,
                Err(std::sync::mpsc::RecvTimeoutError::Timeout) => continue,
                Err(_) => break,
            };
            let Some(f) = line.strip_prefix("NEXUS_AUTH_V1 ").and_then(|l| serde_json::from_str::<Value>(l).ok()) else { continue };
            match f["type"].as_str().unwrap_or_default() {
                "ready" => c.send(&json!({ "type": "hello", "version": 1 }))?,
                "open" => {
                    let url = f["url"].as_str().filter(|u| trusted(u)).ok_or_else(|| says("Microsoft's sign-in led to an unknown page"))?;
                    session = f["session"].as_u64().unwrap_or(0);
                    pages += 1;
                    (self.tell)("page", &json!({ "session": session, "open": url, "headers": f["headers"], "agent": AGENT, "script": SCRIPT, "hosts": HOSTS }));
                }
                "close" => { session = 0; (self.tell)("page", &json!({ "close": true })); }
                "context" => {
                    let host = r#"{"PrivatePropertyBag":1,"PasswordlessConnect":1,"PreferAssociate":1,"ChromelessUI":0}"#;
                    let answer = json!({ "type": "callback", "value": { "name": "CloudExperienceHost.getContext", "args": ["CloudExperienceHost", "TokenBroker", "TokenBroker", host], "context": f["context"] } });
                    (self.tell)("page", &json!({ "session": session, "run": format!("globalThis['CloudExperienceHost.Bridge.dispatchMessage']({})", json!(answer.to_string())) }));
                }
                _ => {}
            }
        }
        c.done(Duration::from_secs(5))?;
        if pages == 0 { return Err(says("Signing in did not work")); }
        let account = backend.ask(&["account", "--json"], Duration::from_secs(30))?;
        let user = account["username"].as_str().filter(|u| !u.is_empty()).ok_or_else(|| says("Signing in did not work"))?.to_string();
        // The player's name is nicer than half a mail address, but not needed.
        let name = backend.ask(&["profile", "--json"], Duration::from_secs(30)).ok().and_then(|p| p["gamertag"].as_str().map(|g| g.trim().to_string())).filter(|g| !g.is_empty());
        self.slots.change(|v| { v["user"] = json!(user); v["name"] = json!(name); });
        Ok(())
    }

    /// Loads or completes the game's files with the backend.
    fn load(&self, game: &Owned, folder: &Path, content: &str, task: &dyn Task) -> Res<()> {
        let folder = folder.to_str().ok_or_else(|| says("The folder's name does not work here"))?;
        let mut c = self.account_backend()?.start(false, &["streaming", &game.app, folder, "--market", &market(&game.data), "--progress-json", "--control-stdin", "--selected-content-id", content, "--parallel", "32"], &self.home.join("run"), &self.home.join("tmp"))?;
        let (mut complete, mut phase) = (false, String::new());
        loop {
            let line = match c.next(task, Instant::now() + Duration::from_secs(1800)) {
                Ok(Some(l)) => l,
                Ok(None) => break,
                Err(w) => {
                    // It keeps what it has; a moment to finish the piece at hand saves loading it again.
                    if w == Wrong::Stopped && c.send(&json!({ "schema": 1, "command": "pause" })).is_ok() { std::thread::sleep(Duration::from_millis(800)); }
                    c.kill();
                    return Err(w);
                }
            };
            let Some(p) = line.strip_prefix("NEXUS_PROGRESS ").and_then(|l| serde_json::from_str::<Value>(l).ok()) else { continue };
            let now = p["phase"].as_str().unwrap_or_default();
            if now != phase {
                phase = now.into();
                task.says(match now { "initializing" | "metadata" => Some("Reading the list of files"), "finalizing" => Some("Finishing"), _ => None });
            }
            if now == "downloading" { task.at(p["completedBytes"].as_u64().unwrap_or(0), p["totalBytes"].as_u64().unwrap_or(0)); }
            complete |= now == "complete";
        }
        c.done(Duration::from_secs(15))?;
        if complete { Ok(()) } else { Err(c.wrong()) }
    }

    /// Whether Microsoft's sign-in answers, and what its own status page says.
    fn status(&self) -> (bool, bool) {
        let quick = |url: &str| http::send(http::client().get(url).timeout(Duration::from_secs(7)));
        std::thread::scope(|s| {
            let servers = ["https://title.mgt.xboxlive.com/titles/default/endpoints?type=1", "https://device.auth.xboxlive.com/"].map(|u| s.spawn(move || quick(u).is_ok_and(|a| a.map_or_else(|r| r.code < 500, |_| true))));
            let feed = s.spawn(move || quick("https://xnotify.xboxlive.com/servicestatusv6/US/en-US").ok().and_then(Result::ok).and_then(|a| a.text().ok()));
            let up = servers.map(|t| t.join().unwrap_or(false));
            let feed = feed.join().ok().flatten();
            (up.contains(&true) || feed.is_some(), up.contains(&false) && feed.is_some_and(|f| sign_in_down(&f)))
        })
    }
}

/// Whether Microsoft's status list names a problem with signing in.
fn sign_in_down(xml: &str) -> bool {
    xml.split("<Scenario>").skip(1).map(|s| s.split("</Scenario>").next().unwrap_or(s)).find(|s| s.contains("<Name>Sign-in</Name>"))
        .and_then(|s| s.split("<Status><Name>").nth(1)?.split('<').next()).is_some_and(|state| !state.eq_ignore_ascii_case("none"))
}

fn trusted(url: &str) -> bool { url.strip_prefix("https://").and_then(|r| r.split(['/', '?', '#']).next()).is_some_and(|h| HOSTS.contains(&h)) }

/// The phone's language ("en-US") and country, which decides what the store offers.
fn locale() -> (String, String) {
    #[allow(unused_mut)]
    let mut tag = String::new();
    #[cfg(target_os = "android")]
    for name in [c"persist.sys.locale", c"ro.product.locale"] {
        let mut b = [0u8; libc::PROP_VALUE_MAX as usize];
        // SAFETY: the buffer has the size the system asks for.
        let n = unsafe { libc::__system_property_get(name.as_ptr(), b.as_mut_ptr().cast()) };
        if n > 0 { tag = String::from_utf8_lossy(&b[..n as usize]).split(',').next().unwrap_or_default().into(); break; }
    }
    split_locale(&tag)
}
fn split_locale(tag: &str) -> (String, String) {
    let mut p = tag.split(['-', '_']);
    let language = p.next().filter(|l| l.len() >= 2 && l.bytes().all(|b| b.is_ascii_alphabetic())).unwrap_or("en").to_lowercase();
    let country = p.find(|c| c.len() == 2 && c.bytes().all(|b| b.is_ascii_alphabetic())).unwrap_or("US").to_uppercase();
    (format!("{language}-{country}"), country)
}
fn market(data: &Value) -> String { data["market"].as_str().filter(|m| m.len() == 2 && m.bytes().all(|b| b.is_ascii_uppercase())).map_or_else(|| locale().1, Into::into) }

fn note(folder: &Path) -> Value { std::fs::read(folder.join(OURS)).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null) }
fn write_note(folder: &Path, v: &Value) -> Res<()> { let next = folder.join(format!("{OURS}.new")); std::fs::write(&next, v.to_string())?; Ok(std::fs::rename(next, folder.join(OURS))?) }

impl Shop for Xbox {
    fn account(&self) -> Option<String> {
        let v = self.slots.vault.read();
        if v["slots"].as_object().map_or(true, Map::is_empty) { return None; }
        if let Some(n) = v["name"].as_str().filter(|n| !n.is_empty()) { return Some(n.into()); }
        let user = v["user"].as_str().filter(|u| !u.is_empty())?;
        // Never the whole address.
        Some(format!("{}•••{}", user.chars().next()?, user.find('@').map_or("", |i| &user[i..])))
    }

    fn sign_in(&self) -> SignIn { SignIn::Pages }
    fn sign_out(&self) { drop(self.game.lock().unwrap().take()); self.forget_stream(); self.slots.clear(); }

    fn owned(&self) -> Res<Vec<Owned>> {
        let (language, market) = locale();
        let library = self.account_backend()?.ask(&["library", "--json", "--market", &market], Duration::from_secs(90))?;
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64);
        let mut access = catalog::access(&library, now)?;
        // Streaming comes on top; without it the games for the PC are still there.
        let lists = if self.catalog == catalog::CATALOG { catalog::LISTS.to_string() } else { format!("{}/lists", self.catalog) };
        let cloud = catalog::Cloud::load(&lists, &market).unwrap_or_default();
        // What was bought on a console is only in the list of what may be streamed.
        for id in self.titles(true).map(|t| t.right).unwrap_or_default() { let a = if cloud.pass.contains(&id) { "gamepass" } else { "owned" }; access.entry(id).or_insert(a); }
        catalog::games(&self.catalog, &access, &cloud, &market, &language)
    }

    fn offer(&self, game: &Owned, _: Option<&str>) -> Res<Offer> {
        let p = self.newest_package(game)?;
        Ok(Offer { version: p.build, bytes: p.bytes, download: p.bytes, ..Default::default() })
    }

    fn install(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed> {
        if self.game.lock().unwrap().as_ref().is_some_and(|g| g.app == game.app) { return Err(says("Close the game first")); }
        let p = self.newest_package(game)?;
        let had = note(&wish.folder);
        if had["app"].as_str().is_some_and(|a| a != game.app) { return Err(says("Another game is in this folder")); }
        std::fs::create_dir_all(&wish.folder)?;
        // Nothing new and all there: look for missing files. Without its description the backend
        // compares every file with its own list of finished ones.
        if had["done"] == true && had["build"] == p.build.as_str() { let _ = std::fs::remove_file(wish.folder.join(COMPLETE)); }
        let mut now = json!({ "app": game.app, "content": p.content, "market": market(&game.data), "build": p.build, "done": false });
        write_note(&wish.folder, &now)?;
        self.load(game, &wish.folder, &p.content, task)?;
        let exe = manifest::program(&wish.folder)?;
        now["done"] = json!(true);
        write_note(&wish.folder, &now)?;
        Ok(Installed { version: p.build, exe: Some(exe), ..Default::default() })
    }

    fn newest(&self, game: &Owned) -> Res<Option<String>> { Ok(Some(self.newest_package(game)?.build)) }

    fn prepare(&self, start: &mut Start, _: &dyn Task) -> Res<()> {
        self.parts_at(&start.parts);
        let mut game = self.game.lock().unwrap();
        // One game at a time; the last one may not have been closed properly.
        drop(game.take());
        match launch::prepare(self, start) {
            Ok(g) => { *game = Some(g); Ok(()) }
            // Nothing came back: find out why.
            Err(Wrong::Says(w)) if [backend::SILENT, backend::ODD, backend::BROKE].contains(&w.as_str()) => Err(match self.status() { (false, _) => says("No connection to Xbox. Its games need it to check the licence"), (_, true) => says("Xbox sign-in is down at Microsoft. Try again later"), _ => says(w) }),
            Err(w) => Err(w),
        }
    }

    fn more(&self, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
        Ok(match what {
            "parts" => {
                self.parts_at(Path::new(args["parts"].as_str().unwrap_or_default()));
                let (name, url, sha256, bytes) = PACKAGE;
                let folder = self.package();
                json!([{ "name": name, "bytes": bytes, "url": url, "sha256": sha256, "ready": folder.join("ready").is_file(), "folder": folder }])
            }
            // Not "sign_in": that asks every store how it is done.
            "log_in" => {
                let done = self.log_in(task);
                *self.page.lock().unwrap() = None;
                if done.is_err() { (self.tell)("page", &json!({ "close": true })); }
                done?;
                json!(true)
            }
            "page" => { if let (Some(p), Some(s), Some(t)) = (self.page.lock().unwrap().as_ref(), args["session"].as_u64(), args["text"].as_str()) { let _ = p.send((s, t.into())); } Value::Null }
            "status" => { let (reached, outage) = self.status(); json!({ "reached": reached, "outage": outage }) }
            "saves" => {
                let game = self.game.lock().unwrap().as_ref().and_then(launch::Running::saves);
                json!({ "left": game.map_or(Ok(0), |g| g.finish(args, task))? })
            }
            "ended" => { drop(self.game.lock().unwrap().take()); Value::Null }
            w if w.starts_with("stream_") => self.stream(w, args, task)?,
            _ => return Err(says("This store does not have that")),
        })
    }
}

#[cfg(test)]
mod tests;
