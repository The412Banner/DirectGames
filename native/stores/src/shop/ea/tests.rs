use super::*;
use super::super::testing::{Box as Kept, Quiet};
use super::super::web::{serve, Answer, Asked};

fn free() -> u16 { std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port() }

/// EA's servers.
fn ea(r: Asked, seen: &Mutex<Vec<String>>) -> Answer {
    let (body, path) = (r.text(), r.path.clone());
    seen.lock().unwrap().push(format!("{} {} {}", r.method, path.split('?').next().unwrap(), if path.contains("persistedQuery") { "known" } else { "" }));
    if path.starts_with("accounts.ea.com/connect/token") {
        if body.contains("refresh_token=gone") { return Answer { code: 400, headers: vec![], body: b"{\"error\":\"invalid_grant\"}".to_vec() }; }
        let (a, r) = if body.contains("grant_type=refresh_token") { ("jwt2", "r2") } else { assert!(body.contains("code=C0") && body.contains("code_verifier=")); ("jwt1", "r1") };
        return Answer::json(json!({ "access_token": a, "refresh_token": r, "expires_in": 3600 }));
    }
    if path.starts_with("accounts.ea.com/connect/auth") {
        assert!(path.contains("access_token=jwt") && path.contains("pc_sign="));
        return Answer::code(302).with("Location", if path.contains("response_type=token") { "qrc:/html/login_successful.html#access_token=opaque&x=1" } else { "qrc:/html/login_successful.html?code=forgame" });
    }
    if path.starts_with("service-aggregation-layer") {
        assert!(r.header("authorization").unwrap().starts_with("Bearer jwt"));
        // The first way is not known to this server.
        if r.method == "GET" { return Answer::json(json!({ "errors": [{ "message": "PersistedQueryNotFound" }] })); }
        assert!(body.contains("query GetUserPlayer"));
        return Answer::json(json!({ "data": { "me": { "pd": "100", "player": { "psd": "200", "displayName": "Ann", "uniqueName": "ann_1" } } } }));
    }
    if path.starts_with("proxy.novafusion.ea.com/licenses") {
        if path.contains("contentId=777") { return Answer { code: 403, headers: vec![], body: b"<error><failure cause=\"CG_LIMIT_EXCEEDED\"/></error>".to_vec() }; }
        if !path.contains("contentId=71628") { return Answer { code: 409, headers: vec![], body: b"<error code=\"VALIDATION_FAILED\"><failure cause=\"NOT_ENTITLED\" field=\"userId\" value=\"1\"/></error>".to_vec() }; }
        assert!(path.contains("ea_eadmtoken=jwt"));
        return Answer::ok(code::licence_seal(licence::tests::TEXT.as_bytes())).with("X-Signature", "c2ln");
    }
    Answer::code(404)
}

fn shop(kept: Value) -> (Ea, Arc<Kept>, Arc<Mutex<Vec<String>>>) {
    let (vault, seen) = (Arc::new(Kept(Mutex::new(kept))), Arc::new(Mutex::new(vec![])));
    let s = seen.clone();
    let mut me = Account::new(vault.clone());
    me.web = serve(move |r| ea(r, &s));
    (Ea { me: Arc::new(me), port: free(), live: Default::default() }, vault, seen)
}
fn signed_in() -> Value { json!({ "access": "jwt0", "refresh": "r0", "until": millis() + 3_000_000, "user": "100", "persona": "200", "name": "ann_1", "device": "ab" }) }

#[test]
fn signing_in_and_staying_in() {
    let (s, vault, seen) = shop(json!({}));
    assert_eq!(s.account(), None);
    let SignIn::Web { url, .. } = s.sign_in() else { panic!() };
    assert!(url.contains("accounts.ea.com/connect/auth?client_id=JUNO_PC_CLIENT") && url.contains("code_challenge="));
    assert!(!s.signed("https://signin.ea.com/p/juno/login?x=1", None).unwrap());
    assert!(s.signed("qrc:///html/login_successful.html?error=1", None).is_err());
    assert!(s.signed("qrc:///html/login_successful.html?code=C0", None).unwrap());
    assert_eq!(s.account().as_deref(), Some("ann_1"));
    assert_eq!(seen.lock().unwrap()[1..], ["GET service-aggregation-layer.juno.ea.com/graphql known", "POST service-aggregation-layer.juno.ea.com/graphql "]);
    assert_eq!(s.me.token().unwrap(), "jwt1");
    // An old pass is changed for a new one, and the new key for the next time is kept.
    vault.0.lock().unwrap()["until"] = json!(1);
    assert_eq!((s.me.token().unwrap().as_str(), vault.0.lock().unwrap()["refresh"].as_str()), ("jwt2", Some("r2")));
    vault.0.lock().unwrap()["until"] = json!(1);
    vault.0.lock().unwrap()["refresh"] = json!("gone");
    assert_eq!(s.me.token(), Err(Wrong::SignedOut));
    s.sign_out();
    assert_eq!(s.account(), None);
}

fn machine_of(prefix: &Path) { std::fs::write(prefix.join("ea-machine.json"), json!({ "key": "w/f", "board": "Wine", "bios": "b", "installed": "i", "system": "s", "volume": "v", "host": "h", "vendor": "V", "eax": "1", "edx": "2", "ecx": "3" }).to_string()).unwrap(); }

#[test]
fn a_game_starts_and_is_answered() {
    let (s, _, _) = shop(signed_in());
    let d = game::tests::game("ea-start");
    std::fs::create_dir_all(d.join("Core")).unwrap();
    std::fs::write(d.join("Core/Activation.dll"), "x").unwrap();
    std::fs::write(d.join("NFS13.exe"), "x").unwrap();
    let p = d.join("windows");
    std::fs::create_dir_all(p.join("drive_c")).unwrap();
    let args = json!({ "folder": d, "exe": d.join("NFS13.exe"), "prefix": p, "language": "german", "machine": "w/f", "log": d.join("ea.log") });
    assert_eq!(s.more("game", &args, &Quiet::default()).unwrap(), json!(d));
    assert!(s.more("ask", &args, &Quiet::default()).unwrap().as_str().unwrap().ends_with("ask.bat"));
    machine_of(&p);
    assert_eq!(s.more("ask", &args, &Quiet::default()).unwrap(), Value::Null);
    let r = s.more("begin", &args, &Quiet::default()).unwrap();
    let env: std::collections::HashMap<String, String> = serde_json::from_value::<Vec<(String, String)>>(r["env"].clone()).unwrap().into_iter().collect();
    assert_eq!((env["EAGenericAuthToken"].as_str(), env["EALaunchUserAuthToken"].as_str(), env["ContentId"].as_str(), env["EALicenseToken"].as_str(), env["EALaunchEAID"].as_str()), ("jwt0", "opaque", "71628", "OFB-EAST:46851", "ann_1"));
    assert_eq!((env["EALsxPort"].as_str(), env["OriginSessionKey"].len(), env.len()), (s.port.to_string().as_str(), 36, 23));
    assert!(p.join("drive_c/ProgramData/Electronic Arts/EA Services/License/71628.dlf").is_file() && p.join("drive_c/Program Files (x86)/Origin/Origin.exe").is_file());
    assert!(r["registry"].as_array().unwrap().len() > 10);
    let (mut g, _) = lsx::tests::Game::greet(s.port, "71628");
    assert_eq!(g.ask("<GetProfile/>").attr("Persona"), "ann_1");
    assert_eq!(g.ask("<GetAuthToken/>").attr("value"), "opaque");
    assert_eq!(g.ask("<GetAuthCode ClientId=\"NFS\"/>").attr("value"), "forgame");
    assert_eq!(g.ask("<RequestLicense RequestTicket=\"t\" TicketEngine=\"d\"/>").attr("License"), "tok");
    s.more("ended", &json!({}), &Quiet::default()).unwrap();
    let log = std::fs::read_to_string(d.join("ea.log")).unwrap();
    assert!(log.contains("licence for 71628") && log.contains("no licence for 71530") && log.contains("asks GetProfile"), "{log}");
    for secret in ["jwt0", "opaque", "forgame", "ann_1", "tok"] { assert!(!log.contains(secret), "{secret} in {log}"); }
}

#[test]
fn what_keeps_a_game_from_starting() {
    let (s, _, _) = shop(json!({}));
    let d = game::tests::game("ea-refused");
    let p = d.join("windows");
    std::fs::create_dir_all(p.join("drive_c")).unwrap();
    machine_of(&p);
    let args = json!({ "folder": d, "exe": d.join("a.exe"), "prefix": p, "language": "en-US", "machine": "w/f" });
    let begin = |s: &Ea| s.more("begin", &args, &Quiet::default());
    assert_eq!(begin(&s), Err(Wrong::SignedOut));
    // A game of another account: only the extras of it have a number we know here.
    let (s, _, _) = shop(signed_in());
    std::fs::create_dir_all(d.join("Core")).unwrap();
    std::fs::write(d.join("Core/Activation.dll"), "x").unwrap();
    let f = d.join("__Installer/installerdata.xml");
    std::fs::write(&f, std::fs::read_to_string(&f).unwrap().replace("71628", "555")).unwrap();
    assert_eq!(begin(&s), Err(says("This EA account does not own the game")));
    assert!(s.live.lock().unwrap().is_none());
    std::fs::write(&f, std::fs::read_to_string(&f).unwrap().replace("71530", "777")).unwrap();
    assert_eq!(begin(&s), Err(says("EA allows no more devices today. Try again tomorrow")));
    // Without an activation there is nothing to ask a licence for.
    std::fs::remove_dir_all(d.join("Core")).unwrap();
    assert!(begin(&s).is_ok() && s.live.lock().unwrap().is_some());
    assert_eq!(s.more("game", &json!({ "exe": "/nowhere/a.exe" }), &Quiet::default()), Ok(Value::Null));
}
