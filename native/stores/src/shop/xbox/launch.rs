//! A running Xbox game: the account service, the licensed view of the game's files, the DLLs and the
//! environment, and all of it back again. After Bannerlator's XboxRuntime.kt, XboxViewSaves.kt,
//! XboxWinRt.kt and XboxSaveSync.kt (GPL-3.0).
//!
//! On disk the game's programs stay encrypted. The backend makes a private folder with the programs
//! readable and links to everything else, and removes it when the game has ended.

use super::super::{find, inside, says, Res, Start, Task};
use super::backend::{Bridge, Child};
use super::{manifest, market, note, Xbox, COMPLETE, HALF};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashSet};
use std::os::unix::fs::symlink;
use std::path::{Path, PathBuf};
use std::sync::mpsc::RecvTimeoutError;
use std::time::{Duration, Instant, SystemTime};

/// They stand in Windows' system folder; games look for them only there.
const DLLS: [&str; 5] = ["xgameruntime", "winhttp", "windows.web", "twinapi.appcore", "libnghttp2"];
const KEPT: &str = ".dg-wine";
/// Signing in needs this class of wintypes.dll; the Wine of Proton 10 does not have it yet.
const CLASS: &str = "Windows.Foundation.Collections.PropertySet";
const CLASSES: &str = "Software\\Microsoft\\WindowsRuntime\\ActivatableClassId\\";

pub struct Running { pub app: String, exe: String, prefix: PathBuf, package: PathBuf, dir: PathBuf, since: SystemTime, saves: bool, bridge: Option<Bridge>, view: Option<Child>, service: Option<Child> }

impl Drop for Running {
    fn drop(&mut self) {
        // First what the game wrote, because the backend removes its folder when it ends.
        keep(&self.dir);
        self.bridge = None;
        self.view = None;
        self.service = None;
        remove(&self.dir);
        restore(&self.system32(), &self.package);
    }
}
impl Running { fn system32(&self) -> PathBuf { self.prefix.join("drive_c/windows/system32") } }

pub fn windows(p: &Path) -> String { format!("Z:{}", p.to_string_lossy().replace('/', "\\")) }

pub fn prepare(x: &Xbox, s: &mut Start) -> Res<Running> {
    let backend = x.account_backend()?;
    if !s.folder.join(COMPLETE).is_file() || s.folder.join(HALF).symlink_metadata().is_ok() { return Err(says("The game is not complete. Repair it first")); }
    for old in std::fs::read_dir(&x.home).into_iter().flatten().flatten().filter(|e| e.file_name().to_string_lossy().starts_with("launch-")) { keep(&old.path()); remove(&old.path()); }

    let dir = x.home.join(format!("launch-{}", &super::backend::key()[..12]));
    std::fs::create_dir_all(&dir)?;
    let mut r = Running { app: s.app.clone(), exe: String::new(), prefix: s.prefix.clone(), package: backend.package.clone(), dir: dir.clone(), since: SystemTime::now(), saves: s.on("saves", false), bridge: None, view: None, service: None };

    // The account service first: the game's DLL talks to it.
    let run = x.home.join("run/service");
    let socket = run.join("xodus.sock");
    let _ = std::fs::remove_file(&socket);
    let service = r.service.insert(backend.start(true, &[], &run, &x.home.join("tmp"))?);
    let end = Instant::now() + Duration::from_secs(90);
    while !socket.exists() {
        if !service.runs() { service.done(Duration::from_secs(1))?; return Err(service.wrong()); }
        if Instant::now() > end { return Err(says(super::backend::SILENT)); }
        std::thread::sleep(Duration::from_millis(50));
    }

    // The user may have picked another program of the game.
    let exe = match s.exe.strip_prefix(&s.folder) { Ok(e) if s.exe.is_file() => e.to_string_lossy().into_owned(), _ => manifest::program(&s.folder)? };
    let folder = s.folder.to_string_lossy().into_owned();
    let view = r.view.insert(backend.start(false, &["run", &folder, "droiddeck:prepare", "--exe", &exe, "--materialize-chain", "--market", &market(&note(&s.folder))], &x.home.join("run"), &dir)?);
    let end = Instant::now() + Duration::from_secs(150);
    let made = loop {
        match view.lines.recv_timeout(end.saturating_duration_since(Instant::now())) {
            Ok(l) => if let Some(v) = l.strip_prefix("DROIDDECK_LAUNCH_V1 ").and_then(|l| serde_json::from_str::<Value>(l).ok()) { break v },
            Err(RecvTimeoutError::Timeout) => return Err(says(super::backend::SILENT)),
            Err(_) => { view.done(Duration::from_secs(5))?; return Err(view.wrong()); }
        }
    };
    let program = PathBuf::from(made["exe"].as_str().unwrap_or_default());
    let first = program.strip_prefix(&dir).ok().and_then(|p| p.components().next()).filter(|_| program.is_file()).ok_or_else(|| says("The game's files are damaged. Repair it"))?;
    let root = dir.join(first);
    r.exe = program.file_name().unwrap_or_default().to_string_lossy().into_owned();

    let system32 = r.system32();
    // What a killed run left there would look like a newer Wine's.
    restore(&system32, &r.package);
    let registered = classes(&s.prefix);
    let old = !holds(&system32.join("wintypes.dll"), CLASS);
    // An older Wine also needs its own WinHTTP: the newer one relies on parts it does not have.
    let names: Vec<&str> = if old { vec!["xgameruntime", "windows.web", "twinapi.appcore", "wintypes"] } else { DLLS.to_vec() };
    stage(&system32, &r.package, &names)?;
    for n in names.iter().filter(|n| **n != "libnghttp2") { s.overrides.push(format!("{n}=n")); }
    let mut register = |class: &str, dll: &str| s.registry.push(("system".into(), format!("{CLASSES}{class}"), Some("DllPath".into()), format!("\"C:\\\\windows\\\\system32\\\\{dll}\"")));
    // Some Windows folders know these classes only for 32-bit programs.
    for (class, dll) in &registered.missing { if system32.join(dll).exists() { register(class, dll); } }
    if old && !registered.own.contains(CLASS) && !registered.missing.contains_key(CLASS) { register(CLASS, "wintypes.dll"); }

    if s.on("runtime", true) {
        // Microsoft's own needs services only Windows has. The game's folder keeps it.
        if let Some(theirs) = program.parent().and_then(|p| find(p, "xgameruntime.dll")) { std::fs::remove_file(&theirs)?; symlink(system32.join("xgameruntime.dll"), theirs)?; }
    }
    link_saves(&root, &local(&s.prefix))?;
    std::fs::write(dir.join("launch.json"), json!({ "folder": s.folder, "view": root, "first": files(&root) }).to_string())?;

    let bridge = r.bridge.insert(Bridge::open(socket.clone())?);
    let mut env = |k: &str, v: String| s.env.push((k.into(), v));
    env("XODUS_SOCKET", socket.to_string_lossy().into_owned());
    env("XODUS_BRIDGE_PORT", bridge.port.to_string());
    env("XODUS_BRIDGE_KEY", bridge.key.clone());
    env("XODUS_LOG", "off".into());
    env("RUST_LOG", "off".into());
    env("XODUS_SAVE_SYNC", if r.saves { "auto" } else { "off" }.into());
    if let Some(t) = made["playfab"].as_str().filter(|t| !t.is_empty()) { env("XODUS_XSTS_PLAYFAB", t.into()); }
    if let Some(m) = made["mountRoot"].as_str().filter(|m| Path::new(m).starts_with(&dir)) { env("XODUS_MOUNT_ROOT", windows(Path::new(m))); }
    s.exe = program;
    Ok(r)
}

// ---- the DLLs

fn holds(file: &Path, text: &str) -> bool {
    let wide: Vec<u8> = text.encode_utf16().flat_map(u16::to_le_bytes).collect();
    std::fs::read(file).is_ok_and(|b| b.windows(wide.len()).any(|w| w == wide))
}

/// Links our DLLs into Windows' system folder; Wine's own are put aside.
fn stage(system32: &Path, package: &Path, names: &[&str]) -> Res<()> {
    if !system32.is_dir() { return Err(says("The game's Windows folder is not set up")); }
    for n in names {
        let (at, from) = (system32.join(format!("{n}.dll")), package.join(format!("windows/{n}.dll")));
        if !from.is_file() { return Err(says("Xbox needs its download first")); }
        if at.symlink_metadata().is_ok() { std::fs::rename(&at, system32.join(format!("{n}.dll{KEPT}")))?; }
        symlink(from, at)?;
    }
    Ok(())
}

fn restore(system32: &Path, package: &Path) {
    // Any version of our package counts as ours.
    let parts = package.parent().unwrap_or(package);
    for n in DLLS.iter().chain(&["wintypes"]) {
        let (at, kept) = (system32.join(format!("{n}.dll")), system32.join(format!("{n}.dll{KEPT}")));
        let ours = std::fs::read_link(&at).is_ok_and(|t| t.starts_with(parts));
        if ours { let _ = std::fs::remove_file(&at); }
        // What was put aside may be a link to a Wine that is gone, or older than what is there now.
        if at.symlink_metadata().is_err() && kept.exists() { let _ = std::fs::rename(&kept, &at); } else { let _ = std::fs::remove_file(&kept); }
    }
}

// ---- the registry

#[derive(Default)]
struct Classes { own: HashSet<String>, missing: BTreeMap<String, String> }

/// The Windows Runtime classes in the 64-bit half of the registry, and those only the 32-bit half names.
fn classes(prefix: &Path) -> Classes {
    let text = std::fs::read(prefix.join("system.reg")).map(|b| String::from_utf8_lossy(&b).into_owned()).unwrap_or_default();
    let (mut out, mut half, mut at) = (Classes::default(), BTreeMap::new(), None);
    let below = "Microsoft\\\\WindowsRuntime\\\\ActivatableClassId\\\\";
    for l in text.lines() {
        if let Some(k) = l.strip_prefix("[Software\\\\") {
            let k = k.split(']').next().unwrap_or(k);
            at = k.strip_prefix("Wow6432Node\\\\").and_then(|k| k.strip_prefix(below)).filter(|c| !c.contains('\\')).map(str::to_string);
            if let Some(c) = k.strip_prefix(below).filter(|c| !c.contains('\\')) { out.own.insert(c.into()); }
        } else if l.starts_with('[') { at = None; }
        else if let (Some(c), Some(p)) = (&at, l.strip_prefix("\"DllPath\"=\"")) {
            let p = p.trim_end().trim_end_matches('"').to_ascii_lowercase();
            if let Some(dll) = p.strip_prefix("c:\\\\windows\\\\system32\\\\").filter(|d| !d.contains('\\')) { half.insert(c.clone(), dll.to_string()); }
        }
    }
    half.retain(|c, _| !out.own.contains(c));
    out.missing = half;
    out
}

// ---- what the game writes

/// The user's AppData\Local.
fn local(prefix: &Path) -> PathBuf {
    let users = prefix.join("drive_c/users");
    let mut all: Vec<_> = std::fs::read_dir(&users).into_iter().flatten().flatten().filter(|e| e.path().is_dir() && !e.file_name().eq_ignore_ascii_case("public")).map(|e| e.path()).collect();
    all.sort_by_key(|u| !u.join("AppData").is_dir());
    all.into_iter().next().unwrap_or_else(|| users.join("player")).join("AppData/Local")
}

/// Unreal games save beside their program, which would be gone with the view. The saves go where
/// Unreal puts them otherwise.
fn link_saves(root: &Path, local: &Path) -> Res<()> {
    for e in std::fs::read_dir(root)?.flatten().filter(|e| e.file_type().is_ok_and(|t| t.is_dir()) && e.path().join("Binaries").is_dir()) {
        let (at, to) = (e.path().join("Saved"), local.join(e.file_name()).join("Saved"));
        if at.symlink_metadata().is_ok() { continue; }
        std::fs::create_dir_all(&to)?;
        symlink(to, at)?;
    }
    Ok(())
}

/// Real files below `root`; links lead elsewhere and are left alone.
fn files(root: &Path) -> Vec<String> {
    fn walk(d: &Path, below: &str, out: &mut Vec<String>) {
        for e in std::fs::read_dir(d).into_iter().flatten().flatten() {
            let (Ok(t), name) = (e.file_type(), format!("{below}{}", e.file_name().to_string_lossy())) else { continue };
            if t.is_dir() { walk(&e.path(), &format!("{name}/"), out); } else if t.is_file() { out.push(name); }
        }
    }
    let mut out = vec![];
    walk(root, "", &mut out);
    out
}

/// Moves what the game wrote into its view to the game's folder.
fn keep(dir: &Path) {
    let Some(l) = std::fs::read(dir.join("launch.json")).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { return };
    let (Some(folder), Some(view)) = (l["folder"].as_str().map(Path::new), l["view"].as_str().map(Path::new)) else { return };
    let first: HashSet<String> = super::super::strings(&l["first"]).into_iter().collect();
    for name in files(view).into_iter().filter(|n| !first.contains(n)) {
        let (from, Ok(to)) = (view.join(&name), inside(folder, &name)) else { continue };
        if let Some(d) = to.parent() { let _ = std::fs::create_dir_all(d); }
        if std::fs::rename(&from, &to).is_ok() { continue; }
        // Another disk. The old file is replaced only by a whole new one.
        let next = to.with_file_name(format!("{}.dgnew", to.file_name().unwrap_or_default().to_string_lossy()));
        if std::fs::copy(&from, &next).is_err() || std::fs::rename(&next, &to).is_err() { let _ = std::fs::remove_file(&next); }
    }
}

/// Removes one of our launch folders. Links in it are removed, never followed.
fn remove(dir: &Path) {
    if dir.file_name().is_some_and(|n| n.to_string_lossy().starts_with("launch-")) && dir.symlink_metadata().is_ok_and(|m| m.is_dir()) { let _ = std::fs::remove_dir_all(dir); }
}

// ---- cloud saves
//
// The Xbox DLL loads and sends saves itself. Only the end needs help: a save written just before the
// game closes has not been sent yet.

pub struct Saves { exe: String, prefix: PathBuf, package: PathBuf, since: SystemTime }

impl Running {
    pub fn saves(&self) -> Option<Saves> { self.saves.then(|| Saves { exe: self.exe.clone(), prefix: self.prefix.clone(), package: self.package.clone(), since: self.since }) }
}

/// Windows programs of this Windows folder: number and command line, its parts divided by zeros.
fn programs(prefix: &Path) -> Vec<(i32, String)> {
    let mark = format!("WINEPREFIX={}", prefix.display());
    std::fs::read_dir("/proc").into_iter().flatten().flatten().filter_map(|e| {
        let pid = e.file_name().to_string_lossy().parse().ok()?;
        let env = std::fs::read(e.path().join("environ")).ok()?;
        if !env.split(|b| *b == 0).any(|v| v == mark.as_bytes()) { return None; }
        Some((pid, String::from_utf8_lossy(&std::fs::read(e.path().join("cmdline")).ok()?).into_owned()))
    }).collect()
}

impl Saves {
    /// Lists of saves (user/service/save/index) of this session that say they have not been sent.
    fn waiting(&self) -> Vec<PathBuf> {
        let below = |d: Vec<PathBuf>| -> Vec<PathBuf> { d.iter().flat_map(|d| std::fs::read_dir(d).into_iter().flatten().flatten()).map(|e| e.path()).collect() };
        below(below(below(vec![local(&self.prefix).join("XodusGameSave")]))).into_iter().map(|d| d.join("index"))
            .filter(|f| f.metadata().and_then(|m| m.modified()).is_ok_and(|t| t >= self.since) && std::fs::read_to_string(f).is_ok_and(|t| t.lines().any(|l| l.trim() == "dirty 1"))).collect()
    }

    fn game(&self) -> Vec<i32> {
        programs(&self.prefix).into_iter().filter(|(_, c)| c.split('\0').next().and_then(|p| p.rsplit(['\\', '/']).next()).is_some_and(|n| n.eq_ignore_ascii_case(&self.exe))).map(|p| p.0).collect()
    }

    pub fn finish(&self, args: &Value, task: &dyn Task) -> Res<usize> {
        let wait = |end: Instant, done: &mut dyn FnMut() -> bool| -> Res<()> { while !done() && Instant::now() < end { task.check()?; std::thread::sleep(Duration::from_millis(200)); } Ok(()) };
        let end = Instant::now() + Duration::from_secs(30);
        // While the game runs it sends them by itself.
        wait(end, &mut || self.waiting().is_empty() || self.game().is_empty())?;
        if !self.waiting().is_empty() && self.game().is_empty() { self.send(args, end, &wait)?; }
        // Saves of the other kind are sent by a helper once the game is gone.
        let helpers = || programs(&self.prefix).iter().any(|(_, c)| c.contains("XodusSaveFilesMonitor"));
        if helpers() {
            // SAFETY: only programs of this game's Windows folder.
            for pid in self.game() { unsafe { libc::kill(pid, libc::SIGKILL); } }
            wait(Instant::now() + Duration::from_secs(25), &mut || !helpers())?;
        }
        Ok(self.waiting().len())
    }

    /// Opens the saves once more as the game would; that sends what is left.
    fn send(&self, args: &Value, end: Instant, wait: &dyn Fn(Instant, &mut dyn FnMut() -> bool) -> Res<()>) -> Res<()> {
        let (Some(wine), Some(env), Some(folder)) = (args["wine"].as_str(), args["env"].as_object(), args["folder"].as_str()) else { return Ok(()) };
        let Some(config) = find(Path::new(folder), "MicrosoftGame.config") else { return Ok(()) };
        let services: std::collections::BTreeSet<String> = self.waiting().iter().filter_map(|f| Some(f.parent()?.parent()?.file_name()?.to_string_lossy().into_owned())).collect();
        let temp = self.prefix.join("drive_c/windows/temp");
        std::fs::create_dir_all(&temp)?;
        std::fs::write(temp.join("bxsaveup.txt"), format!("{}\n{}\n", windows(&config), services.into_iter().collect::<Vec<_>>().join("\n")))?;
        let mut c = std::process::Command::new(wine);
        c.arg(windows(&self.package.join("bin/bxsaveup.exe"))).env_clear().envs(env.iter().filter_map(|(k, v)| Some((k, v.as_str()?)))).current_dir(&temp)
            .stdin(std::process::Stdio::null()).stdout(std::process::Stdio::null()).stderr(std::process::Stdio::null());
        let done = c.spawn().map_err(|_| says("The last saves could not be sent")).and_then(|mut p| {
            let r = wait(end, &mut || !matches!(p.try_wait(), Ok(None)));
            let _ = p.kill();
            let _ = p.wait();
            r
        });
        for f in ["bxsaveup.txt", "bxsaveup.log"] { let _ = std::fs::remove_file(temp.join(f)); }
        done
    }
}
