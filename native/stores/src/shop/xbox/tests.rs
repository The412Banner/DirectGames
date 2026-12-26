//! With made-up accounts and games: the backend's programs are small scripts here.

use super::super::testing::{folder, Box as Kept, Quiet};
use super::super::call;
use super::backend::{plain, Bridge, Desk};
use super::*;
use std::io::{BufRead, BufReader, Read, Write};
use std::os::unix::fs::symlink;
use std::os::unix::net::{UnixListener, UnixStream};
use std::sync::atomic::Ordering;

const A: &str = "9AAAAAAAAAAA";
const B: &str = "9BBBBBBBBBBB";
const C: &str = "9CCCCCCCCCCC";
const D: &str = "9DDDDDDDDDDD";
const CLASS_TEXT: &str = "x Windows.Foundation.Collections.PropertySet";
const CONTENT: &str = "11111111-1111-4111-8111-111111111111";

/// Answers every request with the products it asks for.
fn catalog_server(products: Vec<Value>) -> String {
    let l = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let at = format!("http://{}/products", l.local_addr().unwrap());
    std::thread::spawn(move || for s in l.incoming().flatten() {
        let products = products.clone();
        std::thread::spawn(move || {
            let mut r = BufReader::new(s);
            loop {
                let mut first = String::new();
                if r.read_line(&mut first).unwrap_or(0) == 0 { return; }
                loop { let mut l = String::new(); r.read_line(&mut l).unwrap(); if l.trim().is_empty() { break; } }
                let hits: Vec<&Value> = products.iter().filter(|p| first.contains(p["ProductId"].as_str().unwrap())).collect();
                let body = json!({ "Products": hits }).to_string();
                write!(r.get_mut(), "HTTP/1.1 200 OK\r\nContent-Length: {}\r\n\r\n{body}", body.len()).unwrap();
            }
        });
    });
    at
}

pub fn product(id: &str, title: &str, packages: Value, bundled: Value) -> Value {
    json!({ "ProductId": id, "ProductType": "Game", "LocalizedProperties": [{ "ProductTitle": title, "Images": [{ "ImagePurpose": "Poster", "Uri": "//store-images.s-microsoft.com/image/x" }, { "ImagePurpose": "SuperHeroArt", "Uri": "https://evil.example/x" }] }],
        "DisplaySkuAvailabilities": [{ "Sku": { "Properties": { "IsTrial": true, "Packages": [pc("99999999-1111-4111-8111-111111111111", "0", 9)] } } }, { "Sku": { "Properties": { "IsTrial": false, "Packages": packages, "BundledSkus": bundled } } }] })
}
pub fn pc(content: &str, build: &str, bytes: u64) -> Value { json!({ "ContentId": content, "PackageId": format!("{build:0>8}-c744-4629-90d4-eace69b563cd"), "PackageFormat": "MSIXVC", "MaxDownloadSizeInBytes": bytes, "PlatformDependencies": [{ "PlatformName": "Windows.Desktop" }] }) }

pub struct Set { pub x: Xbox, pub dir: PathBuf, vault: Arc<Kept>, told: Arc<Mutex<Vec<Value>>> }

/// A store with a package whose programs are the given scripts.
pub fn set(name: &str, cli: &str, service: &str, products: Vec<Value>) -> Set {
    let dir = folder(name);
    let package = dir.join("parts").join(PACKAGE.0);
    for d in ["bin", "windows"] { std::fs::create_dir_all(package.join(d)).unwrap(); }
    std::fs::write(package.join("bin/xodus-cli"), format!("#!/bin/sh\n{cli}\n")).unwrap();
    std::fs::write(package.join("bin/xodus-service"), format!("#!/bin/sh\n{service}\n")).unwrap();
    for n in ["xgameruntime", "winhttp", "windows.web", "twinapi.appcore", "libnghttp2", "wintypes"] { std::fs::write(package.join(format!("windows/{n}.dll")), format!("ours {n}")).unwrap(); }
    std::fs::write(package.join("ready"), "1").unwrap();
    let (vault, told) = (Arc::new(Kept::default()), Arc::new(Mutex::new(vec![])));
    let t = told.clone();
    let x = Xbox::at(vault.clone(), dir.join("xbox"), dir.join("parts"), &catalog_server(products), Box::new(move |_, d| t.lock().unwrap().push(d.clone())));
    Set { x, dir, vault, told }
}
pub fn signed_in(s: &Set) { s.vault.write(&json!({ "slots": { "k": [1] }, "user": "someone@example.test", "name": "Player One" })); }

#[test]
fn only_the_backend_gets_the_secrets() {
    let vault = Arc::new(Kept::default());
    let slots = Arc::new(Slots::new(vault.clone()));
    let desk = Desk::open(slots.clone()).unwrap();
    let ask = |v: Value| -> Value {
        use std::os::linux::net::SocketAddrExt;
        let s = UnixStream::connect_addr(&std::os::unix::net::SocketAddr::from_abstract_name(&desk.name).unwrap()).unwrap();
        // A refused one may already be hung up on.
        let _ = (&s).write_all(format!("{v}\n").as_bytes());
        let mut l = String::new();
        let _ = BufReader::new(s).read_line(&mut l);
        serde_json::from_str(&l).unwrap_or(Value::Null)
    };
    desk.pid.store(1, Ordering::SeqCst);
    assert_ne!(ask(json!({ "op": "set", "key": "token", "value": [1] }))["ok"], true);
    desk.pid.store(std::process::id() as i32, Ordering::SeqCst);
    assert_eq!(ask(json!({ "op": "get", "key": "token" })), json!({ "ok": true, "value": null }));
    assert_eq!(ask(json!({ "op": "set", "key": "token", "value": [7, 255] }))["ok"], true);
    assert_eq!(ask(json!({ "op": "get", "key": "token" }))["value"], json!([7, 255]));
    assert_eq!(vault.read()["slots"]["token"], json!([7, 255]));
    assert_eq!(ask(json!({ "op": "set", "key": "token", "value": [256] }))["ok"], false);
    assert_eq!(ask(json!({ "op": "remove", "key": "token" }))["ok"], true);
    // After signing out it can write nothing any more.
    slots.clear();
    assert_eq!(ask(json!({ "op": "set", "key": "token", "value": [1] }))["ok"], false);
    assert_eq!(vault.read(), json!({}));
}

#[test]
fn the_bridge_opens_only_with_its_key() {
    let d = folder("xbox-bridge");
    let l = UnixListener::bind(d.join("s")).unwrap();
    std::thread::spawn(move || for s in l.incoming().flatten() { let mut b = [0; 4]; (&s).read_exact(&mut b).unwrap(); b.reverse(); (&s).write_all(&b).unwrap(); });
    let b = Bridge::open(d.join("s")).unwrap();
    let go = |key: &str| { let mut c = std::net::TcpStream::connect(("127.0.0.1", b.port)).unwrap(); c.write_all(key.as_bytes()).unwrap(); let _ = c.write_all(b"abcd"); let mut out = String::new(); let _ = c.read_to_string(&mut out); out };
    assert_eq!(go(&b.key), "dcba");
    assert_eq!(go(&"0".repeat(64)), "");
}

#[test]
fn what_belongs_to_the_account() {
    let now = catalog::time("2026-12-23T12:00:00Z").unwrap();
    assert_eq!(catalog::time("1970-01-02T01:00:00.5+01:00"), Some(86_400));
    assert_eq!(catalog::time("2024-02-29T00:00:00Z"), Some(1_709_164_800));
    let row = |id: &str, end: &str, by: Value| json!({ "productId": id, "status": "Active", "isTrial": false, "special": false, "sharingSource": "None", "endDate": end, "satisfiedByProductId": by });
    let (later, before, plan) = ("9999-12-31T23:59:59.9999999Z", "2026-12-22T00:00:00Z", "CFQ7TTC0KHS0");
    let mut shared = row("9EEEEEEEEEEE", later, Value::Null);
    shared["sharingSource"] = json!("Family");
    let l = json!({ "schema": 1, "entitlements": [row(A, later, Value::Null), row(B, later, json!(plan)), row(C, before, Value::Null), row(D, later, json!(A)), shared, row("9FFFFFFFFFFF", later, json!("9GGGGGGGGGGG"))], "subscriptions": [{ "productId": plan, "status": "Active", "endDate": later }] });
    let all = catalog::access(&l, now).unwrap();
    assert_eq!(all.into_iter().collect::<Vec<_>>(), [(A.to_string(), "owned"), (B.to_string(), "gamepass"), (D.to_string(), "owned")]);
    // Game Pass has run out.
    let mut l = l;
    l["subscriptions"][0]["endDate"] = json!(before);
    assert!(!catalog::access(&l, now).unwrap().contains_key(B));
    assert!(catalog::access(&json!({ "schema": 2 }), now).is_err());
}

#[test]
fn the_library_shows_each_pc_game_once() {
    let end = "9999-12-31T23:59:59Z";
    let row = |id: &str| json!({ "productId": id, "status": "Active", "isTrial": false, "special": false, "sharingSource": "None", "endDate": end });
    let library = json!({ "schema": 1, "entitlements": [row(A), row(B), row(C)] });
    let mut console = pc("33333333-1111-4111-8111-111111111111", "3", 3);
    console["PackageFormat"] = json!("XVC");
    // A is a game, B a bundle of D, C only for the console.
    let s = set("xbox-owned", &format!("case \"$1\" in library) echo '{library}';; esac"), "", vec![product(A, "Zed", json!([pc(CONTENT, "aa", 10)]), Value::Null), product(B, "Alpha Edition", json!([]), json!([{ "BigId": D }])), product(C, "Box", json!([console]), Value::Null), product(D, "Alpha", json!([pc("22222222-1111-4111-8111-111111111111", "bb", 20)]), Value::Null)]);
    assert_eq!(s.x.owned().unwrap_err(), Wrong::SignedOut);
    signed_in(&s);
    assert_eq!(s.x.account().as_deref(), Some("Player One"));
    let all = s.x.owned().unwrap();
    assert_eq!(all.iter().map(|g| (g.app.as_str(), g.title.as_str())).collect::<Vec<_>>(), [(D, "Alpha Edition"), (A, "Zed")]);
    assert_eq!(all[1].cover.as_deref(), Some("https://store-images.s-microsoft.com/image/x?q=90&w=600"));
    assert_eq!(all[1].wide, None);
    let o = s.x.offer(&all[1], None).unwrap();
    assert_eq!((o.version.as_str(), o.bytes), ("000000aa", 10));
    assert_eq!(s.x.newest(&all[1]).unwrap().as_deref(), Some("000000aa"));
    s.x.sign_out();
    assert_eq!(s.x.account(), None);
}

#[test]
fn signing_in_goes_through_the_pages() {
    let s = set("xbox-login", r#"case "$1$2" in
--external-webview-stdiologin)
  echo 'NEXUS_AUTH_V1 {"type":"ready","version":1}'; read hello
  case "$hello" in *hello*) ;; *) exit 1;; esac
  echo 'NEXUS_AUTH_V1 {"type":"open","session":1,"url":"https://login.live.com/ppsecure/x","headers":{"hostapp":"CloudExperienceHost"}}'
  read a; case "$a" in *'"payload":"ask"'*) ;; *) exit 1;; esac
  echo 'NEXUS_AUTH_V1 {"type":"context","session":1,"context":"c\"1"}'
  read a; case "$a" in *'"payload":"token"'*) ;; *) exit 1;; esac
  echo 'NEXUS_AUTH_V1 {"type":"close","session":1}';;
account--json) echo '{"stored":true,"username":"someone@example.test"}';;
profile--json) echo '{"gamertag":" Player One "}';;
esac"#, "", vec![]);
    assert_eq!(call(&s.x, "sign_in", &json!({}), &Quiet::default()).unwrap(), json!({ "pages": true }));
    let x = &s.x;
    std::thread::scope(|t| {
        let job = t.spawn(|| call(x, "log_in", &json!({}), &Quiet::default()));
        let until = |n: usize| { for _ in 0..200 { if s.told.lock().unwrap().len() >= n { break; } std::thread::sleep(Duration::from_millis(20)); } s.told.lock().unwrap()[n - 1].clone() };
        let first = until(1);
        assert_eq!((&first["open"], &first["session"], &first["headers"]["hostapp"]), (&json!("https://login.live.com/ppsecure/x"), &json!(1), &json!("CloudExperienceHost")));
        // A late word of an older page is dropped.
        for (n, text) in [(0, "old"), (1, "ask")] { x.more("page", &json!({ "session": n, "text": text }), &Quiet::default()).unwrap(); }
        assert!(until(2)["run"].as_str().unwrap().contains(r#"\"context\":\"c\\\"1\""#));
        x.more("page", &json!({ "session": 1, "text": "token" }), &Quiet::default()).unwrap();
        assert_eq!(until(3), json!({ "close": true }));
        assert_eq!(job.join().unwrap().unwrap(), true);
    });
    assert_eq!((s.vault.read()["user"].as_str(), s.vault.read()["name"].as_str()), (Some("someone@example.test"), Some("Player One")));
    // Without the player's name the address is not shown in full.
    s.vault.write(&json!({ "slots": { "k": [1] }, "user": "someone@example.test" }));
    assert_eq!(s.x.account().as_deref(), Some("s•••@example.test"));
}

#[test]
fn the_user_can_close_the_sign_in() {
    let s = set("xbox-login2", "echo 'NEXUS_AUTH_V1 {\"type\":\"open\",\"session\":1,\"url\":\"https://login.live.com/\"}'; read a; read a", "", vec![]);
    let t = Quiet::default();
    std::thread::scope(|h| {
        h.spawn(|| { std::thread::sleep(Duration::from_millis(300)); t.stop().store(true, Ordering::Relaxed); });
        assert_eq!(s.x.more("log_in", &json!({}), &t), Err(Wrong::Stopped));
    });
    assert_eq!(s.told.lock().unwrap().last(), Some(&json!({ "close": true })));
    let s = set("xbox-login3", "echo 'NEXUS_AUTH_V1 {\"type\":\"open\",\"session\":1,\"url\":\"https://login.live.com.evil.example/\"}'; read a", "", vec![]);
    assert!(s.x.more("log_in", &json!({}), &Quiet::default()).is_err());
}

/// `streaming PRODUCT FOLDER ...`
const LOADS: &str = r#"[ "$1" = streaming ] || exit 1
echo "$*" >> "$HOME/calls"; [ -f "$3/.xodus-streaming.msixvc" ] && echo had >> "$HOME/calls"
echo 'NEXUS_PROGRESS {"schema":1,"sequence":0,"phase":"initializing"}'
echo 'NEXUS_PROGRESS {"schema":1,"sequence":1,"phase":"downloading","completedBytes":5,"totalBytes":10}'
[ -f "$HOME/hang" ] && read a && echo "$a" >> "$HOME/calls" && exec sleep 60
[ -f "$HOME/full" ] && echo 'not enough free disk space on /x: need 9 bytes, have 1 bytes (files: 9)' >&2 && exit 1
echo '<Game><ExecutableList><Executable Name="bin\game.exe" TargetDeviceFamily="PC"/></ExecutableList></Game>' > "$3/MicrosoftGame.config"
mkdir -p "$3/bin"; echo secret > "$3/bin/Game.exe"; echo m > "$3/.xodus-streaming.msixvc"
echo 'NEXUS_PROGRESS {"schema":1,"sequence":2,"phase":"complete","completedBytes":10,"totalBytes":10}'"#;

fn game() -> Owned { Owned { app: A.into(), title: "Zed".into(), data: json!({ "content": CONTENT, "market": "DE" }), ..Default::default() } }

#[test]
fn a_whole_installation() {
    let s = set("xbox-install", LOADS, "", vec![product(A, "Zed", json!([pc(CONTENT, "aa", 10)]), Value::Null)]);
    signed_in(&s);
    let (home, to) = (s.dir.join("xbox"), s.dir.join("game"));
    let wish = Wish { folder: to.clone(), ..Default::default() };
    let calls = || std::fs::read_to_string(home.join("calls")).unwrap_or_default();
    std::fs::create_dir_all(&home).unwrap();
    // Stopped half way.
    std::fs::write(home.join("hang"), "").unwrap();
    let t = Quiet::default();
    std::thread::scope(|h| {
        h.spawn(|| { for _ in 0..200 { if t.1.lock().unwrap().0 == 5 { break; } std::thread::sleep(Duration::from_millis(20)); } t.stop().store(true, Ordering::Relaxed); });
        assert_eq!(s.x.install(&game(), &wish, &t), Err(Wrong::Stopped));
    });
    assert!(calls().contains("pause"));
    assert_eq!(note(&to)["done"], false);
    std::fs::remove_file(home.join("hang")).unwrap();
    std::fs::write(home.join("full"), "").unwrap();
    assert_eq!(s.x.install(&game(), &wish, &Quiet::default()), Err(says("There is not enough space")));
    std::fs::remove_file(home.join("full")).unwrap();
    std::fs::write(home.join("calls"), "").unwrap();
    let t = Quiet::default();
    let i = s.x.install(&game(), &wish, &t).unwrap();
    assert_eq!((i.version.as_str(), i.exe.as_deref()), ("000000aa", Some("bin/Game.exe")));
    assert_eq!(*t.1.lock().unwrap(), (5, 10));
    assert_eq!(calls(), format!("streaming {A} {} --market DE --progress-json --control-stdin --selected-content-id {CONTENT} --parallel 32\n", to.display()));
    assert_eq!(note(&to)["done"], true);
    // Again without a new build: a repair, for which the backend starts from its full list.
    s.x.install(&game(), &wish, &Quiet::default()).unwrap();
    assert!(!calls().contains("had"));
    // An older build is updated from what is there.
    let mut n = note(&to);
    n["build"] = json!("old");
    write_note(&to, &n).unwrap();
    s.x.install(&game(), &wish, &Quiet::default()).unwrap();
    assert!(calls().contains("had"));
    // Another game's folder is not touched.
    n["app"] = json!(B);
    write_note(&to, &n).unwrap();
    assert!(s.x.install(&game(), &wish, &Quiet::default()).is_err());
}

/// `run FOLDER droiddeck:prepare ...`: a view as the backend makes it; it goes when the input ends.
const RUNS: &str = r#"[ "$1" = run ] || exit 1
[ -f "$HOME/refuse" ] && echo 'Microsoft did not grant a license for this account and package.' >&2 && exit 1
V="$TMPDIR/droiddeck-xbox-1"; mkdir -p "$V/bin" "$V/Proj/Binaries"; echo MZopen > "$V/bin/Game.exe"
ln -s "$2/data" "$V/data"; ln -s "$2/bin/XGameRuntime.dll" "$V/bin/XGameRuntime.dll"; echo x > "$V/Proj/Binaries/p.exe"; mkdir -p "$TMPDIR/mounts"
echo "DROIDDECK_LAUNCH_V1 {\"exe\":\"$V/bin/Game.exe\",\"playfab\":\"XBL3.0 x=1;t\",\"mountRoot\":\"$TMPDIR/mounts\"}"
read a; rm -rf "$V"; echo ended >> "$HOME/calls""#;

fn installed(s: &Set) -> (Start, PathBuf, PathBuf) {
    let (to, prefix) = (s.dir.join("game"), s.dir.join("prefix"));
    for d in [to.join("bin"), to.join("data"), prefix.join("drive_c/windows/system32"), prefix.join("drive_c/users/Public"), prefix.join("drive_c/users/me/AppData")] { std::fs::create_dir_all(d).unwrap(); }
    for (f, t) in [("bin/Game.exe", "secret"), ("bin/XGameRuntime.dll", "Microsoft's"), ("data/world", "w"), ("MicrosoftGame.config", "<Game><Executable Name=\"bin\\Game.exe\"/></Game>"), (COMPLETE, "m")] { std::fs::write(to.join(f), t).unwrap(); }
    write_note(&to, &json!({ "app": A, "market": "DE", "done": true })).unwrap();
    let s32 = prefix.join("drive_c/windows/system32");
    std::fs::write(s32.join("winhttp.dll"), "wine").unwrap();
    std::fs::write(s32.join("wintypes.dll"), CLASS_TEXT.encode_utf16().flat_map(u16::to_le_bytes).collect::<Vec<_>>()).unwrap();
    std::fs::write(prefix.join("system.reg"), "WINE REGISTRY Version 2\n\n[Software\\\\Microsoft\\\\WindowsRuntime\\\\ActivatableClassId\\\\Has.It] 1\n\"DllPath\"=\"C:\\\\windows\\\\system32\\\\wintypes.dll\"\n\n[Software\\\\Wow6432Node\\\\Microsoft\\\\WindowsRuntime\\\\ActivatableClassId\\\\Has.It] 1\n\"DllPath\"=\"C:\\\\windows\\\\system32\\\\wintypes.dll\"\n\n[Software\\\\Wow6432Node\\\\Microsoft\\\\WindowsRuntime\\\\ActivatableClassId\\\\Has.Not] 1\n#time=1\n\"DllPath\"=\"C:\\\\windows\\\\system32\\\\wintypes.dll\"\n").unwrap();
    (Start { app: A.into(), folder: to.clone(), exe: to.join("bin/Game.exe"), prefix: prefix.clone(), ..Default::default() }, to, prefix)
}

#[test]
fn a_whole_start_and_end() {
    let s = set("xbox-start", RUNS, "touch \"$XDG_RUNTIME_DIR/xodus.sock\"; exec sleep 60", vec![]);
    signed_in(&s);
    let (mut st, to, prefix) = installed(&s);
    let s32 = prefix.join("drive_c/windows/system32");
    // Something an earlier, killed run left: its file is kept, what its link leads to is not touched.
    let old = s.dir.join("xbox/launch-old");
    std::fs::create_dir_all(old.join("v")).unwrap();
    std::fs::write(old.join("v/late.sav"), "late").unwrap();
    symlink(to.join("data"), old.join("v/data")).unwrap();
    std::fs::write(old.join("launch.json"), json!({ "folder": to, "view": old.join("v"), "first": [] }).to_string()).unwrap();

    s.x.prepare(&mut st, &Quiet::default()).unwrap();
    assert_eq!(std::fs::read_to_string(to.join("late.sav")).unwrap(), "late");
    assert_eq!(std::fs::read_to_string(to.join("data/world")).unwrap(), "w");
    assert!(!old.exists());
    assert_eq!(std::fs::read_to_string(&st.exe).unwrap(), "MZopen\n");
    let env: std::collections::BTreeMap<_, _> = st.env.iter().cloned().collect();
    assert_eq!((env["XODUS_SAVE_SYNC"].as_str(), env["XODUS_XSTS_PLAYFAB"].as_str(), env["XODUS_BRIDGE_KEY"].len()), ("off", "XBL3.0 x=1;t", 64));
    assert!(env["XODUS_MOUNT_ROOT"].starts_with("Z:\\") && env["XODUS_MOUNT_ROOT"].ends_with("\\mounts"));
    assert_eq!(st.overrides, ["xgameruntime=n", "winhttp=n", "windows.web=n", "twinapi.appcore=n"]);
    assert_eq!(st.registry, [("system".to_string(), "Software\\Microsoft\\WindowsRuntime\\ActivatableClassId\\Has.Not".to_string(), Some("DllPath".to_string()), "\"C:\\\\windows\\\\system32\\\\wintypes.dll\"".to_string())]);
    assert_eq!(std::fs::read_to_string(s32.join("winhttp.dll")).unwrap(), "ours winhttp");
    // The view has our Xbox DLL, the game's folder still Microsoft's.
    let bin = st.exe.parent().unwrap();
    assert_eq!(std::fs::read_to_string(bin.join("XGameRuntime.dll")).unwrap(), "ours xgameruntime");
    assert_eq!(std::fs::read_to_string(to.join("bin/XGameRuntime.dll")).unwrap(), "Microsoft's");
    assert!(s.x.install(&game(), &Wish { folder: to.clone(), ..Default::default() }, &Quiet::default()).is_err());

    // The game saves, once in Unreal's place and once beside itself.
    let view = bin.parent().unwrap();
    std::fs::write(view.join("Proj/Saved/one.sav"), "1").unwrap();
    std::fs::write(bin.join("two.sav"), "2").unwrap();
    s.x.more("ended", &json!({}), &Quiet::default()).unwrap();
    assert_eq!(std::fs::read_to_string(prefix.join("drive_c/users/me/AppData/Local/Proj/Saved/one.sav")).unwrap(), "1");
    assert_eq!(std::fs::read_to_string(to.join("bin/two.sav")).unwrap(), "2");
    assert_eq!(std::fs::read_to_string(to.join("bin/Game.exe")).unwrap(), "secret");
    assert_eq!(std::fs::read_to_string(s32.join("winhttp.dll")).unwrap(), "wine");
    assert!(s32.join("xgameruntime.dll").symlink_metadata().is_err());
    assert_eq!(std::fs::read_to_string(s.dir.join("xbox/calls")).unwrap(), "ended\n");
    assert!(!std::fs::read_dir(s.dir.join("xbox")).unwrap().flatten().any(|e| e.file_name().to_string_lossy().starts_with("launch-")));
}

#[test]
fn an_older_wine_keeps_its_winhttp() {
    let s = set("xbox-old", RUNS, "touch \"$XDG_RUNTIME_DIR/xodus.sock\"; exec sleep 60", vec![]);
    signed_in(&s);
    let (mut st, _, prefix) = installed(&s);
    let s32 = prefix.join("drive_c/windows/system32");
    std::fs::write(s32.join("wintypes.dll.dg-wine"), "old").unwrap();
    std::fs::remove_file(s32.join("wintypes.dll")).unwrap();
    // As a killed run leaves it.
    let ours = s.dir.join("parts").join(PACKAGE.0).join("windows/wintypes.dll");
    std::fs::write(&ours, CLASS_TEXT.encode_utf16().flat_map(u16::to_le_bytes).collect::<Vec<_>>()).unwrap();
    symlink(ours, s32.join("wintypes.dll")).unwrap();
    s.x.prepare(&mut st, &Quiet::default()).unwrap();
    assert_eq!(st.overrides, ["xgameruntime=n", "windows.web=n", "twinapi.appcore=n", "wintypes=n"]);
    assert!(st.registry.iter().any(|r| r.1.ends_with("PropertySet")));
    assert_eq!(std::fs::read_to_string(s32.join("winhttp.dll")).unwrap(), "wine");
    // Another Wine was chosen meanwhile: its files stay, not the ones put aside.
    std::fs::remove_file(s32.join("wintypes.dll")).unwrap();
    std::fs::write(s32.join("wintypes.dll"), "new").unwrap();
    s.x.more("ended", &json!({}), &Quiet::default()).unwrap();
    assert_eq!(std::fs::read_to_string(s32.join("wintypes.dll")).unwrap(), "new");
    assert_eq!(std::fs::read_dir(&s32).unwrap().count(), 2);
}

#[test]
fn a_start_that_fails_says_why_and_leaves_nothing() {
    let s = set("xbox-refused", RUNS, "[ -f \"$HOME/out\" ] && echo 'Required Xodus credentials are missing. Please sign in again.' >&2 && exit 1; touch \"$XDG_RUNTIME_DIR/xodus.sock\"; exec sleep 60", vec![]);
    signed_in(&s);
    let (st, to, prefix) = installed(&s);
    std::fs::create_dir_all(s.dir.join("xbox")).unwrap();
    std::fs::write(s.dir.join("xbox/refuse"), "").unwrap();
    assert_eq!(s.x.prepare(&mut st.clone(), &Quiet::default()), Err(says("Microsoft gave no licence. Is the game still yours or in your Game Pass?")));
    std::fs::write(s.dir.join("xbox/out"), "").unwrap();
    assert_eq!(s.x.prepare(&mut st.clone(), &Quiet::default()), Err(Wrong::SignedOut));
    std::fs::write(to.join(HALF), "").unwrap();
    assert_eq!(s.x.prepare(&mut st.clone(), &Quiet::default()), Err(says("The game is not complete. Repair it first")));
    assert!(!std::fs::read_dir(s.dir.join("xbox")).unwrap().flatten().any(|e| e.file_name().to_string_lossy().starts_with("launch-")));
    assert_eq!(std::fs::read_to_string(prefix.join("drive_c/windows/system32/winhttp.dll")).unwrap(), "wine");
}

#[test]
fn the_last_saves_are_sent() {
    let s = set("xbox-saves", RUNS, "touch \"$XDG_RUNTIME_DIR/xodus.sock\"; exec sleep 60", vec![]);
    signed_in(&s);
    let (mut st, to, prefix) = installed(&s);
    st.options.insert("saves".into(), json!("on"));
    s.x.prepare(&mut st, &Quiet::default()).unwrap();
    let save = prefix.join("drive_c/users/me/AppData/Local/XodusGameSave/42/scid-1/slot");
    std::fs::create_dir_all(&save).unwrap();
    std::fs::write(save.join("index"), "version 1\ndirty 1\n").unwrap();
    // This Wine sends them.
    let wine = s.dir.join("wine");
    std::fs::write(&wine, format!("#!/bin/sh\nprintf '%s %s\\n' \"$1\" \"$XODUS_X\" > {0}/ran; cat bxsaveup.txt >> {0}/ran; echo 'dirty 0' > {1}/index\n", s.dir.display(), save.display())).unwrap();
    std::fs::set_permissions(&wine, std::os::unix::fs::PermissionsExt::from_mode(0o755)).unwrap();
    let a = json!({ "prefix": prefix, "folder": to, "wine": wine, "env": { "XODUS_X": "yes", "PATH": "/usr/bin:/bin:/system/bin" } });
    assert_eq!(s.x.more("saves", &a, &Quiet::default()).unwrap(), json!({ "left": 0 }));
    let ran = std::fs::read_to_string(s.dir.join("ran")).unwrap();
    assert!(ran.contains("\\bin\\bxsaveup.exe yes\n") && ran.contains("\\MicrosoftGame.config\nscid-1\n"), "{ran}");
}

#[test]
fn the_download_is_described() {
    let s = set("xbox-parts", "", "", vec![]);
    let p = s.x.more("parts", &json!({}), &Quiet::default()).unwrap();
    assert_eq!((&p[0]["ready"], p[0]["folder"].as_str().map(|f| f.ends_with(PACKAGE.0))), (&json!(true), Some(true)));
    let p = s.x.more("parts", &json!({ "parts": s.dir.join("elsewhere") }), &Quiet::default()).unwrap();
    assert_eq!(p[0]["ready"], false);
    signed_in(&s);
    assert_eq!(s.x.owned(), Err(says("Xbox needs its download first")));
}

#[test]
fn small_things() {
    assert!(trusted("https://login.live.com/x?y") && !trusted("https://login.live.com:1/x") && !trusted("http://login.live.com/") && !trusted("https://a@login.live.com/"));
    assert_eq!(split_locale("de-AT"), ("de-AT".into(), "AT".into()));
    assert_eq!(split_locale("zh-Hans-CN"), ("zh-CN".into(), "CN".into()));
    assert_eq!(split_locale(""), ("en-US".into(), "US".into()));
    assert_eq!(plain("NEXUS_CREDENTIAL_ERROR_V1 whatever"), None);
    assert_eq!(plain("Package was not found, is it owned by the user?"), Some(says("Microsoft has no PC version of this game for your account")));
    let feed = |state: &str| format!("<ServiceStatus><Scenario><Name>Store</Name><Status><Name>Impacted</Name></Status></Scenario><Scenario><Status><Name>{state}</Name></Status><Name>Sign-in</Name></Scenario></ServiceStatus>");
    assert!(sign_in_down(&feed("Impacted")) && !sign_in_down(&feed("None")) && !sign_in_down("<html>"));
}

/// With the real backend: XODUS_PACKAGE=<unpacked package> cargo test --lib real_backend -- --ignored
#[test]
#[ignore]
fn real_backend_reads_its_secrets_from_us() {
    let d = folder("xbox-real");
    let vault = Arc::new(Kept::default());
    let b = Backend { slots: Arc::new(Slots::new(vault)), package: std::env::var("XODUS_PACKAGE").unwrap().into(), home: d };
    let a = b.ask(&["account", "--json"], Duration::from_secs(20)).unwrap();
    assert_eq!(a["stored"], false);
    assert_eq!(b.ask(&["library", "--json", "--market", "US"], Duration::from_secs(20)), Err(Wrong::SignedOut));
}

/// Microsoft's public catalog as it is today; needs the net, no account.
#[test]
#[ignore]
fn live_catalog_knows_these_games() {
    let access = [("9NKX70BBCDRN", "gamepass"), ("9P9VNSQK1W3K", "owned"), ("9NBLGGH4PBBM", "owned")].map(|(i, a)| (i.to_string(), a)).into();
    let all = catalog::games(catalog::CATALOG, &access, &catalog::Cloud::default(), "US", "de-US").unwrap();
    // A bundle, a game, and one whose PC version is no package of this kind.
    assert_eq!(all.iter().map(|g| g.app.as_str()).collect::<Vec<_>>(), ["9P9VNSQK1W3K", "9NNX1VVR3KNQ"], "{all:?}");
    assert!(all.iter().all(|g| g.cover.is_some() && g.wide.is_some() && g.data["content"].as_str().unwrap().len() == 36));
}

/// LIST=<[{id, access}]> cargo test --lib what_a_list_becomes -- --ignored --nocapture
#[test]
#[ignore]
fn what_a_list_becomes() {
    let l: Value = serde_json::from_slice(&std::fs::read(std::env::var("LIST").unwrap()).unwrap()).unwrap();
    let mut access = std::collections::BTreeMap::new();
    for g in l["games"].as_array().unwrap() { for i in ["id", "cloudId"] { if let Some(i) = g[i].as_str() { access.entry(i.to_string()).or_insert(if g["access"] == "owned" { "owned" } else { "gamepass" }); } } }
    let cloud = catalog::Cloud::load(catalog::LISTS, "US").unwrap();
    println!("lists {} {}", cloud.pass.len(), cloud.all.len());
    let all = catalog::games(catalog::CATALOG, &access, &cloud, "US", "en-US").unwrap();
    std::fs::write(std::env::var("OUT").unwrap(), json!(all.iter().map(|g| json!({ "app": g.app, "title": g.title, "data": g.data })).collect::<Vec<_>>()).to_string()).unwrap();
}
