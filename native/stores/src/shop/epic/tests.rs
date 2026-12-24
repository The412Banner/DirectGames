//! The whole way against a small web server on this machine, with made-up accounts and games.

use super::*;
use crate::shop::testing::{folder, Box as Kept, Quiet};
use crate::shop::call;
use crate::store_dl::epic::chunk::test_support::{build_chunk_body, sha1_of};
use crate::store_dl::epic::manifest::{write_manifest, ChunkInfo, ChunkPart, FileInfo, Manifest};
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::path::Path;
use std::sync::atomic::Ordering;

type Pages = HashMap<String, (u16, Vec<u8>)>;

/// Pages by "METHOD /path" (without the question), and what was asked for. PUT makes a page.
#[derive(Default)]
struct Web { pages: Mutex<Pages>, asked: Mutex<Vec<(String, String)>>, stop_at: Mutex<Option<(usize, Arc<Quiet>)>>, /// When the plain files in the cloud were put there.
    plain: Mutex<String> }

impl Web {
    fn open() -> (Arc<Web>, String) {
        let (web, l) = (Arc::new(Web::default()), TcpListener::bind("127.0.0.1:0").unwrap());
        let at = format!("http://{}", l.local_addr().unwrap());
        let w = web.clone();
        std::thread::spawn(move || for s in l.incoming().flatten() { let w = w.clone(); std::thread::spawn(move || w.serve(s)); });
        (web, at)
    }
    fn serve(&self, mut s: std::net::TcpStream) {
        let mut r = BufReader::new(s.try_clone().unwrap());
        let mut first = String::new();
        r.read_line(&mut first).unwrap();
        let (mut length, mut token) = (0, String::new());
        loop {
            let mut h = String::new();
            r.read_line(&mut h).unwrap();
            let low = h.to_lowercase();
            if let Some(n) = low.strip_prefix("content-length:") { length = n.trim().parse().unwrap(); }
            if low.starts_with("authorization:") { token = h[14..].trim().to_string(); }
            if h.trim().is_empty() { break; }
        }
        let mut body = vec![0; length];
        r.read_exact(&mut body).unwrap();
        let mut words = first.split(' ');
        let (method, path) = (words.next().unwrap(), words.next().unwrap());
        let key = format!("{method} {}", path.split('?').next().unwrap());
        let count = { let mut a = self.asked.lock().unwrap(); a.push((format!("{method} {path}"), format!("{token}\n{}", String::from_utf8_lossy(&body)))); a.iter().filter(|a| a.0.ends_with(".chunk")).count() };
        if let Some((n, t)) = &*self.stop_at.lock().unwrap() { if count >= *n { t.0.store(true, Ordering::Relaxed); } }
        if method == "PUT" { self.pages.lock().unwrap().insert(format!("GET {}", path.split('?').next().unwrap()), (200, body.clone())); }
        let (code, answer) = if method == "PUT" { (200, vec![]) } else if method == "POST" && path.contains("/savesync/") {
            // The clerk of the cloud: an address for every name.
            let names = crate::shop::strings(&serde_json::from_slice::<Value>(&body).unwrap()["files"]);
            let host = format!("http://{}", s.local_addr().unwrap());
            (200, json!({ "files": names.into_iter().map(|n| { let to = json!({ "writeLink": format!("{host}/sky/{n}") }); (n, to) }).collect::<serde_json::Map<_, _>>() }).to_string().into_bytes())
        } else if path.contains("/savesync/") {
            // The cloud as it is now: everything that was put.
            let host = format!("http://{}", s.local_addr().unwrap());
            let files: serde_json::Map<String, Value> = self.pages.lock().unwrap().keys().filter_map(|k| k.strip_prefix("GET /sky/"))
                .map(|n| (format!("savesync/me/Bird/{n}"), json!({ "readLink": format!("{host}/sky/{n}"), "lastModified": self.plain.lock().unwrap().as_str() }))).collect();
            (200, json!({ "files": files }).to_string().into_bytes())
        } else { self.pages.lock().unwrap().get(&key).cloned().unwrap_or((404, b"nothing".to_vec())) };
        let _ = write!(s, "HTTP/1.1 {code} X\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", answer.len());
        let _ = s.write_all(&answer);
    }
    fn page(&self, key: &str, code: u16, v: impl Into<Vec<u8>>) { self.pages.lock().unwrap().insert(key.into(), (code, v.into())); }
    fn json(&self, key: &str, v: Value) { self.page(key, 200, v.to_string()); }
    /// What was asked for since last time and has `part` in its address.
    fn asked(&self, part: &str) -> Vec<(String, String)> { let mut a = self.asked.lock().unwrap(); let out = a.iter().filter(|a| a.0.contains(part)).cloned().collect(); a.clear(); out }
}

const HOME: &str = "account-public-service-prod03.ol.epicgames.com/account/api/oauth";
const SHELF: &str = "launcher-public-service-prod06.ol.epicgames.com/launcher/api/public/assets/v2/platform/Windows/namespace";

fn shop(at: &str) -> (Epic, Arc<Kept>) {
    let v = Arc::new(Kept::default());
    v.write(&json!({ "access": "old", "refresh": "long", "id": "me", "name": "A \"Player\"", "until": now() + 3_600_000 }));
    (Epic { base: Some(at.into()), ..Epic::new(v.clone()) }, v)
}

/// A game being made: each file's contents are cut into chunks of 1000, shared where they are the same.
#[derive(Default)]
struct Studio { chunks: HashMap<Vec<u8>, u32> }
impl Studio {
    fn publish(&mut self, web: &Web, at: &str, app: &str, version: &str, files: &[(&str, &[&str], Vec<u8>)]) {
        let mut m = Manifest { app: app.into(), version: version.into(), launch_exe: "Bin/bird.exe".into(), launch_command: "-PCStore=EGS".into(), chunk_dir: "ChunksV4".into(), ..Default::default() };
        for (name, tags, data) in files {
            let mut f = FileInfo { filename: name.to_string(), install_tags: tags.iter().map(|t| t.to_string()).collect(), sha1: Some(sha1_of(data)), ..Default::default() };
            for piece in data.chunks(1000) {
                let next = self.chunks.len() as u32 + 1;
                let guid = [*self.chunks.entry(piece.to_vec()).or_insert(next), 0, 0, 1];
                f.parts.push(ChunkPart { guid, offset: 0, size: piece.len() as i32 });
                if m.unique_chunks.iter().any(|c| c.guid == guid) { continue; }
                let body = build_chunk_body(piece, true, 0, None);
                let c = ChunkInfo { guid, hash: 1, sha1: Some(sha1_of(piece)), group_num: 3, window_size: piece.len() as i32, file_size: body.len() as i64, secret: [0; 4] };
                web.page(&format!("GET /cdn/Builds/{app}/{}", c.path("ChunksV4")), 200, body);
                m.unique_chunks.push(c);
            }
            m.files.push(f);
        }
        let list = write_manifest(&m, &[]);
        web.json(&format!("GET /{SHELF}/n/catalogItem/c-{app}/app/{app}/label/Live"), json!({ "elements": [{
            "buildVersion": version, "hash": sha1_of(&list).iter().map(|b| format!("{b:02x}")).collect::<String>(), "sidecar": { "config": "{\"deploymentId\":\"dep\"}" },
            "manifests": [{ "uri": "https://cloudflare.epicgamescdn.com/Builds/x.manifest" }, { "uri": format!("{at}/none/Builds/{app}/v.manifest") }, { "uri": format!("{at}/cdn/Builds/{app}/v.manifest"), "queryParams": [{ "name": "sig", "value": "1" }] }]
        }] }));
        web.page(&format!("GET /cdn/Builds/{app}/v.manifest"), 200, list);
    }
}

/// Contents that differ everywhere.
fn bytes(seed: u32, n: usize) -> Vec<u8> { let mut x = seed.wrapping_mul(2_654_435_761) | 1; (0..n).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x as u8 }).collect() }

fn bird() -> Owned {
    Owned { app: "Bird".into(), title: "Bird".into(), data: json!({ "ns": "n", "id": "c-Bird", "saves": "{AppData}/Bird", "saves_out": ".log", "args": "-extra", "dlc": [["Hat", "n", "c-Hat", "A Hat"], ["Song", "n", "c-Song", "A Song"]] }), ..Default::default() }
}

fn all(dir: &Path) -> Vec<String> {
    fn walk(d: &Path, root: &Path, out: &mut Vec<String>) { for e in fs::read_dir(d).unwrap().flatten() { if e.path().is_dir() { walk(&e.path(), root, out) } else { out.push(e.path().strip_prefix(root).unwrap().to_string_lossy().into()) } } }
    let mut out = vec![];
    walk(dir, dir, &mut out);
    out.sort();
    out
}

#[test]
fn signing_in_and_staying_so() {
    let (web, at) = Web::open();
    let (epic, vault) = shop(&at);
    vault.write(&Value::Null);
    assert_eq!(epic.account(), None);
    assert_eq!(epic.owned().unwrap_err(), Wrong::SignedOut);
    let SignIn::Web { url, agent: Some(_), reads: true } = epic.sign_in() else { panic!() };
    assert!(url.contains("redirectUrl=https%3A%2F%2Fwww.epicgames.com%2Fid%2Fapi%2Fredirect%3FclientId%3D34a02cf8f4414e29b15921876da36f9a%26responseType%3Dcode"));

    let token = |access: &str| json!({ "access_token": access, "refresh_token": "long2", "account_id": "me", "displayName": "Player", "expires_in": 7200 });
    web.json(&format!("POST /{HOME}/token"), token("one"));
    let end = "https://www.epicgames.com/id/api/redirect?clientId=x&responseType=code";
    assert!(!epic.signed("https://www.epicgames.com/id/login", Some("{\"authorizationCode\":\"abc\"}")).unwrap(), "only Epic's last page counts");
    assert!(!epic.signed(end, None).unwrap(), "the page is not there yet");
    assert!(epic.signed(end, Some("{\"authorizationCode\":null}")).is_err());
    assert!(epic.signed(end, Some("{\"redirectUrl\":\"https://localhost/x?code=abc12\",\"authorizationCode\":\"abc12\",\"sid\":null}")).unwrap());
    assert!(epic.signed("https://localhost/launcher/authorized?code=abc12", None).unwrap(), "the same code again");
    let asked = web.asked("/token");
    assert_eq!(asked.len(), 1);
    assert!(asked[0].1.contains("Basic ") && asked[0].1.contains("grant_type=authorization_code&code=abc12&token_type=eg1"));
    assert_eq!(epic.account().as_deref(), Some("Player"));

    // Shortly before its end the token is renewed; and when Epic refuses it earlier.
    let mut v = vault.read();
    v["until"] = json!(now() + 1000);
    vault.write(&v);
    web.json(&format!("POST /{HOME}/token"), token("two"));
    web.json(&format!("GET /{HOME}/exchange"), json!({ "code": "x" }));
    assert_eq!(epic.token(None).unwrap(), ("two".into(), "me".into()));
    assert!(web.asked("/token")[0].1.contains("grant_type=refresh_token&refresh_token=long2"));
    web.page(&format!("GET /{HOME}/exchange"), 401, "{}");
    web.json(&format!("POST /{HOME}/token"), token("three"));
    assert_eq!(epic.json(|c, _| c.get(epic.url(&format!("{ACCOUNT}/exchange")))).unwrap_err(), Wrong::SignedOut);
    assert_eq!(web.asked("/exchange").iter().map(|a| a.1.trim()).collect::<Vec<_>>(), ["Bearer two", "Bearer three"]);
    // No connection is not the same as signed out; a refused renewal is.
    v["until"] = json!(now() - 1000);
    vault.write(&v);
    web.page(&format!("POST /{HOME}/token"), 503, "");
    assert!(matches!(epic.token(None), Err(Wrong::Says(_))));
    assert!(epic.account().is_some());
    web.page(&format!("POST /{HOME}/token"), 400, "{\"errorCode\":\"invalid_refresh_token\"}");
    assert_eq!(epic.token(None), Err(Wrong::SignedOut));
    assert_eq!(epic.account(), None);
}

#[test]
fn the_library_over_the_net() {
    let (web, at) = Web::open();
    let (epic, _) = shop(&at);
    web.json("GET /library-service.live.use1a.on.epicgames.com/library/api/public/items", json!({ "records": [{ "appName": "Bird", "namespace": "n", "catalogItemId": "c" }, { "appName": "Lost", "namespace": "gone", "catalogItemId": "d", "sandboxName": "Lost Game" }] }));
    web.json("GET /catalog-public-service-prod06.ol.epicgames.com/catalog/api/shared/namespace/n/bulk/items", json!({ "c": { "title": "The Bird" } }));
    let all = call(&epic, "owned", &Value::Null, &Quiet::default()).unwrap();
    assert_eq!((all[0]["title"].as_str(), all[1]["title"].as_str(), all.as_array().unwrap().len()), (Some("Lost Game"), Some("The Bird"), 2));
}

#[test]
fn a_game_is_installed_stopped_updated_and_repaired() {
    let (web, at) = Web::open();
    let (epic, _) = shop(&at);
    let mut studio = Studio::default();
    let dir = folder("epic-install");
    let game = bird();
    let (exe, pak, same) = (bytes(1, 2500), bytes(2, 90_000), bytes(3, 7000));
    studio.publish(&web, &at, "Bird", "1", &[("Bin\\Bird.exe", &[], exe.clone()), ("Data/big.pak", &[], pak.clone()), ("Data/same.pak", &[], same.clone()), ("Data/old/gone.txt", &[], b"old".to_vec()), ("Data/empty", &[], vec![]), ("Data/de.pak", &["German"], bytes(4, 3000)), ("Data/en.pak", &["en-US"], bytes(5, 2000)), ("Data/hd.pak", &["hd_pack"], bytes(6, 5000))]);
    studio.publish(&web, &at, "Hat", "1", &[("Data/hat.pak", &[], bytes(7, 1500))]);

    // The offer.
    let o = epic.offer(&game, Some("de-AT")).unwrap();
    let base = 2500 + 90_000 + 7000 + 3;
    assert_eq!((o.version.as_str(), o.bytes), ("1", base + 3000));
    assert_eq!(o.languages.iter().map(|l| (l.id.as_str(), l.bytes, l.on)).collect::<Vec<_>>(), [("en", 2000, false), ("de", 3000, true)]);
    assert_eq!(o.extras.iter().map(|l| (l.id.as_str(), l.name.as_str(), l.bytes)).collect::<Vec<_>>(), [("tag:hd_pack", "hd pack", 5000), ("dlc:Hat", "A Hat", 1500)], "the song has no files");
    assert_eq!(epic.newest(&game).unwrap().as_deref(), Some("1"));

    // Stopped on the way.
    let wish = Wish { folder: dir.clone(), language: Some("de".into()), extras: vec!["dlc:Hat".into()] };
    let stopped = Arc::new(Quiet::default());
    *web.stop_at.lock().unwrap() = Some((40, stopped.clone()));
    web.asked("");
    assert_eq!(epic.install(&game, &wish, &*stopped).unwrap_err(), Wrong::Stopped);
    let first = web.asked(".chunk").len();
    *web.stop_at.lock().unwrap() = None;
    assert!(dir.join("Bin/Bird.exe").exists() && dir.join("Data/big.pak.dgnew").exists() && !dir.join("Data/big.pak").exists(), "{:?}", all(&dir));
    // And on again: only what is missing is loaded.
    let task = Quiet::default();
    let i = epic.install(&game, &wish, &task).unwrap();
    let second = web.asked(".chunk").len();
    let chunks = 3 + 90 + 7 + 1 + 3 + 2;
    assert!(second < chunks && first + second < chunks + 40, "{first} + {second} of {chunks}");
    assert_eq!((i.version.as_str(), i.exe.as_deref(), i.arguments.as_str()), ("1", Some("Bin/Bird.exe"), "-PCStore=EGS"));
    assert_eq!(all(&dir), [".directgames.json", "Bin/Bird.exe", "Data/big.pak", "Data/de.pak", "Data/empty", "Data/hat.pak", "Data/old/gone.txt", "Data/same.pak"]);
    assert_eq!(fs::read(dir.join("Data/big.pak")).unwrap(), pak);
    assert_eq!(*task.1.lock().unwrap(), (base + 3000 + 1500, base + 3000 + 1500));

    // A new version: one file has something put in near its beginning, one is gone, one is new.
    fs::write(dir.join("Data/old/mine.txt"), "the player's").unwrap();
    let mut pak2 = pak[..5000].to_vec();
    pak2.extend(bytes(8, 2000));
    pak2.extend(&pak[5000..]);
    studio.publish(&web, &at, "Bird", "2", &[("bin/bird.exe", &[], exe.clone()), ("Data/big.pak", &[], pak2.clone()), ("Data/same.pak", &[], same.clone()), ("Data/new.pak", &[], bytes(9, 900)), ("Data/de.pak", &["German"], bytes(4, 3000))]);
    assert_eq!(epic.newest(&game).unwrap().as_deref(), Some("2"));
    web.asked("");
    let no_hat = Wish { extras: vec![], language: None, ..wish.clone() };
    assert_eq!(epic.install(&game, &no_hat, &Quiet::default()).unwrap().version, "2");
    assert_eq!(web.asked(".chunk").len(), 3, "two new chunks and the new file");
    assert_eq!(all(&dir), [".directgames.json", "Bin/Bird.exe", "Data/big.pak", "Data/de.pak", "Data/new.pak", "Data/old/mine.txt", "Data/same.pak"]);
    assert_eq!(fs::read(dir.join("Data/big.pak")).unwrap(), pak2);

    // Asked for once more, everything is looked at: a changed file (of the same age and size) and a missing one.
    let when = fs::metadata(dir.join("Data/same.pak")).unwrap().modified().unwrap();
    let mut broken = same.clone();
    broken[4321] ^= 1;
    fs::write(dir.join("Data/same.pak"), &broken).unwrap();
    fs::File::options().write(true).open(dir.join("Data/same.pak")).unwrap().set_modified(when).unwrap();
    fs::remove_file(dir.join("Data/new.pak")).unwrap();
    web.asked("");
    epic.install(&game, &no_hat, &Quiet::default()).unwrap();
    assert_eq!(web.asked(".chunk").len(), 2, "one damaged chunk and the missing file");
    assert_eq!(fs::read(dir.join("Data/same.pak")).unwrap(), same);
    assert_eq!(all(&dir).len(), 7);

    // Two damaged files, and the repair is stopped at the first: the second is still found.
    for f in ["Data/big.pak", "Data/same.pak"] {
        let when = fs::metadata(dir.join(f)).unwrap().modified().unwrap() - Duration::from_secs(9);
        let mut b = fs::read(dir.join(f)).unwrap();
        b.iter_mut().take(6000).for_each(|b| *b ^= 1);
        fs::write(dir.join(f), b).unwrap();
        fs::File::options().write(true).open(dir.join(f)).unwrap().set_modified(when).unwrap();
    }
    let stopped = Arc::new(Quiet::default());
    web.asked("");
    *web.stop_at.lock().unwrap() = Some((1, stopped.clone()));
    assert_eq!(epic.install(&game, &no_hat, &*stopped).unwrap_err(), Wrong::Stopped);
    *web.stop_at.lock().unwrap() = None;
    epic.install(&game, &no_hat, &Quiet::default()).unwrap();
    assert_eq!((fs::read(dir.join("Data/big.pak")).unwrap(), fs::read(dir.join("Data/same.pak")).unwrap()), (pak2.clone(), same.clone()));

    // An update that is stopped, then overtaken by a third version: what only the second had goes too.
    studio.publish(&web, &at, "Bird", "3", &[("Bin/Bird.exe", &[], exe.clone()), ("Data/only3.pak", &[], bytes(10, 1500)), ("Data/big.pak", &[], bytes(11, 60_000))]);
    let stopped = Arc::new(Quiet::default());
    web.asked("");
    *web.stop_at.lock().unwrap() = Some((30, stopped.clone()));
    assert_eq!(epic.install(&game, &no_hat, &*stopped).unwrap_err(), Wrong::Stopped);
    *web.stop_at.lock().unwrap() = None;
    assert!(dir.join("Data/only3.pak").exists() && dir.join("Data/same.pak").exists());
    studio.publish(&web, &at, "Bird", "4", &[("Bin/Bird.exe", &[], exe.clone()), ("Data/big.pak", &[], pak2.clone())]);
    hold(&epic.builds).clear();
    web.asked("");
    assert_eq!(epic.install(&game, &no_hat, &Quiet::default()).unwrap().version, "4");
    assert_eq!(web.asked(".chunk").len(), 0, "the old file was still there and right");
    assert_eq!(all(&dir), [".directgames.json", "Bin/Bird.exe", "Data/big.pak", "Data/old/mine.txt"]);
}

#[test]
fn a_server_that_refuses_is_left_out() {
    let (web, at) = Web::open();
    let (epic, _) = shop(&at);
    Studio::default().publish(&web, &at, "Bird", "1", &[("big", &[], bytes(1, 60_000))]);
    // It has the list, but none of the chunks.
    let list = web.pages.lock().unwrap()["GET /cdn/Builds/Bird/v.manifest"].1.clone();
    web.page("GET /none/Builds/Bird/v.manifest", 200, list);
    let dir = folder("epic-refused");
    epic.install(&bird(), &Wish { folder: dir.clone(), ..Default::default() }, &Quiet::default()).unwrap();
    assert_eq!(fs::read(dir.join("big")).unwrap(), bytes(1, 60_000));
}

#[test]
fn an_installation_never_leaves_its_folder() {
    let (web, at) = Web::open();
    let (epic, _) = shop(&at);
    let dir = folder("epic-links");
    let (game, kept) = (dir.join("game"), dir.join("kept"));
    for d in [&game, &kept] { fs::create_dir_all(d).unwrap(); }
    fs::write(kept.join("a"), "mine").unwrap();
    std::os::unix::fs::symlink(&kept, game.join("Data")).unwrap();
    let wish = Wish { folder: game.clone(), ..Default::default() };
    let mut studio = Studio::default();
    studio.publish(&web, &at, "Bird", "1", &[("Data/a", &[], b"theirs".to_vec())]);
    assert!(epic.install(&bird(), &wish, &Quiet::default()).unwrap_err().to_string().contains("link"));
    hold(&epic.builds).clear();
    studio.publish(&web, &at, "Bird", "1", &[("../kept/a", &[], b"theirs".to_vec())]);
    assert!(epic.install(&bird(), &wish, &Quiet::default()).is_err());
    assert_eq!(fs::read(kept.join("a")).unwrap(), b"mine");
    // A link where a file belongs is replaced, not followed.
    fs::remove_file(game.join("Data")).unwrap();
    std::os::unix::fs::symlink(kept.join("a"), game.join("b")).unwrap();
    hold(&epic.builds).clear();
    studio.publish(&web, &at, "Bird", "1", &[("b", &[], b"theirs".to_vec())]);
    epic.install(&bird(), &wish, &Quiet::default()).unwrap();
    assert_eq!((fs::read(kept.join("a")).unwrap(), fs::read(game.join("b")).unwrap()), (b"mine".to_vec(), b"theirs".to_vec()));
}

#[test]
fn a_start_is_introduced_or_goes_without() {
    let (web, at) = Web::open();
    let (epic, _) = shop(&at);
    let dir = folder("epic-start");
    let mut studio = Studio::default();
    studio.publish(&web, &at, "Bird", "1", &[("Bin/Bird.exe", &[], vec![1; 10]), ("de", &["de"], vec![2])]);
    let mut game = bird();
    game.data["ovt"] = json!(true);
    epic.install(&game, &Wish { folder: dir.join("game"), language: Some("de-DE".into()), extras: vec![] }, &Quiet::default()).unwrap();
    web.json(&format!("GET /{HOME}/exchange"), json!({ "code": "once" }));
    let proof = "POST /ecommerceintegration-public-service-ecomprod02.ol.epicgames.com/ecommerceintegration/api/public/platforms/EPIC/identities/me/ownershipToken";
    web.page(proof, 200, "signed");
    let go = |options: Value| call(&epic, "prepare", &json!({ "app": "Bird", "folder": dir.join("game"), "exe": dir.join("game/Bin/Bird.exe"), "prefix": dir.join("w"), "language": "en-US", "options": options, "arguments": ["-PCStore=EGS", "-mine"] }), &Quiet::default()).unwrap();
    let s = go(json!({}));
    let ticket = dir.join("w/drive_c/users/Public/Documents/EpicTokens/bird.ovt");
    assert_eq!(s["arguments"], json!(["-PCStore=EGS", "-mine", "-EpicPortal", "-epicusername=A Player", "-epicuserid=me", "-epicsandboxid=n", "-epiclocale=de", "-epicapp=Bird", "-epicenv=Prod", "-epicdeploymentid=dep", "-AUTH_LOGIN=unused", "-AUTH_PASSWORD=once", "-AUTH_TYPE=exchangecode", "-epicovt=C:\\users\\Public\\Documents\\EpicTokens\\bird.ovt", "-extra"]));
    assert_eq!((fs::read(&ticket).unwrap(), s["options"].get("note")), (b"signed".to_vec(), None));
    assert!(web.asked("ownershipToken")[0].1.contains("nsCatalogItemId=n%3Ac-Bird"));
    go(json!({}));
    assert_eq!(web.asked("ownershipToken").len(), 0, "the proof is still good");

    let s = go(json!({ "offline": "on" }));
    assert!(s["arguments"].to_string().contains("-epicapp=Bird") && !s["arguments"].to_string().contains("AUTH") && !ticket.exists() && web.asked("/exchange").is_empty());
    assert_eq!(go(json!({ "eos": "off" }))["arguments"], json!(["-PCStore=EGS", "-mine", "-extra"]));

    // Epic does not answer, or nobody is signed in: it starts all the same.
    web.page(&format!("GET /{HOME}/exchange"), 503, "");
    let s = go(json!({}));
    assert!(s["options"]["note"].as_str().unwrap().starts_with("Started without Epic") && !s["arguments"].to_string().contains("AUTH"));
    epic.sign_out();
    assert_eq!(go(json!({}))["options"]["note"], "Started without Epic. Sign in to Epic Games again");
}

#[test]
fn saves_go_to_epics_cloud_and_back() {
    let (web, at) = Web::open();
    let (epic, _) = shop(&at);
    let dir = folder("epic-cloud");
    fs::create_dir_all(dir.join("game")).unwrap();
    fs::write(dir.join("game/.directgames.json"), json!({ "store": "EPIC", "app": "Bird", "game": bird().data }).to_string()).unwrap();
    *web.plain.lock().unwrap() = "2020-01-01T00:00:00.000Z".into();
    let start = |place: &str| json!({ "app": "Bird", "folder": dir.join("game"), "prefix": dir.join(place) });
    let go = |what: &str, place: &str, seen: &Value| { let mut a = start(place); a["seen"] = seen.clone(); call(&epic, what, &a, &Quiet::default()) };
    let one = dir.join("one/drive_c/users/xuser/AppData/Local/Bird");
    fs::create_dir_all(one.join("slot")).unwrap();
    assert_eq!(go("cloud_look", "one", &Value::Null).unwrap()["verdict"], "same", "nothing on either side");

    let big = bytes(20, 1_500_000);
    fs::write(one.join("slot/big.sav"), &big).unwrap();
    fs::write(one.join("a.sav"), "first").unwrap();
    fs::write(one.join("game.log"), "never").unwrap();
    assert_eq!(go("cloud_look", "one", &Value::Null).unwrap()["verdict"], "up");
    let seen = go("cloud_up", "one", &Value::Null).unwrap()["seen"].clone();
    let puts: Vec<String> = web.asked("/sky/").into_iter().map(|a| a.0).filter(|a| a.starts_with("PUT")).collect();
    assert!(puts.len() == 3 && puts[2].starts_with("PUT /sky/manifests/") && puts[0].starts_with("PUT /sky/ChunksV4/"), "{puts:?}");
    assert_eq!(go("cloud_look", "one", &seen).unwrap()["verdict"], "same");

    // Another phone gets them.
    assert_eq!(go("cloud_look", "two", &Value::Null).unwrap()["verdict"], "down");
    let theirs = go("cloud_down", "two", &Value::Null).unwrap()["seen"].clone();
    let two = dir.join("two/drive_c/users/xuser/AppData/Local/Bird");
    assert_eq!(all(&two), ["a.sav", "slot/big.sav"]);
    assert_eq!((fs::read(two.join("slot/big.sav")).unwrap(), fs::read(two.join("a.sav")).unwrap()), (big.clone(), b"first".to_vec()));

    // It plays on; the newest save holds all files, and the first one is still there.
    fs::write(two.join("a.sav"), "second").unwrap();
    assert_eq!(go("cloud_look", "two", &theirs).unwrap()["verdict"], "up");
    std::thread::sleep(Duration::from_millis(1100));
    go("cloud_up", "two", &theirs).unwrap();
    assert_eq!(web.pages.lock().unwrap().keys().filter(|k| k.contains("/sky/manifests/")).count(), 2);
    assert_eq!(go("cloud_look", "one", &seen).unwrap()["verdict"], "down");
    let seen = go("cloud_down", "one", &seen).unwrap()["seen"].clone();
    assert_eq!((fs::read(one.join("a.sav")).unwrap(), fs::read(one.join("slot/big.sav")).unwrap()), (b"second".to_vec(), big));

    // An upload that was cut off (a list without its chunks) does not count.
    let newest = web.pages.lock().unwrap().iter().filter(|(k, _)| k.contains("/sky/manifests/")).max_by_key(|(k, _)| k.to_string()).map(|(_, v)| v.1.clone()).unwrap();
    let mut m = crate::store_dl::epic::manifest::parse_manifest(&newest).unwrap();
    m.unique_chunks[0].hash = 77;
    web.page("GET /sky/manifests/2099.01.01-00.00.00.manifest", 200, write_manifest(&m, &[]));
    assert_eq!(go("cloud_look", "one", &seen).unwrap()["verdict"], "same");

    // Plain files, as Bannerlator leaves them, count when they are newer.
    web.page("GET /sky/a.sav", 200, "plain");
    assert_eq!(go("cloud_look", "one", &seen).unwrap()["verdict"], "same");
    *web.plain.lock().unwrap() = "2098-01-01T00:00:00.000Z".into();
    let mut a = start("two");
    a["seen"] = Value::Null;
    call(&epic, "cloud_down", &a, &Quiet::default()).unwrap();
    assert_eq!(fs::read(two.join("a.sav")).unwrap(), b"plain");
}

/// Asks the real shop window; `cargo test real_gifts -- --ignored --nocapture`.
#[test]
#[ignore]
fn real_gifts() {
    let g = Epic::new(Arc::new(Kept::default())).free("US").unwrap();
    println!("{g:#}");
    assert!(g.as_array().unwrap().iter().all(|g| g["title"].is_string() && g["cover"].is_string() && time(g["until"].as_str().unwrap()).is_some()));
}
