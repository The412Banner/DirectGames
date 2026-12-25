//! A game's files: what an installation would be, and loading, going on, updating and repairing in
//! one. The writing itself (`depot_writer`) keeps every piece that is already right on disk; what
//! is decided here is which parts, in which order, and which old files go.
//!
//! In the game's folder: `.directgames.json` (what is installed, and what the start needs) and
//! `.directgames/<part>.files` (the files of each finished part, for updates and for clearing up).

use super::info::{self, Depot};
use super::library::{self, Library};
use super::session::Session;
use super::stats;
use crate::cdn_client::{hex_encode, CdnClient};
use crate::content_manifest::{ContentManifest, FileMapping};
use crate::depot_writer::{self, DepotWriteOptions, DEPOT_FILE_FLAG_DIRECTORY};
use crate::emsg::EMsg;
use crate::pb::ccontentserverdirectory as cdn;
use crate::pb::cmsg_client_get_depot_decryption_key as keys;
use crate::shop::{find, inside, says, Installed, Offer, Owned, Part, Res, Task, Wish, Wrong};
use crate::vdf::KVNode;
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub const RECORD: &str = ".directgames.json";
const LISTS: &str = ".directgames";
const ACHIEVEMENTS: &str = "achievements.json";
/// Requests in the air at most (Bannerlator's "Fast"); the engine finds the right number below it.
const AT_ONCE: u32 = 32;
const SPARE: u64 = 200 << 20;

pub fn app(game: &Owned) -> Res<u32> { game.app.parse().ok().or(game.steam).filter(|&n| n > 0).ok_or_else(|| says("This is not a Steam game")) }

/// A game as Steam has it now, with the extras of this account.
struct Game { info: Arc<KVNode>, depots: Vec<Depot>, extras: Vec<Extra>, owned: HashSet<u32> }
struct Extra { id: u32, name: String, on: bool }

fn game(s: &Session, lib: &Library, app: u32, new: bool) -> Res<Game> {
    let info = lib.info(s, app, new)?;
    let owned = library::ids(&lib.licensed(s)?);
    let mut depots = info::depots(app, &info);
    depots.retain(|d| d.dlc == 0 || owned.contains(&d.dlc));
    let mut ids: Vec<u32> = info::dlcs(&info).into_iter().chain(depots.iter().map(|d| d.dlc)).filter(|d| *d > 0 && *d != app && owned.contains(d)).collect();
    ids.sort_unstable();
    ids.dedup();
    let infos = lib.infos(s, &ids, false)?;
    let mut extras = vec![];
    for id in ids {
        let i = infos.get(&id);
        // Some extras keep their files with themselves.
        if let Some(i) = i { for mut d in info::depots(id, i) { if !depots.iter().any(|x| x.id == d.id) { d.dlc = id; depots.push(d); } } }
        let kind = i.map(|i| info::text(i, "common/type").to_lowercase()).unwrap_or_default();
        let name = i.map(|i| info::text(i, "common/name")).filter(|n| !n.is_empty()).unwrap_or_else(|| format!("Extra {id}"));
        let on = !matches!(kind.as_str(), "music" | "video") && !depots.iter().any(|d| d.dlc == id && d.optional);
        extras.push(Extra { id, name, on });
    }
    lib.follow(s, &mut depots)?;
    if !depots.iter().any(|d| d.dlc == 0) { return Err(says("This game has no files for Windows")); }
    Ok(Game { info, depots, extras, owned })
}

pub fn offer(s: &Session, lib: &Library, app: u32, language: Option<&str>) -> Res<Offer> {
    let g = game(s, lib, app, true)?;
    let wanted = info::language(language.unwrap_or(""));
    let known = info::languages(&g.info);
    let wanted = if known.contains(&wanted) { wanted } else { "english".into() };
    let pack = info::pack(&g.depots, &wanted);
    let sum = |f: &dyn Fn(&&Depot) -> bool, load: bool| g.depots.iter().filter(f).map(|d| if load { d.download } else { d.size }).sum::<u64>();
    let base = |d: &&Depot| d.dlc == 0 && (d.language.is_empty() || d.language == pack);
    Ok(Offer {
        version: info::build(&g.info), bytes: sum(&base, false), download: sum(&base, true),
        languages: known.iter().map(|l| Part { id: l.clone(), name: info::language_name(l), bytes: sum(&|d| d.dlc == 0 && d.language == *l, false), on: *l == wanted }).collect(),
        extras: g.extras.iter().filter(|e| g.depots.iter().any(|d| d.dlc == e.id)).map(|e| Part { id: e.id.to_string(), name: e.name.clone(), bytes: sum(&|d| d.dlc == e.id && (d.language.is_empty() || d.language == pack), false), on: e.on }).collect(),
    })
}

// ---- what is remembered in the game's folder

pub fn record(folder: &Path) -> Value { std::fs::read(folder.join(RECORD)).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null) }
fn write_record(folder: &Path, v: &Value) -> Res<()> {
    let next = folder.join(format!("{RECORD}.new"));
    std::fs::write(&next, serde_json::to_vec_pretty(v)?)?;
    Ok(std::fs::rename(next, folder.join(RECORD))?)
}

/// What a start needs to know about an installed game.
#[derive(Debug, Clone, Default)]
pub struct Facts {
    pub app: u32,
    pub title: String,
    /// The folder's name in Steam's own library.
    pub dir: String,
    pub version: String,
    /// "depot:manifest:size,..." of all that is here, also what stands with other apps.
    pub depots: String,
    pub vac: bool,
    /// The language the user wants, and the one Steam's own client may be told: it deletes the
    /// files of every other one, so that is always the language whose files are here.
    pub language: String,
    pub client_language: String,
    /// Apps some of the files stand with (Half-Life for Counter-Strike): number, name, build.
    pub sources: Vec<(u32, String, String)>,
    /// The extras that count: number and name.
    pub dlc: Vec<(u32, String)>,
    /// Goldberg's achievements.json, an empty list when unknown.
    pub achievements: Value,
    /// Steam's shared Windows parts the game asks for.
    pub redist: Vec<u32>,
}

pub fn facts(s: &Session, folder: &Path) -> Facts {
    let r = record(folder);
    let t = |v: &Value, k: &str| v[k].as_str().unwrap_or_default().to_string();
    let each = |k: &str| r[k].as_array().cloned().unwrap_or_default();
    let app = t(&r, "app").parse().unwrap_or(0);
    let kept = folder.join(LISTS).join(ACHIEVEMENTS);
    let mut achievements: Value = std::fs::read(&kept).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
    if !achievements.is_array() { achievements = json!([]); if app > 0 && s.signed_in() { if let Ok(a) = stats::achievements_file(s, app) { let _ = std::fs::write(&kept, a.to_string()); achievements = a; } } }
    let (language, pack) = (t(&r, "language"), t(&r, "pack"));
    Facts {
        app, title: t(&r, "title"), dir: t(&r, "dir"), version: t(&r, "version"), vac: r["vac"] == true, client_language: if pack.is_empty() { language.clone() } else { pack }, language,
        depots: each("depots").iter().map(|d| format!("{}:{}:{}", d["id"], t(d, "manifest"), d["size"])).collect::<Vec<_>>().join(","),
        sources: each("sources").iter().map(|x| (x["id"].as_u64().unwrap_or(0) as u32, t(x, "name"), t(x, "build"))).collect(),
        dlc: each("dlc").iter().filter(|x| x["on"] == true).filter_map(|x| Some((t(x, "id").parse().ok()?, t(x, "name")))).collect(),
        achievements, redist: each("redist").iter().filter_map(|x| x.as_u64().map(|x| x as u32)).collect(),
    }
}

/// The files of a finished part: name to size and hash.
type List = BTreeMap<String, (u64, String)>;
fn list_path(folder: &Path, part: u32) -> PathBuf { folder.join(LISTS).join(format!("{part}.files")) }
fn list(folder: &Path, part: u32) -> List {
    std::fs::read_to_string(list_path(folder, part)).unwrap_or_default().lines().filter_map(|l| { let mut p = l.splitn(3, ' '); let (s, h, n) = (p.next()?, p.next()?, p.next()?); Some((n.to_string(), (s.parse().ok()?, h.to_string()))) }).collect()
}
fn listed(m: &[FileMapping]) -> List { m.iter().filter(|f| f.flags & DEPOT_FILE_FLAG_DIRECTORY == 0).map(|f| (f.filename.clone(), (f.size, hex_encode(&f.sha_content)))).collect() }
fn write_list(folder: &Path, part: u32, l: &List) -> Res<()> {
    let to = list_path(folder, part);
    let next = to.with_extension("new");
    std::fs::create_dir_all(folder.join(LISTS))?;
    std::fs::write(&next, l.iter().map(|(n, (s, h))| format!("{s} {h} {n}\n")).collect::<String>())?;
    Ok(std::fs::rename(next, to)?)
}

/// Removes files the store named earlier, and folders that become empty; never through a link.
fn clear(folder: &Path, names: impl Iterator<Item = String>) {
    let mut dirs = HashSet::new();
    for n in names {
        let Ok(p) = inside(folder, &n) else { continue };
        let up: Vec<PathBuf> = p.ancestors().skip(1).take_while(|d| *d != folder).map(Into::into).collect();
        if up.iter().any(|d| !d.symlink_metadata().is_ok_and(|m| m.is_dir())) { continue; }
        if p.symlink_metadata().is_ok_and(|m| !m.is_dir()) && std::fs::remove_file(&p).is_ok() { dirs.extend(up); }
    }
    let mut dirs: Vec<_> = dirs.into_iter().collect();
    dirs.sort_by_key(|d| std::cmp::Reverse(d.components().count()));
    // Only empty folders let themselves be removed this way.
    for d in dirs { let _ = std::fs::remove_dir(d); }
}

/// Clears what `old` had and no part has now. `have` = the parts whose lists count.
fn clear_old(folder: &Path, old: List, new: &List, have: &[u32]) {
    let mut gone: HashMap<String, String> = old.into_keys().map(|n| (n.to_lowercase(), n)).collect();
    for n in new.keys() { gone.remove(&n.to_lowercase()); }
    if !gone.is_empty() { for p in have { for n in list(folder, *p).keys() { gone.remove(&n.to_lowercase()); } } }
    clear(folder, gone.into_values());
}

fn size_on_disk(d: &Path) -> u64 {
    std::fs::read_dir(d).into_iter().flatten().flatten().map(|e| match e.metadata() { Ok(m) if m.is_dir() => size_on_disk(&e.path()), Ok(m) if m.is_file() => m.len(), _ => 0 }).sum()
}

fn free(folder: &Path) -> Option<u64> {
    let c = std::ffi::CString::new(folder.to_str()?).ok()?;
    let mut s: libc::statvfs = unsafe { std::mem::zeroed() };
    (unsafe { libc::statvfs(c.as_ptr(), &mut s) } == 0).then(|| s.f_bavail as u64 * s.f_frsize as u64).filter(|&n| n > 0)
}
fn gb(n: u64) -> String { format!("{:.1} GB", n as f64 / 1e9) }

/// Windows does not care how a name is spelled, Android may: what is there keeps its spelling, and
/// a new folder the first one it got.
fn respell(root: &Path, files: &mut [FileMapping]) {
    let mut dirs: HashMap<String, String> = HashMap::new();
    let mut there: HashMap<String, HashMap<String, String>> = HashMap::new();
    let mut real = |dir: &str, name: &str| {
        let has = there.entry(dir.into()).or_insert_with(|| std::fs::read_dir(root.join(dir)).into_iter().flatten().flatten().map(|e| e.file_name().to_string_lossy().into_owned()).map(|n| (n.to_lowercase(), n)).collect());
        let name = has.get(&name.to_lowercase()).map_or(name, |n| n.as_str());
        if dir.is_empty() { name.to_string() } else { format!("{dir}/{name}") }
    };
    for f in files {
        let (dir, name) = f.filename.rsplit_once('/').unwrap_or(("", &f.filename));
        let mut at = String::new();
        let mut low = String::new();
        for part in dir.split('/').filter(|p| !p.is_empty()) {
            low = format!("{low}/{}", part.to_lowercase());
            at = dirs.entry(low.clone()).or_insert_with(|| real(&at, part)).clone();
        }
        f.filename = real(&at, name);
    }
}

// ---- loading

pub fn install(s: &Session, lib: &Library, app: u32, wish: &Wish, task: &dyn Task) -> Res<Installed> {
    task.says(Some("Asking Steam"));
    let g = game(s, lib, app, true)?;
    task.check()?;
    let folder = &wish.folder;
    std::fs::create_dir_all(folder)?;
    let old = record(folder);
    let known = info::languages(&g.info);
    let language = info::language(wish.language.as_deref().unwrap_or(""));
    let language = if known.contains(&language) { language } else { "english".into() };
    let pack = info::pack(&g.depots, &language);
    let extras: HashSet<u32> = wish.extras.iter().filter_map(|e| e.parse().ok()).collect();
    let plan: Vec<Depot> = g.depots.iter().filter(|d| (d.dlc == 0 || extras.contains(&d.dlc)) && (d.language.is_empty() || d.language == pack)).cloned().collect();

    // What lies here already: finished parts and their content.
    let mut have: BTreeMap<u32, u64> = old["have"].as_object().into_iter().flatten().filter_map(|(k, v)| Some((k.parse().ok()?, v.as_str()?.parse().ok()?))).collect();
    let version = info::build(&g.info);
    let refused: Vec<u32> = old["refused"].as_array().into_iter().flatten().filter_map(|n| n.as_u64()).map(|n| n as u32).collect();
    let same = old["version"].as_str() == Some(&version) && plan.iter().all(|d| have.get(&d.id) == Some(&d.manifest) || refused.contains(&d.id)) && have.keys().all(|h| plan.iter().any(|d| d.id == *h));
    // Everything is here and in order, and it is asked for all the same: then it is to be checked.
    let repair = (old["done"] == true && same) || (old["repair"] == true && old["done"] != true);
    if old["done"] == true && same { have.clear(); }

    let total: u64 = plan.iter().map(|d| d.size).sum();
    let need = total.saturating_sub(size_on_disk(folder));
    if let Some(free) = free(folder) { if need > 0 && free < need + SPARE { return Err(says(format!("There is not enough space: {} more are needed, {} are free", gb(need + SPARE), gb(free)))); } }

    let mut note = json!({
        "store": "STEAM", "app": app.to_string(), "title": info::text(&g.info, "common/name"), "version": version, "done": false, "repair": repair,
        "dir": Some(info::text(&g.info, "config/installdir")).filter(|d| !d.is_empty()), "language": language, "pack": if g.depots.iter().any(|d| !d.language.is_empty()) { pack.as_str() } else { "" }, "vac": info::vac(&g.info), "extras": wish.extras,
        "dlc": g.extras.iter().map(|e| json!({ "id": e.id.to_string(), "name": e.name, "files": g.depots.iter().any(|d| d.dlc == e.id), "on": !g.depots.iter().any(|d| d.dlc == e.id) || extras.contains(&e.id) })).collect::<Vec<_>>(),
        "redist": info::redists(&g.info),
    });
    let mut refused: Vec<u32> = vec![];
    let progress = Mutex::new((plan.iter().map(|d| (0u64, d.size)).collect::<Vec<_>>(), Instant::now() - Duration::from_secs(1)));
    let tell = |i: usize, done: u64, total: u64, now: bool| {
        let mut p = progress.lock().unwrap();
        p.0[i] = (done, total);
        if !now && p.1.elapsed() < Duration::from_millis(250) { return; }
        p.1 = Instant::now();
        task.at(p.0.iter().map(|x| x.0).sum(), p.0.iter().map(|x| x.1).sum());
    };
    let save = |note: &mut Value, have: &BTreeMap<u32, u64>, refused: &[u32]| { note["have"] = have.iter().map(|(k, v)| (k.to_string(), json!(v.to_string()))).collect::<Map<_, _>>().into(); note["refused"] = json!(refused); write_record(folder, note) };
    save(&mut note, &have, &refused)?;

    let mut servers = vec![];
    for (i, d) in plan.iter().enumerate() {
        if have.get(&d.id) == Some(&d.manifest) { tell(i, d.size, d.size, true); continue; }
        have.remove(&d.id);
        save(&mut note, &have, &refused)?;
        let mut go = 0;
        let files = loop {
            task.check()?;
            // Where two parts have the same file the later one's counts; when that part is finished already, its file stays.
            let later: HashSet<String> = plan[i + 1..].iter().filter(|l| have.get(&l.id) == Some(&l.manifest)).flat_map(|l| list(folder, l.id).into_keys()).map(|n| n.to_lowercase()).collect();
            match part(s, d, folder, repair, &later, &mut servers, task, &|done, total| tell(i, done, total, false)) {
                Ok(f) => break f,
                Err(Bad::Say(w)) => return Err(w),
                Err(Bad::Again(w)) => {
                    go += 1;
                    if go > 3 { return Err(w); }
                    task.says(Some("Waiting for the connection"));
                    servers.clear();
                    for _ in 0..go * 40 { task.check()?; std::thread::sleep(Duration::from_millis(100)); }
                }
            }
        };
        match files {
            Some(files) => {
                let before = list(folder, d.id);
                have.insert(d.id, d.manifest);
                let others: Vec<u32> = have.keys().copied().filter(|h| *h != d.id).collect();
                clear_old(folder, before, &files, &others);
                write_list(folder, d.id, &files)?;
            }
            // Steam does not give this part to the account; the rest is what it has.
            None => refused.push(d.id),
        }
        save(&mut note, &have, &refused)?;
        let size = progress.lock().unwrap().0[i].1;
        tell(i, size, size, true);
    }
    if plan.iter().all(|d| refused.contains(&d.id)) { return Err(says("Steam does not give this account the files of the game")); }

    // Parts that are not wanted any more (another language, an extra less).
    for p in have.keys().copied().filter(|h| !plan.iter().any(|d| d.id == *h)).collect::<Vec<_>>() {
        have.remove(&p);
        clear_old(folder, list(folder, p), &List::new(), &have.keys().copied().collect::<Vec<_>>());
        let _ = std::fs::remove_file(list_path(folder, p));
    }
    task.says(None);

    // Extras that have no files are there by belonging to the account.
    let has: HashSet<u32> = g.owned.iter().copied().filter(|o| extras.contains(o) || !g.depots.iter().any(|d| d.dlc == *o)).collect();
    let mut programs = info::programs(&g.info, &has);
    for p in &mut programs { if let Some(real) = find(folder, &p.exe) { p.exe = real.strip_prefix(folder).ok().and_then(|r| r.to_str()).unwrap_or(&p.exe).to_string(); } }
    let there: Vec<_> = programs.iter().filter(|p| folder.join(&p.exe).is_file()).cloned().collect();
    let programs: Vec<Value> = there.iter().map(|p| p.write()).collect();
    note["depots"] = plan.iter().filter(|d| have.contains_key(&d.id)).map(|d| json!({ "id": d.id, "manifest": d.manifest.to_string(), "size": d.size, "app": d.app, "dlc": d.dlc })).collect();
    let mut from: Vec<u32> = plan.iter().filter(|d| d.from > 0 && have.contains_key(&d.id)).map(|d| d.app).collect();
    from.dedup();
    note["sources"] = lib.infos(s, &from, false).unwrap_or_default().iter().map(|(id, i)| json!({ "id": id, "name": info::text(i, "common/name"), "build": info::build(i) })).collect();
    // For a start without the net; most of the time a game's list never changes.
    if let Ok(a) = stats::achievements_file(s, app) { let _ = std::fs::write(folder.join(LISTS).join(ACHIEVEMENTS), a.to_string()); }
    note["programs"] = json!(programs);
    note["done"] = json!(true);
    note.as_object_mut().map(|n| n.remove("repair"));
    save(&mut note, &have, &refused)?;
    let mut options = Map::new();
    options.insert("language".into(), json!(language));
    options.insert("programs".into(), json!(Value::from(programs).to_string()));
    Ok(Installed { version, exe: there.first().map(|p| p.exe.clone()), arguments: there.first().map(|p| p.arguments.clone()).unwrap_or_default(), options })
}

enum Bad { /// Worth another try.
    Again(Wrong), Say(Wrong) }
impl From<Wrong> for Bad { fn from(w: Wrong) -> Bad { if matches!(w, Wrong::Says(_)) { Bad::Again(w) } else { Bad::Say(w) } } }

type Servers = Vec<cdn::CContentServerDirectoryServerInfo>;

/// The list of files of one part, and the key to its pieces. None = Steam does not give it to this account.
fn files(s: &Session, d: &Depot, servers: &mut Servers, task: &dyn Task) -> Result<Option<(ContentManifest, Vec<u8>)>, Bad> {
    if servers.is_empty() {
        let cell_id = s.kept("cell").as_u64().unwrap_or(0) as u32;
        let a = s.service("ContentServerDirectory.GetServersForSteamPipe#1", cdn::CContentServerDirectoryGetServersForSteamPipeRequest { cell_id, ..Default::default() }.serialize())?;
        *servers = cdn::CContentServerDirectoryGetServersForSteamPipeResponse::deserialize(&a).map(|a| a.servers).unwrap_or_default().into_iter().filter(|x| !x.steam_china_only && !x.host.is_empty()).collect();
        if servers.is_empty() { return Err(Bad::Again(says("Steam names no servers to load from"))); }
        if let Some(p) = super::places::wanted(s) { servers.sort_by_key(|x| !super::places::stands_at(&x.host, &p)); }
    }
    let a = s.ask(EMsg::CLIENT_GET_DEPOT_DECRYPTION_KEY, 0, keys::CMsgClientGetDepotDecryptionKey { depot_id: d.id, app_id: d.app }.serialize())?;
    let key = match keys::CMsgClientGetDepotDecryptionKeyResponse::deserialize(&a) { Some(k) if k.eresult == 1 && k.depot_encryption_key.len() == 32 => k.depot_encryption_key, _ => return Ok(None) };
    // The code for the list of files is only good for some minutes.
    let ask = cdn::CContentServerDirectoryGetManifestRequestCodeRequest { app_id: d.app, depot_id: d.id, manifest_id: d.manifest, ..Default::default() };
    let (r, a) = s.service_said("ContentServerDirectory.GetManifestRequestCode#1", true, ask.serialize())?;
    if r != 1 { return Ok(None); }
    let code = cdn::CContentServerDirectoryGetManifestRequestCodeResponse::deserialize(&a).map_or(0, |a| a.manifest_request_code);
    let web = CdnClient::new("");
    let mut raw = vec![];
    for go in 0..5 {
        task.check()?;
        if go > 0 { std::thread::sleep(Duration::from_millis(300 << (go - 1))); }
        raw = web.fetch_manifest(&servers[go % servers.len()], d.id, d.manifest, code, "", CdnClient::default_timeout()).raw_manifest;
        if !raw.is_empty() { break; }
    }
    if raw.is_empty() { return Err(Bad::Again(says("Steam's servers do not give the list of files"))); }
    let mut m = ContentManifest::parse(&raw).ok_or_else(|| Bad::Say(says("Steam gave a list of files we do not understand")))?;
    if !m.decrypt_filenames(&key) { return Err(Bad::Say(says("Steam gave a list of files we do not understand"))); }
    m.metadata.depot_id = d.id;
    Ok(Some((m, key)))
}

/// Loads what is missing of `m` into `folder`.
fn write(m: &ContentManifest, key: &[u8], folder: &Path, servers: &Servers, task: &dyn Task, progress: &(dyn Fn(u64, u64, bool) + Sync)) -> Result<(), Bad> {
    let cores = std::thread::available_parallelism().map_or(4, |n| n.get() as u32);
    let done = depot_writer::write_depot_sequential(m, key, &CdnClient::new(""), servers, folder.to_str().unwrap_or_default(), DepotWriteOptions { max_workers: AT_ONCE, max_process_workers: (cores / 2).clamp(2, 6), cancel: Some(task.stop()), on_progress: Some(progress), ..Default::default() });
    task.check()?;
    if done.ok() { return Ok(()); }
    let e = done.error;
    Err(if e.contains("free space") || e.contains("os error 28") { Bad::Say(says("There is not enough space")) }
        else if e.contains("os error 13") || e.contains("os error 30") { Bad::Say(says("The folder cannot be written")) }
        else { Bad::Again(says("The download broke off")) })
}

/// One part of an installation.
fn part(s: &Session, d: &Depot, folder: &Path, repair: bool, later: &HashSet<String>, servers: &mut Servers, task: &dyn Task, at: &(dyn Fn(u64, u64) + Sync)) -> Result<Option<List>, Bad> {
    let Some((mut m, key)) = files(s, d, servers, task)? else { return Ok(None) };
    if m.files.iter().any(|f| inside(folder, &f.filename).is_err() || own(&f.filename) || !f.linktarget.is_empty() && inside(folder, &f.linktarget).is_err()) { return Err(Bad::Say(says("The store named a wrong file"))); }
    respell(folder, &mut m.files);
    let all = listed(&m.files);
    let total: u64 = m.files.iter().map(|f| f.size).sum();
    // An update leaves files alone that are the same in both lists.
    let before = if repair { List::new() } else { list(folder, d.id) };
    if !later.is_empty() { m.files.retain(|f| f.flags & DEPOT_FILE_FLAG_DIRECTORY != 0 || !later.contains(&f.filename.to_lowercase())); }
    m.files.retain(|f| f.sha_content.is_empty() || f.size == 0 || before.get(&f.filename) != all.get(&f.filename) || std::fs::metadata(folder.join(&f.filename)).map_or(true, |x| x.len() != f.size));
    let kept = total - m.files.iter().map(|f| f.size).sum::<u64>();
    let checking = Mutex::new(None);
    let progress = |done: u64, _: u64, check: bool| {
        let mut c = checking.lock().unwrap();
        if *c != Some(check) { *c = Some(check); task.says(check.then_some("Checking files")); }
        drop(c);
        at(kept + done, total);
    };
    if m.files.is_empty() { return Ok(Some(all)); }
    write(&m, &key, folder, servers, task, &progress)?;
    Ok(Some(all))
}

/// One single file of an app the account has (a program's library, say), written to `to`.
pub fn file(s: &Session, lib: &Library, app: u32, name: &str, to: &Path, task: &dyn Task) -> Res<()> {
    let has = library::ids(&lib.licensed(s)?);
    if !has.contains(&app) { return Err(says("You do not own this")); }
    let mut depots = info::depots(app, lib.info(s, app, true)?.as_ref());
    depots.retain(|d| (d.dlc == 0 || has.contains(&d.dlc)) && matches!(d.language.as_str(), "" | "english"));
    lib.follow(s, &mut depots)?;
    let dir = to.parent().ok_or_else(|| says("The folder cannot be written"))?;
    std::fs::create_dir_all(dir)?;
    let next = format!("{}.dgnew", to.file_name().and_then(|n| n.to_str()).unwrap_or("file"));
    let mut servers = vec![];
    // The later part wins, as in an installation.
    for d in depots.iter().rev() {
        let get = |servers: &mut Servers| -> Result<bool, Bad> {
            let Some((mut m, key)) = files(s, d, servers, task)? else { return Ok(false) };
            m.files.retain(|f| f.flags & DEPOT_FILE_FLAG_DIRECTORY == 0 && f.linktarget.is_empty() && f.filename.rsplit('/').next().is_some_and(|n| n.eq_ignore_ascii_case(name)));
            m.files.truncate(1);
            let Some(f) = m.files.first_mut() else { return Ok(false) };
            f.filename = next.clone();
            let r = write(&m, &key, dir, servers, task, &|done, total, _| task.at(done, total));
            if r.is_err() { let _ = std::fs::remove_file(dir.join(&next)); }
            r.map(|_| true)
        };
        let got = match get(&mut servers) { Err(Bad::Again(_)) => { task.check()?; servers.clear(); get(&mut servers) } r => r };
        match got { Ok(true) => return Ok(std::fs::rename(dir.join(&next), to)?), Ok(false) => {} Err(Bad::Again(w) | Bad::Say(w)) => return Err(w) }
    }
    Err(says("Steam does not have this file"))
}

/// Our own notes; no part of a game may overwrite them.
fn own(name: &str) -> bool { let n = name.to_lowercase(); n == RECORD || n.starts_with(&format!("{LISTS}/")) || n == LISTS }

#[cfg(test)]
mod tests {
    use super::*;
    use crate::shop::testing::folder;

    #[test]
    fn only_listed_files_go_and_never_through_links() {
        let d = folder("steam-clear");
        let out = folder("steam-outside");
        std::fs::create_dir_all(d.join("a/b")).unwrap();
        for f in ["a/b/old.txt", "a/mine.txt", "top.txt"] { std::fs::write(d.join(f), "x").unwrap(); }
        std::fs::write(out.join("keep.txt"), "x").unwrap();
        std::os::unix::fs::symlink(&out, d.join("link")).unwrap();
        clear(&d, ["a/b/old.txt", "top.txt", "link/keep.txt", "../steam-outside/keep.txt", "a"].map(String::from).into_iter());
        assert!(!d.join("a/b").exists() && !d.join("top.txt").exists());
        assert!(d.join("a/mine.txt").exists() && out.join("keep.txt").exists());
    }

    #[test]
    fn what_another_part_still_has_stays() {
        let d = folder("steam-old");
        for f in ["one.txt", "both.txt"] { std::fs::write(d.join(f), "x").unwrap(); }
        let l = |n: &[&str]| n.iter().map(|n| (n.to_string(), (1, "00".to_string()))).collect::<List>();
        write_list(&d, 7, &l(&["BOTH.txt"])).unwrap();
        clear_old(&d, l(&["one.txt", "both.txt"]), &List::new(), &[7]);
        assert!(!d.join("one.txt").exists() && d.join("both.txt").exists());
        assert_eq!(list(&d, 7), l(&["BOTH.txt"]));
    }

    #[test]
    fn names_keep_their_first_spelling() {
        let d = folder("steam-spell");
        std::fs::create_dir_all(d.join("Bin/Win64")).unwrap();
        std::fs::write(d.join("z"), "").unwrap();
        let mut f: Vec<_> = ["bin/a.dll", "BIN/win64/b.dll", "Data/x", "data/Sub/y", "Z"].iter().map(|n| FileMapping { filename: n.to_string(), ..Default::default() }).collect();
        respell(&d, &mut f);
        assert_eq!(f.iter().map(|f| f.filename.as_str()).collect::<Vec<_>>(), ["Bin/a.dll", "Bin/Win64/b.dll", "Data/x", "Data/Sub/y", "z"]);
    }
}
