use super::super::testing::{folder, Box as Safe, Quiet};
use super::super::web::{serve, Answer};
use super::*;
use crate::proto_wire::Writer;
use std::collections::HashMap;

/// Amazon as a made-up server.
#[derive(Default)]
struct World { version: String, list: Vec<u8>, sdk: Vec<u8>, files: HashMap<String, Vec<u8>>, asked: Vec<String>, expired: usize, halt: Option<Arc<Quiet>> }

fn message(f: impl FnOnce(&mut Writer)) -> Vec<u8> { let mut b = Vec::new(); f(&mut Writer::new(&mut b)); b }

fn list(files: &[(&str, &[u8])], xz: bool) -> Vec<u8> {
    let package = message(|w| {
        w.string_field(1, "game");
        for (path, body) in files {
            let hash = message(|w| { w.uint64_field(1, 0); w.bytes_field(2, &Sha256::digest(body)); });
            w.submessage_field(2, &message(|w| { w.string_field(1, path); w.uint64_field(3, body.len() as u64); w.submessage_field(5, &hash); }));
        }
    });
    let body = message(|w| w.submessage_field(1, &package));
    let mut packed = Vec::new();
    if xz { lzma_rs::xz_compress(&mut &body[..], &mut packed).unwrap(); } else { lzma_rs::lzma_compress(&mut &body[..], &mut packed).unwrap(); }
    let head = message(|w| w.submessage_field(1, &message(|w| w.uint64_field(1, 1))));
    [(head.len() as u32).to_be_bytes().to_vec(), head, packed].concat()
}

impl World {
    fn put(&mut self, version: &str, files: &[(&str, &[u8])]) {
        self.version = version.into();
        self.list = list(files, version == "v2");
        for (_, b) in files { self.files.insert(hex(&Sha256::digest(b)), b.to_vec()); }
    }
}

fn start(w: World) -> (Amazon, Arc<Mutex<World>>) {
    let world = Arc::new(Mutex::new(w));
    let (inner, base) = (world.clone(), Arc::new(Mutex::new(String::new())));
    let own = base.clone();
    let at = serve(move |r| {
        let me = own.lock().unwrap().clone();
        let mut w = inner.lock().unwrap();
        w.asked.push(r.path.clone());
        let ask: Value = serde_json::from_str(&r.text()).unwrap_or(Value::Null);
        let signed = r.header("x-amzn-token") == Some("good");
        let (path, query) = r.path.split_once('?').unwrap_or((&r.path, ""));
        match path {
            "api.amazon.com/auth/register" => {
                if ask["auth_data"]["authorization_code"] != "abc" { return Answer::code(400); }
                assert_eq!(ask["auth_data"]["client_id"], client(ask["registration_data"]["device_serial"].as_str().unwrap()));
                Answer::json(json!({ "response": { "success": { "tokens": { "bearer": { "access_token": "good", "refresh_token": "r", "expires_in": "3600" } }, "extensions": { "customer_info": { "name": "Anna Smith", "given_name": "Anna" } } } } }))
            }
            "api.amazon.com/auth/token" => if ask["source_token"] == "r" { Answer::json(json!({ "access_token": "good", "expires_in": 3600 })) } else { Answer::code(400) },
            "api.amazon.com/auth/deregister" => Answer::ok(""),
            "gaming.amazon.com/api/distribution/entitlements" if signed => {
                assert_eq!((r.header("content-encoding"), ask["hardwareHash"].as_str().unwrap().len()), (Some("amz-1.0"), 64));
                let e = |id: &str, more: Value| json!({ "id": format!("e{id}"), "product": { "id": id, "title": format!("T{id}"), "sku": "s", "productDetail": { "iconUrl": "https://i/icon", "details": more } } });
                Answer::json(if ask["nextToken"].is_null() { json!({ "nextToken": "2", "entitlements": [e("a", json!({ "backgroundUrl1": "https://i/wide", "logoUrl": "https://i/logo" })), e("dlc", json!({ "parentProductId": "a" }))] }) } else { json!({ "nextToken": "", "entitlements": [e("a", json!({})), e("b", json!({ "productType": "GAME" }))] }) })
            }
            "gaming.amazon.com/api/distribution/v2/public" if signed => match ask["Operation"].as_str().unwrap() {
                "GetGameDownload" => { assert_eq!(ask["entitlementId"], "ea"); Answer::json(json!({ "versionId": w.version, "downloadUrl": format!("{me}cdn/x?sig=1") })) }
                _ => Answer::json(json!({ "versionIds": { "a": w.version } })),
            },
            SDK if signed => Answer::json(json!({ "versionId": "s1", "downloadUrl": format!("{me}sdk?sig=1") })),
            "cdn/x/manifest.proto" => Answer::ok(w.list.clone()),
            "sdk/manifest.proto" => Answer::ok(w.sdk.clone()),
            _ => {
                let Some(name) = path.strip_prefix("cdn/x/files/").or_else(|| path.strip_prefix("sdk/files/")) else { return Answer::code(if signed { 404 } else { 401 }) };
                assert_eq!(query, "sig=1");
                if w.expired > 0 { w.expired -= 1; return Answer::code(403); }
                if let Some(t) = &w.halt { t.0.store(true, Ordering::Relaxed); std::thread::sleep(Duration::from_millis(300)); }
                Answer::file(&r, &w.files[name])
            }
        }
    });
    *base.lock().unwrap() = at.clone();
    let mut a = Amazon::new(Arc::new(Safe(Mutex::new(json!({ "access": "good", "refresh": "r", "until": now() + 3600, "serial": "S" })))));
    a.web = at;
    (a, world)
}

fn one() -> Owned { Owned { app: "a".into(), title: "T".into(), data: json!({ "entitlement": "ea", "sku": "sku1" }), ..Default::default() } }
fn loaded(w: &Mutex<World>) -> usize { let mut w = w.lock().unwrap(); let n = w.asked.iter().filter(|p| p.starts_with("cdn/x/files/")).count(); w.asked.clear(); n }

const FUEL: &str = "\u{feff}{ // how to start\n \"SchemaVersion\": \"2\", /* two */ \"PostInstall\": [{ \"Command\": \"_redist\\\\vc_redist.x64.exe\", \"Args\": [\"/q\"] },],\n \"Main\": { \"Command\": \"BIN\\\\game.exe\", \"Args\": [\"-url\", \"http://x y\"], \"WorkingSubdirOverride\": \"bin\", } }";

#[test]
fn signing_in_makes_a_device() {
    let (a, w) = start(World::default());
    a.sign_out();
    assert!(a.account().is_none() && a.owned() == Err(Wrong::SignedOut));
    assert!(a.signed("https://www.amazon.com/?openid.oa2.authorization_code=abc", None).is_err());
    let SignIn::Web { url, agent, .. } = a.sign_in() else { panic!() };
    let q: HashMap<_, _> = reqwest::Url::parse(&url).unwrap().query_pairs().into_owned().collect();
    let p = a.pending.lock().unwrap();
    assert_eq!((q["openid.oa2.client_id"].clone(), q["openid.oa2.code_challenge"].clone()), (format!("device:{}", client(&p.serial)), plain64(&Sha256::digest(&p.proof))));
    assert!(p.serial.len() == 32 && p.proof.len() == 43 && agent.unwrap().contains("Windows"));
    drop(p);
    assert_eq!(a.signed("https://www.amazon.com/ap/signin?x=1", None), Ok(false));
    assert!(a.signed("https://www.amazon.com/?openid.oa2.authorization_code=no", None).is_err());
    for _ in 0..2 { assert_eq!(a.signed("https://www.amazon.com/?openid.oa2.authorization_code=abc", None), Ok(true)); }
    assert_eq!(w.lock().unwrap().asked.iter().filter(|p| p.ends_with("/register")).count(), 2);
    assert_eq!(a.account(), Some("Anna".into()));
    let mut v = a.vault.read();
    v["until"] = json!(1);
    a.vault.write(&v);
    assert_eq!(a.token().unwrap(), "good");
    v["refresh"] = json!("old");
    a.vault.write(&v);
    assert_eq!(a.token(), Err(Wrong::SignedOut));
}

#[test]
fn the_library_without_extras() {
    let (a, _) = start(World::default());
    let all = a.owned().unwrap();
    assert_eq!(all.iter().map(|g| g.app.as_str()).collect::<Vec<_>>(), ["a", "b"]);
    assert_eq!((all[0].cover.as_deref(), all[0].wide.as_deref(), all[0].logo.as_deref(), &all[0].data), (Some("https://i/icon"), Some("https://i/wide"), Some("https://i/logo"), &json!({ "entitlement": "ea", "sku": "s" })));
}

#[test]
fn a_whole_installation_then_an_update_and_a_repair() {
    let (a, w) = start(World::default());
    let big: Vec<u8> = (0..400_000u32).map(|i| (i * 13 % 251) as u8).collect();
    w.lock().unwrap().put("v1", &[("Bin\\Game.exe", b"exe one"), ("bin\\data.pak", &big), ("fuel.json", FUEL.as_bytes()), ("old\\a.txt", b"a"), ("set.ini", b"shipped"), ("empty", b"")]);
    let o = a.offer(&one(), None).unwrap();
    assert_eq!((o.version.as_str(), o.bytes), ("v1", 400_015 + FUEL.len() as u64));
    let d = folder("amazon");
    let (t, wish) = (Quiet::default(), Wish { folder: d.clone(), ..Default::default() });
    w.lock().unwrap().expired = 2;
    let i = a.install(&one(), &wish, &t).unwrap();
    assert_eq!((i.version.as_str(), i.exe.as_deref(), i.arguments.as_str()), ("v1", Some("Bin/Game.exe"), "-url \"http://x y\""));
    assert_eq!(Value::Object(i.options), json!({ "entitlement": "ea", "sku": "sku1", "folder": "Bin", "redist": "vc_redist.x64.exe" }));
    let read = |n: &str| std::fs::read(d.join(n)).unwrap();
    assert!(read("Bin/data.pak") == big && read("empty").is_empty());
    let (done, total) = *t.1.lock().unwrap();
    assert_eq!((done, total), (o.bytes, o.bytes));
    loaded(&w);

    // An update: the same size with other content, one gone, one new; what the game changed stays.
    std::fs::write(d.join("set.ini"), "changed").unwrap();
    std::fs::write(d.join("save"), "mine").unwrap();
    w.lock().unwrap().put("v2", &[("Bin\\Game.exe", b"exe two"), ("bin\\data.pak", &big), ("fuel.json", FUEL.as_bytes()), ("new.txt", b"n"), ("set.ini", b"shipped"), ("empty", b"")]);
    assert_eq!(a.newest(&one()).unwrap(), Some("v2".into()));
    a.install(&one(), &wish, &t).unwrap();
    assert_eq!(loaded(&w), 2);
    assert!(read("Bin/Game.exe") == b"exe two" && read("new.txt") == b"n" && read("set.ini") == b"changed" && read("save") == b"mine" && !d.join("old").exists());

    // The same version again: a repair.
    std::fs::write(d.join("Bin/Game.exe"), "exe bad").unwrap();
    a.install(&one(), &wish, &t).unwrap();
    assert_eq!(loaded(&w), 2);
    assert!(read("Bin/Game.exe") == b"exe two" && read("set.ini") == b"shipped");
}

#[test]
fn a_stopped_installation_goes_on() {
    let (a, w) = start(World::default());
    let big = vec![7u8; 3_000_000];
    w.lock().unwrap().put("v1", &[("big", &big), ("small", b"s")]);
    let d = folder("amazon-stop");
    let wish = Wish { folder: d.clone(), ..Default::default() };
    let t = Arc::new(Quiet::default());
    w.lock().unwrap().halt = Some(t.clone());
    assert_eq!(a.install(&one(), &wish, t.as_ref()), Err(Wrong::Stopped));
    w.lock().unwrap().halt = None;
    assert!(!d.join("big").exists());
    // As a killed app leaves it: half a file.
    std::fs::write(d.join("big.dgpart"), &big[..2_000_000]).unwrap();
    a.install(&one(), &wish, &Quiet::default()).unwrap();
    assert!(std::fs::read(d.join("big")).unwrap() == big && !d.join("big.dgpart").exists());
}

#[test]
fn a_start_gets_the_licence_names_and_libraries() {
    let (a, w) = start(World::default());
    {
        let mut w = w.lock().unwrap();
        let files: [(&str, &[u8]); 3] = [("x\\Amazon Games Services\\Legacy\\FuelSDK_x64.dll", b"fuel"), ("x\\Amazon Games Services\\SDK\\AmazonGamesSDK_1.dll", b"sdk"), ("launcher.exe", b"no")];
        w.sdk = list(&files, false);
        for (_, b) in files { w.files.insert(hex(&Sha256::digest(b)), b.to_vec()); }
    }
    let (p, parts) = (folder("amazon-prefix"), folder("amazon-parts"));
    let mut s = Start { prefix: p.clone(), parts: parts.clone(), options: json!({ "entitlement": "ea", "sku": "sku1" }).as_object().unwrap().clone(), ..Default::default() };
    a.prepare(&mut s, &Quiet::default()).unwrap();
    assert!(s.env.contains(&("AMAZON_GAMES_FUEL_ENTITLEMENT_ID".into(), "ea".into())) && s.env.contains(&("FUEL_DIR".into(), "C:\\ProgramData\\Amazon Games Services\\Legacy".into())));
    let at = p.join("drive_c/ProgramData/Amazon Games Services");
    assert_eq!((std::fs::read(at.join("Legacy/FuelSDK_x64.dll")).unwrap(), std::fs::read(at.join("AmazonGamesSDK/AmazonGamesSDK_1.dll")).unwrap()), (b"fuel".to_vec(), b"sdk".to_vec()));
    // Without the net or an account the game starts all the same.
    a.sign_out();
    let mut s = Start { prefix: p, parts: folder("amazon-none"), ..Default::default() };
    a.prepare(&mut s, &Quiet::default()).unwrap();
}

#[test]
fn a_loose_note_and_a_strange_list() {
    assert_eq!(loose("{\"a\": \"// no \\\" comment\", \"b\": [1, 2, ], }").unwrap(), json!({ "a": "// no \" comment", "b": [1, 2] }));
    for bad in [&b""[..], b"\0\0\0\xff", b"\0\0\0\0junk", b"\xff\xff\xff\xffxxxx"] { assert!(read_list(bad).is_none()); }
}
