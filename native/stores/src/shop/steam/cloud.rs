//! Steam Cloud: which files belong to a game's saves, and moving them both ways. Rules and names
//! as in Bannerlator (SteamCloudSavePaths, SteamCloudSaveManager; the roots are GameNative's
//! `PathType`). Nothing is ever deleted there: uploads are announced with an empty list for that.

use super::info::{self, Rule};
use super::library::Library;
use super::session::{refused, Session};
use crate::cdn_client::unzip_first_entry;
use crate::pb::ccloud as pb;
use crate::shop::{http, says, Cloud, CloudFile, Place, Res, Start};
use sha1::{Digest, Sha1};
use std::collections::{BTreeMap, HashMap};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, UNIX_EPOCH};

pub struct Sky { pub session: Arc<Session>, pub library: Arc<Library>, /// By app: the places of the last look, and Steam's own spelling of each name.
    pub seen: Mutex<HashMap<String, (Vec<Place>, HashMap<String, String>)>> }

/// Some games keep hundreds of megabytes.
const LONG: Duration = Duration::from_secs(900);

/// The one user of the game's Windows.
fn user(start: &Start) -> Option<PathBuf> {
    let mut all: Vec<PathBuf> = std::fs::read_dir(start.drive_c().join("users")).ok()?.flatten().filter(|e| e.file_type().is_ok_and(|t| t.is_dir()) && !["public", "default", "all users"].contains(&e.file_name().to_string_lossy().to_lowercase().as_str())).map(|e| e.path()).collect();
    all.sort_by_key(|p| (!p.join("AppData").is_dir(), p.clone()));
    all.into_iter().next()
}

/// Steam's name of a folder ("%WinMyDocuments%") and where that is; None for other systems.
fn root(name: &str, start: &Start, user: &Path, account: u64) -> Option<(&'static str, PathBuf)> {
    Some(match name.trim_matches('%').to_lowercase().as_str() {
        "gameinstall" => ("%GameInstall%", start.folder.clone()),
        "winprogramdata" => ("%WinProgramData%", start.drive_c().join("ProgramData")),
        "winmydocuments" | "steamclouddocuments" => ("%WinMyDocuments%", user.join("Documents")),
        "winappdatalocal" => ("%WinAppDataLocal%", user.join("AppData/Local")),
        "winappdatalocallow" => ("%WinAppDataLocalLow%", user.join("AppData/LocalLow")),
        "winappdataroaming" | "winappdata" => ("%WinAppDataRoaming%", user.join("AppData/Roaming")),
        "winsavedgames" => ("%WinSavedGames%", user.join("Saved Games")),
        "root" | "winhome" | "windowshome" | "root_mod" => ("%Root%", user.to_path_buf()),
        "steamuserbasestorage" | "steamuserdata" => ("%SteamUserBaseStorage%", remote(start, user, account)),
        _ => return None,
    })
}

/// What the game keeps through Steam itself lies where its Steam looks: Valve's client or Goldberg.
fn remote(start: &Start, user: &Path, account: u64) -> PathBuf {
    if start.options.get("start").and_then(|v| v.as_str()) == Some("lite") { start.drive_c().join(format!("Program Files (x86)/Steam/userdata/{}/{}/remote", account as u32, start.app)) } else { user.join(format!("AppData/Roaming/GSE Saves/{}/remote", start.app)) }
}

/// "%Root%a/b.sav" in its parts; the root may also be a plain first folder ("ROOT_MOD/a").
fn split(name: &str) -> (String, String) {
    let n = name.replace('\\', "/");
    let n = n.trim_start_matches('/');
    if let Some((r, rest)) = n.strip_prefix('%').and_then(|r| r.split_once('%')) { return (r.into(), rest.trim_start_matches('/').into()); }
    if let Some((r, rest)) = n.split_once('/') { if ["gameinstall", "winprogramdata", "winmydocuments", "steamclouddocuments", "winappdatalocal", "winappdatalocallow", "winappdataroaming", "winappdata", "winsavedgames", "root", "winhome", "windowshome", "root_mod", "steamuserbasestorage", "steamuserdata"].contains(&r.to_lowercase().as_str()) { return (r.into(), rest.trim_start_matches('/').into()); } }
    (String::new(), n.into())
}

fn below(base: PathBuf, path: &str) -> PathBuf { path.split('/').filter(|p| !p.is_empty()).fold(base, |b, p| crate::shop::find(&b, p).unwrap_or_else(|| b.join(p))) }

/// The places of a game's saves: Steam's rules, the game's own store, and folders of single files
/// that are in the cloud although no rule names them (any more).
fn places(rules: &[Rule], names: &[String], start: &Start, user: &Path, account: u64) -> Vec<Place> {
    let mut out: Vec<Place> = vec![Place { name: String::new(), folder: remote(start, user, account), patterns: vec![], deep: true }];
    for r in rules {
        let Some((token, base)) = root(&r.root, start, user, account).or_else(|| r.instead.as_ref().and_then(|(i, _)| root(i, start, user, account)).map(|x| ("", x.1))) else { continue };
        let (base, path) = match &r.instead { Some((i, p)) => match root(i, start, user, account) { Some(x) => (x.1, p), None => continue }, None => (base, &r.path) };
        let token = if token.is_empty() { format!("%{}%", r.root) } else { token.into() };
        let name = format!("{token}{}{}", r.path, if r.path.is_empty() { "" } else { "/" });
        let folder = below(base, path);
        if let Some(p) = out.iter_mut().find(|p| p.name == name && p.folder == folder && p.deep == r.deep) { p.patterns.push(r.pattern.clone()); continue; }
        out.push(Place { name, folder, patterns: vec![r.pattern.clone()], deep: r.deep });
    }
    let mut single: BTreeMap<String, Vec<String>> = BTreeMap::new();
    for n in names {
        let (r, rest) = split(n);
        let Some((token, _)) = root(&r, start, user, account) else { continue };
        let n = format!("{token}{rest}");
        if respell(&out, &n).is_some() { continue; }
        let cut = rest.rfind('/').map_or(0, |i| i + 1);
        single.entry(format!("{token}{}", &rest[..cut])).or_default().push(rest[cut..].into());
    }
    for (name, patterns) in single {
        let (r, path) = split(&name);
        if path.split('/').any(|p| p == "..") { continue; }
        if let Some((_, base)) = root(&r, start, user, account) { out.push(Place { name, folder: below(base, &path), patterns, deep: false }); }
    }
    out
}

/// A name in the cloud the way the places spell it; None when it belongs to none of them.
fn respell(places: &[Place], name: &str) -> Option<String> {
    let own = !name.contains('%');
    places.iter().filter(|p| p.name.is_empty() == own).filter_map(|p| {
        let rest = name.get(p.name.len()..).filter(|_| name.is_char_boundary(p.name.len()) && name[..p.name.len()].eq_ignore_ascii_case(&p.name))?;
        let full = format!("{}{rest}", p.name);
        crate::shop::sync::target(std::slice::from_ref(p), &full).map(|_| (p.name.len(), full))
    }).max_by_key(|x| x.0).map(|x| x.1)
}

impl Sky {
    fn app(app: &str) -> Res<u32> { app.parse().map_err(|_| says("This is not a Steam game")) }

    /// All files of the game in the cloud, with Steam's own spelling.
    fn all(&self, app: u32) -> Res<Vec<CloudFile>> {
        let a = self.session.service("Cloud.GetAppFileChangelist#1", pb::CCloudGetAppFileChangelistRequest { appid: app, synced_change_number: 0 }.serialize())?;
        let a = pb::CCloudGetAppFileChangelistResponse::deserialize(&a).ok_or_else(|| says("Steam gave an answer we do not understand"))?;
        Ok(a.files.iter().filter(|f| f.persist_state == 0).map(|f| {
            let before = a.path_prefixes.get(f.path_prefix_index as usize).filter(|_| !a.path_prefixes.is_empty()).map_or("", |s| s.as_str());
            let gap = if before.is_empty() || before.ends_with(['/', '\\', '%']) || f.file_name.is_empty() { "" } else { "/" };
            CloudFile { name: format!("{before}{gap}{}", f.file_name), modified: f.time_stamp as i64 * 1000, bytes: f.raw_file_size as u64 }
        }).collect())
    }

    fn real(&self, app: &str, name: &str) -> String {
        let seen = self.seen.lock().unwrap();
        let Some((_, names)) = seen.get(app) else { return name.into() };
        names.get(name).or_else(|| names.iter().find(|(n, _)| n.eq_ignore_ascii_case(name)).map(|x| x.1)).cloned().unwrap_or_else(|| name.into())
    }
}

impl Cloud for Sky {
    fn places(&self, start: &Start) -> Res<Vec<Place>> {
        let app = Sky::app(&start.app)?;
        let account = self.session.id();
        let Some(rules) = info::cloud(self.library.info(&self.session, app, false)?.as_ref(), account) else { return Ok(vec![]) };
        let Some(user) = user(start) else { return Ok(vec![]) };
        let names: Vec<String> = self.all(app)?.into_iter().map(|f| f.name).collect();
        let places = places(&rules, &names, start, &user, account);
        self.seen.lock().unwrap().insert(start.app.clone(), (places.clone(), HashMap::new()));
        Ok(places)
    }

    fn list(&self, app: &str) -> Res<Vec<CloudFile>> {
        let mut out = vec![];
        let all = self.all(Sky::app(app)?)?;
        let mut seen = self.seen.lock().unwrap();
        let Some((places, names)) = seen.get_mut(app) else { return Ok(all) };
        names.clear();
        for mut f in all {
            let (r, rest) = split(&f.name);
            // The token is the same for all spellings ("winhome" and "Root" are one place).
            let name = if r.is_empty() { rest } else { match canonical(&r) { Some(t) => format!("{t}{rest}"), None => format!("%{r}%{rest}") } };
            let Some(n) = respell(places, &name) else { continue };
            names.insert(n.clone(), std::mem::replace(&mut f.name, n));
            out.push(f);
        }
        Ok(out)
    }

    fn get(&self, app: &str, file: &CloudFile, to: &Path) -> Res<()> {
        let ask = pb::CCloudClientFileDownloadRequest { appid: Sky::app(app)?, filename: self.real(app, &file.name), realm: 1 };
        let a = pb::CCloudClientFileDownloadResponse::deserialize(&self.session.service("Cloud.ClientFileDownload#1", ask.serialize())?).filter(|a| !a.url_host.is_empty() && !a.encrypted).ok_or_else(|| says("Steam does not give a save"))?;
        for go in 0..3 {
            if go > 0 { std::thread::sleep(Duration::from_millis(500 * go)); }
            let mut r = http::client().get(address(&a.url_host, &a.url_path, a.use_https)).header("Accept-Encoding", "identity").timeout(LONG);
            for h in &a.request_headers { if fits(&h.name) { r = r.header(&h.name, &h.value); } }
            let Ok(Ok(b)) = http::send(r) else { continue };
            let Some(b) = b.bytes().ok().and_then(|b| unpack(b.to_vec(), a.raw_file_size as usize)) else { continue };
            if !a.sha_file.is_empty() && Sha1::digest(&b).as_slice() != a.sha_file { continue; }
            return Ok(std::fs::write(to, b)?);
        }
        Err(says("A save did not arrive whole. Try again"))
    }

    fn put(&self, app: &str, files: &[(String, PathBuf)]) -> Res<()> {
        let appid = Sky::app(app)?;
        let s = &self.session;
        let names: Vec<String> = files.iter().map(|f| self.real(app, &f.0)).collect();
        let begin = pb::CCloudBeginAppUploadBatchRequest { appid, machine_name: "DirectGames".into(), files_to_upload: names.clone(), files_to_delete: vec![], client_id: 0, app_build_id: 0 };
        let (r, a) = s.service_said("Cloud.BeginAppUploadBatch#1", false, begin.serialize())?;
        if r != 1 { return Err(refused(r)); }
        let batch = pb::CCloudBeginAppUploadBatchResponse::deserialize(&a).map_or(0, |a| a.batch_id);
        let sent = names.iter().zip(files).try_for_each(|(name, (_, path))| self.send(appid, batch, name, path));
        // Steam hears in any case how it ended; otherwise the batch stays open for other devices.
        let end = s.service_said("Cloud.CompleteAppUploadBatchBlocking#1", true, pb::CCloudCompleteAppUploadBatchRequest { appid, batch_id: batch, batch_eresult: if sent.is_ok() { 1 } else { 2 } }.serialize());
        sent?;
        match end?.0 { 1 => {} r => return Err(refused(r)) }
        let _ = s.tell_service("Cloud.SignalAppExitSyncDone#1", pb::CCloudAppExitSyncDoneNotification { appid, client_id: 0, uploads_completed: true, uploads_required: true }.serialize());
        Ok(())
    }
}

impl Sky {
    fn send(&self, appid: u32, batch: u64, name: &str, path: &Path) -> Res<()> {
        let bytes = std::fs::read(path)?;
        let time = std::fs::metadata(path)?.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs());
        // Steam knows whole seconds; the file here gets the same time, or it would seem to have changed.
        if let Ok(f) = std::fs::File::options().write(true).open(path) { let _ = f.set_modified(UNIX_EPOCH + Duration::from_secs(time)); }
        let sha = Sha1::digest(&bytes).to_vec();
        let size = bytes.len() as u32;
        let ask = pb::CCloudClientBeginFileUploadRequest { appid, file_size: size, raw_file_size: size, file_sha: sha.clone(), time_stamp: time, filename: name.into(), upload_batch_id: batch };
        let (r, a) = self.session.service_said("Cloud.ClientBeginFileUpload#1", false, ask.serialize())?;
        // 29: the cloud has exactly this file.
        if r == 29 { return Ok(()); }
        if r != 1 { return Err(refused(r)); }
        let a = pb::CCloudClientBeginFileUploadResponse::deserialize(&a).unwrap_or_default();
        let nothing = a.block_requests.is_empty();
        let good = !a.encrypt_file && a.block_requests.iter().all(|b| {
            let part = if b.explicit_body_data.is_empty() { match bytes.get(b.block_offset as usize..).and_then(|x| x.get(..b.block_length as usize)) { Some(p) => p.to_vec(), None => return false } } else { b.explicit_body_data.clone() };
            (0..3).any(|go| {
                if go > 0 { std::thread::sleep(Duration::from_millis(500 * go)); }
                let to = address(&b.url_host, &b.url_path, b.use_https);
                let mut r = if b.http_method == 3 { http::client().post(to) } else { http::client().put(to) };
                for h in &b.request_headers { if fits(&h.name) { r = r.header(&h.name, &h.value); } }
                matches!(http::send(r.timeout(LONG).body(part.clone())), Ok(Ok(_)))
            })
        });
        let end = pb::CCloudClientCommitFileUploadRequest { transfer_succeeded: good, appid, file_sha: sha, filename: name.into() };
        let (r, a) = self.session.service_said("Cloud.ClientCommitFileUpload#1", true, end.serialize())?;
        // An empty list of pieces means the cloud has the file already; then there is nothing new to keep.
        let kept = pb::CCloudClientCommitFileUploadResponse::deserialize(&a).is_some_and(|c| c.file_committed);
        if good && r == 1 && (kept || nothing) { Ok(()) } else { Err(says("Steam did not take a save. Try again")) }
    }
}

/// The one spelling of a root's name.
fn canonical(r: &str) -> Option<&'static str> { root(r, &Start::default(), Path::new(""), 0).map(|x| x.0) }

/// Real servers are always asked over https; the plain way stays for a server that names its port.
fn address(host: &str, path: &str, safe: bool) -> String { format!("{}://{host}{}{path}", if safe || !host.contains(':') { "https" } else { "http" }, if path.starts_with('/') { "" } else { "/" }) }
fn fits(header: &str) -> bool { !["host", "content-length", "accept-encoding"].contains(&header.to_lowercase().as_str()) }

/// Files come as they are, zipped, or packed with gzip or zlib.
fn unpack(b: Vec<u8>, size: usize) -> Option<Vec<u8>> {
    if b.len() == size { return Some(b); }
    let read = |mut r: Box<dyn Read + '_>| { let mut o = vec![]; r.read_to_end(&mut o).ok().map(|_| o) };
    [unzip_first_entry(&b), read(Box::new(flate2::read::GzDecoder::new(&b[..]))), read(Box::new(flate2::read::ZlibDecoder::new(&b[..]))), read(Box::new(flate2::read::DeflateDecoder::new(&b[..])))].into_iter().flatten().find(|o| o.len() == size)
}

#[cfg(test)]
mod tests {
    use super::super::info::tests::{vdf, GAME};
    use super::*;
    use crate::shop::testing::folder;
    use serde_json::json;

    #[test]
    fn places_follow_the_rules_and_names_find_them() {
        let d = folder("steam-places");
        for f in ["game", "prefix/drive_c/users/Public", "prefix/drive_c/users/me/AppData", "prefix/drive_c/users/me/Documents/my games"] { std::fs::create_dir_all(d.join(f)).unwrap(); }
        let start = Start { app: "480".into(), folder: d.join("game"), prefix: d.join("prefix"), ..Default::default() };
        let me = user(&start).unwrap();
        assert!(me.ends_with("users/me"));
        let account = 76561197960265728 + 42;
        let rules = info::cloud(&vdf(GAME), account).unwrap();
        let names: Vec<String> = ["%WinMyDocuments%My Games/MadeUp/42/a.sav", "plain.dat", "%GameInstall%cfg/user.cfg", "%MacHome%x/y", "%GameInstall%../../bad"].map(String::from).into();
        let p = places(&rules, &names, &start, &me, account);
        let at = |n: &str| respell(&p, n).and_then(|n| crate::shop::sync::target(&p, &n)).map(|t| t.strip_prefix(&d).unwrap().to_str().unwrap().to_string());
        assert_eq!(at("%winmydocuments%my games/MadeUp/42/deep/A.SAV").unwrap(), "prefix/drive_c/users/me/Documents/my games/MadeUp/42/deep/A.SAV");
        assert_eq!(at("%WinMyDocuments%My Games/MadeUp/42/a.txt"), None);
        assert_eq!(at("%GameInstall%save/slot1.dat").unwrap(), "game/save/slot1.dat");
        assert_eq!(at("%GameInstall%cfg/user.cfg").unwrap(), "game/cfg/user.cfg");
        assert_eq!(at("%GameInstall%cfg/other.cfg"), None);
        assert_eq!(at("plain.dat").unwrap(), "prefix/drive_c/users/me/AppData/Roaming/GSE Saves/480/remote/plain.dat");
        assert_eq!(at("%WinAppDataLocal%Old/x").unwrap(), "prefix/drive_c/users/me/AppData/Roaming/New/Old/x");
        assert_eq!((at("%MacHome%x/y"), at("%GameInstall%../../bad")), (None, None));
        let mut lite = start.clone();
        lite.options.insert("start".into(), json!("lite"));
        assert!(remote(&lite, &me, account).ends_with("Steam/userdata/42/480/remote"));
    }

    #[test]
    fn names_with_a_root_are_taken_apart() {
        assert_eq!(split("%GameInstall%hl2/save/x.sav"), ("GameInstall".into(), "hl2/save/x.sav".into()));
        assert_eq!(split("ROOT_MOD/cfg/a.cfg"), ("ROOT_MOD".into(), "cfg/a.cfg".into()));
        assert_eq!(split("cfg\\a.cfg"), (String::new(), "cfg/a.cfg".into()));
        assert_eq!(canonical("ROOT_MOD"), Some("%Root%"));
    }

    #[test]
    fn packed_saves_open() {
        use std::io::Write;
        let mut z = flate2::write::GzEncoder::new(vec![], flate2::Compression::fast());
        z.write_all(b"hello hello hello").unwrap();
        assert_eq!(unpack(z.finish().unwrap(), 17).unwrap(), b"hello hello hello");
        assert_eq!(unpack(b"as is".to_vec(), 5).unwrap(), b"as is");
        assert_eq!(unpack(b"broken".to_vec(), 50), None);
    }
}
