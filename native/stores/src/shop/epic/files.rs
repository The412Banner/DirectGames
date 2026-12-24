//! Installing: which files, what is there already, what has to go. The loading and writing itself
//! is `store_dl::epic::driver`.
//!
//! The rules for languages and extras (install tags) are Bannerlator's, by way of GameNative from
//! Legendary (GPL-3.0).

use super::library::{dlc, item, text};
use super::{hold, now, Epic, Item};
use crate::base64;
use crate::shop::http::{client, refusal, send};
use crate::shop::{find, inside, says, Installed, Offer, Owned, Part, Res, Task, Wish, Wrong};
use crate::store_dl::epic::driver::{self, growing, Fault, Target};
use crate::store_dl::epic::manifest::{parse_manifest, Manifest};
use crate::store_dl::epic::plan::{resolve_install_files, total_credit_bytes, unique_chunks_for_files};
use crate::store_dl::epic::USER_AGENT;
use serde_json::{json, Map, Value};
use sha1::{Digest, Sha1};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, UNIX_EPOCH};

const ASSETS: &str = "https://launcher-public-service-prod06.ol.epicgames.com/launcher/api/public/assets/v2/platform/Windows/namespace";
/// What we remember of an installation, in its folder: the store's number and version of the game, the
/// `game` facts from its library entry, the `lists` of files (packed, base64) by app, and while
/// something is under way the same of the `next` state.
const NOTE: &str = ".directgames.json";
const REFUSED: &str = "Epic's servers refused the files";
const ASIDE: &str = ".directgames.chunks";

/// A version of a game or an extra that can be loaded.
pub struct Build { pub version: String, deployment: String, hosts: Vec<String>, packed: Vec<u8>, list: Manifest, at: Instant }

pub fn version(element: &Value) -> Option<String> { ["buildVersion", "versionId"].iter().map(|k| text(element, k)).find(|v| !v.is_empty()) }

/// Id (also what Android calls it), name, and what games call it in their install tags.
const LANGUAGES: &[(&str, &str, &[&str])] = &[
    ("ar", "Arabic", &["Arabic", "ar"]), ("bg", "Bulgarian", &["Bulgarian", "bg-BG", "bg"]), ("zh-CN", "Chinese (simplified)", &["Chinese", "ChineseSimplified", "zh-Hans", "zh_Hans", "zh"]),
    ("zh-TW", "Chinese (traditional)", &["ChineseTraditional", "zh-Hant", "zh_Hant"]), ("cs", "Czech", &["Czech", "cs-CZ", "cs"]), ("da", "Danish", &["Danish", "da-DK", "da"]),
    ("nl", "Dutch", &["Dutch", "nl-NL", "nl"]), ("en", "English", &["English", "en-US", "en"]), ("fi", "Finnish", &["Finnish", "fi-FI", "fi"]), ("fr", "French", &["French", "fr-FR", "fr"]),
    ("de", "German", &["German", "de-DE", "de"]), ("el", "Greek", &["Greek", "el-GR", "el"]), ("hu", "Hungarian", &["Hungarian", "hu-HU", "hu"]), ("it", "Italian", &["Italian", "it-IT", "it"]),
    ("ja", "Japanese", &["Japanese", "ja-JP", "ja"]), ("ko", "Korean", &["Korean", "ko-KR", "ko"]), ("no", "Norwegian", &["Norwegian", "nb-NO", "no"]), ("pl", "Polish", &["Polish", "pl-PL", "pl"]),
    ("pt", "Portuguese", &["Portuguese", "pt-PT", "pt"]), ("pt-BR", "Portuguese (Brazil)", &["PortugueseBrazilian", "Brazilian", "pt-BR", "br"]), ("ro", "Romanian", &["Romanian", "ro-RO", "ro"]),
    ("ru", "Russian", &["Russian", "ru-RU", "ru"]), ("es", "Spanish", &["Spanish", "es-ES", "es"]), ("es-MX", "Spanish (Latin America)", &["SpanishLatinAmerica", "Latam", "es-MX", "es_mx"]),
    ("sv", "Swedish", &["Swedish", "sv-SE", "sv"]), ("th", "Thai", &["Thai", "th-TH", "th"]), ("tr", "Turkish", &["Turkish", "tr-TR", "tr"]), ("uk", "Ukrainian", &["Ukrainian", "uk-UA", "uk"]), ("vi", "Vietnamese", &["Vietnamese", "vi-VN", "vi"]),
];

/// The language meant by "de", "de-DE", "pt_BR.UTF-8" ...
pub fn language(l: &str) -> Option<&'static str> {
    let l = l.split('.').next().unwrap_or_default().replace('_', "-");
    let (word, land) = l.split_once('-').unwrap_or((&l, ""));
    let (word, land) = (word.to_lowercase(), land.to_uppercase());
    let id = match (word.as_str(), land.as_str()) {
        ("zh", "TW" | "HK" | "MO" | "HANT") => "zh-TW", ("zh", _) => "zh-CN", ("pt", "BR") => "pt-BR", ("es", "" | "ES") => "es", ("es", _) => "es-MX", ("nb" | "nn", _) => "no", (w, _) => w,
    };
    LANGUAGES.iter().find(|x| x.0 == id).map(|x| x.0)
}

fn tags(m: &Manifest) -> HashSet<&str> { m.files.iter().flat_map(|f| &f.install_tags).map(String::as_str).collect() }

/// The language that will be loaded: the wished one, else English, else none.
fn spoken(m: &Manifest, wish: Option<&str>) -> Option<&'static str> {
    let there = tags(m);
    let has = |id: &str| LANGUAGES.iter().any(|l| l.0 == id && l.2.iter().any(|t| there.contains(t)));
    wish.and_then(language).filter(|l| has(l)).or_else(|| Some("en").filter(|l| has(l)))
}

/// The files for this language and these extras ("tag:...").
fn wanted(m: &Manifest, wish: Option<&str>, extras: &[String]) -> Vec<usize> {
    let mut tags: Vec<String> = extras.iter().filter_map(|e| e.strip_prefix("tag:")).map(Into::into).collect();
    if let Some(l) = spoken(m, wish).and_then(|id| LANGUAGES.iter().find(|l| l.0 == id)) { tags.extend(l.2.iter().map(|t| t.to_string())); }
    resolve_install_files(m, Some(&tags))
}

fn size(m: &Manifest, files: &[usize]) -> u64 { files.iter().map(|f| m.files[*f].file_size()).sum() }

impl Epic {
    /// Epic's entry for the newest version; None when there is nothing to load.
    pub(super) fn element(&self, it: &Item) -> Res<Option<Value>> {
        if it.space.is_empty() || it.id.is_empty() { return Err(says("Load the list of your games again")); }
        let v = match self.json(|c, _| c.get(self.url(&format!("{ASSETS}/{}/catalogItem/{}/app/{}/label/Live", it.space, it.id, it.app))))? { Ok(v) => v, Err(r) if r.code == 404 => return Ok(None), Err(r) => return Err(refusal(&r)) };
        Ok(v["elements"].get(0).filter(|e| e["manifests"].as_array().is_some_and(|m| !m.is_empty())).cloned())
    }

    fn build(&self, it: &Item) -> Res<Option<Arc<Build>>> {
        // An installation usually comes right after its offer.
        if let Some(b) = hold(&self.builds).get(&it.app).filter(|b| b.at.elapsed() < Duration::from_secs(600)) { return Ok(Some(b.clone())); }
        let Some(e) = self.element(it)? else { return Ok(None) };
        let (mut hosts, mut packed, mut wrong) = (Vec::<String>::new(), None, says("The game's list of files could not be loaded"));
        for m in e["manifests"].as_array().into_iter().flatten() {
            let uri = text(m, "uri");
            // Epic's Cloudflare servers refuse the chunks.
            if !uri.starts_with("http") || uri.contains("cloudflare.epicgamescdn.com") { continue; }
            let plain = uri.split('?').next().unwrap_or_default().to_string();
            if let Some((h, _)) = plain.rsplit_once('/') { if hosts.len() < 4 && !hosts.iter().any(|x| x == h) { hosts.push(h.into()); } }
            if packed.is_some() { continue; }
            // Already signed as they come; only the list wants the signature.
            let signed: Vec<String> = m["queryParams"].as_array().into_iter().flatten().map(|q| format!("{}={}", text(q, "name"), text(q, "value"))).collect();
            let url = if signed.is_empty() { uri } else { format!("{plain}?{}", signed.join("&")) };
            match send(client().get(url).header("User-Agent", USER_AGENT).timeout(Duration::from_secs(180))) {
                Ok(Ok(a)) => match a.bytes() {
                    Ok(b) if e["hash"].as_str().map_or(true, |h| h.eq_ignore_ascii_case(&hex(&Sha1::digest(&b)))) => packed = Some(b.to_vec()),
                    _ => {}
                },
                Ok(Err(r)) => { wrong = refusal(&r); hosts.pop(); }
                Err(w) => wrong = w,
            }
        }
        let packed = packed.filter(|_| !hosts.is_empty()).ok_or(wrong)?;
        let list = parse_manifest(&packed).map_err(|_| says("The game's list of files cannot be read"))?;
        if list.encrypted { return Err(says("Epic has locked this game's files. DirectGames cannot load it")); }
        let config: Value = e["sidecar"]["config"].as_str().and_then(|c| serde_json::from_str(c).ok()).unwrap_or_default();
        let version = version(&e).unwrap_or_else(|| list.version.clone());
        let b = Arc::new(Build { version, deployment: text(&config, "deploymentId"), hosts, packed, list, at: Instant::now() });
        let mut all = hold(&self.builds);
        all.retain(|_, b| b.at.elapsed() < Duration::from_secs(600));
        all.insert(it.app.clone(), b.clone());
        Ok(Some(b))
    }

    fn main_build(&self, game: &Owned) -> Res<Arc<Build>> {
        if game.data["needs"] == "ea" { return Err(says("This game is loaded by the EA app, not by Epic")); }
        self.build(&item(game))?.ok_or_else(|| says("Epic has nothing to load for this game"))
    }

    pub(super) fn would_be(&self, game: &Owned, wish: Option<&str>) -> Res<Offer> {
        let b = self.main_build(game)?;
        let m = &b.list;
        let (files, there, on) = (wanted(m, wish, &[]), tags(m), spoken(m, wish));
        let base = size(m, &files);
        let languages: Vec<Part> = LANGUAGES.iter().filter(|l| l.2.iter().any(|t| there.contains(t)))
            .map(|l| Part { id: l.0.into(), name: l.1.into(), bytes: m.files.iter().filter(|f| f.install_tags.iter().any(|t| l.2.contains(&t.as_str()))).map(|f| f.file_size()).sum(), on: on == Some(l.0) }).collect();
        let mut others: Vec<&str> = there.iter().copied().filter(|t| !LANGUAGES.iter().any(|l| l.2.contains(t))).collect();
        others.sort_unstable();
        let mut extras: Vec<Part> = others.into_iter().map(|t| Part { id: format!("tag:{t}"), name: t.replace('_', " "), bytes: size(m, &wanted(m, wish, &[format!("tag:{t}")])).saturating_sub(base), on: false }).filter(|p| p.bytes > 0).collect();
        // Extras of the shop that are files of their own; the others are open to the game anyway.
        let dlc = dlc(game);
        let builds = Mutex::new(vec![None; dlc.len()]);
        std::thread::scope(|s| for part in 0..dlc.len().min(6) {
            let (dlc, builds) = (&dlc, &builds);
            s.spawn(move || for n in (part..dlc.len()).step_by(6) { let b = self.build(&dlc[n]).ok().flatten(); hold(builds)[n] = b; });
        });
        for (d, b) in dlc.iter().zip(hold(&builds).iter()) {
            if let Some(b) = b { extras.push(Part { id: format!("dlc:{}", d.app), name: d.title.clone(), bytes: size(&b.list, &(0..b.list.files.len()).collect::<Vec<_>>()), on: false }); }
        }
        Ok(Offer { version: b.version.clone(), bytes: base, download: total_credit_bytes(m, &unique_chunks_for_files(m, &files)), languages, extras })
    }

    pub(super) fn bring(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed> {
        // Now and then one of Epic's servers refuses what the others give: then each by itself.
        (0..).find_map(|turn| match self.bring_from(game, wish, task, turn) {
            Err(Wrong::Says(s)) if s.starts_with(REFUSED) && turn < 4 => None,
            done => Some(done),
        }).unwrap_or(Err(Wrong::Stopped))
    }

    fn bring_from(&self, game: &Owned, wish: &Wish, task: &dyn Task, server: usize) -> Res<Installed> {
        task.says(Some("Asking Epic"));
        let root = wish.folder.as_path();
        let main = self.main_build(game)?;
        let old = note(root).filter(|n| n["app"] == game.app.as_str()).unwrap_or(Value::Null);
        let spoken = spoken(&main.list, wish.language.as_deref().or(old["language"].as_str()));
        let mut builds = vec![(game.app.clone(), main.clone(), wanted(&main.list, spoken, &wish.extras))];
        for d in dlc(game).iter().filter(|d| wish.extras.contains(&format!("dlc:{}", d.app))) {
            task.check()?;
            if let Some(b) = self.build(d)? { let all = (0..b.list.files.len()).collect(); builds.push((d.app.clone(), b, all)); }
        }

        fs::create_dir_all(root)?;
        let mut folders = Folders::new(root);
        // An extra may bring its own copy of a file of the game; the later one counts.
        let mut owner: HashMap<String, usize> = HashMap::new();
        for (n, (_, b, files)) in builds.iter().enumerate() { for f in files { owner.insert(plain(&b.list.files[*f].filename)?, n); } }
        let total: u64 = builds.iter().enumerate().flat_map(|(n, (_, b, files))| { let owner = &owner; files.iter().map(move |f| &b.list.files[*f]).filter(move |f| plain(&f.filename).is_ok_and(|p| owner.get(&p) == Some(&n))) }).map(|f| f.file_size()).sum();

        // What is there, and what of it is right.
        let lists = Value::Object(builds.iter().map(|(app, b, _)| (app.clone(), json!(base64::encode(&b.packed)))).collect());
        let state = json!({ "version": main.version, "language": spoken, "extras": wish.extras });
        let same = |v: &Value| ["version", "language", "extras"].iter().all(|k| v[*k] == state[*k]) && v["lists"] == lists;
        let going_on = same(&old["next"]);
        // Asked for the very same once more: the user wants it checked.
        let doubt = old["next"].is_null() && same(&old);
        let since = if going_on { old["next"]["since"].as_i64().unwrap_or(0) } else { now() };
        let before = known(&old["lists"]);
        let done = AtomicU64::new(0);
        let mut targets: Vec<Vec<Target>> = vec![];
        let (mut room, mut most) = (0i64, 0i64);
        task.says(Some("Checking files"));
        for (n, (app, b, files)) in builds.iter().enumerate() {
            let mut mine = vec![];
            for &f in files {
                task.check()?;
                let info = &b.list.files[f];
                let name = plain(&info.filename)?;
                if owner.get(&name) != Some(&n) { continue; }
                let (path, there) = folders.place(&info.filename)?;
                let bytes = info.file_size();
                let sha1 = info.sha1.filter(|s| *s != [0; 20]);
                if let Some(d) = there.as_ref().filter(|d| d.len() == bytes) {
                    let changed = d.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(i64::MAX, |t| t.as_millis() as i64);
                    // We wrote it ourselves and nobody has touched it since. (Cards keep the time to two seconds.)
                    let ours = !doubt && ((going_on && changed >= since - 2000) || (changed <= old["finished"].as_i64().unwrap_or(0) + 2000 && sha1.is_some() && before.get(&name).is_some_and(|k| k.sha1 == sha1)));
                    if ours || match sha1 { Some(s) => sum(&path, task)? == s, None => true } { task.at(done.fetch_add(bytes, Ordering::Relaxed) + bytes, total); continue; }
                }
                let go_on = going_on || old["next"]["lists"][app] == lists[app];
                let have = match &there { Some(d) if d.len() > 0 => usable(&path, &b.list, f, before.get(&name), task)?, _ => HashMap::new() };
                let grown = if go_on { fs::symlink_metadata(growing(&path)).map_or(0, |d| d.len().min(bytes)) } else { 0 };
                room += (bytes - grown) as i64;
                most = most.max(room);
                room -= there.map_or(0, |d| d.len()) as i64;
                mine.push(Target { file: f, path, go_on, have });
            }
            targets.push(mine);
        }
        let count: usize = targets.iter().map(Vec::len).sum();
        if count > 0 && free(root).is_some_and(|f| f < most as u64 + (32 << 20) + count as u64 * 4096) { return Err(says(format!("There is not enough space. The game needs {} more", human(most as u64)))); }

        // From here on the folder is between two states, and the note says so.
        let mut now_known = old.as_object().cloned().unwrap_or_default();
        let mut next = state.as_object().cloned().unwrap_or_default();
        next.insert("lists".into(), lists.clone());
        next.insert("since".into(), json!(since));
        // Files of a state that was never reached are not forgotten either.
        if !going_on { next.insert("left".into(), leftovers(&old["next"])); } else { next.insert("left".into(), old["next"]["left"].clone()); }
        let left = next["left"].clone();
        for (k, v) in [("store", json!("EPIC")), ("app", json!(game.app)), ("next", Value::Object(next))] { now_known.insert(k.into(), v); }
        // A doubt outlives a stop: what is not looked at or loaded now will be the next time.
        if doubt { now_known.insert("finished".into(), json!(0)); }
        write(root, &Value::Object(now_known))?;

        task.says(None);
        let told = Mutex::new(Instant::now());
        let written = |n: i64| {
            let at = if n < 0 { done.fetch_sub(-n as u64, Ordering::Relaxed) - (-n) as u64 } else { done.fetch_add(n as u64, Ordering::Relaxed) + n as u64 };
            let mut t = hold(&told);
            if t.elapsed() > Duration::from_millis(200) { *t = Instant::now(); task.at(at, total); }
        };
        for ((_, b, _), mut todo) in builds.iter().zip(targets) {
            let hosts = match server { 0 => &b.hosts[..], n => { let n = (n - 1) % b.hosts.len(); &b.hosts[n..=n] } };
            for turn in 0.. {
                if todo.is_empty() { break; }
                let bad = driver::run(&b.list, hosts, &todo, &root.join(ASIDE), 32, task.stop(), &written).map_err(fault)?;
                if turn == 2 && !bad.is_empty() { return Err(says("Files arrived damaged. Try again later")); }
                let mut n = 0;
                todo.retain(|_| { n += 1; bad.contains(&(n - 1)) });
                // Once more, with nothing taken over.
                for t in &mut todo { t.go_on = false; t.have.clear(); }
            }
        }
        task.at(total, total);

        // What the last version had and this one has not.
        let mut gone: Vec<String> = before.keys().cloned().collect();
        gone.extend(left.as_array().into_iter().flatten().filter_map(|n| n.as_str()).map(Into::into));
        for name in gone { if !owner.contains_key(&name) { folders.remove(&name)?; } }
        if !old["next"].is_null() { for name in owner.keys() { if let Ok((p, _)) = folders.place(name) { let _ = fs::remove_file(growing(&p)); } } }

        let mut facts = game.data.as_object().cloned().unwrap_or_default();
        facts.remove("dlc");
        facts.insert("deployment".into(), json!(main.deployment));
        let mut n = state.as_object().cloned().unwrap_or_default();
        for (k, v) in [("store", json!("EPIC")), ("app", json!(game.app)), ("title", json!(game.title)), ("game", Value::Object(facts)), ("command", json!(main.list.launch_command.trim())), ("lists", lists), ("finished", json!(now()))] { n.insert(k.into(), v); }
        write(root, &Value::Object(n))?;
        hold(&self.builds).clear();
        let names: Vec<(&str, u64)> = builds[0].2.iter().map(|f| &main.list.files[*f]).map(|f| (f.filename.as_str(), f.file_size())).collect();
        Ok(Installed { version: main.version.clone(), exe: program(root, &main.list.launch_exe, &game.title, &names), arguments: main.list.launch_command.trim().into(), options: Map::new() })
    }
}

fn fault(f: Fault) -> Wrong {
    match f {
        Fault::Stopped => Wrong::Stopped, Fault::Disk(e) => e.into(), Fault::Net(None) => says("The connection broke off"), Fault::Net(Some(n)) => says(format!("{REFUSED} ({n})")),
        Fault::List => says("The game's list of files does not fit together"), Fault::Locked => says("Epic has locked this game's files. DirectGames cannot load it"),
    }
}

fn hex(b: &[u8]) -> String { b.iter().map(|b| format!("{b:02x}")).collect() }
fn human(b: u64) -> String { if b >= 1 << 30 { format!("{:.1} GB", b as f64 / (1u64 << 30) as f64) } else { format!("{} MB", (b >> 20) + 1) } }

/// A file's name as Windows compares it; an error when it leads out of the game's folder.
fn plain(name: &str) -> Res<String> { Ok(inside(Path::new(""), name)?.to_string_lossy().to_lowercase()) }

pub fn note(root: &Path) -> Option<Value> { serde_json::from_slice::<Value>(&fs::read(root.join(NOTE)).ok()?).ok().filter(|n| n["store"] == "EPIC") }
fn write(root: &Path, n: &Value) -> Res<()> {
    let next = root.join(format!("{NOTE}.new"));
    fs::write(&next, n.to_string())?;
    Ok(fs::rename(next, root.join(NOTE))?)
}

/// A file of an earlier list, with the whole chunks it holds.
struct Known { sha1: Option<[u8; 20]>, whole: Vec<([u32; 4], u64)> }

fn known(lists: &Value) -> HashMap<String, Known> {
    let mut out = HashMap::new();
    for l in lists.as_object().into_iter().flatten().filter_map(|(_, l)| parse_manifest(&base64::decode(l.as_str()?)?).ok()) {
        for f in &l.files {
            let mut at = 0;
            let whole = f.parts.iter().filter_map(|p| { let here = at; at += p.size as u32 as u64; (p.offset == 0).then_some((p.guid, here)) }).collect();
            if let Ok(n) = plain(&f.filename) { out.insert(n, Known { sha1: f.sha1, whole }); }
        }
    }
    out
}

/// The names in an unfinished state, and those it had left behind itself.
fn leftovers(next: &Value) -> Value {
    let mut names: Vec<Value> = next["left"].as_array().cloned().unwrap_or_default();
    names.extend(known(&next["lists"]).into_keys().map(Value::from));
    Value::Array(names)
}

/// Whole chunks the present file has in common with its new version, each one looked at.
fn usable(path: &Path, m: &Manifest, file: usize, before: Option<&Known>, task: &dyn Task) -> Res<HashMap<[u32; 4], u64>> {
    let chunks: HashMap<[u32; 4], usize> = m.unique_chunks.iter().enumerate().map(|(n, c)| (c.guid, n)).collect();
    let (mut at, mut places, mut out) = (0, vec![], HashMap::new());
    let needed: HashSet<[u32; 4]> = m.files[file].parts.iter().map(|p| p.guid).collect();
    places.extend(before.into_iter().flat_map(|k| &k.whole).filter(|w| needed.contains(&w.0)).copied());
    for p in &m.files[file].parts { if p.offset == 0 { places.push((p.guid, at)); } at += p.size as u32 as u64; }
    places.sort_by_key(|p| p.1);
    let (mut f, mut buf) = (fs::File::open(path)?, vec![]);
    for (guid, at) in places {
        task.check()?;
        let Some(c) = chunks.get(&guid).map(|n| &m.unique_chunks[*n]) else { continue };
        let Some(sha1) = c.verifiable_sha1() else { continue };
        if out.contains_key(&guid) || c.window_size <= 0 || c.window_size > 64 << 20 { continue; }
        buf.resize(c.window_size as usize, 0);
        f.seek(SeekFrom::Start(at))?;
        if f.read_exact(&mut buf).is_ok() && Sha1::digest(&buf).as_slice() == sha1 { out.insert(guid, at); }
    }
    Ok(out)
}

fn sum(path: &Path, task: &dyn Task) -> Res<[u8; 20]> {
    let (mut f, mut s, mut buf) = (fs::File::open(path)?, Sha1::new(), vec![0; 1 << 20]);
    loop {
        task.check()?;
        match f.read(&mut buf)? { 0 => return Ok(s.finalize().into()), n => s.update(&buf[..n]) }
    }
}

fn free(path: &Path) -> Option<u64> {
    use std::os::unix::ffi::OsStrExt;
    let p = std::ffi::CString::new(path.as_os_str().as_bytes()).ok()?;
    let mut s: libc::statvfs = unsafe { std::mem::zeroed() };
    (unsafe { libc::statvfs(p.as_ptr(), &mut s) } == 0 && s.f_blocks > 0).then(|| s.f_bavail as u64 * s.f_frsize as u64)
}

/// Finds places in the game's folder as Windows would, whatever the spelling on disk. Reads every
/// folder once, and refuses to go through links.
struct Folders<'a> { root: &'a Path, seen: HashMap<PathBuf, HashMap<String, String>> }

impl<'a> Folders<'a> {
    fn new(root: &'a Path) -> Self { Folders { root, seen: HashMap::new() } }

    fn spelled(&mut self, dir: &Path, name: &str) -> String {
        let names = self.seen.entry(dir.into()).or_insert_with(|| fs::read_dir(dir).into_iter().flatten().flatten().map(|e| e.file_name().to_string_lossy().into_owned()).map(|n| (n.to_lowercase(), n)).collect());
        names.entry(name.to_lowercase()).or_insert_with(|| name.into()).clone()
    }

    /// Where `name` belongs, and the file that is there now.
    fn place(&mut self, name: &str) -> Res<(PathBuf, Option<fs::Metadata>)> {
        let parts: Vec<String> = inside(Path::new(""), name)?.iter().map(|p| p.to_string_lossy().into_owned()).collect();
        let mut at = self.root.to_path_buf();
        for (n, p) in parts.iter().enumerate() {
            let p = self.spelled(&at, p);
            at.push(p);
            let there = fs::symlink_metadata(&at).ok();
            if n + 1 == parts.len() {
                return match there { Some(d) if d.is_dir() => Err(says("A folder is where the game wants a file")), d => Ok((at, d.filter(|d| d.is_file()))) };
            }
            if there.is_some_and(|d| !d.is_dir()) { return Err(says("There is a link or a file where the game wants a folder")); }
        }
        Err(says("The store named a wrong file"))
    }

    /// Takes one file away, and the folders that are empty without it.
    fn remove(&mut self, name: &str) -> Res<()> {
        let Ok((path, there)) = self.place(name) else { return Ok(()) };
        let _ = fs::remove_file(growing(&path));
        if there.is_none() { return Ok(()); }
        fs::remove_file(&path)?;
        let mut dir = path.parent();
        while let Some(d) = dir.filter(|d| *d != self.root && fs::remove_dir(d).is_ok()) { self.seen.remove(d); dir = d.parent(); }
        Ok(())
    }
}

/// The program to start: the one Epic's launcher would, else the likeliest of the game's files
/// (Bannerlator's rules).
fn program(root: &Path, named: &str, title: &str, files: &[(&str, u64)]) -> Option<String> {
    let there = |n: &str| { let p = inside(root, n).ok().and_then(|_| find(root, n)).filter(|p| p.is_file())?; Some(p.strip_prefix(root).ok()?.to_string_lossy().into_owned()) };
    if let Some(p) = there(named) { return Some(p); }
    let letters = |s: &str| s.to_lowercase().chars().filter(char::is_ascii_lowercase).collect::<String>();
    let score = |name: &str, bytes: u64| {
        let path = format!("/{}", name.replace('\\', "/").to_lowercase());
        let own = path.rsplit('/').next().unwrap_or_default();
        let stem = own.trim_end_matches(".exe");
        let mut s = 0;
        if stem.ends_with("-shipping") || stem.ends_with("-win64") || stem.ends_with("-win32") { s += 300; }
        if path.contains("/binaries/win") { s += 250; }
        let (t, f) = (letters(title), letters(own));
        if path.contains(&title.to_lowercase()) || (t.len() >= 5 && f.len() >= 5 && t[..5] == f[..5]) { s += 100; }
        if ["crash", "handler", "viewer", "compiler", "tool", "setup", "unins", "eac", "launcher", "steam", "redist", "prereq"].iter().any(|w| path.contains(w)) { s -= 400; }
        if bytes < 1_000_000 { s -= 200; }
        (s, bytes)
    };
    files.iter().filter(|f| f.0.to_lowercase().ends_with(".exe")).max_by_key(|f| score(f.0, f.1)).and_then(|f| there(f.0))
}

#[cfg(test)]
mod unit {
    use super::*;
    use crate::store_dl::epic::manifest::FileInfo;

    #[test]
    fn languages() {
        for (l, id) in [("de-DE", "de"), ("en", "en"), ("pt_BR.UTF-8", "pt-BR"), ("pt-PT", "pt"), ("zh-Hant", "zh-TW"), ("zh-CN", "zh-CN"), ("es-US", "es-MX"), ("es", "es"), ("nb-NO", "no")] { assert_eq!(language(l), Some(id), "{l}"); }
        assert_eq!(language("tlh"), None);
        // Every id means itself.
        for l in LANGUAGES { assert_eq!(language(l.0), Some(l.0)); }
        let m = Manifest { files: [&[][..], &["en-US"], &["German"], &["hd"]].iter().enumerate().map(|(n, t)| FileInfo { filename: n.to_string(), install_tags: t.iter().map(|t| t.to_string()).collect(), ..Default::default() }).collect(), ..Default::default() };
        assert_eq!(wanted(&m, Some("de-AT"), &[]), [0, 2]);
        assert_eq!(wanted(&m, Some("fi"), &["tag:hd".into(), "dlc:x".into()]), [0, 1, 3], "English when the language is not there");
        assert_eq!(wanted(&m, None, &[]), [0, 1]);
    }

    #[test]
    fn the_program() {
        let d = crate::shop::testing::folder("epic-program");
        for f in ["Bird.exe", "Bird/Binaries/Win64/Bird-Win64-Shipping.exe", "Engine/Setup.exe"] { fs::create_dir_all(d.join(f).parent().unwrap()).unwrap(); fs::write(d.join(f), "x").unwrap(); }
        let files = [("Bird.exe", 200_000), ("Bird/Binaries/Win64/Bird-Win64-Shipping.exe", 90_000_000), ("Engine/Setup.exe", 200_000_000)];
        assert_eq!(program(&d, "bird.EXE", "Bird", &files).as_deref(), Some("Bird.exe"));
        assert_eq!(program(&d, "", "Bird", &files).as_deref(), Some("Bird/Binaries/Win64/Bird-Win64-Shipping.exe"));
        assert_eq!(program(&d, "../../x.exe", "Bird", &[]), None);
    }
}
