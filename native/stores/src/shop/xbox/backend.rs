//! Runs the Xbox backend: Xodus (xodus-gaming/xodus, GPL-3.0) with the changes of Nexus
//! (domsvoboda/nexus-backend), DroidDeck and Bannerlator, as ordinary child processes. How it is
//! driven comes from Bannerlator's Xodus.kt, XboxCredentials.kt and XboxBridge.kt (GPL-3.0).
//!
//! The backend keeps no secrets itself: for each one it asks us over a socket, and only the very
//! process we started gets an answer.

use super::super::{says, Res, Task, Vault, Wrong};
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
#[cfg(target_os = "android")]
use std::os::android::net::SocketAddrExt;
#[cfg(target_os = "linux")]
use std::os::linux::net::SocketAddrExt;
use std::os::fd::AsRawFd;
use std::os::unix::fs::PermissionsExt;
use std::os::unix::net::{SocketAddr, UnixListener, UnixStream};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU64, Ordering::SeqCst};
use std::sync::mpsc::{channel, Receiver, RecvTimeoutError};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub const SILENT: &str = "Xbox does not answer";
pub const ODD: &str = "Xbox did not answer as expected. Check the connection and try again";
pub const BROKE: &str = "The connection to Microsoft broke off. Try again";

/// 32 random bytes as text.
pub fn key() -> String { rand::random::<[u8; 32]>().iter().map(|b| format!("{b:02x}")).collect() }

/// The account's secrets as the backend sees them; everything lies in the app's vault under "slots".
pub struct Slots { pub vault: Arc<dyn Vault>, lock: Mutex<()>, epoch: AtomicU64 }

impl Slots {
    pub fn new(vault: Arc<dyn Vault>) -> Slots { Slots { vault, lock: Mutex::new(()), epoch: AtomicU64::new(0) } }

    pub fn change(&self, f: impl FnOnce(&mut Value)) {
        let _one = self.lock.lock();
        let mut v = self.vault.read();
        if !v.is_object() { v = json!({}); }
        f(&mut v);
        self.vault.write(&v);
    }

    /// Signed out: what still runs can no longer write anything.
    pub fn clear(&self) { let _one = self.lock.lock(); self.epoch.fetch_add(1, SeqCst); self.vault.write(&json!({})); }

    fn answer(&self, epoch: u64, ask: &Value) -> Option<Value> {
        let _one = self.lock.lock();
        if self.epoch.load(SeqCst) != epoch { return None; }
        let key = ask["key"].as_str().filter(|k| !k.is_empty() && k.len() <= 512)?;
        let mut v = self.vault.read();
        if !v.is_object() { v = json!({}); }
        match ask["op"].as_str()? {
            "get" => return Some(json!({ "ok": true, "value": v["slots"][key] })),
            "set" => { let bytes = ask["value"].as_array().filter(|a| a.len() <= 262_144 && a.iter().all(|b| b.as_u64().is_some_and(|b| b < 256)))?; v["slots"][key] = json!(bytes); }
            "remove" => { if let Some(s) = v["slots"].as_object_mut() { s.remove(key); } }
            _ => return None,
        }
        self.vault.write(&v);
        Some(json!({ "ok": true }))
    }
}

/// Who is at the other end of a socket.
fn peer(s: &UnixStream) -> i32 {
    let mut c = libc::ucred { pid: 0, uid: 0, gid: 0 };
    let mut n = std::mem::size_of::<libc::ucred>() as libc::socklen_t;
    // SAFETY: c and n are valid for the call.
    if unsafe { libc::getsockopt(s.as_raw_fd(), libc::SOL_SOCKET, libc::SO_PEERCRED, (&mut c as *mut libc::ucred).cast(), &mut n) } == 0 { c.pid } else { 0 }
}

/// The socket one backend process gets its secrets from.
pub struct Desk { pub name: String, pub pid: Arc<AtomicI32>, shut: Arc<AtomicBool> }

impl Desk {
    pub fn open(slots: Arc<Slots>) -> Res<Desk> {
        let name = format!("directgames-xbox-{}", key());
        let socket = UnixListener::bind_addr(&SocketAddr::from_abstract_name(&name)?)?;
        let desk = Desk { name, pid: Default::default(), shut: Default::default() };
        let (pid, shut, epoch) = (desk.pid.clone(), desk.shut.clone(), slots.epoch.load(SeqCst));
        std::thread::spawn(move || for s in socket.incoming() {
            if shut.load(SeqCst) { break; }
            let Ok(mut s) = s else { continue };
            // It may ask before we have been told its number.
            for _ in 0..100 { if pid.load(SeqCst) != 0 { break; } std::thread::sleep(Duration::from_millis(20)); }
            let _ = s.set_read_timeout(Some(Duration::from_secs(10)));
            let mut line = Vec::new();
            let known = peer(&s) == pid.load(SeqCst) && pid.load(SeqCst) != 0;
            let ask = if known { BufReader::new((&s).take(2 << 20)).read_until(b'\n', &mut line).ok().and_then(|_| serde_json::from_slice(&line).ok()) } else { None };
            let answer = ask.and_then(|a: Value| slots.answer(epoch, &a)).unwrap_or(json!({ "ok": false }));
            let _ = s.write_all(format!("{answer}\n").as_bytes());
        });
        Ok(desk)
    }
}
impl Drop for Desk {
    fn drop(&mut self) { self.shut.store(true, SeqCst); if let Ok(a) = SocketAddr::from_abstract_name(&self.name) { let _ = UnixStream::connect_addr(&a); } }
}

/// Where the backend lives and works.
pub struct Backend { pub slots: Arc<Slots>, /// The unpacked package.
    pub package: PathBuf, /// Private folder for its files.
    pub home: PathBuf }

/// A running backend program. Dropping it ends it.
pub struct Child { process: std::process::Child, service: bool, pub lines: Receiver<String>, wrong: Arc<Mutex<Option<Wrong>>>, listener: Option<std::thread::JoinHandle<()>>, _desk: Desk }

impl Backend {
    /// `service`: the account service instead of the command line program. `run` and `tmp` are its folders for the socket and for what it unpacks.
    pub fn start(&self, service: bool, args: &[&str], run: &Path, tmp: &Path) -> Res<Child> {
        let program = self.package.join("bin").join(if service { "xodus-service" } else { "xodus-cli" });
        let Ok(m) = program.metadata() else { return Err(says("Xbox needs its download first")) };
        if m.permissions().mode() & 0o100 == 0 { std::fs::set_permissions(&program, PermissionsExt::from_mode(0o755))?; }
        for d in [&self.home, run, tmp] { std::fs::create_dir_all(d)?; }
        let desk = Desk::open(self.slots.clone())?;
        // Android keeps the certificates that get updates here; older versions only have the second place.
        let certificates = ["/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts"].into_iter().find(|d| Path::new(d).is_dir()).unwrap_or("/etc/ssl/certs");
        let mut c = Command::new(&program);
        for k in ["LD_PRELOAD", "LD_AUDIT", "LD_LIBRARY_PATH"] { c.env_remove(k); }
        for (k, v) in [("XDG_CONFIG_HOME", ".config"), ("XDG_DATA_HOME", ".local/share"), ("XDG_STATE_HOME", ".local/state"), ("XDG_CACHE_HOME", ".cache")] { c.env(k, self.home.join(v)); }
        c.args(args).current_dir(&self.home).env("HOME", &self.home).env("XDG_RUNTIME_DIR", run).env("TMPDIR", tmp).env("SSL_CERT_DIR", certificates)
            .env("XODUS_LOG", "off").env("RUST_LOG", "off").env("DROIDDECK_XBOX_CREDENTIAL_SOCKET", &desk.name)
            .stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::piped());
        let mut process = c.spawn().map_err(|_| says("The Xbox part does not start on this phone"))?;
        desk.pid.store(process.id() as i32, SeqCst);
        let (out, err) = (process.stdout.take(), process.stderr.take());
        let (send, lines) = channel();
        std::thread::spawn(move || { if let Some(o) = out { for l in BufReader::new(o).lines().map_while(Result::ok) { if send.send(l).is_err() { break; } } } });
        let wrong = Arc::new(Mutex::new(None));
        let heard = wrong.clone();
        let listener = std::thread::spawn(move || { if let Some(e) = err { for l in BufReader::new(e).lines().map_while(Result::ok) { if let Some(w) = plain(&l) { *heard.lock().unwrap() = Some(w); } } } });
        Ok(Child { process, service, lines, wrong, listener: Some(listener), _desk: desk })
    }

    /// Runs one question and answers its JSON.
    pub fn ask(&self, args: &[&str], limit: Duration) -> Res<Value> {
        let mut c = self.start(false, args, &self.home.join("run"), &self.home.join("tmp"))?;
        let end = Instant::now() + limit;
        let mut answer = None;
        loop {
            match c.lines.recv_timeout(end.saturating_duration_since(Instant::now())) {
                Ok(l) => if let Ok(v) = serde_json::from_str::<Value>(&l) { if v.is_object() { answer = Some(v); } },
                Err(RecvTimeoutError::Timeout) => return Err(says(SILENT)),
                Err(RecvTimeoutError::Disconnected) => break,
            }
        }
        c.done(Duration::from_secs(5))?;
        answer.ok_or_else(|| says("Xbox gave an answer we do not understand"))
    }
}

impl Child {
    pub fn send(&mut self, v: &Value) -> Res<()> { self.write(&format!("{v}\n")) }
    fn write(&mut self, s: &str) -> Res<()> { let i = self.process.stdin.as_mut().ok_or_else(|| says("Xbox stopped"))?; i.write_all(s.as_bytes()).and_then(|_| i.flush()).map_err(|_| says("Xbox stopped")) }
    pub fn runs(&mut self) -> bool { matches!(self.process.try_wait(), Ok(None)) }

    /// The next line, None at the end. Looks at `task` in between.
    pub fn next(&self, task: &dyn Task, end: Instant) -> Res<Option<String>> {
        loop {
            task.check()?;
            match self.lines.recv_timeout(Duration::from_millis(200)) {
                Ok(l) => return Ok(Some(l)),
                Err(RecvTimeoutError::Disconnected) => return Ok(None),
                Err(RecvTimeoutError::Timeout) => if Instant::now() > end { return Err(says(SILENT)) },
            }
        }
    }

    fn wait(&mut self, limit: Duration) -> Option<bool> {
        let end = Instant::now() + limit;
        loop {
            match self.process.try_wait() { Ok(Some(s)) => return Some(s.success()), Ok(None) if Instant::now() < end => std::thread::sleep(Duration::from_millis(20)), _ => return None }
        }
    }

    /// Waits for its own end; what it complained about becomes the error.
    pub fn done(&mut self, limit: Duration) -> Res<()> {
        let well = self.wait(limit);
        if well.is_some() { if let Some(l) = self.listener.take() { let _ = l.join(); } }
        if well == Some(true) { Ok(()) } else { Err(self.wrong()) }
    }
    pub fn wrong(&self) -> Wrong { self.wrong.lock().ok().and_then(|w| w.clone()).unwrap_or_else(|| says(ODD)) }

    pub fn kill(&mut self) { let _ = self.process.kill(); let _ = self.process.wait(); }

    /// Ends it: asks by closing its input (the service does not listen there), then harder.
    pub fn end(&mut self) {
        drop(self.process.stdin.take());
        for signal in [0, libc::SIGINT] {
            if signal == 0 && self.service { continue; }
            // SAFETY: our own child, not yet waited for.
            if signal != 0 { unsafe { libc::kill(self.process.id() as i32, signal); } }
            if self.wait(Duration::from_secs(2)).is_some() { return; }
        }
        self.kill();
    }
}
impl Drop for Child { fn drop(&mut self) { self.end(); } }

/// The backend's fixed sentences in ours. Everything else it says stays unread: it may name accounts.
pub fn plain(line: &str) -> Option<Wrong> {
    let has = |all: &[&str]| all.iter().any(|w| line.contains(w));
    Some(if has(&["ign in again", "credentials are missing", "(stored-account)", "session-user-", "ticket-interaction-required", "Invalid STS token", "user token"]) { Wrong::SignedOut }
        else if has(&["not enough free disk space"]) { says("There is not enough space") }
        else if has(&["Package was not found", "No .msixvc file found"]) { says("Microsoft has no PC version of this game for your account") }
        else if has(&["did not grant a license", "HTTP 403", "refused the package request"]) { says("Microsoft gave no licence. Is the game still yours or in your Game Pass?") }
        else if has(&["device limit"]) { says("Too many devices use this account. Remove one at account.microsoft.com/devices/content") }
        else if has(&["another download is using"]) { says("This game is already being loaded") }
        else if has(&["update was interrupted", "Finish this game's installation"]) { says("The game is not complete. Repair it first") }
        else if has(&["failed to resolve package image", "failed to prepare", "failed to select launch image"]) { says("The game's files are damaged. Repair it") }
        else if has(&["Package transfer failed", "Could not connect", "request failed", "timed out", "server error", "rate-limiting", "did not complete. Check the network", "library unavailable"]) { says(BROKE) }
        else { return None })
}

/// The game's way to the account service. Wine cannot reach a Unix socket everywhere, so the game's
/// Xbox DLL calls a local port, shows the key and is then joined to the service.
pub struct Bridge { pub port: u16, pub key: String, shut: Arc<AtomicBool> }

impl Bridge {
    pub fn open(service: PathBuf) -> Res<Bridge> {
        let l = std::net::TcpListener::bind(("127.0.0.1", 0))?;
        let b = Bridge { port: l.local_addr()?.port(), key: key(), shut: Default::default() };
        let (key, shut) = (b.key.clone(), b.shut.clone());
        std::thread::spawn(move || for c in l.incoming() {
            if shut.load(SeqCst) { break; }
            let (Ok(c), key, service) = (c, key.clone(), service.clone()) else { continue };
            std::thread::spawn(move || { let _ = join(c, &key, &service); });
        });
        Ok(b)
    }
}
impl Drop for Bridge { fn drop(&mut self) { self.shut.store(true, SeqCst); let _ = std::net::TcpStream::connect(("127.0.0.1", self.port)); } }

fn join(mut game: std::net::TcpStream, key: &str, service: &Path) -> std::io::Result<()> {
    game.set_read_timeout(Some(Duration::from_secs(10)))?;
    let mut shown = vec![0; key.len()];
    game.read_exact(&mut shown)?;
    // Compared in full, so that the time it takes tells nothing.
    if shown.iter().zip(key.bytes()).fold(0, |a, (x, y)| a | (x ^ y)) != 0 { return Ok(()); }
    game.set_read_timeout(None)?;
    let _ = game.set_nodelay(true);
    let mut service = UnixStream::connect(service)?;
    let (mut from, mut to) = (game.try_clone()?, service.try_clone()?);
    let up = std::thread::spawn(move || { let _ = std::io::copy(&mut from, &mut to); let _ = to.shutdown(std::net::Shutdown::Write); });
    let _ = std::io::copy(&mut service, &mut game);
    let _ = game.shutdown(std::net::Shutdown::Both);
    let _ = up.join();
    Ok(())
}
