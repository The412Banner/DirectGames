use super::super::testing::{folder, Box as Kept, Quiet};
use super::super::web::{serve, Answer, Asked};
use super::super::{SignIn, Wrong};
use super::*;
use std::sync::Mutex;

const TICKET: &str = r#"<?xml version="1.0"?><Response ms="1" xmlns="CreateTicketResponse"><Status>1</Status><Ticket>T#</Ticket><SessionKey>k</SessionKey><SecsUntilExpiration>86399</SecsUntilExpiration><PlayerAccountId>7</PlayerAccountId>
<ScAuthToken>secret</ScAuthToken><Services Count="1"><S Id="a" AccessToken="secret">x &amp; y</S></Services><RockstarAccount><RockstarId>4242</RockstarId><Nickname>ann_1</Nickname><Email>a@b.c</Email><LoginGuid>secret</LoginGuid></RockstarAccount></Response>"#;

fn rockstar(r: Asked, seen: &Mutex<Vec<String>>) -> Answer {
    let (path, body) = (r.path.clone(), r.text());
    let n = { let mut s = seen.lock().unwrap(); s.push(path.split('?').next().unwrap().to_string()); s.len() };
    if path.starts_with("gateway") {
        if !path.contains("code=c%2B1") { return Answer::code(401); }
        assert!(path.contains("fingerprint=%7B%22fp%22%3A%7B") && path.contains("volume_serial"), "{path}");
        return Answer::json(json!({ "ScAuthToken": "sc", "RememberedMachineToken": "m", "LoginGuid": null }));
    }
    if path.ends_with("CreateTicketScAuthToken2") {
        assert!(body.contains("platformName=pcros") && r.header("scs-mfamachinefingerprint").unwrap().contains("DIRECTGAMES"));
        if !body.contains("scAuthToken=sc&") { return Answer::ok("<Response><Status>0</Status><Error Code=\"AuthenticationFailed\" CodeEx=\"ScAuthToken\"/></Response>"); }
        assert!(body.contains("rememberedMachineToken=m"));
        return Answer::ok(TICKET.replace('#', &n.to_string()));
    }
    if path.ends_with("GetAppsAndPackages") {
        if body.contains("ticket=old") { return Answer::ok("<Response><Status>0</Status><Error Code=\"AuthenticationFailed\" CodeEx=\"Ticket\"/></Response>"); }
        return Answer::ok("<Response><Status>1</Status><Packages><PackageJson>{\"title\":\"gta5\",\"isFeatured\":false}</PackageJson><PackageJson>{\"title\":\"rdr2\",\"isFeatured\":true}</PackageJson><PackageJson>{&quot;title&quot;:&quot;gta5&quot;}</PackageJson></Packages></Response>");
    }
    if path.ends_with("GetTitleAccessToken2") { assert!(body.contains("titleId=11")); return Answer::ok("<Response><Status>1</Status><Result>door</Result></Response>"); }
    if path.ends_with("ExchangeTitleAccessToken") { assert!(body.contains("titleAccessToken=door") && body.contains("payload=")); return Answer::ok(TICKET.replace("T#", "forthegame")); }
    Answer::code(404)
}

fn shop(name: &str, kept: Value) -> (Rockstar, Arc<Kept>, Arc<Mutex<Vec<String>>>) {
    let (vault, seen) = (Arc::new(Kept(Mutex::new(kept))), Arc::new(Mutex::new(vec![])));
    let s = seen.clone();
    let web = serve(move |r| rockstar(r, &s));
    (Rockstar { me: Arc::new(Account::at(vault.clone(), &web, folder(name).join("who.json"))) }, vault, seen)
}

const DONE: &str = "https://signin.rockstargames.com/directgames/?code=c%2B1";

#[test]
fn the_user_signs_in_on_rockstars_page() {
    let (s, vault, seen) = shop("rs-in", Value::Null);
    assert_eq!(s.account(), None);
    let SignIn::Asked { url, script } = s.sign_in() else { panic!() };
    assert!(url.starts_with("https://signin.rockstargames.com/") && script.contains(&format!("location.href !== \"{url}\"")) && !script.contains('@'));
    // The page itself, and pages of others, are no sign-in.
    for u in [url.as_str(), "https://signin.rockstargames.com/signin/user-form?cid=launcher", "https://evil.example/directgames/?code=c%2B1"] { assert_eq!(s.signed(u, None), Ok(false)); }
    assert!(seen.lock().unwrap().is_empty());
    // The same address is told more than once, but a code is good for one use.
    assert_eq!((s.signed(DONE, None), s.signed(DONE, None)), (Ok(true), Ok(true)));
    assert_eq!(*seen.lock().unwrap(), ["gateway", "services/auth.asmx/CreateTicketScAuthToken2"]);
    assert_eq!(s.account().as_deref(), Some("ann_1"));
    let t = s.me.ticket().unwrap();
    assert_eq!((t.ticket.as_str(), t.user.as_str(), t.mail.as_str()), ("T2", "4242", "a@b.c"));
    assert_eq!(seen.lock().unwrap().len(), 2, "the ticket is still good");
    assert_eq!(vault.0.lock().unwrap()["token"], "sc");
    s.sign_out();
    assert_eq!((s.account(), s.me.ticket()), (None, Err(Wrong::SignedOut)));
}

#[test]
fn a_sign_in_that_does_not_work_leaves_nobody() {
    let (s, _, _) = shop("rs-no", Value::Null);
    assert!(matches!(s.signed("https://signin.rockstargames.com/directgames/?code=bad", None), Err(Wrong::Says(t)) if t.contains("401")));
    assert!(s.signed("https://signin.rockstargames.com/directgames/?left=1", None).is_err());
    assert_eq!(s.account(), None);
}

#[test]
fn the_computer_stays_the_same() {
    let (s, _, _) = shop("rs-who", Value::Null);
    let a = s.me.who();
    s.sign_out();
    assert_eq!((s.me.who(), a["volume_serial"].as_str().unwrap().len(), a["cpu_info"].as_str().unwrap().len()), (a.clone(), 8, 16));
    let other = Account::at(Arc::new(Kept::default()), "http://x/", s.me.kept.clone().unwrap());
    assert_eq!(other.who(), a);
}

#[test]
fn a_ticket_that_has_gone_bad_is_replaced_once() {
    let (s, _, seen) = shop("rs-old", json!({ "token": "sc", "machine": "m", "ticket": "old", "until": u64::MAX }));
    assert_eq!(s.more("titles", &Value::Null, &Quiet::default()), Ok(json!(["gta5"])));
    assert_eq!(seen.lock().unwrap().len(), 3);
    let (s, _, _) = shop("rs-gone", json!({ "token": "gone", "ticket": "old", "until": u64::MAX }));
    assert_eq!(s.more("titles", &Value::Null, &Quiet::default()), Err(Wrong::SignedOut));
}

#[test]
fn the_game_gets_nothing_that_opens_the_account() {
    let (s, _, _) = shop("rs-game", json!({ "token": "sc", "machine": "m" }));
    let g = s.me.ticket().unwrap().game;
    assert!(!g.contains("secret"), "{g}");
    let n = super::super::ea::xml::read(&g).unwrap();
    assert_eq!((n.of("Ticket"), n.of("SessionKey"), n.child("RockstarAccount").unwrap().of("RockstarId"), n.child("Services").unwrap().of("S")), ("T1", "k", "4242", "x & y"));
}

fn title(name: &str) -> (std::path::PathBuf, std::path::PathBuf) {
    let d = folder(name);
    let g = d.join("Grand Theft Auto V");
    std::fs::create_dir_all(g.join("Redistributables")).unwrap();
    for f in ["GTA5.exe", "PlayGTAV.exe"] { std::fs::write(g.join(f), "MZ").unwrap(); }
    std::fs::write(g.join("title.rgl"), game::seal(&json!({ "titleId": "gta5", "rosTitleId": 11, "principalFileName": "gta5.exe", "installFolderRegKey": "Rockstar Games\\Grand Theft Auto V" }))).unwrap();
    (d, g)
}

#[test]
fn a_game_says_who_it_is() {
    let (d, g) = title("rs-title");
    let t = game::look(&g, &g.join("PlayGTAV.exe")).unwrap();
    assert_eq!((t.id.as_str(), t.number, t.platform, t.exe.clone()), ("gta5", 11, 8, g.join("GTA5.exe")));
    // GTA V Enhanced has the same number and another platform.
    std::fs::write(g.join("GTA5_Enhanced.exe"), "MZ").unwrap();
    std::fs::write(g.join("title.rgl"), game::seal(&json!({ "titleId": "gta5_gen9", "rosTitleId": 11, "rosPlatform": "pcrosalt", "principalFileName": "GTA5_Enhanced.exe" }))).unwrap();
    let t = game::look(&g, &g.join("PlayGTAV.exe")).unwrap();
    assert_eq!((t.id.as_str(), t.number, t.platform, t.exe.clone()), ("gta5_gen9", 11, 22, g.join("GTA5_Enhanced.exe")));
    assert_eq!(game::look(&d, &d.join("other.exe")), None);
    std::fs::write(g.join("title.rgl"), b"RGLMxxxx").unwrap();
    assert_eq!(game::look(&g, &g.join("GTA5.exe")), None);
}

/// The one of GTA V from Steam: RGL=file cargo test --lib rockstar -- --ignored
#[test] #[ignore]
fn the_real_one() {
    let (_, g) = title("rs-real");
    std::fs::copy(std::env::var("RGL").unwrap(), g.join("title.rgl")).unwrap();
    println!("{:?}", game::look(&g, &g.join("PlayGTAV.exe")).unwrap());
}

#[test]
fn the_social_clubs_installer_is_found_and_fetched() {
    use sha2::{Digest, Sha256};
    let sum = |b: &[u8]| Sha256::digest(b).iter().map(|b| format!("{b:02x}")).collect::<String>();
    let n = |t: &str| super::super::ea::xml::read(t).unwrap();
    let apps = n("<R><Apps><App Id=\"1\" Name=\"launcher\"><Branches><Branch BuildId=\"0\" IsDefault=\"true\"><AccessToken>no</AccessToken></Branch><Branch BuildId=\"5\"><AccessToken>door</AccessToken></Branch></Branches></App><App Name=\"gta5\"/></Apps></R>");
    assert_eq!((build::branch(&apps, "launcher").as_deref(), build::branch(&apps, "gta5"), build::branch(&apps, "x")), (Some("door"), None, None));
    let file = |path: &str, at: u64| format!("<FileDetails FileEntryId=\"9\" FileSize=\"6\"><RelativePath>{path}</RelativePath><SHA256Hash>AB</SHA256Hash><FileChunks><Chunk FileChunkId=\"b\" SHA256Hash=\"{}\" StartByteOffset=\"{at}\" Size=\"3\"/><Chunk FileChunkId=\"a\" SHA256Hash=\"{}\" StartByteOffset=\"0\" Size=\"3\"/></FileChunks></FileDetails>", sum(b"def"), sum(b"abc"));
    let s = build::setup(&n(&format!("<R><Result>{}{}</Result></R>", file("Launcher.exe", 3), file("Redistributables\\SocialClub\\Social-Club-Setup.exe", 3)))).unwrap();
    assert_eq!((s.entry.as_str(), s.bytes, s.pieces[0].id.as_str(), s.pieces[1].at, s.sum.as_str()), ("9", 6, "a", 3, "ab"));
    // A hole, and a build without it.
    assert_eq!(build::setup(&n(&format!("<R>{}</R>", file("Social-Club-Setup.exe", 4)))), None);
    assert_eq!(build::setup(&n(&format!("<R>{}</R>", file("Launcher.exe", 3)))), None);
}

#[test]
fn a_start_is_handed_over() {
    let (s, _, _) = shop("rs-start", json!({ "token": "sc", "machine": "m" }));
    let (d, g) = title("rs-begin");
    let social = d.join("parts/rockstar/social");
    std::fs::create_dir_all(social.join("locales")).unwrap();
    for f in build::NEEDED.iter().copied().chain(["locales/en.pak"]) { std::fs::write(social.join(f), "x").unwrap(); }
    let (prefix, spec, log) = (d.join("prefix"), d.join("271590.spec"), d.join("rockstar.log"));
    std::fs::create_dir_all(&prefix).unwrap();
    std::fs::write(&spec, "C:\\Program Files (x86)\\Steam\\steamapps\\common\\GTAV\\PlayGTAV.exe\n271590\n").unwrap();
    let a = json!({ "root": g, "exe": g.join("PlayGTAV.exe"), "prefix": prefix, "parts": d.join("parts"), "spec": spec, "log": log, "arguments": ["-nobattleye", "-rglLanguage=de-DE"], "steam": "271590" });
    let r = s.more("begin", &a, &Quiet::default()).unwrap();
    let program = "C:\\Program Files\\Rockstar Games\\Launcher\\Launcher.exe";
    assert_eq!(r["program"], program);
    assert_eq!(std::fs::read_to_string(&spec).unwrap(), format!("{program}\n271590\n"));
    let at = prefix.join("drive_c/Program Files/Rockstar Games");
    assert_eq!(std::fs::read_link(at.join("Social Club/locales/en.pak")).unwrap(), social.join("locales/en.pak"));
    let h: Value = serde_json::from_str(&std::fs::read_to_string(at.join("Launcher/launch.json")).unwrap()).unwrap();
    assert_eq!((h["session"]["accountId"].as_str(), h["session"]["titleId"].as_str(), h["args"].clone()), (Some("4242"), Some("gta5"), json!(["-fromRGL", "-useSteam", "-steamAppId=271590", "-nobattleye", "-rglLanguage=de-DE"])));
    let pass = h["session"]["ticket"].as_str().unwrap();
    assert!(pass.contains("<Ticket>forthegame</Ticket>") && !pass.contains("secret"), "{pass}");
    assert!(h["exe"].as_str().unwrap().starts_with("Z:\\") && h["exe"].as_str().unwrap().ends_with("\\Grand Theft Auto V\\GTA5.exe"));
    assert_eq!(std::os::unix::fs::PermissionsExt::mode(&std::fs::metadata(at.join("Launcher/launch.json")).unwrap().permissions()) & 0o777, 0o600);
    let list = r["registry"].as_array().unwrap();
    assert!(list.contains(&json!(["system", "Software\\Wow6432Node\\Rockstar Games\\Launcher", "InstallFolder", "\"C:\\\\Program Files\\\\Rockstar Games\\\\Launcher\""])) && list.len() == 8);
    // The log is passed on to others when something goes wrong.
    let t = std::fs::read_to_string(&log).unwrap();
    assert!(t.contains("the account has: gta5") && !t.contains("a@b.c") && !t.contains("ann_1") && !t.contains("4242") && !t.contains("T2"), "{t}");
    s.more("ended", &json!({ "prefix": prefix }), &Quiet::default()).unwrap();
    assert!(!at.join("Launcher/launch.json").exists());
}

/// The numbers are those of the Social Club 2.4.0.319 itself; its own reader took this file.
#[test]
fn the_user_is_kept_as_the_social_club_does_it() {
    use sha2::{Digest, Sha256};
    assert_eq!(profile::folder(123456789), "7038C584");
    let u = profile::User { number: 123456789, name: "Nick", mail: "a@b.c", token: &"TOKEN".repeat(50), machine: "machine", steam: 76561197960265728 };
    let own: [u8; 32] = std::array::from_fn(|i| i as u8);
    let f = profile::file(&u, &own, [1, 2], 1_798_000_000);
    if let Ok(to) = std::env::var("PROFILE") { std::fs::write(to, &f).unwrap(); }
    assert_eq!((f.len(), Sha256::digest(&f).iter().map(|b| format!("{b:02x}")).collect::<String>().as_str()), (2508, "599f4b5d49c022bc7811545887d2702ec46b37cc07aab1f2f11e2e882f4420b6"));

    // The key is where the library's own code takes it from.
    let mut dll = vec![0u8; 0x800];
    dll[0x3c] = 0x40;
    dll[0x40..0x48].copy_from_slice(b"PE\0\0\x64\x86\x02\x00");
    let at = 0x40 + 24;
    for (i, (place, raw)) in [(0x1000u32, 0x200u32), (0x2000, 0x400)].into_iter().enumerate() {
        for (n, v) in [(12, place), (16, 0x200), (20, raw)] { dll[at + i * 40 + n..][..4].copy_from_slice(&u32::to_le_bytes(v)); }
    }
    dll[0x210..0x222].copy_from_slice(&[0x48, 0x8b, 0x4f, 0x38, 0x48, 0x8d, 0x15, 0x05, 0x10, 0, 0, 0x48, 0x89, 0x57, 0x60, 0x4c, 0x8d, 0x05]);
    dll[0x420..0x440].copy_from_slice(&own);
    assert_eq!(profile::own(&dll), Some(own));
    assert_eq!(profile::own(b"MZ"), None);

    let (d, _) = title("rs-profile");
    std::fs::create_dir_all(d.join("drive_c/users/xuser")).unwrap();
    std::fs::create_dir_all(d.join("drive_c/users/Public")).unwrap();
    std::fs::write(d.join("socialclub.dll"), &dll).unwrap();
    assert!(profile::keep(&d, &d.join("socialclub.dll"), &u).unwrap());
    let file = d.join("drive_c/users/xuser/Documents/Rockstar Games/Social Club/Profiles/7038C584/profile.dat");
    assert_eq!(std::fs::metadata(&file).unwrap().len(), 2508);
    profile::forget(&d);
    assert!(!file.exists());
}

/// The key in a real library: DLL=file cargo test --lib rockstar -- --ignored
#[test] #[ignore]
fn the_real_library() { println!("{:?}", profile::own(&std::fs::read(std::env::var("DLL").unwrap()).unwrap()).map(|k| k.len())); }
