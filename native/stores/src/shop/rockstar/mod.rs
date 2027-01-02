//! Rockstar's games without the Rockstar Games Launcher: the user signs in on Rockstar's own page, the
//! Social Club's files come from Rockstar, and a stand-in for the launcher (native/rockstar) hands the
//! sign-in to the game. The game's files stay as they are. How it is done is DroidDeck's (GPL-3.0).

mod account;
mod build;
mod game;
mod profile;
#[cfg(test)]
mod tests;

use super::ea::xml::Node;
use super::{says, strings, text, Installed, Offer, Owned, Res, Shop, SignIn, Task, Vault, Wish};
use account::Account;
use game::Game;
use serde_json::{json, Value};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Arc;

/// Where games look for the launcher and for the Social Club, below drive_c.
const LAUNCHER: &str = "Program Files/Rockstar Games/Launcher";
const SOCIAL: &str = "Program Files/Rockstar Games/Social Club";
/// How long the hand-over is good for: Steam's client signs in between us and the game.
const MINUTES: u64 = 10;

pub struct Rockstar { me: Arc<Account> }

/// What an account has: games by Rockstar's short names ("gta5"), without those that are only advertised.
fn titles(all: &Node) -> Vec<String> {
    let mut found = vec![];
    all.all("PackageJson", &mut found);
    let mut names: Vec<String> = found.iter().filter_map(|p| serde_json::from_str::<Value>(p.text.trim()).ok()).filter(|p| p["isFeatured"] != true)
        .filter_map(|p| p["title"].as_str().filter(|t| !t.is_empty()).map(String::from)).collect();
    names.sort();
    names.dedup();
    names
}

/// A path as a program in Windows names it.
fn windows(p: &Path) -> String { format!("Z:{}", p.to_string_lossy().replace('/', "\\")) }

/// What Rockstar's launcher and the game's installer enter into Windows.
fn registry(g: &Game) -> Value {
    let quoted = |v: &str| format!("\"{}\"", v.replace('\\', "\\\\"));
    let at = |p: &str| format!("C:\\{}", p.replace('/', "\\"));
    let mut all = vec![("Rockstar Games\\Launcher".to_string(), "InstallFolder", at(LAUNCHER)), ("Rockstar Games\\Rockstar Games Social Club".into(), "InstallFolder", at(SOCIAL))];
    if g.key.starts_with("Rockstar Games\\") { all.push((g.key.clone(), "InstallFolder", windows(&g.folder))); all.push((g.key.clone(), "InstallFolderSteam", windows(&g.folder) + "\\")); }
    ["Software\\", "Software\\Wow6432Node\\"].iter().flat_map(|half| all.iter().map(move |(k, n, v)| json!(["system", format!("{half}{k}"), n, quoted(v)]))).collect()
}

impl Rockstar {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Rockstar { me: Arc::new(Account::new(vault)) } }

    fn handed(prefix: &Path) -> PathBuf { prefix.join("drive_c").join(LAUNCHER).join("launch.json") }

    /// Everything a start needs. `spec`: the file that tells SteamLite what to start.
    fn begin(&self, a: &Value, task: &dyn Task) -> Res<Value> {
        let to = PathBuf::from(text(a, "log"));
        let log = |t: String| if !to.as_os_str().is_empty() { if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(&to) { let _ = writeln!(f, "app: {t}"); } };
        let (root, exe, prefix) = (PathBuf::from(text(a, "root")), PathBuf::from(text(a, "exe")), PathBuf::from(text(a, "prefix")));
        let g = game::look(&root, &exe).ok_or_else(|| says("The game did not start"))?;
        log(format!("{} is {} on {}, program {}", g.id, g.number, g.platform, g.exe.file_name().unwrap_or_default().to_string_lossy()));

        let social = PathBuf::from(text(a, "parts")).join("rockstar/social");
        let own = ["Redistributables", "Installers"].iter().find_map(|d| super::find(&g.folder, &format!("{d}/Social-Club-Setup.exe")));
        log(format!("Social Club: {}", if social.is_dir() { "here" } else if own.is_some() { "from the game" } else { "from Rockstar" }));
        build::social(&self.me, &social, own.as_deref(), task)?;
        build::link(&social, &prefix.join("drive_c").join(SOCIAL))?;

        let have = titles(&self.me.ask("app.asmx/GetAppsAndPackages", &[])?);
        // Only names of games, nothing of the user.
        log(format!("the account has: {}", have.join(", ")));
        let owns = have.contains(&g.id);
        // The sign-in is the launcher's own; the game wants one that is made out for it.
        let pass = self.me.for_title(g.number, g.platform);
        log(format!("pass for the game: {}", match &pass { Ok(_) => "made out".into(), Err(e) => e.to_string() }));

        let t = self.me.ticket()?;
        let steam = text(a, "steam");
        let mut args = strings(&a["arguments"]);
        if !steam.is_empty() {
            // What the launcher tells a game from Steam. The user's own come after it and win.
            let own = ["-fromRGL".to_string(), "-useSteam".into(), format!("-steamAppId={steam}"), "-rglLanguage=en-US".into()];
            args.splice(0..0, own.into_iter().filter(|o| !strings(&a["arguments"]).iter().any(|u| u.split('=').next() == o.split('=').next())));
        }
        let (token, machine) = self.me.tokens();
        let user = profile::User { number: t.user.parse().unwrap_or(0), name: &t.name, mail: &t.mail, token: &token, machine: &machine, steam: 0 };
        let kept = profile::keep(&prefix, &social.join("socialclub.dll"), &user);
        log(format!("the user is known to the Social Club: {}", match kept { Ok(true) => "yes".into(), Ok(false) => "no, this Social Club is not known".into(), Err(e) => e.to_string() }));

        let mut session = json!({ "accountId": t.user, "identity": if t.mail.is_empty() { &t.name } else { &t.mail }, "ticket": pass.unwrap_or(t.game) });
        if owns { session["titleId"] = json!(g.id); }
        let hand = json!({
            "expiresAt": account::millis() + MINUTES * 60_000, "session": session, "folder": windows(&g.folder), "exe": windows(&g.exe), "workdir": windows(g.exe.parent().unwrap_or(&g.folder)),
            "args": args, "log": if to.as_os_str().is_empty() { String::new() } else { windows(&to) },
        });
        let file = Self::handed(&prefix);
        std::fs::create_dir_all(file.parent().unwrap_or(&prefix))?;
        let _ = std::fs::remove_file(&file);
        std::os::unix::fs::OpenOptionsExt::mode(std::fs::OpenOptions::new().write(true).create_new(true), 0o600).open(&file)?.write_all(hand.to_string().as_bytes())?;

        let program = format!("C:\\{}\\Launcher.exe", LAUNCHER.replace('/', "\\"));
        let spec = text(a, "spec");
        if !spec.is_empty() {
            let old = std::fs::read_to_string(&spec)?;
            std::fs::write(&spec, format!("{program}\n{}\n", old.lines().nth(1).unwrap_or_default()))?;
        }
        Ok(json!({ "registry": registry(&g), "program": program }))
    }
}

impl Shop for Rockstar {
    fn account(&self) -> Option<String> { self.me.name() }
    fn sign_in(&self) -> SignIn { SignIn::Asked { url: account::START.into(), script: self.me.script() } }
    fn signed(&self, url: &str, _: Option<&str>) -> Res<bool> { self.me.signed(url) }
    fn sign_out(&self) { self.me.out(); }
    fn owned(&self) -> Res<Vec<Owned>> { self.me.ticket().map(|_| vec![]) }
    fn offer(&self, _: &Owned, _: Option<&str>) -> Res<Offer> { Err(says("This store does not have that")) }
    fn install(&self, _: &Owned, _: &Wish, _: &dyn Task) -> Res<Installed> { Err(says("This store does not have that")) }
    fn newest(&self, _: &Owned) -> Res<Option<String>> { Ok(None) }

    /// "titles": what the account has. "begin": gets everything ready and names the program to start. "ended": what was handed over goes.
    fn more(&self, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
        Ok(match what {
            "begin" => self.begin(args, task)?,
            "ended" => { let prefix = PathBuf::from(text(args, "prefix")); let _ = std::fs::remove_file(Self::handed(&prefix)); profile::forget(&prefix); Value::Null }
            "titles" => json!(titles(&self.me.ask("app.asmx/GetAppsAndPackages", &[])?)),
            _ => return Err(says("This store does not have that")),
        })
    }
}
