use super::super::testing::{folder, Box as Safe, Quiet};
use super::super::web::{serve, Answer};
use super::*;
use std::collections::BTreeMap;
use std::io::Write;

/// GOG as a made-up server.
#[derive(Default)]
struct World {
    files: HashMap<String, Vec<u8>>,
    /// Name, (packed body, time the game wrote it).
    cloud: BTreeMap<String, (Vec<u8>, String)>,
    asked: Vec<String>,
    /// Answer 403 to so many chunks (the link ran out).
    expired: usize,
    /// Raise this flag after so many chunks.
    halt: Option<(usize, Arc<Quiet>)>,
}

fn pack(b: &[u8]) -> Vec<u8> { let mut z = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::fast()); z.write_all(b).unwrap(); z.finish().unwrap() }

impl World {
    fn meta(&mut self, kind: &str, name: &str, v: Value) { self.files.insert(format!("gog-cdn-fastly.gog.com/content-system/v2/{kind}/{}", build_cdn_path(name)), pack(v.to_string().as_bytes())); }
    /// Puts a file's chunks up for `at` and gives its entry in a list.
    fn file(&mut self, at: &str, path: &str, body: &[u8], flags: &[&str]) -> Value {
        let chunks: Vec<Value> = body.chunks(1000).map(|c| {
            let z = pack(c);
            let m = md5_hex(&z);
            self.files.insert(format!("{at}/{}", build_cdn_path(&m)), z.clone());
            json!({ "compressedMd5": m, "md5": md5_hex(c), "compressedSize": z.len(), "size": c.len() })
        }).collect();
        json!({ "type": "DepotFile", "path": path, "chunks": chunks, "flags": flags })
    }
}

fn start(w: World) -> (Gog, Arc<Mutex<World>>, String) {
    let world = Arc::new(Mutex::new(w));
    let (inner, base) = (world.clone(), Arc::new(Mutex::new(String::new())));
    let own = base.clone();
    let at = serve(move |r| {
        let me = own.lock().unwrap().clone();
        let mut w = inner.lock().unwrap();
        let (path, query) = r.path.split_once('?').map(|(p, q)| (p.to_string(), q.to_string())).unwrap_or((r.path.clone(), String::new()));
        w.asked.push(format!("{} {}", r.method, r.path));
        let signed = r.header("authorization") == Some("Bearer good");
        if path == "auth.gog.com/token" {
            if query.contains("client_id=game") { return Answer::json(json!({ "access_token": "saves", "expires_in": 3600, "user_id": "77" })); }
            return if query.contains("code=wrong") || query.contains("refresh_token=old") { Answer::code(400) } else { Answer::json(json!({ "access_token": "good", "refresh_token": "next", "user_id": "77", "expires_in": 3600 })) };
        }
        if path.starts_with("embed.gog.com/") && !signed { return Answer::code(401); }
        if path == "embed.gog.com/account/getFilteredProducts" {
            let n = if query.contains("page=2") { "2" } else { "1" };
            return Answer::ok(w.files[&format!("page{n}")].clone());
        }
        if let Some(p) = path.strip_prefix("content-system.gog.com/products/").and_then(|p| p.strip_suffix("/secure_link")) {
            if !signed { return Answer::code(401); }
            if p == "3" { return Answer::code(403); }
            let way = if query.contains("type=depot") { "store1" } else { "store" };
            return Answer::json(json!({ "urls": [{ "url_format": "{base}/token={t}{path}", "parameters": { "base": me.trim_end_matches('/'), "t": "x", "path": format!("/{way}/{p}") } }] }));
        }
        if let Some(name) = path.strip_prefix("cloudstorage.gog.com/v1/77/game") {
            if r.header("authorization") != Some("Bearer saves") { return Answer::code(401); }
            let name = name.trim_start_matches('/').replace("%20", " ");
            if name.is_empty() {
                assert_eq!(r.header("accept"), Some("application/json"));
                return Answer::json(w.cloud.iter().map(|(n, (b, _))| json!({ "name": n, "bytes": b.len(), "hash": if b.is_empty() { DELETED.into() } else { md5_hex(b) }, "last_modified": "2026-12-20T10:00:00.123456" })).collect());
            }
            if r.method == "PUT" {
                assert_eq!((r.header("content-encoding"), r.header("etag")), (Some("gzip"), Some(md5_hex(&r.body).as_str())));
                w.cloud.insert(name, (r.body.clone(), r.header("x-object-meta-locallastmodified").unwrap().into()));
                return Answer::code(201);
            }
            return match w.cloud.get(&name) { Some((b, t)) => Answer::ok(b.clone()).with("Content-Encoding", "gzip").with("X-Object-Meta-LocalLastModified", t), None => Answer::code(404) };
        }
        if path.starts_with("token=x/") {
            if w.expired > 0 { w.expired -= 1; return Answer::code(403); }
            if let Some((n, t)) = &mut w.halt { if *n == 0 { t.0.store(true, Ordering::Relaxed); std::thread::sleep(std::time::Duration::from_millis(40)); } else { *n -= 1; } }
        }
        let clean = path.strip_prefix("token=x/").unwrap_or(&path);
        match w.files.get(clean) {
            Some(b) if b.starts_with(b"{") => Answer::ok(String::from_utf8_lossy(b).replace("AT/", &me)),
            Some(b) => Answer::file(&r, b),
            None => Answer::code(404),
        }
    });
    *base.lock().unwrap() = at.clone();
    let safe = Arc::new(Safe(Mutex::new(json!({ "access": "good", "refresh": "r", "user": "77", "name": "me", "until": now() + 3600 }))));
    let mut g = Gog::new(safe);
    g.web = at.clone();
    (g, world, at)
}

fn body(seed: u32, n: usize) -> Vec<u8> { (0..n as u32).map(|i| (i.wrapping_mul(seed).wrapping_add(i / 7) % 253) as u8).collect() }

/// The game "1" in version 1 or 2, with the extra "2" (owned) and "3" (not owned).
fn game(w: &mut World, version: u32) {
    let builds = json!({ "items": [
        { "build_id": "900", "os": "windows", "branch": "beta", "generation": 2, "link": "AT/none" },
        { "build_id": format!("10{version}"), "os": "windows", "branch": null, "generation": 2, "version_name": "1.x", "link": format!("AT/{}", format!("gog-cdn-fastly.gog.com/content-system/v2/meta/{}", build_cdn_path(&format!("build{version}")))) },
    ] });
    w.files.insert("content-system.gog.com/products/1/os/windows/builds".into(), builds.to_string().into());
    let info = json!({ "gameId": "1", "name": "Game", "playTasks": [
        { "type": "URLTask", "link": "x", "name": "Page" }, { "type": "FileTask", "path": "manual.pdf", "category": "document" },
        { "type": "FileTask", "name": "Settings", "path": "bin\\SETUP.exe" },
        { "type": "FileTask", "isPrimary": true, "name": "Game", "path": "Bin\\Game.exe", "workingDir": "", "arguments": "-a \"b c\"" },
    ] });
    let mut main = vec![
        w.file("store/1", "Bin\\game.exe", &body(3, 2500), &["executable"]), w.file("store/1", "bin/setup.exe", b"setup", &[]), w.file("store/1", "goggame-1.info", info.to_string().as_bytes(), &[]),
        w.file("store/1", "data/big.pak", &{ let mut b = body(11, 60_000); if version == 2 { b[30_500] ^= 1; } b }, &[]), w.file("store/1", "settings.ini", b"as shipped", &[]),
        w.file("store/1", "x.exe", b"old setup", &["support"]), json!({ "type": "DepotFile", "path": "empty.txt", "chunks": [] }), json!({ "type": "DepotDirectory", "path": "Data\\Mods" }),
    ];
    if version == 1 { main.push(w.file("store/1", "Old/only in one.txt", b"old", &[])); } else { main.push(w.file("store/1", "new.txt", b"new", &[])); }
    let de = vec![w.file("store/1", "voice.de", b"Hallo", &[])];
    let en = vec![w.file("store/1", "voice.en", b"Hello", &[])];
    let more = vec![w.file("store/2", "data/extra.pak", &body(5, 3000), &[]), w.file("store/2", "settings.ini", b"with the extra", &[])];
    let dos = vec![w.file("gog-cdn-fastly.gog.com/content-system/v2/dependencies/store", "/DOSBOX/DOSBox.exe", b"dosbox", &[])];
    for (name, items) in [("main", main), ("deutsch", de), ("english", en), ("extra", more)] { w.meta("meta", &format!("{name}{version}"), json!({ "depot": { "items": items } })); }
    w.meta("dependencies/meta", "dosbox", json!({ "depot": { "items": dos } }));
    w.meta("dependencies/meta", "repo", json!({ "depots": [
        { "dependencyId": "DOSBox074", "executable": { "path": "" }, "internal": true, "manifest": "dosbox", "size": 6, "compressedSize": 6 },
        { "dependencyId": "MSVC2017_x64", "executable": { "path": "__redist/MSVC2017_x64/VC_redist.x64.exe" }, "internal": false, "manifest": "vc", "size": 1000 },
        { "dependencyId": "other", "executable": { "path": "" }, "manifest": "none" },
    ] }));
    w.files.insert("content-system.gog.com/dependencies/repository".into(), json!({ "repository_manifest": format!("AT/gog-cdn-fastly.gog.com/content-system/v2/dependencies/meta/{}", build_cdn_path("repo")) }).to_string().into());
    let depot = |name: &str, product: &str, language: &str, size: u64| json!({ "manifest": format!("{name}{version}"), "productId": product, "languages": [language], "size": size, "compressedSize": size / 2 });
    w.meta("meta", &format!("build{version}"), json!({
        "baseProductId": "1", "clientId": "game", "clientSecret": "s", "dependencies": ["DOSBox074", "MSVC2017_x64"], "version": 2,
        "products": [{ "productId": "1", "name": "Game", "temp_executable": "x.exe", "temp_arguments": "/more" }, { "productId": "2", "name": "Extra" }, { "productId": "3", "name": "Not mine" }],
        "depots": [depot("main", "1", "*", 62_000), depot("deutsch", "1", "de-DE", 5), depot("english", "1", "en-US", 5), depot("extra", "2", "*", 3014), depot("extra", "3", "*", 9)],
    }));
    w.files.insert("embed.gog.com/user/data/games".into(), json!({ "owned": [1, 2] }).to_string().into());
}

fn one() -> Owned { Owned { app: "1".into(), title: "Game".into(), ..Default::default() } }
fn chunks(w: &Mutex<World>) -> usize { let mut w = w.lock().unwrap(); let n = w.asked.iter().filter(|a| a.contains("token=x/")).count(); w.asked.clear(); n }

#[test]
fn signing_in_with_the_code_from_the_address() {
    let (g, w, _) = start(World::default());
    w.lock().unwrap().files.insert("embed.gog.com/userData.json".into(), json!({ "username": "Anna" }).to_string().into());
    g.sign_out();
    assert_eq!(g.account(), None);
    assert_eq!(g.owned(), Err(Wrong::SignedOut));
    let SignIn::Web { url, .. } = g.sign_in() else { panic!() };
    assert!(url.contains("response_type=code"));
    assert_eq!(g.signed("https://login.gog.com/auth?code=x", None), Ok(false));
    assert!(g.signed("https://embed.gog.com/on_login_success?origin=client&code=wrong", None).is_err());
    assert_eq!(g.signed("https://embed.gog.com/on_login_success?origin=client&code=abc", None), Ok(true));
    assert_eq!(g.signed("https://embed.gog.com/on_login_success?origin=client&code=abc", None), Ok(true));
    assert_eq!(g.account(), Some("Anna".into()));
    // Run out: a new token; refused: signed out.
    let set = |k: &str, v: Value| { let mut x = g.vault.read(); x[k] = v; g.vault.write(&x); };
    set("until", json!(5));
    assert_eq!(g.token().unwrap(), "good");
    set("until", json!(5));
    set("refresh", json!("old"));
    assert_eq!(g.token(), Err(Wrong::SignedOut));
}

#[test]
fn the_library_has_games_with_pictures() {
    let (g, w, _) = start(World::default());
    let p = |id: u32, more: Value| { let mut v = json!({ "id": id, "title": format!("T{id}"), "image": "//images/a", "isGame": true, "isMovie": false, "worksOn": { "Windows": true } }); for (k, x) in more.as_object().unwrap() { v[k] = x.clone(); } v };
    {
        let mut w = w.lock().unwrap();
        w.files.insert("page1".into(), json!({ "totalPages": 2, "products": [p(1, json!({})), p(2, json!({ "isMovie": true })), p(3, json!({ "worksOn": { "Windows": false, "Linux": true } }))] }).to_string().into());
        w.files.insert("page2".into(), json!({ "totalPages": 2, "products": [p(4, json!({})), p(5, json!({}))] }).to_string().into());
        w.files.insert("gamesdb.gog.com/platforms/gog/external_releases/1".into(), json!({ "type": "game", "game": { "vertical_cover": { "url_format": "https://i/c{formatter}.{ext}?n=1" }, "logo": { "url_format": "https://i/l{formatter}.{ext}" }, "releases": [{ "platform_id": "gog", "external_id": "1" }, { "platform_id": "steam", "external_id": "20900" }] } }).to_string().into());
        w.files.insert("gamesdb.gog.com/platforms/gog/external_releases/5".into(), json!({ "type": "pack" }).to_string().into());
    }
    let all = g.owned().unwrap();
    assert_eq!(all.iter().map(|g| g.app.as_str()).collect::<Vec<_>>(), ["1", "4"]);
    assert_eq!((all[0].cover.as_deref(), all[0].logo.as_deref(), all[0].steam), (Some("https://i/c_glx_vertical_cover.webp?n=1"), Some("https://i/l.webp"), Some(20900)));
    assert!(all[1].wide.as_deref().unwrap().starts_with("https://images/a_"));
}

#[test]
fn a_whole_installation_then_an_update_and_a_repair() {
    let (g, w, _) = start(World::default());
    game(&mut w.lock().unwrap(), 1);
    let o = g.offer(&one(), Some("de-AT")).unwrap();
    assert_eq!((o.version.as_str(), o.bytes, o.download), ("101", 62_011, 31_008));
    assert_eq!(o.languages.iter().map(|l| (l.id.as_str(), l.name.as_str(), l.on)).collect::<Vec<_>>(), [("en-US", "English", false), ("de-DE", "Deutsch", true)]);
    assert_eq!(o.extras, [Part { id: "2".into(), name: "Extra".into(), bytes: 3014, on: true }]);

    let d = folder("gog");
    let (t, mut wish) = (Quiet::default(), Wish { folder: d.clone(), language: Some("de-DE".into()), extras: vec!["2".into()] });
    w.lock().unwrap().expired = 2;
    let i = g.install(&one(), &wish, &t).unwrap();
    let read = |n: &str| std::fs::read(d.join(n)).unwrap();
    assert_eq!((i.version.as_str(), i.exe.as_deref(), i.arguments.as_str()), ("101", Some("Bin/game.exe"), "-a \"b c\""));
    assert_eq!((&i.options["redist"], &i.options["language"], &i.options["folder"]), (&json!("MSVC2017_x64"), &json!("de-DE"), &json!("Bin")));
    // One folder for "Bin" and "bin".
    assert_eq!(serde_json::from_str::<Value>(i.options["programs"].as_str().unwrap()).unwrap(), json!([{ "name": "Settings", "exe": "Bin/setup.exe", "arguments": "", "folder": "Bin" }]));
    let setup: Value = serde_json::from_str(i.options["setup"].as_str().unwrap()).unwrap();
    assert_eq!(setup[0]["program"], "__support/1/x.exe");
    assert!(strings(&setup[0]["arguments"]).contains(&"/supportDir={folder}\\__support\\1".into()) && strings(&setup[0]["arguments"]).contains(&"/more".into()));
    assert_eq!((read("Bin/game.exe"), read("data/big.pak"), read("voice.de"), read("DOSBOX/DOSBox.exe")), (body(3, 2500), body(11, 60_000), b"Hallo".to_vec(), b"dosbox".to_vec()));
    assert_eq!(read("settings.ini"), b"with the extra");
    assert!(d.join("data/Mods").is_dir() && read("empty.txt").is_empty() && !d.join("voice.en").exists());
    let (done, total) = *t.1.lock().unwrap();
    assert_eq!(done, total);
    chunks(&w);

    // The user's own things, and a file the game has changed.
    std::fs::write(d.join("save.dat"), "mine").unwrap();
    std::fs::write(d.join("settings.ini"), "changed").unwrap();
    game(&mut w.lock().unwrap(), 2);
    assert_eq!(g.newest(&one()).unwrap(), Some("102".into()));
    assert_eq!(g.install(&one(), &wish, &t).unwrap().version, "102");
    // One chunk of the big file and the new one.
    assert_eq!(chunks(&w), 2);
    assert_eq!((read("new.txt"), read("save.dat"), read("settings.ini")), (b"new".to_vec(), b"mine".to_vec(), b"changed".to_vec()));
    assert!(read("data/big.pak") != body(11, 60_000) && !d.join("Old").exists());

    // The same version again: a repair looks into every file.
    let mut big = read("data/big.pak");
    let right = big.clone();
    big[100] ^= 1;
    std::fs::write(d.join("data/big.pak"), big).unwrap();
    g.install(&one(), &wish, &t).unwrap();
    assert_eq!(chunks(&w), 2);
    assert_eq!((read("data/big.pak"), read("settings.ini")), (right, b"with the extra".to_vec()));

    // Without the extra its files go and the game's own come back.
    wish.extras.clear();
    g.install(&one(), &wish, &t).unwrap();
    assert!(!d.join("data/extra.pak").exists());
    assert_eq!(read("settings.ini"), b"as shipped");
}

#[test]
fn a_stopped_installation_goes_on_inside_a_file() {
    let (g, w, _) = start(World::default());
    game(&mut w.lock().unwrap(), 1);
    let d = folder("gog-stop");
    let wish = Wish { folder: d.clone(), ..Default::default() };
    let t = Arc::new(Quiet::default());
    w.lock().unwrap().halt = Some((40, t.clone()));
    assert_eq!(g.install(&one(), &wish, t.as_ref()), Err(Wrong::Stopped));
    let first = chunks(&w);
    let there: Vec<_> = std::fs::read_dir(d.join("data")).map(|r| r.flatten().map(|e| e.file_name()).collect()).unwrap_or_default();
    assert_eq!(there, ["big.pak.dgpart"], "after {first}");
    w.lock().unwrap().halt = None;
    g.install(&one(), &wish, &Quiet::default()).unwrap();
    let second = chunks(&w);
    assert!(second < 65, "{first} then {second}");
    assert_eq!(std::fs::read(d.join("data/big.pak")).unwrap(), body(11, 60_000));
    assert!(!d.join("data/big.pak.dgpart").exists());
    assert_eq!(std::fs::read(d.join("voice.en")).unwrap(), b"Hello");
}

#[test]
fn what_is_not_owned_is_said() {
    let (g, w, _) = start(World::default());
    game(&mut w.lock().unwrap(), 1);
    let e = g.install(&one(), &Wish { folder: folder("gog-no"), language: None, extras: vec!["3".into()] }, &Quiet::default()).unwrap_err();
    assert_eq!(e.to_string(), "GOG does not give this account these files");
    assert!(g.offer(&Owned { app: "8".into(), ..Default::default() }, None).unwrap_err().to_string().contains("old installer"));
}

#[test]
fn the_first_generation_comes_out_of_one_big_file() {
    let (g, w, _) = start(World::default());
    let (exe, pak) = (body(3, 5000), body(9, 40_000));
    let all = [b"xx".to_vec(), exe.clone(), pak.clone()].concat();
    let name = "gog-cdn-fastly.gog.com/content-system/v1/manifests/7/windows/55";
    {
        let mut w = w.lock().unwrap();
        w.files.insert("content-system.gog.com/products/7/os/windows/builds".into(), json!({ "items": [{ "build_id": "3", "os": "windows", "generation": 1, "link": format!("AT/{name}/repository.json") }] }).to_string().into());
        w.files.insert(format!("{name}/repository.json"), json!({ "version": 1, "product": { "rootGameID": "7", "timestamp": 55, "gameIDs": [{ "gameID": "7", "name": { "en": "G" } }], "support_commands": [{ "gameID": "7", "executable": "/s.exe", "argument": "" }],
            "depots": [{ "languages": ["Neutral"], "manifest": "a.json", "gameIDs": ["7"], "size": "45000" }, { "languages": ["German"], "manifest": "b.json", "gameIDs": ["7"], "size": "1" }, { "languages": ["English"], "manifest": "c.json", "gameIDs": ["7"], "size": "2" }] } }).to_string().into());
        w.files.insert(format!("{name}/a.json"), json!({ "depot": { "files": [{ "path": "/dir", "directory": true }, { "path": "/bin/G.exe", "offset": 2, "size": 5000, "hash": md5_hex(&exe), "url": "7/main.bin" }, { "path": "/g.pak", "offset": 5002, "size": 40_000, "hash": md5_hex(&pak) }] } }).to_string().into());
        w.files.insert(format!("{name}/c.json"), json!({ "depot": { "files": [{ "path": "7/s.exe", "offset": 0, "size": 2, "hash": md5_hex(b"xx"), "support": true }] } }).to_string().into());
        w.files.insert("store1/7/main.bin".into(), all);
    }
    let d = folder("gog-old");
    let game = Owned { app: "7".into(), ..Default::default() };
    let o = g.offer(&game, Some("ja-JP")).unwrap();
    assert_eq!((o.bytes, o.languages.iter().find(|l| l.on).map(|l| l.id.as_str())), (45_002, Some("en-US")));
    std::fs::write(d.join("g.pak.dgpart"), &pak[..30_000]).unwrap();
    let wish = Wish { folder: d.clone(), ..Default::default() };
    let i = g.install(&game, &wish, &Quiet::default()).unwrap();
    assert!(i.exe.is_none() && d.join("dir").is_dir() && i.options["setup"].as_str().unwrap().contains("__support/7/s.exe"));
    assert_eq!((std::fs::read(d.join("bin/G.exe")).unwrap(), std::fs::read(d.join("g.pak")).unwrap()), (exe, pak));
    // A repair of a file with the right size but wrong inside.
    std::fs::write(d.join("bin/G.exe"), vec![0; 5000]).unwrap();
    chunks(&w);
    g.install(&game, &wish, &Quiet::default()).unwrap();
    assert_eq!(chunks(&w), 1);
}

#[test]
fn saves_and_the_cloud() {
    let (g, w, _) = start(World::default());
    game(&mut w.lock().unwrap(), 1);
    w.lock().unwrap().files.insert("remote-config.gog.com/components/galaxy_client/clients/game".into(), json!({ "content": { "Windows": { "cloudStorage": { "enabled": true, "locations": [{ "name": "saves", "location": "<?DOCUMENTS?>\\\\Game" }, { "name": "own", "location": "<?INSTALL?>/profiles" }, { "name": "bad", "location": "<?DOCUMENTS?>/../../../x" }] } } } }).to_string().into());
    let (p, d) = (folder("gog-prefix"), folder("gog-saves"));
    std::fs::create_dir_all(p.join("drive_c/users/Public")).unwrap();
    let zip = |b: &[u8]| { let mut z = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::fast()); z.write_all(b).unwrap(); z.finish().unwrap() };
    w.lock().unwrap().cloud = BTreeMap::from([("saves/a b/1.sav".to_string(), (zip(b"from the cloud"), String::new())), ("saves/gone".to_string(), (vec![], String::new())), ("mac/x".to_string(), (zip(b"x"), String::new()))]);
    let go = |what: &str, seen: &Value| super::super::sync::call(&g, what, &json!({ "app": "1", "folder": d, "prefix": p, "seen": seen }), &Quiet::default()).unwrap();
    assert_eq!(go("cloud_look", &Value::Null)["verdict"], "down");
    let seen = go("cloud_down", &Value::Null)["seen"].clone();
    let save = p.join("drive_c/users/player/Documents/Game/a b/1.sav");
    assert_eq!(std::fs::read(&save).unwrap(), b"from the cloud");
    assert_eq!(go("cloud_look", &seen)["verdict"], "same");
    // Played: only what changed goes up, packed, with the time it was written.
    std::fs::write(save.with_file_name("2.sav"), "second").unwrap();
    std::fs::File::options().write(true).open(save.with_file_name("2.sav")).unwrap().set_modified(std::time::UNIX_EPOCH + std::time::Duration::from_secs(1_798_020_000)).unwrap();
    assert_eq!(go("cloud_look", &seen)["verdict"], "up");
    w.lock().unwrap().asked.clear();
    go("cloud_up", &seen);
    go("cloud_up", &seen);
    let w = w.lock().unwrap();
    assert_eq!(w.asked.iter().filter(|a| a.starts_with("PUT")).collect::<Vec<_>>(), ["PUT cloudstorage.gog.com/v1/77/game/saves/a%20b/2.sav"]);
    assert_eq!(w.cloud["saves/a b/2.sav"], (zip_same(&w.cloud["saves/a b/2.sav"].0, b"second"), stamp(1_798_020_000)));
    assert!(!w.asked.iter().any(|a| a.starts_with("DELETE")) && w.cloud.len() == 4);
}

fn zip_same(packed: &[u8], want: &[u8]) -> Vec<u8> { let mut o = Vec::new(); flate2::read::GzDecoder::new(packed).read_to_end(&mut o).unwrap(); assert_eq!(o, want); packed.to_vec() }

#[test]
fn places_dates_and_languages() {
    let s = Start { folder: "/g".into(), prefix: "/nowhere/p".into(), ..Default::default() };
    let me = PathBuf::from("/nowhere/p/drive_c/users/player");
    assert_eq!(place("<?APPLICATION_DATA_LOCAL?>/../LocalLow/X", &s), Some(me.join("AppData/LocalLow/X")));
    assert_eq!(place("%LOCALAPPDATA%\\X\\", &s), Some(me.join("AppData/Local/X")));
    assert_eq!(place("<?INSTALL?>\\save", &s), Some("/g/save".into()));
    for bad in ["<?INSTALL?>", "<?INSTALL?>/../x", "<?DOCUMENTS?>", "<?WHO?>/x", "C:/x", ""] { assert_eq!(place(bad, &s), None, "{bad}"); }
    assert_eq!(when("1970-01-02T00:00:01"), Some(86_401_000));
    assert_eq!(when("2026-12-23T10:20:30.5+01:00"), when("2026-12-23T09:20:30.500Z"));
    for t in [0, 951_782_400, 1_798_020_000, 4_102_444_799] { assert_eq!(when(&stamp(t)), Some(t * 1000)); }
    assert_eq!(stamp(951_782_400), "2000-02-29T00:00:00+00:00");
    let all: Vec<Part> = ["pt-BR", "zh-Hant", "en-US"].map(|i| Part { id: i.into(), ..Default::default() }).to_vec();
    for (wish, got) in [("pt-PT", "pt-BR"), ("zh-TW", "zh-Hant"), ("zh-CN", "zh-Hant"), ("sv-SE", "en-US"), ("", "en-US")] { assert_eq!(choose(&all, wish), got, "{wish}"); }
    assert_eq!((language("Neutral"), language("de"), language("German"), language("xx-YY")), ("", "de-DE", "de-DE", "xx-YY"));
}

/// What anybody may read at the real GOG: lists of builds and files, and DOSBox out of the open
/// store. `cargo test --lib live_gog -- --ignored --nocapture`
#[test]
#[ignore]
fn live_gog() {
    let g = Gog::new(Arc::new(Safe::default()));
    let t = Quiet::default();
    for (app, language) in [("1207658924", "de"), ("1207664643", "pt-PT"), ("1", "fr-FR"), ("1207658691", "en-US")] {
        let b = g.build(app).unwrap();
        let l = choose(&b.languages(), language);
        let needs = g.needs(&b).unwrap();
        let (files, folders) = g.files(&b, &[b.product.clone()], &l, &needs, &t).unwrap();
        let sum: u64 = files.iter().filter(|f| !f.product.is_empty()).map(|f| f.plan.total_size).sum();
        println!("{app}: {} old {:?}, {l} of {}, {} files, {} folders, {sum} bytes, said {:?}, needs {:?}, setup {:?}, saves {:?}", b.id, b.old, b.languages().len(), files.len(), folders.len(), b.size(&b.product, &l), needs.iter().map(|n| (&n.id, n.installer)).collect::<Vec<_>>(), b.setup,
            b.client.is_some().then(|| g.places(&Start { app: app.into(), folder: "/g".into(), prefix: "/p".into(), ..Default::default() }).unwrap()));
    }
    println!("{:?}", g.pictures("1207658924").map(|p| (p.cover.clone(), p.steam)));
    let b = Build { needs: vec!["DOSBox074_2".into()], ..Default::default() };
    let d = folder("gog-live");
    let (files, _) = g.files(&b, &[], "en-US", &g.needs(&b).unwrap(), &t).unwrap();
    let all: Vec<&File> = files.iter().filter(|f| f.plan.total_size > 0).collect();
    g.load(&b, &d, &all, 0, &Pace::new(&t, 8_810_948)).unwrap();
    assert!(d.join("DOSBOX/DOSBox.exe").is_file());
}

#[test]
fn galaxy_gets_the_sign_in_and_gives_the_newer_one_back() {
    let (g, _, _) = start(World::default());
    let d = folder("galaxy");
    let far = now() + 9000;
    g.vault.write(&json!({ "access": "good", "refresh": "mine", "until": far, "user": "77" }));
    let mut s = Start { prefix: d.clone(), ..Default::default() };
    g.prepare(&mut s, &Quiet::default()).unwrap();
    assert!(s.registry.is_empty() && some(&g.vault.read(), "lent").is_none());
    s.options.insert("galaxy".into(), json!("on"));
    g.prepare(&mut s, &Quiet::default()).unwrap();
    assert_eq!(s.registry, [("user".to_string(), GALAXY.to_string(), Some("refreshToken".to_string()), "\"mine\"".to_string())]);
    let put = |t: &str| std::fs::write(d.join("user.reg"), format!("WINE REGISTRY Version 2\n\n[Software\\\\GOG.com] 1\n\n[Software\\\\GOG.com\\\\Galaxy] 1798151979\n#time=1dd\n\"other\"=\"x\"\n\"refreshToken\"=\"{t}\"\n\n[Z] 1\n\"refreshToken\"=\"no\"\n")).unwrap();
    // Galaxy has not used it yet, then has a newer one, twice.
    for (t, is) in [("mine", "mine"), ("newer", "newer"), ("newest", "newest"), ("", "newest")] { put(t); g.token().unwrap(); assert_eq!(text(&g.vault.read(), "refresh"), is); }
    // Somebody else signed in meanwhile: that one stays.
    let mut v = g.vault.read();
    v["refresh"] = json!("other");
    g.vault.write(&v);
    put("late");
    g.token().unwrap();
    assert_eq!(text(&g.vault.read(), "refresh"), "other");
}
