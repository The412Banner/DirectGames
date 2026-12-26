//! Ubisoft's games without Ubisoft Connect: we sign the user in, get the ticket a game asks for from
//! Ubisoft's servers and answer the game in the program's place while it runs. The game and Ubisoft's own
//! files stay as they are. How it is done is DroidDeck's (GPL-3.0), whose notes rest on Foxtrot47/Ubisoft-Connect-RE.

mod account;
mod answers;
mod demux;
mod live;
mod runtime;
mod wire;

use super::{says, text, Installed, Offer, Owned, Res, Shop, SignIn, Task, Vault, Wish, Wrong};
use account::Account;
use demux::{Demux, Product};
use serde_json::{json, Value};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

pub const NOT_OWNED: &str = "Your Ubisoft account does not have this game";
const REFUSED: &str = "Ubisoft refused";
const CHANGED: &str = "Ubisoft has changed something. This needs a newer version of the app";
/// Where games look for Ubisoft Connect.
const PLACE: &str = "Program Files (x86)/Ubisoft/Ubisoft Game Launcher";

pub struct Ubisoft { me: Arc<Account>, live: Mutex<Option<live::Server>> }

fn log(to: PathBuf) -> impl Fn(&str) + Send + Sync + Clone + 'static {
    let at = std::time::Instant::now();
    move |t: &str| if !to.as_os_str().is_empty() { if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(&to) { let _ = writeln!(f, "{:8.3} {t}", at.elapsed().as_secs_f32()); } }
}

fn plain(name: &str) -> String { name.to_lowercase().replace('&', "and").chars().filter(|c| c.is_alphanumeric()).collect() }
/// The product with this name; a game before an extra, and one of the same name before one that only begins with it.
fn named<'a>(all: &'a [Product], title: &str) -> Option<&'a Product> {
    let t = plain(title);
    if t.is_empty() { return None; }
    let find = |f: &dyn Fn(&str) -> bool| all.iter().filter(|p| p.told() && f(&plain(&p.name()))).min_by_key(|p| (p.kind, p.name().len()));
    find(&|n| n == t).or_else(|| find(&|n| n.starts_with(&t) || !n.is_empty() && n.len() > 4 && t.starts_with(n)))
}

/// The running game's way to Ubisoft.
struct Player { me: Arc<Account>, all: Vec<Product>, who: account::Who, ready: Mutex<Option<(u64, String)>>, keep: PathBuf }

fn ticket(me: &Account, product: u64) -> Res<(String, Vec<Product>)> {
    let (t, s) = me.ticket()?;
    let mut d = Demux::connect(&t)?;
    let all = d.products(&t, &s)?;
    if !all.iter().any(|p| p.id == product && p.owned) { return Err(says(NOT_OWNED)); }
    Ok((d.ticket(product, &t, &s)?, all))
}

impl live::Source for Player {
    fn session(&self, product: u64) -> Result<answers::Session, String> {
        let had = self.ready.lock().unwrap_or_else(|e| e.into_inner()).take().filter(|r| r.0 == product);
        let (ticket, all) = match had { Some((_, t)) => (t, self.all.clone()), None => ticket(&self.me, product).map_err(|e| { super::door::event("UBISOFT", "start", &json!({ "wrong": true, "text": e.to_string() })); e.to_string() })? };
        let app = all.iter().find(|p| p.id == product).map(|p| p.app.clone()).filter(|a| !a.is_empty()).or_else(|| self.me.app(product)).unwrap_or_default();
        Ok(answers::Session { product, who: self.who.clone(), ticket, app, all })
    }
    fn licence(&self, product: u64, challenge: &[u8], fresh: bool) -> Result<Vec<u8>, String> {
        // Ubisoft gives only a few a day, so the last one serves until the game says that it is no good.
        let file = self.keep.join(format!("{}-{product}", self.who.id.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-').collect::<String>()));
        if !fresh { if let Some(t) = std::fs::read(&file).ok().filter(|t| !t.is_empty()) { return Ok(t); } }
        let _ = std::fs::remove_file(&file);
        let get = || { let (t, s) = self.me.ticket()?; let mut d = Demux::connect(&t)?; d.products(&t, &s)?; d.denuvo(product, challenge) };
        let t = get().map_err(|e: Wrong| { super::door::event("UBISOFT", "start", &json!({ "wrong": true, "text": e.to_string() })); e.to_string() })?;
        let _ = std::fs::create_dir_all(&self.keep).and_then(|_| std::fs::write(&file, &t));
        Ok(t)
    }
}

/// What Ubisoft Connect enters into Windows about itself and about the game.
fn registry(product: u64, root: &str) -> Value {
    let at = format!("C:\\{}\\", PLACE.replace('/', "\\"));
    let mut all = vec![("Ubisoft\\Launcher".to_string(), "InstallDir", at.clone())];
    for (k, v) in [("DisplayName", "Ubisoft Connect".to_string()), ("DisplayVersion", "160.0".into()), ("InstallLocation", at.clone()), ("UninstallString", format!("{at}Uninstall.exe"))] { all.push(("Microsoft\\Windows\\CurrentVersion\\Uninstall\\Uplay".into(), k, v)); }
    if product > 0 { all.push((format!("Ubisoft\\Launcher\\Installs\\{product}"), "InstallDir", root.into())); }
    let quoted = |v: &str| format!("\"{}\"", v.replace('\\', "\\\\"));
    ["Software\\", "Software\\Wow6432Node\\"].iter().flat_map(|half| all.iter().map(move |(k, n, v)| json!(["system", format!("{half}{k}"), n, quoted(v)]))).collect()
}

impl Ubisoft {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Ubisoft { me: Arc::new(Account::new(vault)), live: Default::default() } }

    fn begin(&self, a: &Value, task: &dyn Task) -> Res<Value> {
        let log = log(text(a, "log").into());
        self.ended();
        let (parts, prefix) = (PathBuf::from(text(a, "parts")), PathBuf::from(text(a, "prefix")));
        let files = parts.join("ubisoft");
        runtime::get(&files, task)?;
        // One copy for all games.
        let place = prefix.join("drive_c").join(PLACE);
        std::fs::create_dir_all(&place)?;
        for f in runtime::FILES {
            let (at, to) = (place.join(f), files.join(f));
            if std::fs::read_link(&at).is_ok_and(|t| t == to) { continue; }
            let _ = std::fs::remove_file(&at);
            std::os::unix::fs::symlink(to, at)?;
        }

        let (t, s) = self.me.ticket()?;
        let mut d = Demux::connect(&t)?;
        let all = d.products(&t, &s)?;
        let guess = named(&all, &text(a, "title"));
        log(&format!("{} products, {}", all.len(), guess.map_or("none with this game's name".into(), |p| format!("{} is {}", p.name(), p.id))));
        let product = guess.map_or(0, |p| p.id);
        let ready = (product > 0).then(|| d.ticket(product, &t, &s).ok()).flatten().map(|t| (product, t));
        let root = format!("{}/", text(a, "root").replace('\\', "/").trim_end_matches('/'));
        let user = text(a, "user");
        let game = answers::Game { exe: text(a, "exe").replace('\\', "/"), root: root.clone(), language: text(a, "language"), saves: format!("C:/users/{user}/Saved Games/Ubisoft/") };
        let who = self.me.me();
        // Older ones do not make this folder themselves.
        if product > 0 { std::fs::create_dir_all(prefix.join(format!("drive_c/users/{user}/Saved Games/Ubisoft/{}/{product}", who.id)))?; }
        let from = Player { me: self.me.clone(), all, who, ready: Mutex::new(ready), keep: Path::new(super::door::files()).join("ubisoft") };
        let key: String = rand::random::<[u8; 16]>().iter().map(|b| format!("{b:02x}")).collect();
        let server = live::Server::start(&key, game, product, Box::new(from), Box::new(log)).map_err(|_| says("The game did not start"))?;
        let port = server.port;
        *self.live.lock().unwrap_or_else(|e| e.into_inner()) = Some(server);
        Ok(json!({ "port": port, "key": key, "registry": registry(product, &root) }))
    }
    fn ended(&self) { *self.live.lock().unwrap_or_else(|e| e.into_inner()) = None; }
}

impl Shop for Ubisoft {
    fn account(&self) -> Option<String> { self.me.name() }
    fn sign_in(&self) -> SignIn { SignIn::Asked { url: Account::page(), script: account::LOOK } }
    fn signed(&self, url: &str, page: Option<&str>) -> Res<bool> { self.me.signed(url, page) }
    fn sign_out(&self) { self.me.out(); }
    fn owned(&self) -> Res<Vec<Owned>> { self.me.ticket().map(|_| vec![]) }
    fn offer(&self, _: &Owned, _: Option<&str>) -> Res<Offer> { Err(says("This store does not have that")) }
    fn install(&self, _: &Owned, _: &Wish, _: &dyn Task) -> Res<Installed> { Err(says("This store does not have that")) }
    fn newest(&self, _: &Owned) -> Res<Option<String>> { Ok(None) }

    /// "products": what the account has. "begin": gets everything ready and answers from now on; gives the way for native/ubi. "ended": ours goes.
    fn more(&self, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
        Ok(match what {
            "products" => { let (t, s) = self.me.ticket()?; Demux::connect(&t)?.products(&t, &s)?.iter().map(Product::write).collect() }
            "begin" => self.begin(args, task)?,
            "ended" => { self.ended(); Value::Null }
            _ => return Err(says("This store does not have that")),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_game_is_found_by_its_name() {
        let p = |id, kind, name: &str| Product { id, kind, state: 3, owned: true, about: format!("root:\n  name: {name}\n"), ..Default::default() };
        let all = [p(1, 1, "Trackmania Club"), p(2, 0, "Trackmania Turbo"), p(3, 0, "Trackmania"), p(4, 0, "Far Cry® 3 Standard Edition")];
        let find = |t: &str| named(&all, t).map(|p| p.id);
        assert_eq!((find("Trackmania"), find("Far Cry® 3"), find("Far Cry 3"), find("Trials"), find("")), (Some(3), Some(4), Some(4), None, None));
        assert_eq!(named(&all[..2], "Trackmania").map(|p| p.id), Some(2));
    }

    #[test]
    fn windows_learns_where_everything_lies() {
        let r = registry(5595, "Z:/g/Trackmania/");
        let r = r.as_array().unwrap();
        assert!(r.contains(&json!(["system", "Software\\Wow6432Node\\Ubisoft\\Launcher", "InstallDir", "\"C:\\\\Program Files (x86)\\\\Ubisoft\\\\Ubisoft Game Launcher\\\\\""])));
        assert!(r.contains(&json!(["system", "Software\\Ubisoft\\Launcher\\Installs\\5595", "InstallDir", "\"Z:/g/Trackmania/\""])));
        assert_eq!((r.len(), registry(0, "").as_array().unwrap().len()), (12, 10));
    }
}
