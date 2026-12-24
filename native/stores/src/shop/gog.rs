//! GOG. Addresses, formats and the order of steps from Bannerlator; the old generation, the files
//! of dependencies and the cloud from heroic-gogdl (GPL-3.0, Heroic Games Launcher).

use super::disk::{self, Notes, Pace, Want};
use super::{find, http, inside, says, some, strings, text, Cloud, CloudFile, Installed, Offer, Owned, Part, Place, Res, Shop, SignIn, Start, Task, Vault, Wish, Wrong};
use crate::store_dl::gog::engine::{self, GogEvents, GogRequest};
use crate::store_dl::gog::plan::{build_cdn_path, build_chunk_url, parse_depot_manifest, PlannedFile};
use crate::store_dl::{gog::md5_hex, whole};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

// Galaxy's own, public in every open client.
const ID: &str = "46899977096215655";
const SECRET: &str = "9d85c43b1482497dbbce61f6e4aa173a433796eeae2ca8c5f6129f2dc4de46d9";
const BACK: &str = "https://embed.gog.com/on_login_success";
pub(super) const AGENT: &str = "GOG Galaxy";

/// GOG's code, the name in the old generation, the short old code, the name to show.
const LANGUAGES: &[[&str; 4]] = &[
    ["en-US", "English", "en", "English"], ["de-DE", "German", "de", "Deutsch"], ["fr-FR", "French", "fr", "Français"], ["es-ES", "Spanish", "es", "Español"],
    ["es-MX", "Latin American Spanish", "es_mx", "Español (Latinoamérica)"], ["it-IT", "Italian", "it", "Italiano"], ["pl-PL", "Polish", "pl", "Polski"], ["ru-RU", "Russian", "ru", "Русский"],
    ["pt-BR", "Portuguese (Brazilian)", "br", "Português (Brasil)"], ["pt-PT", "Portuguese", "pt", "Português"], ["ja-JP", "Japanese", "jp", "日本語"], ["ko-KR", "Korean", "ko", "한국어"],
    ["zh-Hans", "Chinese (Simplified)", "cn", "简体中文"], ["zh-Hant", "Chinese (Traditional)", "zh", "繁體中文"], ["cs-CZ", "Czech", "cz", "Čeština"], ["hu-HU", "Hungarian", "hu", "Magyar"],
    ["tr-TR", "Turkish", "tr", "Türkçe"], ["nl-NL", "Dutch", "nl", "Nederlands"], ["uk-UA", "Ukrainian", "uk", "Українська"], ["sv-SE", "Swedish", "sv", "Svenska"], ["nb-NO", "Norwegian", "no", "Norsk"],
    ["da-DK", "Danish", "da", "Dansk"], ["fi-FI", "Finnish", "fi", "Suomi"], ["ar", "Arabic", "ar", "العربية"], ["el-GR", "Greek", "gk", "Ελληνικά"], ["ro-RO", "Romanian", "ro", "Română"],
    ["bg-BG", "Bulgarian", "bl", "Български"], ["sk-SK", "Slovak", "sk", "Slovenčina"], ["th-TH", "Thai", "th", "ไทย"], ["vi-VN", "Vietnamese", "vi", "Tiếng Việt"], ["id-ID", "Indonesian", "id", "Bahasa Indonesia"],
    ["ca-ES", "Catalan", "ca", "Català"], ["he-IL", "Hebrew", "he", "עברית"], ["hr-HR", "Croatian", "hr", "Hrvatski"], ["sr-SP", "Serbian", "sb", "Srpski"], ["fa-IR", "Persian", "fa", "فارسی"],
];

/// "" for every language, else GOG's code.
fn language(name: &str) -> &str {
    if name.is_empty() || name == "*" || name == "Neutral" { return ""; }
    LANGUAGES.iter().find(|l| l[..3].iter().any(|n| n.eq_ignore_ascii_case(name))).map_or(name, |l| l[0])
}

/// The language nearest to the wished one, else English, else the first.
fn choose(all: &[Part], wish: &str) -> String {
    let wish = match wish { w if !w.starts_with("zh") => w, w if ["Hant", "TW", "HK", "MO"].iter().any(|x| w.contains(x)) => "zh-Hant", _ => "zh-Hans" };
    let has = |f: &dyn Fn(&str) -> bool| all.iter().find(|p| f(&p.id)).map(|p| p.id.clone());
    let short = wish.split('-').next().unwrap_or_default();
    has(&|id| id.eq_ignore_ascii_case(wish))
        .or_else(|| has(&|id| !short.is_empty() && id.split('-').next().is_some_and(|s| s.eq_ignore_ascii_case(short))))
        .or_else(|| has(&|id| id == "en-US")).or_else(|| all.first().map(|p| p.id.clone())).unwrap_or_default()
}

/// A part of the game: whose, for which languages, where its list of files is.
#[derive(Debug, Clone, PartialEq)]
struct Depot { product: String, languages: Vec<String>, manifest: String, bytes: u64, download: u64 }
impl Depot { fn fits(&self, language: &str) -> bool { self.languages.is_empty() || self.languages.iter().any(|l| l.is_empty() || l == language) } }

/// One version of a game, both generations alike.
#[derive(Debug, Clone, Default)]
struct Build { id: String, version: String, old: Option<String>, product: String, depots: Vec<Depot>, extras: Vec<(String, String)>, needs: Vec<String>, client: Option<(String, String)>, setup: Setup }

/// What GOG's own installer would run once.
#[derive(Debug, Clone, Default, PartialEq)]
struct Setup { script: bool, programs: Vec<(String, String, String)> }

/// Numbers come as numbers or as text.
fn number(v: &Value) -> u64 { v.as_u64().or_else(|| v.as_str().and_then(|s| s.parse().ok())).unwrap_or(0) }
fn id(v: &Value) -> String { v.as_str().map(Into::into).or_else(|| v.as_u64().map(|n| n.to_string())).unwrap_or_default() }
fn list(v: &Value) -> impl Iterator<Item = &Value> { v.as_array().into_iter().flatten() }

/// The newest build for everybody; GOG lists those of public side branches (betas) as well.
fn newest(items: &Value) -> Option<&Value> {
    let windows = || list(items).filter(|i| i["os"].as_str().map_or(true, |o| o == "windows"));
    windows().find(|i| some(i, "branch").is_none()).or_else(|| windows().next())
}

impl Build {
    fn read(item: &Value, m: &Value) -> Res<Build> {
        let mut b = Build { id: id(&item["build_id"]), version: text(item, "version_name"), ..Default::default() };
        if let Some(p) = m["product"].as_object().map(|_| &m["product"]) {
            b.product = id(&p["rootGameID"]);
            b.old = Some(id(&p["timestamp"]));
            for d in list(&p["depots"]) {
                if let Some(r) = some(d, "redist") { b.needs.push(r); continue; }
                let Some(product) = list(&d["gameIDs"]).map(id).next() else { continue };
                b.depots.push(Depot { product, languages: list(&d["languages"]).filter_map(Value::as_str).map(|l| language(l).into()).collect(), manifest: text(d, "manifest"), bytes: number(&d["size"]), download: number(&d["size"]) });
            }
            b.extras = list(&p["gameIDs"]).map(|g| (id(&g["gameID"]), some(&g["name"], "en").unwrap_or_default())).filter(|g| g.0 != b.product).collect();
            b.setup.programs = list(&p["support_commands"]).filter_map(|c| Some((id(&c["gameID"]), some(c, "executable")?, text(c, "argument")))).collect();
        } else {
            let products = &m["products"];
            b.product = Some(id(&m["baseProductId"])).filter(|p| !p.is_empty()).unwrap_or_else(|| id(&products[0]["productId"]));
            let bits = |d: &Value, n: &str| list(&d["osBitness"]).any(|x| id(x) == n);
            // Where there are two kinds, the one for 64 bits.
            let wide = list(&m["depots"]).any(|d| bits(d, "64"));
            for d in list(&m["depots"]).filter(|d| !(wide && bits(d, "32") && !bits(d, "64"))) {
                let product = Some(id(&d["productId"])).filter(|p| !p.is_empty()).unwrap_or_else(|| b.product.clone());
                b.depots.push(Depot { product, languages: list(&d["languages"]).filter_map(Value::as_str).map(|l| language(l).into()).collect(), manifest: text(d, "manifest"), bytes: number(&d["size"]), download: number(&d["compressedSize"]) });
            }
            b.extras = list(products).map(|p| (id(&p["productId"]), text(p, "name"))).filter(|p| p.0 != b.product).collect();
            b.needs = strings(&m["dependencies"]);
            b.client = some(m, "clientId").zip(some(m, "clientSecret"));
            b.setup.script = m["scriptInterpreter"].as_bool().unwrap_or(false);
            b.setup.programs = list(products).filter_map(|p| Some((id(&p["productId"]), some(p, "temp_executable")?, text(p, "temp_arguments")))).collect();
        }
        if b.depots.is_empty() { return Err(says("GOG has no files for this game")); }
        Ok(b)
    }

    fn languages(&self) -> Vec<Part> {
        let mut all: Vec<Part> = Vec::new();
        for d in self.depots.iter().filter(|d| d.product == self.product) {
            for l in d.languages.iter().filter(|l| !l.is_empty()) {
                let at = all.iter().position(|p| p.id == *l).unwrap_or_else(|| { all.push(Part { id: l.clone(), name: LANGUAGES.iter().find(|n| n[0] == l).map_or(l.clone(), |n| n[3].into()), ..Default::default() }); all.len() - 1 });
                if d.languages.len() == 1 { all[at].bytes += d.bytes; }
            }
        }
        all.sort_by_key(|p| (LANGUAGES.iter().position(|l| l[0] == p.id).unwrap_or(99), p.id.clone()));
        all
    }

    /// Disk and net.
    fn size(&self, product: &str, language: &str) -> (u64, u64) { self.depots.iter().filter(|d| d.product == product && d.fits(language)).fold((0, 0), |a, d| (a.0 + d.bytes, a.1 + d.download)) }
}

/// What a dependency is: files for the game's folder, or an installer for its Windows.
#[derive(Debug, Clone)]
struct Need { id: String, manifest: String, bytes: u64, download: u64, installer: bool, hidden: bool }

/// A file of an installation and where it comes from.
#[derive(Debug, Clone)]
struct File { plan: PlannedFile, /// Whose link opens it; "" = the open store of the dependencies.
    product: String, /// Old generation: where it lies in the big file, and its MD5.
    from: Option<u64>, mark: String }

fn mark(p: &PlannedFile) -> String {
    match (&p.md5, p.chunks.as_slice()) {
        (m, _) if !m.is_empty() => m.to_ascii_lowercase(),
        (_, []) => "-".into(),
        (_, [one]) => one.md5.to_ascii_lowercase(),
        (_, many) => md5_hex(many.iter().map(|c| c.md5.as_str()).collect::<String>().as_bytes()),
    }
}

/// Setup files stay out of the game's way; its own installers look for them there.
fn support(product: &str, path: &str) -> String { format!("__support/{product}/{path}") }

struct Pictures { cover: Option<String>, wide: Option<String>, logo: Option<String>, steam: Option<u32>, game: bool }

/// What runs beside a game, or beside the friends page.
struct Beside { _running: comet::Running, seen: Option<Seen>, app: Option<String>, game: bool }

/// Tells friends again and again that the user is here, until it is dropped.
struct Seen { _stop: std::sync::mpsc::Sender<()> }
impl Seen {
    fn start(own: std::sync::Weak<Gog>, app: Option<String>) -> Seen {
        let (stop, wait) = std::sync::mpsc::channel::<()>();
        std::thread::spawn(move || loop {
            match own.upgrade() { Some(g) => { let _ = g.show(app.as_deref()); } None => return }
            if wait.recv_timeout(std::time::Duration::from_secs(60)) != Err(std::sync::mpsc::RecvTimeoutError::Timeout) { if let Some(g) = own.upgrade() { g.hide(); } return; }
        });
        Seen { _stop: stop }
    }
}

pub struct Gog {
    pub(super) vault: Arc<dyn Vault>,
    /// What stands before a host's name; the tests lead it to their own server.
    pub(super) web: String,
    fresh: Mutex<()>,
    galaxy: Mutex<Option<Beside>>,
    pub(super) social: super::gog_social::Social,
    /// Itself, for news that come from another thread.
    own: std::sync::Weak<Gog>,
    code: Mutex<String>,
    pictures: Mutex<HashMap<String, Arc<Pictures>>>,
    needs: Mutex<Option<Arc<Vec<Need>>>>,
    pub(super) clients: Mutex<HashMap<String, Option<(String, String)>>>,
    /// Per game: token, the user's number, until when.
    tokens: Mutex<HashMap<String, (String, String, u64)>>,
}

pub(super) fn now() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs()) }

impl Gog {
    pub fn new(vault: Arc<dyn Vault>) -> Arc<Self> { Arc::new_cyclic(|own| Gog { own: own.clone(), ..Self::plain(vault) }) }
    pub(super) fn plain(vault: Arc<dyn Vault>) -> Self { Gog { vault, own: Default::default(), web: "https://".into(), fresh: Default::default(), galaxy: Default::default(), social: Default::default(), code: Default::default(), pictures: Default::default(), needs: Default::default(), clients: Default::default(), tokens: Default::default() } }

    pub(super) fn get(&self, at: &str) -> reqwest::blocking::RequestBuilder { http::client().get(format!("{}{at}", self.web)).header("User-Agent", AGENT) }

    /// Asks for tokens and keeps them.
    fn tokens(&self, grant: &[(&str, &str)]) -> Res<Value> {
        let q = [("client_id", ID), ("client_secret", SECRET)];
        let a = match http::send(self.get("auth.gog.com/token").query(&q).query(grant))? {
            Ok(a) => serde_json::from_str::<Value>(&a.text().map_err(|_| says("The connection broke off"))?)?,
            Err(r) if r.code < 500 && r.code != 429 => return Err(Wrong::SignedOut),
            Err(r) => return Err(http::refusal(&r)),
        };
        let mut v = self.vault.read();
        if !v.is_object() { v = json!({}); }
        v["access"] = a["access_token"].clone();
        // Every refresh token is good for once.
        if let Some(r) = some(&a, "refresh_token") { v["refresh"] = json!(r); }
        if let Some(u) = some(&a, "user_id") { v["user"] = json!(u); }
        v["until"] = json!(now() + number(&a["expires_in"]).max(600));
        if some(&v, "access").is_none() || some(&v, "refresh").is_none() { return Err(Wrong::SignedOut); }
        self.vault.write(&v);
        Ok(v)
    }

    pub(super) fn token(&self) -> Res<String> {
        let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner());
        let v = self.vault.read();
        let refresh = some(&v, "refresh").ok_or(Wrong::SignedOut)?;
        if v["until"].as_u64().unwrap_or(0) > now() + 300 { return Ok(text(&v, "access")); }
        Ok(text(&self.tokens(&[("grant_type", "refresh_token"), ("refresh_token", &refresh)])?, "access"))
    }

    fn ask(&self, at: &str) -> Res<Value> { http::json(self.get(at).bearer_auth(self.token()?)) }

    /// A list of files or a build; most are packed. The address is one GOG gave.
    fn packed(&self, url: &str) -> Res<Value> {
        let a = http::send(http::client().get(url).header("User-Agent", AGENT))?.map_err(|r| if r.code == 404 { says("GOG does not have this version any more") } else { http::refusal(&r) })?;
        let raw = a.bytes().map_err(|_| says("The connection broke off"))?;
        let mut out = Vec::new();
        let done = match raw.as_ref() {
            [0x1f, 0x8b, ..] => flate2::read::GzDecoder::new(raw.as_ref()).read_to_end(&mut out),
            [0x78, ..] => flate2::read::ZlibDecoder::new(raw.as_ref()).read_to_end(&mut out),
            _ => { out = raw.to_vec(); Ok(0) }
        };
        done.map_err(|_| says("The store gave an answer we do not understand"))?;
        Ok(serde_json::from_slice(&out)?)
    }

    /// The newest build in the list, without its content.
    fn item(&self, app: &str) -> Res<Option<Value>> {
        for generation in [2, 1] {
            let at = format!("content-system.gog.com/products/{app}/os/windows/builds?generation={generation}");
            // The list is open to all; signed in it also has what is not out yet.
            let r = match self.token() { Ok(t) => self.get(&at).bearer_auth(t), Err(_) => self.get(&at) };
            let all = match http::send(r)? {
                Ok(a) => serde_json::from_str::<Value>(&a.text().map_err(|_| says("The connection broke off"))?)?,
                Err(r) if r.code == 404 => continue,
                Err(r) => return Err(http::refusal(&r)),
            };
            if let Some(i) = newest(&all["items"]) { return Ok(Some(i.clone())); }
        }
        Ok(None)
    }

    fn build(&self, app: &str) -> Res<Build> {
        let item = self.item(app)?.ok_or_else(|| says("GOG has only an old installer for this game. Get it at gog.com and add the game by hand"))?;
        let link = some(&item, "link").or_else(|| some(&item, "meta_url")).ok_or_else(|| says("GOG has no files for this game"))?;
        let b = Build::read(&item, &self.packed(&link)?)?;
        if let Ok(mut c) = self.clients.lock() { c.insert(app.into(), b.client.clone()); }
        Ok(b)
    }

    fn cdn(&self, kind: &str, hash: &str) -> String { format!("{}gog-cdn-fastly.gog.com/content-system/v2/{kind}/{}", self.web, build_cdn_path(hash)) }

    /// All dependencies GOG knows.
    fn all_needs(&self) -> Res<Arc<Vec<Need>>> {
        if let Some(n) = self.needs.lock().ok().and_then(|n| n.clone()) { return Ok(n); }
        let at = http::json(self.get("content-system.gog.com/dependencies/repository?generation=2"))?;
        let all = self.packed(&text(&at, "repository_manifest"))?;
        let all: Arc<Vec<Need>> = Arc::new(list(&all["depots"]).map(|d| Need {
            id: text(d, "dependencyId"), manifest: text(d, "manifest"), bytes: number(&d["size"]), download: number(&d["compressedSize"]),
            installer: text(&d["executable"], "path").trim_start_matches('/').starts_with("__redist"), hidden: d["internal"].as_bool().unwrap_or(false),
        }).collect());
        if let Ok(mut n) = self.needs.lock() { *n = Some(all.clone()); }
        Ok(all)
    }
    fn needs(&self, b: &Build) -> Res<Vec<Need>> {
        let script = b.setup.script && !b.needs.iter().any(|n| n == "ISI");
        if b.needs.is_empty() && !script { return Ok(Vec::new()); }
        Ok(self.all_needs()?.iter().filter(|n| b.needs.contains(&n.id) || script && n.id == "ISI").cloned().collect())
    }

    /// Every file of the installation, in GOG's spelling, extras over the game's own.
    fn files(&self, b: &Build, products: &[String], language: &str, needs: &[Need], task: &dyn Task) -> Res<(Vec<File>, Vec<String>)> {
        let (mut all, mut folders) = (Vec::new(), Vec::new());
        let planned = |product: &str, v: Value, all: &mut Vec<File>, folders: &mut Vec<String>| {
            let mut plan = Vec::new();
            parse_depot_manifest(&v, &mut plan, folders);
            all.extend(plan.into_iter().map(|mut p| {
                if p.support { p.relative_path = support(product, &p.relative_path); }
                File { mark: mark(&p), plan: p, product: product.into(), from: None }
            }));
        };
        for n in needs.iter().filter(|n| !n.installer || n.id == "ISI") {
            task.check()?;
            planned("", self.packed(&self.cdn("dependencies/meta", &n.manifest))?, &mut all, &mut folders);
        }
        for product in products {
            for d in b.depots.iter().filter(|d| d.product == *product && d.fits(language) && !d.manifest.is_empty()) {
                task.check()?;
                let Some(time) = &b.old else { planned(product, self.packed(&self.cdn("meta", &d.manifest))?, &mut all, &mut folders); continue };
                let v = self.packed(&format!("{}gog-cdn-fastly.gog.com/content-system/v1/manifests/{product}/windows/{time}/{}", self.web, d.manifest))?;
                for f in list(&v["depot"]["files"]) {
                    let path = text(f, "path").replace('\\', "/").trim_start_matches('/').to_string();
                    if path.is_empty() { continue; }
                    if f["directory"].as_bool().unwrap_or(false) { folders.push(path); continue; }
                    let aside = f["support"].as_bool().unwrap_or(false);
                    // Its name begins with the product already.
                    let relative_path = if aside { format!("__support/{path}") } else { path };
                    let md5 = text(f, "hash").to_ascii_lowercase();
                    all.push(File { mark: if md5.is_empty() { "-".into() } else { md5.clone() }, product: product.clone(), from: Some(number(&f["offset"])), plan: PlannedFile { relative_path, md5, total_size: number(&f["size"]), chunks: vec![], support: aside } });
                }
            }
        }
        Ok((all, folders))
    }

    /// Where a product's files lie, for a while.
    fn link(&self, b: &Build, product: &str, nth: usize) -> Res<String> {
        if product.is_empty() { return Ok(format!("{}gog-cdn-fastly.gog.com/content-system/v2/dependencies/store", self.web)); }
        let at = match &b.old { None => "generation=2&path=/".into(), Some(time) => format!("type=depot&path=/windows/{time}/") };
        let v = match self.ask(&format!("content-system.gog.com/products/{product}/secure_link?_version=2&{at}")) {
            Err(Wrong::Says(s)) if s.contains("(403)") => return Err(says("GOG does not give this account these files")),
            v => v?,
        };
        let base = link(&v["urls"], nth).ok_or_else(|| says("GOG gave no address for the files"))?;
        Ok(if b.old.is_some() { build_chunk_url(&base, "main.bin") } else { base })
    }

    /// Loads files of one product; the link runs out now and then.
    fn load(&self, b: &Build, folder: &Path, files: &[&File], done: u64, pace: &Pace) -> Res<()> {
        let Some(first) = files.first() else { return Ok(()) };
        let stop = pace.task.stop();
        let ears = Ears { pace, before: done, sure: Default::default(), whole: Default::default() };
        let mut tries = 0;
        let old = b.old.is_some() && !first.product.is_empty();
        let mut left: Vec<whole::Entry> = if old { files.iter().map(|f| whole::Entry { path: f.plan.relative_path.clone(), url: String::new(), start: f.from, size: f.plan.total_size, hash: whole::hex(&f.plan.md5) }).collect() } else { vec![] };
        let all: u64 = files.iter().map(|f| f.plan.total_size).sum();
        loop {
            let base = self.link(b, &first.product, tries)?;
            let done_so_far = ears.whole.lock().map_or(0, |w| w.len());
            let failed = if old {
                let sure = AtomicU64::new(all - left.iter().map(|e| e.size).sum::<u64>());
                left = whole::missing(left, folder, stop, &|n| pace.at(done + n + sure.fetch_add(n, Ordering::Relaxed)));
                pace.task.check()?;
                pace.task.says(None);
                for e in &mut left { e.url.clone_from(&base); }
                let there = done + sure.load(Ordering::Relaxed);
                whole::run(&left, folder, AGENT, &http::certificates(), stop, &|n| pace.at(there + n)).err()
            } else {
                let r = engine::run(&GogRequest {
                    files: files.iter().map(|f| f.plan.clone()).collect(), cdn_base: base, install_dir: folder.to_string_lossy().into(), skip_paths: ears.whole.lock().map(|w| w.clone()).unwrap_or_default(),
                    ca_bundle_path: http::certificates(), max_workers: 32, process_workers: 8, label: String::new(),
                }, stop, &ears);
                (!r.success).then_some(r.error)
            };
            pace.task.check()?;
            let Some(error) = failed else { return Ok(()) };
            let (wrong, code) = disk::broken(&error);
            tries = if ears.whole.lock().map_or(0, |w| w.len()) > done_so_far { 1 } else { tries + 1 };
            if tries > 3 || (code.is_none() && !error.contains("begun wrong")) { return Err(wrong); }
        }
    }

    fn pictures(&self, app: &str) -> Option<Arc<Pictures>> {
        if let Some(p) = self.pictures.lock().ok()?.get(app) { return Some(p.clone()); }
        let v = match http::send(self.get(&format!("gamesdb.gog.com/platforms/gog/external_releases/{app}")).timeout(std::time::Duration::from_secs(15))).ok()? { Ok(a) => serde_json::from_str::<Value>(&a.text().ok()?).ok()?, Err(r) if r.code == 404 => json!({ "type": "game" }), Err(_) => return None };
        let g = &v["game"];
        let url = |k: &str, form: &str, kind: &str| some(&g[k], "url_format").map(|u| u.replace("{formatter}", form).replace("{ext}", kind));
        let p = Arc::new(Pictures {
            cover: url("vertical_cover", "_glx_vertical_cover", "webp"), wide: url("background", "", "webp").or_else(|| url("horizontal_artwork", "", "webp")), logo: url("logo", "", "webp"),
            steam: list(&g["releases"]).filter(|r| r["platform_id"] == "steam").find_map(|r| r["external_id"].as_str()?.parse().ok()),
            game: v["type"].as_str().map_or(true, |t| t != "pack" && t != "dlc"),
        });
        self.pictures.lock().ok()?.insert(app.into(), p.clone());
        Some(p)
    }

    pub(super) fn client(&self, app: &str) -> Res<Option<(String, String)>> {
        if let Some(c) = self.clients.lock().ok().and_then(|c| c.get(app).cloned()) { return Ok(c); }
        Ok(self.build(app)?.client)
    }

    /// The game's own part of the cloud: its address there and the token for it.
    fn sky(&self, app: &str) -> Res<(String, String)> {
        let (client, _) = self.client(app)?.ok_or_else(|| says("This game keeps no saves at GOG"))?;
        let (u, t) = self.pass(app)?;
        Ok((format!("cloudstorage.gog.com/v1/{u}/{client}"), t))
    }

    /// The user's number and a token as the game itself would have it.
    pub(super) fn pass(&self, app: &str) -> Res<(String, String)> {
        let (client, secret) = self.client(app)?.ok_or_else(|| says("This game does not use GOG's services"))?;
        if let Some((t, u, until)) = self.tokens.lock().ok().and_then(|t| t.get(app).cloned()) { if until > now() + 60 { return Ok((u, t)); } }
        self.token()?;
        let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner());
        let refresh = some(&self.vault.read(), "refresh").ok_or(Wrong::SignedOut)?;
        // Without a new session: the account's own token stays good.
        let a = http::json(self.get("auth.gog.com/token").query(&[("client_id", client.as_str()), ("client_secret", &secret), ("grant_type", "refresh_token"), ("refresh_token", &refresh), ("without_new_session", "1")]))?;
        let (t, u) = (text(&a, "access_token"), some(&a, "user_id").unwrap_or_else(|| text(&self.vault.read(), "user")));
        if let Ok(mut all) = self.tokens.lock() { all.insert(app.into(), (t.clone(), u.clone(), now() + number(&a["expires_in"]))); }
        Ok((u, t))
    }

    fn cloud_ask(&self, r: reqwest::blocking::RequestBuilder, token: &str) -> Res<Result<reqwest::blocking::Response, http::Refused>> {
        // As the real client says it; without the mark other computers would not take the file.
        const WHO: &str = "GOGGalaxyCommunicationService/2.0.13.27 (Windows_32bit) dont_sync_marker/true installation_source/gog";
        http::send(r.header("User-Agent", WHO).header("X-Object-Meta-User-Agent", WHO).bearer_auth(token))
    }
}

/// An address out of a secure link's list; the best stands first, the next try takes the next.
fn link(urls: &Value, nth: usize) -> Option<String> {
    let all = urls.as_array().filter(|a| !a.is_empty())?;
    let u = &all[nth % all.len()];
    let mut s = some(u, "url_format").or_else(|| some(u, "url"))?;
    for (k, v) in u["parameters"].as_object().into_iter().flatten() { s = s.replace(&format!("{{{k}}}"), &v.as_str().map_or_else(|| v.to_string(), Into::into)); }
    Some(s.trim_end_matches('/').into())
}

/// Listens to the chunk engine.
struct Ears<'a> { pace: &'a Pace<'a>, before: u64, /// Bytes found right while looking.
    sure: AtomicU64, whole: Mutex<Vec<String>> }
impl GogEvents for Ears<'_> {
    fn on_file_done(&self, path: &str, bytes: u64, verified: bool, _: u32, _: u32, _: u64, _: u64) {
        if let Ok(mut w) = self.whole.lock() { w.push(path.into()); }
        if verified { self.pace.at(self.before + bytes + self.sure.fetch_add(bytes, Ordering::Relaxed)); }
    }
    fn on_bytes(&self, done: u64, _: u64, _: u64) { self.pace.task.says(None); self.pace.at(self.before + done); }
    fn on_log(&self, _: &str) {}
}

/// What the game's own note (goggame-ID.info) says to start: the main program and all others.
fn programs(folder: &Path, product: &str) -> (Option<Value>, Vec<Value>) {
    let read = |p: PathBuf| serde_json::from_str::<Value>(std::fs::read_to_string(p).ok()?.trim_start_matches('\u{feff}')).ok().filter(|v| v["playTasks"].as_array().is_some_and(|t| !t.is_empty()));
    let any = || std::fs::read_dir(folder).ok()?.flatten().map(|e| e.path()).filter(|p| p.file_name().is_some_and(|n| { let n = n.to_string_lossy().to_ascii_lowercase(); n.starts_with("goggame-") && n.ends_with(".info") })).find_map(read);
    let Some(v) = find(folder, &format!("goggame-{product}.info")).and_then(read).or_else(any) else { return (None, vec![]) };
    let mut all: Vec<(bool, Value)> = list(&v["playTasks"]).filter_map(|t| {
        if t["type"].as_str().is_some_and(|k| k != "FileTask") || t["category"] == "document" { return None; }
        let exe = find(folder, &some(t, "path")?)?;
        let ending = exe.extension()?.to_string_lossy().to_ascii_lowercase();
        if !["exe", "bat", "cmd", "com", "lnk"].contains(&ending.as_str()) || !exe.is_file() { return None; }
        let below = |p: &Path| p.strip_prefix(folder).map(|p| p.to_string_lossy().into_owned()).unwrap_or_default();
        let start = some(t, "workingDir").and_then(|d| find(folder, &d)).filter(|d| d.is_dir()).or_else(|| exe.parent().map(Into::into))?;
        Some((t["isPrimary"].as_bool().unwrap_or(false), json!({ "name": some(t, "name").unwrap_or_else(|| text(&v, "name")), "exe": below(&exe), "arguments": text(t, "arguments"), "folder": below(&start) })))
    }).collect();
    let main = all.iter().position(|t| t.0).or(if all.is_empty() { None } else { Some(0) }).map(|i| all.remove(i).1);
    (main, all.into_iter().map(|t| t.1).collect())
}

/// How GOG's own setup is called, so the app can run it once in the game's Windows. The folder is
/// put in for `{folder}` (its Windows path).
fn setup(b: &Build, folder: &Path, products: &[String], language: &str) -> Vec<Value> {
    let name = LANGUAGES.iter().find(|l| l[0] == language).map_or("English", |l| l[1]);
    let call = |program: String, product: &str, own: &str| find(folder, &program).filter(|p| p.is_file()).map(|_| {
        let mut a: Vec<String> = ["/VERYSILENT", "/DIR={folder}"].map(Into::into).to_vec();
        a.extend([format!("/Language={name}"), format!("/LANG={name}"), format!("/lang-code={language}"), format!("/ProductId={product}"), "/galaxyclient".into(), format!("/buildId={}", b.id), format!("/versionName={}", b.version), "/nodesktopshortcut".into(), "/nodesktopshorctut".into(), format!("/supportDir={{folder}}\\__support\\{product}")]);
        a.extend(own.split_whitespace().map(Into::into));
        json!({ "program": program, "arguments": a })
    });
    if b.setup.script { return products.iter().filter_map(|p| call("__redist/ISI/scriptinterpreter.exe".into(), p, "")).collect(); }
    b.setup.programs.iter().filter(|p| products.contains(&p.0)).filter_map(|(p, exe, own)| {
        let exe = exe.trim_start_matches(['/', '\\']);
        call(if exe.starts_with(p.as_str()) { format!("__support/{exe}") } else { support(p, exe) }, p, own)
    }).collect()
}

impl Shop for Gog {
    fn account(&self) -> Option<String> { let v = self.vault.read(); some(&v, "refresh").map(|_| some(&v, "name").unwrap_or_else(|| "GOG".into())) }

    fn sign_in(&self) -> SignIn {
        SignIn::Web { url: format!("https://auth.gog.com/auth?client_id={ID}&redirect_uri=https%3A%2F%2Fembed.gog.com%2Fon_login_success%3Forigin%3Dclient&response_type=code&layout=client2"), agent: None, reads: false }
    }

    fn signed(&self, url: &str, _: Option<&str>) -> Res<bool> {
        if !url.starts_with(BACK) { return Ok(false); }
        let Some(code) = reqwest::Url::parse(url).ok().and_then(|u| u.query_pairs().find(|(k, _)| k == "code").map(|(_, v)| v.into_owned())) else { return Err(says("GOG did not let you in. Try again")) };
        // The page may report the same address twice, but a code is good for once.
        let mut last = self.code.lock().unwrap_or_else(|e| e.into_inner());
        if *last == code { return Ok(true); }
        self.tokens(&[("grant_type", "authorization_code"), ("code", &code), ("redirect_uri", &format!("{BACK}?origin=client"))]).map_err(|e| if e == Wrong::SignedOut { says("GOG did not let you in. Try again") } else { e })?;
        *last = code;
        // The name is only for show.
        let name = self.ask("embed.gog.com/userData.json").map_or(Value::Null, |u| u["username"].clone());
        let mut v = self.vault.read();
        v["name"] = name;
        self.vault.write(&v);
        Ok(true)
    }

    fn sign_out(&self) {
        self.vault.write(&Value::Null);
        if let Ok(mut t) = self.tokens.lock() { t.clear(); }
    }

    fn owned(&self) -> Res<Vec<Owned>> {
        let mut games: Vec<Owned> = Vec::new();
        let mut page = 1;
        loop {
            let v = self.ask(&format!("embed.gog.com/account/getFilteredProducts?mediaType=1&page={page}"))?;
            for p in list(&v["products"]) {
                if p["isMovie"].as_bool().unwrap_or(false) || !p["isGame"].as_bool().unwrap_or(true) || p["isComingSoon"].as_bool().unwrap_or(false) || !p["worksOn"]["Windows"].as_bool().unwrap_or(true) { continue; }
                let app = id(&p["id"]);
                if app.is_empty() || games.iter().any(|g| g.app == app) { continue; }
                let wide = some(p, "image").map(|i| format!("{}{i}_product_card_v2_mobile_slider_639.jpg", if i.starts_with("//") { "https:" } else { "" }));
                games.push(Owned { app, title: text(p, "title"), wide, ..Default::default() });
            }
            if page >= number(&v["totalPages"]) { break; }
            page += 1;
        }
        // The pictures of all games, a few at a time.
        let next = AtomicUsize::new(0);
        let apps: Vec<String> = games.iter().map(|g| g.app.clone()).collect();
        std::thread::scope(|s| for _ in 0..12.min(apps.len()) { s.spawn(|| while let Some(a) = apps.get(next.fetch_add(1, Ordering::Relaxed)) { self.pictures(a); }); });
        let known = self.pictures.lock().unwrap_or_else(|e| e.into_inner());
        for g in &mut games {
            let Some(p) = known.get(&g.app) else { continue };
            (g.cover, g.logo, g.steam) = (p.cover.clone(), p.logo.clone(), p.steam);
            if p.wide.is_some() { g.wide = p.wide.clone(); }
        }
        // A bundle is only its games.
        games.retain(|g| known.get(&g.app).map_or(true, |p| p.game));
        Ok(games)
    }

    fn offer(&self, game: &Owned, wish: Option<&str>) -> Res<Offer> {
        let b = self.build(&game.app)?;
        let mut languages = b.languages();
        let language = choose(&languages, wish.unwrap_or_default());
        for l in &mut languages { l.on = l.id == language; }
        let (mut bytes, mut download) = b.size(&b.product, &language);
        for n in self.needs(&b)?.iter().filter(|n| !n.installer) { bytes += n.bytes; download += n.download; }
        let mut extras = Vec::new();
        if b.extras.iter().any(|(p, _)| b.size(p, &language).0 > 0) {
            let mine: HashSet<String> = list(&self.ask("embed.gog.com/user/data/games")?["owned"]).map(id).collect();
            for (p, name) in &b.extras {
                let size = b.size(p, &language).0;
                if size > 0 && mine.contains(p) { extras.push(Part { id: p.clone(), name: if name.is_empty() { p.clone() } else { name.clone() }, bytes: size, on: true }); }
            }
        }
        Ok(Offer { version: b.id, bytes, download, languages, extras })
    }

    fn install(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed> {
        self.token()?;
        let notes = Notes::read(&wish.folder, "GOG", &game.app)?;
        task.says(Some("Reading the list of files"));
        let b = self.build(&game.app)?;
        let language = choose(&b.languages(), wish.language.as_deref().unwrap_or_default());
        let mut products = vec![b.product.clone()];
        products.extend(b.extras.iter().map(|e| e.0.clone()).filter(|p| wish.extras.contains(p)));
        let choice = format!("{language} {}", products[1..].join(","));
        let needs = self.needs(&b)?;
        let (files, mut folders) = self.files(&b, &products, &language, &needs, task)?;

        // One of each name; an extra may bring its own copy of a file of the game.
        let mut names: Vec<String> = files.iter().map(|f| f.plan.relative_path.clone()).collect();
        notes.spell(names.iter_mut().chain(folders.iter_mut()));
        let mut one: HashMap<String, File> = HashMap::new();
        for (mut f, name) in files.into_iter().zip(names) {
            inside(&wish.folder, &name)?;
            f.plan.relative_path = name.clone();
            one.insert(name.to_lowercase(), f);
        }
        let mut files: Vec<File> = one.into_values().collect();
        files.sort_by(|a, b| b.plan.total_size.cmp(&a.plan.total_size).then_with(|| a.plan.relative_path.cmp(&b.plan.relative_path)));
        fn want(f: &File) -> Want<'_> { Want { name: &f.plan.relative_path, mark: &f.mark, bytes: f.plan.total_size } }

        let check = notes.is(&b.id, &choice);
        let (same, load): (Vec<&File>, Vec<&File>) = files.iter().partition(|f| !check && notes.same(&want(f)));
        let mut notes = notes;
        notes.begin(&load.iter().map(|f| want(f)).collect::<Vec<_>>())?;
        let mut done: u64 = same.iter().map(|f| f.plan.total_size).sum();
        let pace = Pace::new(task, files.iter().map(|f| f.plan.total_size).sum());
        task.says(Some("Checking files"));
        pace.at(done);
        for f in load.iter().filter(|f| f.plan.total_size == 0) {
            let p = inside(&wish.folder, &f.plan.relative_path)?;
            if let Some(d) = p.parent() { std::fs::create_dir_all(d)?; }
            std::fs::File::create(p)?;
        }
        for product in products.iter().map(String::as_str).chain([""]) {
            let part: Vec<&File> = load.iter().copied().filter(|f| f.product == product && f.plan.total_size > 0).collect();
            self.load(&b, &wish.folder, &part, done, &pace)?;
            done += part.iter().map(|f| f.plan.total_size).sum::<u64>();
            pace.at(done);
        }
        notes.finish(&b.id, &choice, &files.iter().map(want).collect::<Vec<_>>())?;
        for f in &folders { if let Ok(p) = inside(&wish.folder, f) { std::fs::create_dir_all(p)?; } }

        let mut options = Map::new();
        let redist: Vec<&str> = needs.iter().filter(|n| n.installer && !n.hidden).map(|n| n.id.as_str()).collect();
        if !redist.is_empty() { options.insert("redist".into(), json!(redist.join(","))); }
        if !language.is_empty() { options.insert("language".into(), json!(language)); }
        let (main, others) = programs(&wish.folder, &b.product);
        if !others.is_empty() { options.insert("programs".into(), json!(Value::Array(others).to_string())); }
        let setup = setup(&b, &wish.folder, &products, &language);
        if !setup.is_empty() { options.insert("setup".into(), json!(Value::Array(setup).to_string())); }
        if let Some(f) = main.as_ref().and_then(|m| some(m, "folder")) { options.insert("folder".into(), json!(f)); }
        Ok(Installed { version: b.id, exe: main.as_ref().and_then(|m| some(m, "exe")), arguments: main.as_ref().map(|m| text(m, "arguments")).unwrap_or_default(), options })
    }

    fn newest(&self, game: &Owned) -> Res<Option<String>> { Ok(self.item(&game.app)?.map(|i| id(&i["build_id"]))) }

    /// Games ask GOG Galaxy for the account, for playing with others and achievements. comet answers
    /// them in its place, with this sign-in, as long as the game runs. "listen" is the same without a
    /// game: only the news.
    fn more(&self, what: &str, args: &Value, _: &dyn Task) -> Res<Value> {
        if let Some(r) = self.social_more(what, args) { return r; }
        match what {
            "galaxy" | "listen" => {
                let game = what == "galaxy";
                let mut now = self.galaxy.lock().unwrap_or_else(|e| e.into_inner());
                if !game && now.is_some() { return Ok(Value::Null); }
                drop(now.take());
                let access = self.token()?;
                let v = self.vault.read();
                let account = comet::Account { access_token: access, refresh_token: text(&v, "refresh"), user_id: text(&v, "user"), name: self.account().unwrap_or_default() };
                let folder = PathBuf::from(text(args, "folder"));
                let own = self.own.clone();
                let news = Arc::new(move |n| if let Some(g) = own.upgrade() { g.news(n) });
                let running = comet::start(comet::paths::Setup { data: folder.clone(), language: text(args, "language") }, account, game, news).map_err(says)?;
                let app = some(args, "app").filter(|_| game);
                let seen = (args["online"] != json!(false)).then(|| Seen::start(self.own.clone(), app.clone()));
                *now = Some(Beside { _running: running, seen, app, game });
                Ok(json!(folder.join("redist")))
            }
            "social" => {
                let mut now = self.galaxy.lock().unwrap_or_else(|e| e.into_inner());
                if let Some(b) = now.as_mut() { b.seen = (args["on"] == json!(true)).then(|| Seen::start(self.own.clone(), b.app.clone())); }
                Ok(Value::Null)
            }
            // "quiet": the page that listened has closed; a game's connection stays.
            "ended" | "quiet" => {
                let mut now = self.galaxy.lock().unwrap_or_else(|e| e.into_inner());
                if what == "ended" || now.as_ref().is_some_and(|b| !b.game) { drop(now.take()); }
                Ok(Value::Null)
            }
            _ => Err(says("This store does not have that")),
        }
    }

    fn cloud(&self) -> Option<&dyn Cloud> { Some(self) }
}

/// A folder GOG names for saves ("<?DOCUMENTS?>\\Game") in the game's Windows.
fn place(location: &str, start: &Start) -> Option<PathBuf> {
    let clean = location.replace('\\', "/");
    let clean = clean.trim_start_matches('/');
    let (word, rest) = match clean.strip_prefix("<?") { Some(r) => r.split_once("?>")?, None => clean.strip_prefix('%')?.split_once('%')? };
    let me = disk::profile(&start.prefix);
    let (root, sub) = match word.to_ascii_uppercase().as_str() {
        "INSTALL" => (start.folder.clone(), ""),
        "SAVED_GAMES" => (me, "Saved Games"),
        "DOCUMENTS" => (me, "Documents"),
        "APPLICATION_DATA_LOCAL" | "LOCALAPPDATA" => (me, "AppData/Local"),
        "APPLICATION_DATA_LOCAL_LOW" => (me, "AppData/LocalLow"),
        "APPLICATION_DATA_ROAMING" | "APPDATA" => (me, "AppData/Roaming"),
        "USERPROFILE" => (me, ""),
        "PROGRAMDATA" => (start.drive_c(), "ProgramData"),
        _ => return None,
    };
    let mut parts: Vec<&str> = sub.split('/').filter(|p| !p.is_empty()).collect();
    let shared = parts.len();
    // Some climb: "<?APPLICATION_DATA_LOCAL?>/../LocalLow/Game".
    for p in rest.split('/').filter(|p| !p.is_empty() && *p != ".") { if p == ".." { parts.pop()?; } else { parts.push(p); } }
    // Never a whole Documents or the whole game.
    if parts.len() <= shared { return None; }
    let below = parts.join("/");
    let new = inside(&root, &below).ok()?;
    Some(find(&root, &below).unwrap_or(new))
}

/// GOG's mark for a file that was deleted: something empty, packed.
const DELETED: &str = "aadd86936a80ee8a369579c3926f1b3c";

impl Cloud for Gog {
    fn places(&self, start: &Start) -> Res<Vec<Place>> {
        let Some((client, _)) = self.client(&start.app)? else { return Ok(vec![]) };
        let v = match http::send(self.get(&format!("remote-config.gog.com/components/galaxy_client/clients/{client}?component_version=2.0.45")))? { Ok(a) => serde_json::from_str::<Value>(&a.text().map_err(|_| says("The connection broke off"))?)?, Err(r) if r.code == 404 => return Ok(vec![]), Err(r) => return Err(http::refusal(&r)) };
        let c = &v["content"]["Windows"]["cloudStorage"];
        if !c["enabled"].as_bool().unwrap_or(false) { return Ok(vec![]); }
        let mut all: Vec<(String, String)> = list(&c["locations"]).filter_map(|l| Some((some(l, "name")?, some(l, "location")?))).collect();
        if all.is_empty() { all.push(("__default".into(), format!("%LOCALAPPDATA%/GOG.com/Galaxy/Applications/{client}/Storage/Shared/Files"))); }
        Ok(all.into_iter().filter_map(|(name, at)| Some(Place { name: format!("{name}/"), folder: place(&at, start)?, patterns: vec![], deep: true })).collect())
    }

    fn list(&self, app: &str) -> Res<Vec<CloudFile>> {
        let (at, token) = self.sky(app)?;
        let v = match self.cloud_ask(self.get(&at).header("Accept", "application/json"), &token)? {
            Ok(a) => a.text().map_err(|_| says("The connection broke off"))?,
            Err(r) if r.code == 404 => return Ok(vec![]),
            Err(r) if r.body.contains("not_enabled_for_client") => return Err(says("This game keeps no saves at GOG")),
            Err(r) => return Err(http::refusal(&r)),
        };
        if v.trim().is_empty() { return Ok(vec![]); }
        Ok(list(&serde_json::from_str::<Value>(&v)?).filter(|f| f["hash"] != DELETED).filter_map(|f| Some(CloudFile { name: some(f, "name")?, modified: when(&text(f, "last_modified")).unwrap_or(0), bytes: number(&f["bytes"]) })).filter(|f| !f.name.ends_with('/')).collect())
    }

    fn get(&self, app: &str, file: &CloudFile, to: &Path) -> Res<()> {
        let (at, token) = self.sky(app)?;
        // Packed files are unpacked on the way.
        let mut a = self.cloud_ask(Gog::get(self, &format!("{at}/{}", address(&file.name))), &token)?.map_err(|r| http::refusal(&r))?;
        let mut out = std::fs::File::create(to)?;
        a.copy_to(&mut out).map_err(|_| says("The connection broke off"))?;
        Ok(())
    }

    fn put(&self, app: &str, files: &[(String, PathBuf)]) -> Res<()> {
        let there: HashMap<String, i64> = self.list(app)?.into_iter().map(|f| (f.name, f.modified / 1000)).collect();
        for (name, path) in files {
            let (at, token) = self.sky(app)?;
            let at = format!("{}{at}/{}", self.web, address(name));
            let time = path.metadata()?.modified()?.duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64);
            // The sizes there are those of packed files, so only the time says whether it is the same.
            if let Some(&t) = there.get(name) {
                if t == time { continue; }
                if let Ok(a) = self.cloud_ask(http::client().head(&at), &token)? { if a.headers().get("X-Object-Meta-LocalLastModified").and_then(|h| when(h.to_str().ok()?)).is_some_and(|t| t / 1000 == time) { continue; } }
            }
            let mut packed = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::default());
            std::io::copy(&mut std::fs::File::open(path)?, &mut packed)?;
            let packed = packed.finish()?;
            let r = http::client().put(&at).header("X-Object-Meta-LocalLastModified", stamp(time)).header("Etag", md5_hex(&packed)).header("Content-Encoding", "gzip").body(packed);
            self.cloud_ask(r, &token)?.map_err(|r| match r.code { 413 | 507 => says("The cloud has no room for more saves"), _ => http::refusal(&r) })?;
        }
        Ok(())
    }
}

/// A file's name as part of an address.
fn address(name: &str) -> String { name.bytes().map(|b| if b.is_ascii_alphanumeric() || b"/-_.~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect() }

/// "2026-12-23T10:20:30.5+01:00" (or Z, or nothing) in milliseconds since 1970.
fn when(s: &str) -> Option<i64> {
    let n = |a: usize, b: usize| s.get(a..b)?.parse::<i64>().ok();
    let (y, m, d) = (n(0, 4)?, n(5, 7)?, n(8, 10)?);
    // Days since 1970 of a date (H. Hinnant).
    let (y, m) = if m <= 2 { (y - 1, m + 9) } else { (y, m - 3) };
    let era = y.div_euclid(400);
    let of = y - era * 400;
    let days = era * 146_097 + of * 365 + of / 4 - of / 100 + (153 * m + 2) / 5 + d - 1 - 719_468;
    let rest = s.get(19..)?;
    let zone = rest.find(['+', '-']).and_then(|i| { let z = &rest[i..]; Some((z.get(1..3)?.parse::<i64>().ok()? * 60 + z.get(z.len() - 2..)?.parse::<i64>().ok()?) * if z.starts_with('-') { -1 } else { 1 }) }).unwrap_or(0);
    let part: String = rest.strip_prefix('.').unwrap_or("").chars().take_while(char::is_ascii_digit).chain("000".chars()).take(3).collect();
    Some(((days * 24 + n(11, 13)?) * 60 + n(14, 16)? - zone) * 60_000 + n(17, 19)? * 1000 + part.parse::<i64>().ok()?)
}

/// Seconds since 1970 as "2026-12-23T10:20:30+00:00".
fn stamp(t: i64) -> String {
    let (days, s) = (t.div_euclid(86_400) + 719_468, t.rem_euclid(86_400));
    let era = days.div_euclid(146_097);
    let of = days.rem_euclid(146_097);
    let year = (of - of / 1460 + of / 36_524 - of / 146_096) / 365;
    let day = of - (365 * year + year / 4 - year / 100);
    let m = (5 * day + 2) / 153;
    let month = if m < 10 { m + 3 } else { m - 9 };
    format!("{:04}-{month:02}-{:02}T{:02}:{:02}:{:02}+00:00", year + era * 400 + i64::from(month <= 2), day - (153 * m + 2) / 5 + 1, s / 3600, s / 60 % 60, s % 60)
}

#[cfg(test)]
#[path = "gog_tests.rs"]
mod tests;
