//! What happens before an Epic game starts: it is handed a one-time code to sign in with, proof of
//! ownership where it asks for that (Denuvo), and the few things single games need.
//!
//! The arguments are those of Epic's launcher, from Legendary and GameNative (utkarshdalal) by way
//! of Bannerlator's EpicLaunchArgs; the fixes for single games are facts from GameNative's
//! gamefixes/EPIC_*.kt, Trover's by Mo Kakwan (all GPL-3.0).

use super::files::{language, note};
use super::library::text;
use super::{Epic, ACCOUNT};
use crate::shop::http::refusal;
use crate::shop::{says, Res, Start, Wrong};
use serde_json::{json, Value};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::Duration;

const TICKETS: &str = "https://ecommerceintegration-public-service-ecomprod02.ol.epicgames.com/ecommerceintegration/api/public/platforms/EPIC/identities";
/// A start must not hang on a bad connection.
const PATIENCE: Duration = Duration::from_secs(8);
/// A proof of ownership is good for half an hour, and Epic hands out only so many.
const FRESH: Duration = Duration::from_secs(25 * 60);

/// Words of a command line; quotes hold a word together and fall away.
fn words(line: &str) -> Vec<String> {
    let (mut out, mut word, mut quoted, mut any) = (vec![], String::new(), false, false);
    for c in line.chars() {
        match c {
            '"' => { quoted = !quoted; any = true; }
            c if (c.is_whitespace() || c.is_control()) && !quoted => { if any { out.push(std::mem::take(&mut word)); any = false; } }
            c if c.is_control() => {}
            c => { word.push(c); any = true; }
        }
    }
    if any { out.push(word); }
    out
}

/// Adds words that are not there yet.
fn add(arguments: &mut Vec<String>, more: Vec<String>) {
    if more.is_empty() || arguments.windows(more.len()).any(|w| w.iter().zip(&more).all(|(a, b)| a.eq_ignore_ascii_case(b))) { return; }
    arguments.extend(more);
}

pub fn windows(p: &Path) -> String { format!("Z:{}", p.to_string_lossy().replace('/', "\\")) }

/// The Windows user's folder in this prefix.
pub fn user(drive_c: &Path) -> PathBuf {
    let users = drive_c.join("users");
    let mut all: Vec<PathBuf> = fs::read_dir(&users).into_iter().flatten().flatten().filter(|e| e.file_type().is_ok_and(|t| t.is_dir()) && !e.file_name().eq_ignore_ascii_case("public")).map(|e| e.path()).collect();
    all.sort_by_key(|p| (!p.ends_with("xuser"), !p.join("AppData").is_dir(), p.clone()));
    all.into_iter().next().unwrap_or_else(|| users.join("xuser"))
}

impl Epic {
    pub(super) fn ready(&self, start: &mut Start) -> Res<()> {
        start.options.remove("note");
        let known = note(&start.folder).filter(|n| start.app.is_empty() || n["app"] == start.app.as_str());
        let mut said = None;
        match &known {
            _ if !start.on("eos", true) => {}
            None => said = Some("Check this game's files once, then it can sign in to Epic".to_string()),
            Some(n) => said = self.introduce(start, n),
        }
        let n = known.unwrap_or_default();
        add(&mut start.arguments, words(&text(&n, "command")));
        add(&mut start.arguments, words(&text(&n["game"], "args")));
        fixes(start, &text(&n["game"], "id"));
        if let Some(s) = said { start.options.insert("note".into(), json!(s)); }
        Ok(())
    }

    /// Who plays, and the code that proves it. Answers what the user should know.
    fn introduce(&self, start: &mut Start, n: &Value) -> Option<String> {
        let (app, game) = (text(n, "app"), &n["game"]);
        let vault = self.vault.read();
        let or = |k: &str, usual: &str| Some(text(&vault, k)).filter(|s| !s.is_empty()).unwrap_or_else(|| usual.into());
        let spoken = start.options.get("language").and_then(Value::as_str).or(n["language"].as_str()).and_then(language).or_else(|| language(&start.language)).unwrap_or("en");
        let mut mine = vec!["-EpicPortal".to_string()];
        mine.push(format!("-epicusername={}", or("name", "EpicUser").replace(|c: char| c.is_control() || c == '"', "")));
        mine.push(format!("-epicuserid={}", or("id", "0")));
        mine.push(format!("-epicsandboxid={}", text(game, "ns")));
        mine.push(format!("-epiclocale={}", spoken.split('-').next().unwrap_or("en")));
        mine.push(format!("-epicapp={app}"));
        mine.push("-epicenv=Prod".into());
        let deployment = text(game, "deployment");
        if !deployment.is_empty() { mine.push(format!("-epicdeploymentid={deployment}")); }

        let file: String = app.to_lowercase().chars().map(|c| if c.is_ascii_alphanumeric() || "._-".contains(c) { c } else { '_' }).collect();
        let ticket = start.drive_c().join("users/Public/Documents/EpicTokens").join(format!("{file}.ovt"));
        let (mut said, mut proof) = (None, false);
        if !start.on("offline", false) {
            match self.exchange() {
                Ok(code) => {
                    mine.extend(["-AUTH_LOGIN=unused".to_string(), format!("-AUTH_PASSWORD={code}"), "-AUTH_TYPE=exchangecode".to_string()]);
                    if game["ovt"] == true || start.on("ovt", false) {
                        match self.ticket(&ticket, &text(game, "ns"), &text(game, "id")) {
                            Ok(()) => { proof = true; mine.push(format!("-epicovt=C:\\users\\Public\\Documents\\EpicTokens\\{file}.ovt")); }
                            Err(_) => said = Some("Epic did not confirm that you own this game. It may not start".into()),
                        }
                    }
                }
                Err(e) => said = Some(match e { Wrong::SignedOut => "Started without Epic. Sign in to Epic Games again".to_string(), e => format!("Started without Epic. {e}") } + if game["online"] == true { ". This game wants a connection" } else { "" }),
            }
        }
        if !proof { let _ = fs::remove_file(&ticket); }
        // What the user typed himself counts more.
        mine.retain(|m| !start.arguments.iter().any(|a| m.split('=').next() == a.split('=').next()));
        start.arguments.extend(mine);
        said
    }

    /// A code the game can sign in with once, within five minutes.
    fn exchange(&self) -> Res<String> {
        let v = self.json(|c, _| c.get(self.url(&format!("{ACCOUNT}/exchange"))).timeout(PATIENCE))?.map_err(|r| refusal(&r))?;
        Some(text(&v, "code")).filter(|c| !c.is_empty()).ok_or_else(|| says("Epic gave no answer we understand"))
    }

    /// Epic's signed word that this account owns the game, as a file the game reads.
    fn ticket(&self, to: &Path, space: &str, id: &str) -> Res<()> {
        let fresh = fs::symlink_metadata(to).is_ok_and(|d| d.is_file() && d.len() > 0 && d.modified().ok().and_then(|t| t.elapsed().ok()).is_some_and(|t| t < FRESH));
        if fresh { return Ok(()); }
        let a = self.ask(|c, me| c.post(self.url(&format!("{TICKETS}/{me}/ownershipToken"))).form(&[("nsCatalogItemId", format!("{space}:{id}"))]).timeout(PATIENCE))?.map_err(|r| refusal(&r))?;
        let b = a.bytes().map_err(|_| says("The connection broke off"))?;
        if b.is_empty() { return Err(says("Epic gave no answer we understand")); }
        if let Some(d) = to.parent() { fs::create_dir_all(d)?; }
        let _ = fs::remove_file(to);
        Ok(fs::write(to, b)?)
    }
}

// ---- single games, by their number in Epic's catalog

const BETHESDA: &[(&str, &str)] = &[("59a0c86d02da42e8ba6444cb171e61bf", "Oblivion"), ("b1b4e0b67a044575820cb5e63028dcae", "Fallout3"), ("dabb52e328834da7bbe99691e374cb84", "FalloutNV")];
const KINGDOM_HEARTS_3: &str = "e345fdb9186645a48d30c3f85a8951dc";
const HOGWARTS_LEGACY: &str = "864c7bc2c2394f7dbd1b534aa068ff56";
const TROVER: &str = "7f6bb22e14044be880ba254f683cd928";

/// Trover: begin in the lobby instead of the film that does not play, 8-bit colours, no VR.
const TROVER_INI: &[(&str, &[&str])] = &[
    ("/Script/EngineSettings.GameMapsSettings", &["ServerDefaultMap=/Game/Squanch/LobbyLevel/Lobby_master", "GameDefaultMap=/Game/Squanch/LobbyLevel/Lobby_master"]),
    ("Plugins", &["DisabledPlugins=\"SteamVR\"", "DisabledPlugins=\"SteamVRInput\"", "DisabledPlugins=\"OculusVR\"", "DisabledPlugins=\"OculusAudio\"", "DisabledPlugins=\"OnlineSubsystemOculus\"", "DisabledPlugins=\"WmfMedia\""]),
    ("/Script/MoviePlayer.MoviePlayerSettings", &["bWaitForMoviesToComplete=False", "bMoviesAreSkippable=True", "!StartupMovies=ClearArray"]),
    ("SystemSettings", &["vr.HeadMountedDisplay.Supported=False", "r.HMDEnable=0", "vr.InstancedStereo=0", "vr.MultiView=0", "vr.SteamVR.EnableVRInput=0", "r.HDR.EnableHDROutput=0", "r.DefaultFeature.HDRUI=0", "r.AllowHDR=0", "r.SceneColorFormat=2"]),
    ("/Script/Engine.Engine", &["bAllowStereoSettings=False"]),
];

fn fixes(start: &mut Start, id: &str) {
    if let Some((_, game)) = BETHESDA.iter().find(|b| b.0 == id) {
        // These look for their files where the registry says.
        let at = windows(start.exe.parent().unwrap_or(&start.folder)).replace('\\', "\\\\");
        start.registry.push(("system".into(), format!("Software\\Wow6432Node\\Bethesda Softworks\\{game}"), Some("Installed Path".into()), format!("\"{at}\"")));
    }
    match id {
        KINGDOM_HEARTS_3 => start.overrides.extend(["mf=n".to_string(), "mfmediaengine=n".to_string()]),
        // What it keeps there can stop its copy protection from starting a second time.
        HOGWARTS_LEGACY => empty(&start.prefix, &["drive_c", "ProgramData", "Hogwarts Legacy"]),
        TROVER => {
            start.env.push(("OPENSSL_ia32cap".into(), "~0x200000200000000".into()));
            start.env.push(("WINEPATH".into(), format!("{0}\\Trover\\Binaries\\Win64;{0}", windows(&start.folder))));
            for a in ["-nohmd", "-dx11"] { add(&mut start.arguments, vec![a.into()]); }
            let ini = user(&start.drive_c()).join("AppData/Local/Trover/Saved/Config/WindowsNoEditor/Engine.ini");
            let old = fs::read(&ini).unwrap_or_default();
            // Unreal writes UTF-16 when it has to; such a file is left alone.
            if let Ok(t) = String::from_utf8(old) {
                let new = settle(&t, TROVER_INI);
                if new != t { let _ = ini.parent().map(fs::create_dir_all); let _ = fs::write(&ini, new); }
            }
        }
        _ => {}
    }
}

/// Removes the files (never folders or links) below a folder the game keeps temporary things in.
fn empty(prefix: &Path, names: &[&str]) {
    fn clear(dir: &Path) {
        for e in fs::read_dir(dir).into_iter().flatten().flatten() {
            match e.file_type() { Ok(t) if t.is_dir() => clear(&e.path()), Ok(t) if t.is_file() => { let _ = fs::remove_file(e.path()); } _ => {} }
        }
    }
    let mut at = prefix.to_path_buf();
    for n in names {
        at.push(n);
        if !fs::symlink_metadata(&at).is_ok_and(|d| d.is_dir()) { return; }
    }
    clear(&at);
}

/// An .ini file with these lines in their sections; everything else stays. A key that occurs more
/// than once among the lines (or begins with Unreal's ! + - .) is a list: its lines are only added.
fn settle(text: &str, want: &[(&str, &[&str])]) -> String {
    let end = if text.contains("\r\n") { "\r\n" } else { "\n" };
    let key = |l: &str| l.split('=').next().unwrap_or_default().trim().to_lowercase();
    let mut lines: Vec<String> = text.lines().map(Into::into).collect();
    for (section, wanted) in want {
        let head = format!("[{section}]");
        let begin = match lines.iter().position(|l| l.trim().eq_ignore_ascii_case(&head)) {
            Some(n) => n + 1,
            None => { if lines.last().is_some_and(|l| !l.trim().is_empty()) { lines.push(String::new()); } lines.push(head); lines.len() }
        };
        for w in *wanted {
            let stop = lines[begin..].iter().position(|l| l.trim_start().starts_with('[')).map_or(lines.len(), |n| begin + n);
            let list = w.starts_with(['!', '+', '-', '.']) || wanted.iter().filter(|x| key(x) == key(w)).count() > 1;
            match (begin..stop).find(|n| if list { lines[*n].trim() == *w } else { key(&lines[*n]) == key(w) }) {
                Some(n) => lines[n] = w.to_string(),
                None => { let at = (begin..stop).rev().find(|n| !lines[*n].trim().is_empty()).map_or(begin, |n| n + 1); lines.insert(at, w.to_string()); }
            }
        }
    }
    lines.join(end) + end
}

#[cfg(test)]
mod unit {
    use super::*;

    #[test]
    fn command_lines() {
        assert_eq!(words(" -a  -b=\"x y\" \"c d\"\n-e \"\""), ["-a", "-b=x y", "c d", "-e", ""]);
        let mut a = words("-x -PCStore=EGS -lang de");
        add(&mut a, words("-pcstore=egs"));
        add(&mut a, words("-lang fr"));
        assert_eq!(a, words("-x -PCStore=EGS -lang de -lang fr"));
    }

    #[test]
    fn ini_files_keep_what_is_theirs() {
        let want: &[(&str, &[&str])] = &[("A", &["x=1", "+l=2"]), ("New", &["p=1", "p=2"])];
        let one = settle("[a]\r\nX=0\r\nkeep=me\r\n\r\n[B]\r\nx=9", want);
        assert_eq!(one, "[a]\r\nx=1\r\nkeep=me\r\n+l=2\r\n\r\n[B]\r\nx=9\r\n\r\n[New]\r\np=1\r\np=2\r\n");
        assert_eq!(settle(&one, want), one);
    }

    #[test]
    fn single_games() {
        let d = crate::shop::testing::folder("epic-fixes");
        let mut s = Start { folder: "/sd/Oblivion".into(), exe: "/sd/Oblivion/Oblivion.exe".into(), prefix: d.clone(), ..Default::default() };
        fixes(&mut s, BETHESDA[0].0);
        assert_eq!(s.registry, [("system".to_string(), "Software\\Wow6432Node\\Bethesda Softworks\\Oblivion".to_string(), Some("Installed Path".to_string()), "\"Z:\\\\sd\\\\Oblivion\"".to_string())]);
        // Links are neither followed nor touched.
        let (kept, temp) = (d.join("kept"), d.join("drive_c/ProgramData/Hogwarts Legacy"));
        fs::create_dir_all(&kept).unwrap();
        fs::create_dir_all(temp.join("sub")).unwrap();
        fs::write(kept.join("photo"), "x").unwrap();
        fs::write(temp.join("sub/state"), "x").unwrap();
        std::os::unix::fs::symlink(&kept, temp.join("z:")).unwrap();
        fixes(&mut s, HOGWARTS_LEGACY);
        assert!(kept.join("photo").exists() && !temp.join("sub/state").exists() && temp.join("z:").exists());
        fixes(&mut s, TROVER);
        assert!(fs::read_to_string(d.join("drive_c/users/xuser/AppData/Local/Trover/Saved/Config/WindowsNoEditor/Engine.ini")).unwrap().contains("r.SceneColorFormat=2"));
        assert_eq!(s.arguments, ["-nohmd", "-dx11"]);
    }
}
