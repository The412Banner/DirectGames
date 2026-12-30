//! How a Steam game starts: with SteamLite (Valve's own client files under our small agent, on line),
//! with Goldberg (an emulator, off line), or plainly.
//!
//! The recipes are Bannerlator's (RealSteamLauncher, GoldbergPatcher), proven there; GPL-3.0. The
//! agent descends from WinNative (GPL-3.0), Goldberg is gbe_fork (LGPL-3.0). Both are loaded on demand.

use super::{find, parts, says, steam_browser, Res, Start, Task};
use serde_json::{json, Value};
use std::collections::BTreeSet;
use std::fs;
use std::io::{BufRead, BufReader, Write};
use std::net::{TcpListener, TcpStream};
use std::os::unix::fs::symlink;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, UNIX_EPOCH};

pub struct Account { pub name: String, pub id: u64, pub token: String }

/// What is known of the game. `folder` is Valve's name for its folder, `depots` "depot:manifest:size,...".
#[derive(Default)]
pub struct Game { pub app: u32, pub title: String, pub folder: String, pub depots: String, pub vac: bool, pub language: String, pub controller: Controller, /** Steam's servers that answer from here, "name:port". */ pub servers: Vec<String>, /** Other apps whose files this one uses. */ pub shared: Vec<(u32, String)>, /** gbe_fork's achievements.json. */ pub achievements: Value, /** The extras that are here. */ pub dlc: Vec<(u32, String)>, /** Steam's shared Windows parts: their build and depot, manifest, size. */ pub parts: Option<(String, Vec<(u32, u64, u64)>)> }

const STEAM: &str = "C:\\Program Files (x86)\\Steam";

/// Some games never read a controller themselves but ask Steam for it (Steam Input: Left 4 Dead 2, Portal 2,
/// No Man's Sky). Nobody answers them unless the agent switches that part of Steam's client on, with a layout.
#[derive(Default, Clone, PartialEq, Debug)]
pub enum Input { On, Off, #[default] Auto }

/// What Steam says about a game's controllers: its own list of actions, and the kind of layout that suits it.
#[derive(Default, Clone)]
pub struct Controller { pub input: Input, pub actions: String, pub kind: Option<u32> }

impl Controller {
    /// The layout to load, or nothing where the game reads controllers by itself: it would get every press twice.
    fn layout(&self, folder: &Path, client: &Path) -> Option<String> {
        let actions = Some(self.actions.trim()).filter(|a| !a.is_empty()).and_then(|a| find(folder, a)).filter(|a| a.is_file());
        // Valve's own engine has all its input in this file.
        let valves = || self.kind.is_some() && find(folder, "bin/inputsystem.dll").and_then(|f| fs::read(f).ok()).is_some_and(|b| b.windows(11).any(|w| w == b"SteamInput0"));
        match self.input { Input::Off => return None, Input::On => {} , Input::Auto => if actions.is_none() && !valves() { return None; } }
        let text = |f: PathBuf| fs::read(f).ok().filter(|b| !b.is_empty() && b.len() < 4 << 20).map(|b| String::from_utf8_lossy(&b).into_owned());
        let own = actions.as_ref().and_then(|a| a.parent()).and_then(|d| ["xboxone", "xbox360", "generic"].iter().find_map(|k| find(d, &format!("controller_{k}.vdf")).and_then(text)));
        // Valve's templates, as its client picks them. A controller stays a controller where it can.
        own.or_else(|| text(client.join(format!("controller_base/templates/{}.vdf", match self.kind { Some(6) => "controller_xboxone_wasd", Some(3) => "gamepad+mouse", Some(4 | 5) => "controller_xboxone_gamepad_joystick", _ => "controller_xboxone_gamepad_fps" }))))
    }
}

fn write(at: &Path, text: &str) -> Res<()> { if let Some(d) = at.parent() { fs::create_dir_all(d)?; } if fs::read(at).ok().as_deref() != Some(text.as_bytes()) { fs::write(at, text)?; } Ok(()) }
fn quoted(s: &str) -> String { s.replace('\\', "\\\\").replace('"', "\\\"").replace(['\n', '\r'], " ") }

/// As Valve names folders: plain letters only. A (TM) in the path has kept games from starting.
fn plain(s: &str) -> String {
    let s: String = s.chars().filter(|c| (' '..='~').contains(c) && !"<>:\"/\\|?*".contains(*c)).collect();
    s.split_whitespace().collect::<Vec<_>>().join(" ").trim_end_matches(['.', ' ']).to_string()
}

// ---- SteamLite

pub const NOT_READY: &str = "Start this game online once first. After that it can also start offline";

/// Whether Steam's client has kept what it wants for a start without its servers: its pass for the account
/// and its receipt for the game. It puts both into this game's Windows when it is signed in there.
pub fn offline_ready(prefix: &Path, id: u64, app: u32) -> bool {
    let own = prefix.join(format!("drive_c/Program Files (x86)/Steam/userdata/{}/config/localconfig.vdf", id as u32));
    let Some(v) = fs::read(own).ok().and_then(|b| crate::vdf::parse_text(&b)) else { return false };
    let has = |block: &str, key: &str| v.child(block).and_then(|b| b.child(key)).is_some_and(|n| !n.as_string("").is_empty());
    has("Offline", "Ticket") && has("Offline", "Signature") && has("ParentalSettings", "settings") && has("apptickets", &app.to_string())
}

/// `offline`: with what Steam's client has kept, and without its servers.
pub fn lite(start: &mut Start, me: &Account, game: &Game, social: bool, port: Option<u16>, task: &dyn Task) -> Res<()> {
    let mut client = parts::get("steamlite", "SteamLite", &start.parts, task)?;
    let offline = start.options.get("offline").and_then(Value::as_str) == Some("on");
    // An older SteamLite would go on line all the same.
    let knows = |c: &Path| fs::read(c.join("steam.exe")).is_ok_and(|b| b.windows(16).any(|w| w == b"WN_STEAM_OFFLINE"));
    if offline && !knows(&client) {
        parts::look_again("steamlite", &start.parts);
        client = parts::get("steamlite", "SteamLite", &start.parts, task)?;
        if !knows(&client) { return Err(says(NOT_READY)); }
    }
    unpatch(&start.folder)?;
    let steam = start.drive_c().join("Program Files (x86)/Steam");
    link_all(&client, &steam, &start.drive_c().join("Program Files (x86)/Common Files/Steam"))?;
    // Steam's overlay is not here, but its way into the game would crash it. Controllers are ours, unless the game asks Steam for them.
    let layout = game.controller.layout(&start.folder, &client);
    let own = steam.join(format!("userdata/{}/config/localconfig.vdf", me.id as u32));
    let mut keep = fs::read_to_string(&own).ok().filter(|t| t.trim_start().starts_with("\"UserLocalConfigStore\"")).unwrap_or_else(|| "\"UserLocalConfigStore\"\n{\n}\n".into());
    keep = vdf_set(&keep, &["system"], "EnableGameOverlay", "0");
    for k in ["SteamController_XBoxSupport", "SteamController_GenericGamepadSupport", "SteamController_PSSupport", "SteamController_SwitchSupport"] {
        // Not said is what Steam's client starts with.
        keep = if layout.is_none() { vdf_set(&keep, &["system"], k, "0") } else { keep.lines().filter(|l| !l.trim_start().starts_with(&format!("\"{k}\""))).map(|l| format!("{l}\n")).collect() };
    }
    keep = vdf_set(&keep, &["apps", &game.app.to_string()], "OverlayAppEnable", "0");
    write(&own, &keep)?;

    // Steam finds the game installed below steamapps/common, under Valve's own name for it.
    let folder = [&game.folder, &game.title].iter().map(|s| plain(s)).find(|s| !s.is_empty()).unwrap_or_else(|| format!("App_{}", game.app));
    let common = steam.join("steamapps/common");
    fs::create_dir_all(&common)?;
    let at = common.join(&folder);
    match at.symlink_metadata() { Ok(m) if m.file_type().is_symlink() => fs::remove_file(&at)?, Ok(_) => return Err(says("Steam's folder for this game is taken")), _ => {} }
    symlink(&start.folder, &at)?;
    let manifest = |app: u32, title: &str| {
        let line = |k: &str, v: &str| format!("\t\"{k}\"\t\t\"{}\"\n", quoted(v));
        let block = |k: &str, inside: String| format!("\t\"{k}\"\n\t{{\n{inside}\t}}\n");
        let words = format!("\t{}", line("language", &game.language));
        ["\"AppState\"\n{\n".into(), line("appid", &app.to_string()), line("universe", "1"), line("LauncherPath", &format!("{STEAM}\\steam.exe")), line("name", title), line("StateFlags", "4"), line("installdir", &folder),
            line("LastOwner", &me.id.to_string()), block("InstalledDepots", String::new()), block("UserConfig", words.clone()), block("MountedConfig", words), "}\n".into()].concat()
    };
    write(&steam.join(format!("steamapps/appmanifest_{}.acf", game.app)), &manifest(game.app, &game.title))?;
    if let Some((build, parts)) = &game.parts {
        fs::create_dir_all(common.join("Steamworks Shared"))?;
        let list: String = parts.iter().map(|(d, m, s)| format!("\t\t\"{d}\"\n\t\t{{\n\t\t\t\"manifest\"\t\t\"{m}\"\n\t\t\t\"size\"\t\t\"{s}\"\n\t\t}}\n")).collect();
        let text = manifest(228980, "Steamworks Common Redistributables").replace(&format!("\t\"installdir\"\t\t\"{folder}\""), "\t\"installdir\"\t\t\"Steamworks Shared\"").replace("\t\"InstalledDepots\"\n\t{\n", &format!("\t\"buildid\"\t\t\"{build}\"\n\t\"InstalledDepots\"\n\t{{\n{list}"));
        write(&steam.join("steamapps/appmanifest_228980.acf"), &text)?;
    }
    for (app, title) in game.shared.iter().filter(|s| s.0 != game.app) { write(&steam.join(format!("steamapps/appmanifest_{app}.acf")), &manifest(*app, title))?; }

    let program = starter(&start.folder, &start.exe);
    let program = program.strip_prefix(&start.folder).map_err(|_| says("The game's program is not in its folder"))?.to_string_lossy().replace('/', "\\");
    write(&start.drive_c().join(format!("{}.spec", game.app)), &format!("{STEAM}\\steamapps\\common\\{folder}\\{program}\n{}\n", game.app))?;
    let _ = fs::create_dir_all(events(start));
    let others = others(&start.folder, program.rsplit('\\').next().unwrap_or_default());

    // Without a connection it would have nothing to show. A game that can do without must not wait for Valve's server.
    let browser = !offline && steam_browser::asked(&programs(&start.folder, &start.exe), &start.prefix.join("steam-browser.json"));
    let browser = if browser { match steam_browser::get(&client, &start.parts, task) { Ok(b) => b, Err(e) => { task.check()?; { eprintln!("Steam's browser: {e}"); None } } } } else { None };
    if let Some(b) = &browser { link_all(&b.join("bin"), &steam.join("bin"), Path::new(""))?; }

    let mut env = |k: &str, v: String| start.env.push((k.into(), v));
    env("PROTON_DISABLE_LSTEAMCLIENT", "1".into());
    if browser.is_some() { env("WN_STEAM_BROWSER", "1".into()); }
    env("WN_STEAM_TOKEN", me.token.clone());
    env("WN_STEAM_USERNAME", me.name.clone());
    env("WN_STEAM_STEAMID", me.id.to_string());
    env("WN_STEAM_APPID", game.app.to_string());
    if offline { env("WN_STEAM_OFFLINE", "1".into()); }
    env("WN_STEAM_GAMEEXE_FILE", format!("C:\\{}.spec", game.app));
    env("WN_STEAM_APPINFO_WAIT_MS", "4000".into());
    // The program Steam knows may only start the real one and end (Easy Anti-Cheat's starter does). The agent stays
    // signed in while one of these runs; it was made for EA's app, whose licences it would throw away: ours stay.
    if !others.is_empty() {
        env("WN_STEAM_LAUNCH_CHAIN", others.join(";"));
        env("WN_STEAM_CHAIN_WAIT_S", "86400".into());
        env("WN_EA_LICENCE_MAX_AGE_S", "-1".into());
    }
    env("WN_STEAM_VAC", if game.vac { "1" } else { "0" }.into());
    env("WN_STEAM_LANGUAGE", game.language.clone());
    if !game.depots.is_empty() { env("WN_STEAM_DEPOTS", game.depots.clone()); }
    // Steam's client looks for a server by itself, and on some networks that fails while ours has long found one.
    if !game.servers.is_empty() {
        write(&steam.join("config/cmlist.json"), &json!({ "datacenter": "", "cm_list": game.servers.iter().map(|s| json!({ "endpoint": s })).collect::<Vec<_>>() }).to_string())?;
        env("WN_STEAM_CMLIST", format!("{STEAM}\\config\\cmlist.json"));
    }
    if let Some(l) = layout {
        let name = format!("steamlite_controller_{}.vdf", game.app);
        write(&steam.join(&name), &l)?;
        env("WN_STEAM_INPUT", "1".into());
        env("WN_STEAM_INPUT_VDF", format!("{STEAM}\\{name}"));
    }
    if let Some(p) = port { env("BL_AGENT_PORT", p.to_string()); env("BL_AGENT_FRIENDS", if social { "1" } else { "0" }.into()); }
    let words = start.arguments.iter().map(|a| if a.contains(' ') { format!("\"{a}\"") } else { a.clone() }).collect::<Vec<_>>().join(" ");
    if !words.is_empty() { start.env.push(("WN_STEAM_USER_ARGS".into(), words)); }
    start.instead = Some(vec![format!("{STEAM}\\steam.exe"), format!("C:\\{}.spec", game.app)]);
    Ok(())
}

/// The client's files stay in one place for all games; each Windows only gets links to them.
fn link_all(client: &Path, steam: &Path, service: &Path) -> Res<()> {
    fn go(from: &Path, to: &Path, service: Option<&Path>) -> Res<()> {
        fs::create_dir_all(to)?;
        for e in fs::read_dir(from)?.flatten() {
            let (f, name) = (e.path(), e.file_name());
            if f.is_dir() { match service.filter(|_| name == "CommonFilesSteam") { Some(s) => go(&f, s, None)?, None => go(&f, &to.join(name), None)? } continue; }
            let at = to.join(name);
            if fs::read_link(&at).ok().as_deref() == Some(&f) { continue; }
            if at.symlink_metadata().is_ok() { fs::remove_file(&at)?; }
            symlink(&f, &at)?;
        }
        Ok(())
    }
    go(client, steam, Some(service))
}

/// Steam starts the plain program, which goes on to its _win64 one; the agent has to watch the first.
fn starter(folder: &Path, exe: &Path) -> PathBuf {
    let stem = exe.file_stem().unwrap_or_default().to_string_lossy().to_string();
    for t in ["_win64", "_win32", "_x64", "_x86", "_64", "_32"] {
        if stem.to_lowercase().ends_with(t) {
            let name = exe.with_file_name(format!("{}.exe", &stem[..stem.len() - t.len()]));
            return name.strip_prefix(folder).ok().and_then(|n| find(folder, &n.to_string_lossy())).unwrap_or_else(|| exe.into());
        }
    }
    exe.into()
}

/// The game's other programs, without those that only help or install.
fn others(folder: &Path, program: &str) -> Vec<String> {
    let names: std::collections::BTreeSet<String> = exes(folder).into_iter().filter_map(|p| Some(p.file_name()?.to_string_lossy().to_string())).collect();
    names.into_iter().filter(|n| n.to_lowercase() != program.to_lowercase() && !n.contains([';', ','])).take(24).collect()
}

/// What may be the game itself: the program that is started, and those the starter may lead to.
fn programs(folder: &Path, exe: &Path) -> Vec<PathBuf> { let mut all = vec![exe.to_path_buf()]; all.extend(exes(folder).into_iter().filter(|p| p != exe).take(24)); all }

fn exes(folder: &Path) -> std::collections::BTreeSet<PathBuf> {
    const NOT: [&str; 17] = ["crash", "report", "setup", "install", "unins", "redist", "vc_", "vcredist", "dotnet", "directx", "dxweb", "helper", "subprocess", "webhelper", "updat", "easyanticheat", "beservice"];
    fn go(d: &Path, deep: u8, left: &mut u32, out: &mut std::collections::BTreeSet<PathBuf>) {
        let mut folders = Vec::new();
        for e in fs::read_dir(d).into_iter().flatten().flatten() {
            if *left == 0 { return; }
            *left -= 1;
            let n = e.file_name().to_string_lossy().to_string();
            match e.file_type() {
                Ok(t) if t.is_dir() => folders.push(e.path()),
                Ok(t) if t.is_file() && n.to_lowercase().ends_with(".exe") => { out.insert(e.path()); }
                _ => {}
            }
        }
        if deep > 0 { for f in folders { go(&f, deep - 1, left, out); } }
    }
    let mut out = Default::default();
    // Unreal's games lie three folders down. A game of very many files is not read to its end.
    go(folder, 3, &mut 6000, &mut out);
    out.into_iter().filter(|p| { let l = p.file_name().unwrap_or_default().to_string_lossy().to_lowercase(); !NOT.iter().any(|x| l.contains(x)) }).collect()
}

/// Sets one value in Steam's text format, making the blocks on the way when they are missing.
fn vdf_set(text: &str, path: &[&str], key: &str, value: &str) -> String {
    let mut lines: Vec<String> = text.lines().map(Into::into).collect();
    let word = |l: &str| l.trim().strip_prefix('"').and_then(|r| r.split_once('"')).map(|(w, r)| (w.to_lowercase(), r.contains('"')));
    // The inside of the block that begins at or after `from`: first line and closing line.
    let block = |lines: &[String], from: usize, to: usize, name: Option<&str>| -> Option<(usize, usize)> {
        let (mut deep, mut open) = (0, None);
        for i in from..to {
            match lines[i].trim() {
                "{" => { if deep == 0 && name.map_or(true, |n| i > 0 && word(&lines[i - 1]) == Some((n.to_lowercase(), false))) { open = Some(i + 1); } deep += 1; }
                "}" => { deep -= 1; if deep == 0 { if let Some(o) = open { return Some((o, i)); } } }
                _ => {}
            }
        }
        None
    };
    let Some(mut at) = block(&lines, 0, lines.len(), None) else { return text.into() };
    for (n, p) in path.iter().enumerate() {
        at = match block(&lines, at.0, at.1, Some(p)) {
            Some(b) => b,
            None => { let t = "\t".repeat(n + 1); lines.splice(at.1..at.1, [format!("{t}\"{p}\""), format!("{t}{{"), format!("{t}}}")]); (at.1 + 2, at.1 + 2) }
        };
    }
    let line = format!("{}\"{key}\"\t\t\"{value}\"", "\t".repeat(path.len() + 1));
    let mut deep = 0;
    for i in at.0..at.1 {
        match lines[i].trim() { "{" => deep += 1, "}" => deep -= 1, l if deep == 0 && word(l) == Some((key.to_lowercase(), true)) => { lines[i] = line; return lines.join("\n") + "\n"; } _ => {} }
    }
    lines.insert(at.1, line);
    lines.join("\n") + "\n"
}

// ---- Goldberg

/// Notes in the game's folder what was put there; the game's own files lie beside it as NAME.own.
const NOTE: &str = ".directgames-goldberg.json";
fn own(at: &Path) -> PathBuf { at.with_file_name(format!("{}.own", at.file_name().unwrap_or_default().to_string_lossy())) }
fn stamp(at: &Path) -> Value { fs::metadata(at).map_or(Value::Null, |m| json!([m.len(), m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs())])) }

/// The game as its maker shipped it. A file that an update has replaced since stays the new one.
pub fn unpatch(folder: &Path) -> Res<()> {
    let note = folder.join(NOTE);
    let Some(v) = fs::read(&note).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { return Ok(()) };
    for (name, mark) in v["files"].as_object().into_iter().flatten() {
        let at = super::inside(folder, name)?;
        let (o, ours) = (own(&at), stamp(&at) == *mark);
        if o.is_file() { if ours || !at.exists() { fs::rename(&o, &at)?; } else { fs::remove_file(&o)?; } } else if ours { fs::remove_file(&at)?; }
    }
    // The folders made for it go when nothing is left in them.
    for name in v["files"].as_object().into_iter().flatten().map(|f| f.0) { if let Some(d) = folder.join(name).parent().filter(|d| d.ends_with("steam_settings")) { let _ = fs::remove_dir(d); } }
    fs::remove_file(note)?;
    Ok(())
}

struct Put<'a> { folder: &'a Path, files: serde_json::Map<String, Value>, kind: Value }
impl Put<'_> {
    fn note(&self) -> Res<()> { Ok(fs::write(self.folder.join(NOTE), json!({ "kind": self.kind, "files": self.files }).to_string())?) }
    /// The note is written before the file, so that a broken start can be undone, too.
    fn put(&mut self, at: &Path, data: &[u8]) -> Res<()> {
        let name = at.strip_prefix(self.folder).map_err(|_| says("Wrong folder"))?.to_string_lossy().to_string();
        if let Some(d) = at.parent() { fs::create_dir_all(d)?; }
        let next = at.with_file_name(format!("{}.dgnew", at.file_name().unwrap_or_default().to_string_lossy()));
        fs::write(&next, data).map_err(|e| { let _ = fs::remove_file(&next); e })?;
        self.files.insert(name, stamp(&next));
        self.note()?;
        if at.is_file() { fs::rename(at, own(at))?; }
        fs::rename(&next, at)?;
        Ok(())
    }
}

fn is64(program: &Path) -> bool {
    let b = (|| -> std::io::Result<Vec<u8>> { let mut b = vec![]; std::io::Read::read_to_end(&mut std::io::Read::take(fs::File::open(program)?, 4096), &mut b)?; Ok(b) })().unwrap_or_default();
    let at = b.get(0x3c..0x40).map_or(0, |b| u32::from_le_bytes(b.try_into().unwrap()) as usize);
    b.get(at + 4..at + 6) != Some(&[0x4c, 0x01])
}

fn apis(folder: &Path) -> Vec<PathBuf> {
    fn walk(d: &Path, left: u8, out: &mut Vec<PathBuf>) {
        for e in fs::read_dir(d).into_iter().flatten().flatten() {
            let Ok(t) = e.file_type() else { continue };
            if t.is_dir() { if left > 0 { walk(&e.path(), left - 1, out); } }
            else if t.is_file() && ["steam_api.dll", "steam_api64.dll"].contains(&e.file_name().to_string_lossy().to_lowercase().as_str()) { out.push(e.path()); }
        }
    }
    let mut out = vec![];
    walk(folder, 10, &mut out);
    out.sort();
    out
}

/// The versions of Steam's interfaces that a game's own DLL names; Goldberg has to answer to the same.
fn interfaces(dll: &[u8]) -> String {
    let mut out = BTreeSet::new();
    for w in dll.split(|b| !b.is_ascii_alphanumeric() && *b != b'_').filter(|w| w.len() > 4 && w[..5].eq_ignore_ascii_case(b"steam") && w.len() > 8 && w.len() < 48) {
        if w[w.len() - 3..].iter().all(u8::is_ascii_digit) { out.insert(String::from_utf8_lossy(w).to_string()); }
        else if w.windows(11).any(|x| x == b"_INTERFACE_") { out.insert(String::from_utf8_lossy(w).to_string()); }
    }
    out.into_iter().map(|s| s + "\n").collect()
}

pub fn goldberg(start: &mut Start, me: Option<&Account>, game: &Game, task: &dyn Task) -> Res<()> {
    let kind = start.options.get("goldberg").and_then(Value::as_str).unwrap_or("regular").to_string();
    let from = parts::get("goldberg", "Goldberg", &start.parts, task)?;
    let exe = start.exe.strip_prefix(&start.folder).map_err(|_| says("The game's program is not in its folder"))?.to_path_buf();
    let mark = json!([kind, exe, fs::metadata(from.join("regular/x64/steam_api64.dll")).map_or(0, |m| m.len()), fs::read(start.parts.join("goldberg.json")).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()).map(|v| v["sum"].clone()), game.language]);
    let old: Value = fs::read(start.folder.join(NOTE)).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
    let whole = old["kind"] == mark && old["files"].as_object().is_some_and(|f| !f.is_empty() && f.iter().all(|(n, m)| super::inside(&start.folder, n).is_ok_and(|a| stamp(&a) == *m)));
    if !whole {
        unpatch(&start.folder)?;
        let r = patch(start, me, game, &kind, &from, mark);
        if r.is_err() { let _ = unpatch(&start.folder); }
        r?;
    }
    if kind == "coldclient" {
        let loader = if is64(&start.exe) { "steamclient_loader_x64.exe" } else { "steamclient_loader_x86.exe" };
        start.exe = start.exe.with_file_name(loader);
        start.arguments.clear();
    }
    Ok(())
}

fn patch(start: &Start, me: Option<&Account>, game: &Game, kind: &str, from: &Path, mark: Value) -> Res<()> {
    let all = apis(&start.folder);
    if all.is_empty() && kind != "coldclient" { return Err(says("This game does not use Steam. Start it with its .exe")); }
    let mut p = Put { folder: &start.folder, files: Default::default(), kind: mark };
    let app = game.app.to_string();
    let settings = |p: &mut Put, dir: &Path, dll: Option<&[u8]>| -> Res<()> {
        let s = dir.join("steam_settings");
        if let Some(i) = dll.map(interfaces).filter(|i| !i.is_empty()) { p.put(&s.join("steam_interfaces.txt"), i.as_bytes())?; }
        p.put(&s.join("steam_appid.txt"), app.as_bytes())?;
        p.put(&dir.join("steam_appid.txt"), app.as_bytes())?;
        // The real account's number, so that saves named after it are found again.
        let user = me.map(|m| format!("account_name={}\naccount_steamid={}\n", plain(&m.name), m.id)).unwrap_or_default();
        p.put(&s.join("configs.user.ini"), format!("[user::general]\n{user}language={}\n", if game.language.is_empty() { "english" } else { &game.language }).as_bytes())?;
        // Extras that were not bought stay locked.
        p.put(&s.join("configs.app.ini"), format!("[app::dlcs]\nunlock_all=0\n{}", game.dlc.iter().map(|(n, t)| format!("{n}={}\n", quoted(t))).collect::<String>()).as_bytes())?;
        if game.achievements.as_array().is_some_and(|a| !a.is_empty()) { p.put(&s.join("achievements.json"), game.achievements.to_string().as_bytes())?; }
        Ok(())
    };
    for dll in &all {
        let dir = dll.parent().unwrap_or(&start.folder);
        let own = fs::read(dll)?;
        let (arch, api, client) = if dll.file_name().unwrap_or_default().to_string_lossy().contains("64") { ("x64", "steam_api64.dll", "steamclient64.dll") } else { ("x86", "steam_api.dll", "steamclient.dll") };
        if !p.files.keys().any(|k| start.folder.join(k) == dir.join("steam_appid.txt")) { settings(&mut p, dir, Some(&own))?; }
        if kind == "coldclient" { continue; }
        let tier = if kind == "experimental" { "experimental" } else { "regular" };
        p.put(dll, &fs::read(from.join(format!("{tier}/{arch}/{api}")))?)?;
        if tier == "experimental" { p.put(&dir.join(client), &fs::read(from.join(format!("{tier}/{arch}/{client}")))?)?; }
    }
    if kind == "coldclient" {
        let dir = start.exe.parent().unwrap_or(&start.folder);
        let from = from.join("steamclient_experimental");
        for e in fs::read_dir(&from)?.flatten().filter(|e| e.file_name() != "ColdClientLoader.ini") { p.put(&dir.join(e.file_name()), &fs::read(e.path())?)?; }
        if !p.files.keys().any(|k| start.folder.join(k) == dir.join("steam_appid.txt")) { settings(&mut p, dir, None)?; }
        let exe = start.exe.file_name().unwrap_or_default().to_string_lossy();
        let ini: String = fs::read_to_string(from.join("ColdClientLoader.ini"))?.lines().map(|l| match l.split('=').next().unwrap_or_default().trim().to_lowercase().as_str() {
            "exe" => format!("Exe={exe}\n"), "exerundir" => "ExeRunDir=.\n".into(), "execommandline" => format!("ExeCommandLine={}\n", start.arguments.join(" ")), "appid" => format!("AppId={app}\n"), _ => format!("{l}\n"),
        }).collect();
        p.put(&dir.join("ColdClientLoader.ini"), ini.as_bytes())?;
    }
    Ok(())
}

// ---- while it runs

fn events(start: &Start) -> PathBuf { start.drive_c().join("wn-achievement-events") }

/// Goldberg's own list of what has been earned.
pub fn earned(start: &Start, app: u32) -> BTreeSet<String> {
    let mut out = BTreeSet::new();
    for u in fs::read_dir(start.drive_c().join("users")).into_iter().flatten().flatten() {
        let Some(v) = fs::read(u.path().join(format!("AppData/Roaming/GSE Saves/{app}/achievements.json"))).ok().and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { continue };
        out.extend(v.as_object().into_iter().flatten().filter(|(_, a)| a["earned"] == true || a["earned"].as_i64().unwrap_or(0) != 0).map(|(k, _)| k.clone()));
    }
    out
}

/// Listens while a game runs: to the agent, and for achievements. `tell` gets "achievement" with the
/// name Steam knows it by, and whatever else the agent says under its own name.
pub struct Watch { stop: Arc<AtomicBool>, line: Arc<Mutex<Option<TcpStream>>>, pub port: Option<u16> }

impl Watch {
    pub fn new(start: &Start, app: u32, tell: Arc<dyn Fn(&str, &Value) + Send + Sync>) -> Watch {
        let stop = Arc::new(AtomicBool::new(false));
        let line: Arc<Mutex<Option<TcpStream>>> = Default::default();
        let ear = TcpListener::bind("127.0.0.1:0").ok();
        let port = ear.as_ref().and_then(|e| e.local_addr().ok()).map(|a| a.port());
        if let Some(ear) = ear {
            let (stop, line, tell) = (stop.clone(), line.clone(), tell.clone());
            let _ = ear.set_nonblocking(true);
            std::thread::spawn(move || while !stop.load(Ordering::Relaxed) {
                let Ok((s, _)) = ear.accept() else { std::thread::sleep(Duration::from_millis(200)); continue };
                let _ = s.set_nonblocking(false);
                let _ = s.set_nodelay(true);
                *line.lock().unwrap() = s.try_clone().ok();
                for l in BufReader::new(s).lines().map_while(Result::ok) {
                    let Ok(v) = serde_json::from_str::<Value>(&l) else { continue };
                    // Achievements come as files, too, whoever starts the game; so they are taken from there only.
                    if let Some(e) = v["ev"].as_str().filter(|e| *e != "achievement") { tell(e, &v); }
                }
                *line.lock().unwrap() = None;
            });
        }
        let (dir, s, mut had) = (events(start), stop.clone(), earned(start, app));
        for e in fs::read_dir(&dir).into_iter().flatten().flatten() { let _ = fs::remove_file(e.path()); }
        let start = Start { prefix: start.prefix.clone(), ..Default::default() };
        std::thread::spawn(move || while !s.load(Ordering::Relaxed) {
            std::thread::sleep(Duration::from_millis(1000));
            for e in fs::read_dir(&dir).into_iter().flatten().flatten() {
                // app, name, time, source; half a line is left for the next round.
                let Some(t) = fs::read_to_string(e.path()).ok().filter(|t| t.matches('\t').count() >= 3) else { continue };
                let _ = fs::remove_file(e.path());
                if let Some(n) = t.split('\t').nth(1) { tell("achievement", &json!({ "id": n.trim(), "by": "steam" })); }
            }
            let now = earned(&start, app);
            for n in now.difference(&had) { tell("achievement", &json!({ "id": n, "by": "goldberg" })); }
            had = now;
        });
        Watch { stop, line, port }
    }
    pub fn say(&self, v: &Value) -> bool { self.line.lock().ok().and_then(|mut l| l.as_mut().map(|s| s.write_all(format!("{v}\n").as_bytes()).is_ok())).unwrap_or(false) }
}
impl Drop for Watch { fn drop(&mut self) { self.stop.store(true, Ordering::Relaxed); if let Some(s) = self.line.lock().ok().and_then(|mut l| l.take()) { let _ = s.shutdown(std::net::Shutdown::Both); } } }

#[cfg(test)]
mod tests {
    use super::super::testing::{folder, Quiet};
    use super::*;

    fn game() -> (Start, Game, PathBuf) {
        let d = folder(&format!("steam-start-{:?}", std::thread::current().id()));
        let s = Start { folder: d.join("game"), exe: d.join("game/bin/Game_x64.exe"), prefix: d.join("prefix"), parts: d.join("parts"), ..Default::default() };
        fs::create_dir_all(s.folder.join("bin")).unwrap();
        fs::write(&s.exe, "exe").unwrap();
        fs::write(s.folder.join("bin/game.exe"), "exe").unwrap();
        fs::write(s.folder.join("bin/steam_api64.dll"), "MZ\0SteamUser021\0STEAMUSERSTATS_INTERFACE_VERSION012\0SteamUtils010\0own").unwrap();
        let p = |n: &str, t: &str| { let f = s.parts.join(n); fs::create_dir_all(f.parent().unwrap()).unwrap(); fs::write(f, t).unwrap(); };
        for n in ["steamlite/steam.exe", "steamlite/steamclient64.dll", "steamlite/CommonFilesSteam/steamservice.dll", "goldberg/regular/x64/steam_api64.dll", "goldberg/experimental/x64/steam_api64.dll", "goldberg/experimental/x64/steamclient64.dll",
            "goldberg/steamclient_experimental/steamclient_loader_x64.exe", "goldberg/steamclient_experimental/steamclient64.dll"] { p(n, n); }
        p("goldberg/steamclient_experimental/ColdClientLoader.ini", "[SteamClient]\nExe=x.exe\nExeRunDir=\nExeCommandLine=\n#Exe\nAppId=1\nOther=1\n");
        let now = std::time::SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs();
        for n in ["steamlite", "goldberg"] { p(&format!("{n}.json"), &json!({ "sum": "a", "looked": now }).to_string()); }
        (s, Game { app: 440, title: "Game: The Game™".into(), language: "english".into(), depots: "441:5:6".into(), achievements: json!([{ "name": "A" }]), parts: Some(("77".into(), vec![(228988, 5, 6)])), ..Default::default() }, d)
    }
    fn tree(d: &Path) -> std::collections::BTreeMap<String, Vec<u8>> { fn go(d: &Path, r: &Path, o: &mut std::collections::BTreeMap<String, Vec<u8>>) { for e in fs::read_dir(d).unwrap().flatten() { if e.path().is_dir() { go(&e.path(), r, o) } else { o.insert(e.path().strip_prefix(r).unwrap().display().to_string(), fs::read(e.path()).unwrap()); } } } let mut o = Default::default(); go(d, d, &mut o); o }

    #[test]
    fn steamlite_sees_the_game_installed() {
        let (mut s, g, d) = game();
        s.arguments = vec!["-windowed".into(), "two words".into()];
        let me = Account { name: "player".into(), id: 76561197960265728 + 77, token: "secret".into() };
        lite(&mut s, &me, &g, true, Some(1234), &Quiet::default()).unwrap();
        let steam = d.join("prefix/drive_c/Program Files (x86)/Steam");
        assert_eq!(fs::read_link(steam.join("steamapps/common/Game The Game")).unwrap(), s.folder);
        assert_eq!(fs::read_to_string(d.join("prefix/drive_c/440.spec")).unwrap(), "C:\\Program Files (x86)\\Steam\\steamapps\\common\\Game The Game\\bin\\game.exe\n440\n");
        assert_eq!(fs::read_to_string(d.join("prefix/drive_c/Program Files (x86)/Common Files/Steam/steamservice.dll")).unwrap(), "steamlite/CommonFilesSteam/steamservice.dll");
        let own = fs::read_to_string(steam.join("userdata/77/config/localconfig.vdf")).unwrap();
        let v = crate::vdf::parse_text(own.as_bytes()).unwrap();
        assert_eq!(v.child("apps").and_then(|a| a.child("440")).and_then(|a| a.child("OverlayAppEnable")).map(|n| n.as_string("")), Some("0".into()), "{own}");
        let m = fs::read_to_string(steam.join("steamapps/appmanifest_440.acf")).unwrap();
        assert!(m.contains("\"installdir\"\t\t\"Game The Game\"") && m.matches("\"english\"").count() == 2, "{m}");
        assert!(crate::vdf::parse_text(m.as_bytes()).is_some());
        assert!(s.env.contains(&("WN_STEAM_USER_ARGS".into(), "-windowed \"two words\"".into())) && s.env.contains(&("BL_AGENT_PORT".into(), "1234".into())));
        assert_eq!(s.instead.as_ref().unwrap()[0], "C:\\Program Files (x86)\\Steam\\steam.exe");
        let v = crate::vdf::parse_text(&fs::read(steam.join("steamapps/appmanifest_228980.acf")).unwrap()).unwrap();
        assert_eq!((v.child("installdir").unwrap().as_string(""), v.child("buildid").unwrap().as_string("")), ("Steamworks Shared".into(), "77".into()));
        assert_eq!(v.child("InstalledDepots").and_then(|d| d.child("228988")).and_then(|d| d.child("manifest")).map(|m| m.as_string("")), Some("5".into()));
        // Off line only with everything Steam's client has to have kept.
        assert!(!s.env.iter().any(|e| e.0 == "WN_STEAM_OFFLINE"));
        let file = steam.join("userdata/77/config/localconfig.vdf");
        let ready = |more: &str| { fs::write(&file, own.trim_end().trim_end_matches('}').to_string() + more + "}\n").unwrap(); offline_ready(&d.join("prefix"), me.id, 440) };
        let block = |n: &str, k: &str| format!("\t\"{n}\"\n\t{{\n\t\t\"{k}\"\t\t\"0a\"\n\t}}\n");
        let (pass, home) = (block("Offline", "Ticket").replace("\t}\n", "\t\t\"Signature\"\t\t\"0b\"\n\t}\n"), block("ParentalSettings", "settings"));
        assert!(!ready("") && !ready(&pass) && !ready(&(pass.clone() + &home)) && !ready(&(pass.clone() + &home + &block("apptickets", "228980"))));
        assert!(ready(&(pass + &home + &block("apptickets", "440"))));
        fs::write(&file, &own).unwrap();
        s.options.insert("offline".into(), json!("on"));
        fs::write(d.join("parts/steamlite/steam.exe"), "MZ\0WN_STEAM_OFFLINE\0").unwrap();
        lite(&mut s, &me, &g, true, None, &Quiet::default()).unwrap();
        assert!(s.env.contains(&("WN_STEAM_OFFLINE".into(), "1".into())));
        s.options.clear(); s.env.clear();
        // A second start changes nothing and does not fail.
        lite(&mut s, &me, &g, true, None, &Quiet::default()).unwrap();
        assert_eq!(fs::read_to_string(steam.join("userdata/77/config/localconfig.vdf")).unwrap(), own);
    }

    #[test]
    fn steams_browser_only_for_the_game_that_asks() {
        let (mut s, g, d) = game();
        let me = Account { name: "player".into(), id: 76561197960265728 + 77, token: "secret".into() };
        fs::write(d.join("parts/steamlite/browser.json"), r#"{"files":[{"url":"http://127.0.0.1:9/a","sha256":"aa","bytes":1}]}"#).unwrap();
        fs::create_dir_all(d.join("parts/steambrowser/bin/cef/cef.win64")).unwrap();
        fs::write(d.join("parts/steambrowser/bin/cef/cef.win64/steamwebhelper.exe"), "helper").unwrap();
        fs::write(d.join("parts/steambrowser/ready"), "aa").unwrap();
        let (helper, on) = (d.join("prefix/drive_c/Program Files (x86)/Steam/bin/cef/cef.win64/steamwebhelper.exe"), ("WN_STEAM_BROWSER".to_string(), "1".to_string()));
        lite(&mut s, &me, &g, true, None, &Quiet::default()).unwrap();
        assert!(!helper.exists() && !s.env.contains(&on));
        // The starter does not ask, the game behind it does.
        fs::write(d.join("game/Real.exe"), "MZ STEAMHTMLSURFACE_INTERFACE_VERSION_005").unwrap();
        s.env.clear();
        lite(&mut s, &me, &g, true, None, &Quiet::default()).unwrap();
        assert!(fs::read_to_string(&helper).unwrap() == "helper" && s.env.contains(&on));
        // What cannot be loaded does not keep the game from starting.
        fs::remove_file(d.join("parts/steambrowser/ready")).unwrap();
        s.env.clear();
        lite(&mut s, &me, &g, true, None, &Quiet::default()).unwrap();
        assert!(!s.env.contains(&on));
    }

    #[test]
    fn steam_stays_for_the_program_the_starter_starts() {
        let (mut s, g, _) = game();
        let me = Account { name: "player".into(), id: 76561197960265728 + 77, token: "secret".into() };
        for n in ["Real/Binaries/Win64/Real-Win64-Shipping.exe", "Real/Binaries/Win64/CrashReportClient.exe", "EasyAntiCheat/EasyAntiCheat_EOS_Setup.exe", "a;b.exe", "1/2/3/4/deep.exe"] {
            let f = s.folder.join(n); fs::create_dir_all(f.parent().unwrap()).unwrap(); fs::write(f, "exe").unwrap();
        }
        lite(&mut s, &me, &g, true, None, &Quiet::default()).unwrap();
        // game.exe is the one Steam starts.
        assert!(s.env.contains(&("WN_STEAM_LAUNCH_CHAIN".into(), "Game_x64.exe;Real-Win64-Shipping.exe".into())), "{:?}", s.env);
        assert!(s.env.contains(&("WN_EA_LICENCE_MAX_AGE_S".into(), "-1".into())));
        assert!(others(&s.folder.join("nothing"), "x.exe").is_empty());
    }

    #[test]
    fn controllers_go_through_steam_only_where_the_game_asks_it() {
        let (mut s, mut g, d) = game();
        let me = Account { name: "player".into(), id: 76561197960265728 + 77, token: "secret".into() };
        let steam = d.join("prefix/drive_c/Program Files (x86)/Steam");
        g.servers = vec!["cmp1-fra1.steamserver.net:443".into(), "cmp2-fra1.steamserver.net:27021".into()];
        let mut go = |g: &Game| {
            s.env.clear();
            lite(&mut s, &me, g, true, None, &Quiet::default()).unwrap();
            let own = fs::read_to_string(steam.join("userdata/77/config/localconfig.vdf")).unwrap();
            assert!(crate::vdf::parse_text(own.as_bytes()).is_some() && own.contains("EnableGameOverlay"), "{own}");
            let list: Value = serde_json::from_slice(&fs::read(steam.join("config/cmlist.json")).unwrap()).unwrap();
            assert_eq!(list["cm_list"], json!([{ "endpoint": "cmp1-fra1.steamserver.net:443" }, { "endpoint": "cmp2-fra1.steamserver.net:27021" }]));
            assert!(s.env.iter().any(|e| e.0 == "WN_STEAM_CMLIST" && e.1.ends_with("\\Steam\\config\\cmlist.json")));
            let on = s.env.contains(&("WN_STEAM_INPUT".into(), "1".into()));
            assert_eq!(on, !own.contains("SteamController_XBoxSupport"), "{own}");
            on.then(|| fs::read_to_string(steam.join("steamlite_controller_440.vdf")).unwrap())
        };
        for k in ["controller_xboxone_gamepad_fps", "controller_xboxone_wasd"] { let f = d.join(format!("parts/steamlite/controller_base/templates/{k}.vdf")); fs::create_dir_all(f.parent().unwrap()).unwrap(); fs::write(f, k).unwrap(); }
        g.controller.kind = Some(1);
        assert_eq!(go(&g), None, "reads controllers by itself");
        fs::write(d.join("game/bin/InputSystem.dll"), "MZ\0SteamInput006\0").unwrap();
        assert_eq!(go(&g).as_deref(), Some("controller_xboxone_gamepad_fps"));
        g.controller.input = Input::Off;
        assert_eq!(go(&g), None);
        g.controller = Controller::default();
        assert_eq!(go(&g), None, "Steam knows of no controller");
        g.controller = Controller { input: Input::On, actions: String::new(), kind: Some(6) };
        assert_eq!(go(&g).as_deref(), Some("controller_xboxone_wasd"));
        fs::create_dir_all(d.join("game/Steam_Input")).unwrap();
        fs::write(d.join("game/Steam_Input/actions.vdf"), "a").unwrap();
        fs::write(d.join("game/Steam_Input/controller_xbox360.vdf"), "its own").unwrap();
        g.controller = Controller { input: Input::Auto, actions: "steam_input\\actions.vdf".into(), kind: None };
        assert_eq!(go(&g).as_deref(), Some("its own"));
    }

    #[test]
    fn goldberg_comes_and_goes_without_a_trace() {
        let (mut s, g, _) = game();
        let before = tree(&s.folder);
        for kind in ["regular", "experimental", "coldclient", "regular"] {
            s.options.insert("goldberg".into(), json!(kind));
            let mut t = s.clone();
            goldberg(&mut t, None, &g, &Quiet::default()).unwrap();
            let api = fs::read_to_string(s.folder.join("bin/steam_api64.dll")).unwrap();
            match kind { "coldclient" => { assert!(api.ends_with("own")); assert!(t.exe.ends_with("bin/steamclient_loader_x64.exe")); assert!(fs::read_to_string(s.folder.join("bin/ColdClientLoader.ini")).unwrap().starts_with("[SteamClient]\nExe=Game_x64.exe\nExeRunDir=.\nExeCommandLine=\n#Exe\nAppId=440\nOther=1")); }
                k => assert_eq!(api, format!("goldberg/{k}/x64/steam_api64.dll")) }
            assert_eq!(fs::read_to_string(s.folder.join("bin/steam_settings/steam_interfaces.txt")).unwrap(), "STEAMUSERSTATS_INTERFACE_VERSION012\nSteamUser021\nSteamUtils010\n".to_string());
        }
        // Again: already in place.
        let mut t = s.clone();
        goldberg(&mut t, None, &g, &Quiet::default()).unwrap();
        unpatch(&s.folder).unwrap();
        assert_eq!(tree(&s.folder), before);
        // An update brings a new DLL while Goldberg is in: the new one counts.
        goldberg(&mut s.clone(), None, &g, &Quiet::default()).unwrap();
        fs::write(s.folder.join("bin/steam_api64.dll"), "MZ new one of the game").unwrap();
        unpatch(&s.folder).unwrap();
        assert_eq!(fs::read_to_string(s.folder.join("bin/steam_api64.dll")).unwrap(), "MZ new one of the game");
        assert!(!s.folder.join("bin/steam_api64.dll.own").exists());
    }

    #[test]
    fn achievements_and_the_agent_are_heard() {
        let (s, _, d) = game();
        let (heard, h): (Arc<Mutex<Vec<String>>>, _) = Default::default();
        let _: () = h;
        let gse = d.join("prefix/drive_c/users/player/AppData/Roaming/GSE Saves/440");
        fs::create_dir_all(&gse).unwrap(); fs::create_dir_all(events(&s)).unwrap();
        fs::write(gse.join("achievements.json"), r#"{"OLD":{"earned":true}}"#).unwrap();
        let h = heard.clone();
        let w = Watch::new(&s, 440, Arc::new(move |e, v| h.lock().unwrap().push(format!("{e} {}", v["id"].as_str().or(v["x"].as_str()).unwrap_or("")))));
        let mut c = TcpStream::connect(("127.0.0.1", w.port.unwrap())).unwrap();
        c.write_all(b"{\"ev\":\"logged_in\",\"x\":\"1\"}\nrubbish\n").unwrap();
        fs::write(gse.join("achievements.json"), r#"{"OLD":{"earned":true},"NEW":{"earned":true},"NO":{"earned":false}}"#).unwrap();
        fs::write(events(&s).join("a.txt"), "440\tLIVE\t1\tgame\n").unwrap();
        std::thread::sleep(Duration::from_millis(1600));
        assert!(w.say(&json!({ "cmd": "status" })));
        let mut got = heard.lock().unwrap().clone(); got.sort();
        assert_eq!(got, ["achievement LIVE", "achievement NEW", "logged_in 1"]);
    }
}
