use super::super::super::testing::Quiet;
use super::super::super::web::{serve, Answer, Asked};
use super::super::tests::{set, signed_in};
use super::*;
use std::sync::{Arc, Mutex};

const GAME: &str = "9AAAAAAAAAAA";
const OTHER: &str = "9BBBBBBBBBBB";
const NAMED: &str = "9CCCCCCCCCCC";

/// Microsoft's side: a console that needs a moment, and a second one for games that Windows does not get.
fn cloud(r: Asked, seen: &Mutex<Vec<String>>, polls: &Mutex<u32>) -> Answer {
    assert_eq!(r.header("authorization"), Some("Bearer gs"));
    let (body, os) = (r.text(), serde_json::from_str::<Value>(r.header("x-ms-device-info").unwrap()).unwrap()["dev"]["os"]["name"].as_str().unwrap().to_string());
    seen.lock().unwrap().push(format!("{} {} {os}", r.method, r.path));
    let j: Value = serde_json::from_str(&body).unwrap_or(Value::Null);
    let mut n = polls.lock().unwrap();
    match (r.method.as_str(), r.path.as_str()) {
        ("GET", "v2/titles") => Answer::json(json!({ "results": [
            { "titleId": "ONE", "details": { "productId": GAME, "hasEntitlement": true } }, { "titleId": "THEOTHER", "details": { "productId": OTHER, "hasEntitlement": false } }, { "titleId": "BAD", "details": { "productId": "short" } } ] })),
        ("POST", "v2/titles") => Answer::json(json!({ "results": (if j["alternateIds"][0] == "9DDDDDDDDDDD" { json!([{ "titleId": "FOUND" }]) } else { json!([]) }) })),
        ("POST", "v5/sessions/cloud/play") => {
            assert_eq!((j["settings"]["osName"].as_str(), j["settings"]["locale"].as_str()), (Some(os.as_str()), Some("en-US")));
            if j["titleId"] == "THEOTHER" && os == "windows" { return Answer { code: 400, headers: vec![], body: b"{\"code\":\"DeviceTypeNotAllowed\"}".to_vec() }; }
            Answer::json(json!({ "sessionPath": "v5/sessions/cloud/S1" }))
        }
        ("GET", "v5/sessions/cloud/S1/state") => { *n += 1; let state = ["WaitingForResources", "Provisioning", "ReadyToConnect", "ReadyToConnect", "Provisioned"][(*n as usize - 1).min(4)]; Answer::json(json!({ "state": state })) }
        ("GET", p) if p.starts_with("v1/waittime/") => Answer::json(json!({ "estimatedTotalWaitTimeInSeconds": 100 })),
        ("POST", "v5/sessions/cloud/S1/connect") => { assert_eq!(j["userToken"], "user"); Answer::ok("") }
        ("POST", "v5/sessions/cloud/S1/sdp") => { assert_eq!((j["sdp"].as_str(), j["configuration"]["input"]["maxVersion"].as_u64()), (Some("offer"), Some(9))); *n = 0; Answer::ok("") }
        ("GET", "v5/sessions/cloud/S1/sdp") => { *n += 1; if *n < 3 { Answer::code(204) } else { Answer::json(json!({ "exchangeResponse": "{\"status\":\"success\",\"sdp\":\"answer\"}" })) } }
        ("POST", "v5/sessions/cloud/S1/ice") => { assert_eq!(j["candidates"][0], "{\"candidate\":\"ours\"}"); Answer::ok("") }
        ("GET", "v5/sessions/cloud/S1/ice") => Answer::json(json!({ "exchangeResponse": json!([
            { "candidate": "a=candidate:1 1 UDP 100 2001:0:5ef5:79fd:0:f227:bfcb:f1f1 9002 typ host", "sdpMid": "0", "sdpMLineIndex": "0" }, { "candidate": "a=candidate:2 1 UDP 1 10.0.0.1 9 typ host", "sdpMid": "0", "sdpMLineIndex": 0 }, { "candidate": "a=end-of-candidates" } ]).to_string() })),
        ("DELETE", "v5/sessions/cloud/S1") | ("POST", "v5/sessions/cloud/S1/keepalive") => Answer::ok(""),
        (m, p) => panic!("{m} {p}"),
    }
}

fn store(name: &str) -> (super::super::tests::Set, Arc<Mutex<Vec<String>>>) {
    let (seen, polls) = (Arc::new(Mutex::new(vec![])), Mutex::new(0));
    let s = seen.clone();
    let at = serve(move |r| cloud(r, &s, &polls));
    let pass = json!({ "schema": 1, "account": "k", "gsToken": "gs", "userToken": "user", "offering": "xgpuweb", "durationInSeconds": 14400, "regions": [{ "name": "a", "baseUri": "http://127.0.0.1:9/", "isDefault": false }, { "name": "b", "baseUri": at, "isDefault": true }] });
    let set = set(name, &format!("case \"$*\" in *cloud-token*) echo '{pass}';; *) exit 1;; esac"), "", vec![]);
    signed_in(&set);
    (set, seen)
}

#[test]
fn a_game_is_streamed_from_start_to_end() {
    let (s, seen) = store("xbox-stream");
    let go = |what: &str, args: Value| s.x.stream(what, &args, &Quiet::default());
    assert_eq!(s.x.titles(true).unwrap().right.into_iter().collect::<Vec<_>>(), [GAME]);
    assert_eq!(go("stream_offer", json!({ "sdp": "offer" })), Err(Wrong::Stopped));
    assert_eq!(go("stream_start", json!({ "app": GAME, "language": "en-US" })).unwrap(), json!({ "os": "windows" }));
    assert_eq!(go("stream_offer", json!({ "sdp": "offer" })).unwrap(), "answer");
    let p = go("stream_paths", json!({ "paths": [{ "candidate": "ours" }] })).unwrap();
    // The address of Teredo's own example.
    assert_eq!(p.as_array().unwrap().iter().map(|p| p["line"].as_str().unwrap()).collect::<Vec<_>>(), ["candidate:10 1 UDP 1 64.52.14.14 9002 typ host ", "candidate:11 1 UDP 1 64.52.14.14 3544 typ host ", "candidate:1 1 UDP 100 2001:0:5ef5:79fd:0:f227:bfcb:f1f1 9002 typ host", "candidate:2 1 UDP 1 10.0.0.1 9 typ host"]);
    go("stream_alive", json!({})).unwrap();
    go("stream_stop", json!({})).unwrap();
    let seen = seen.lock().unwrap();
    assert_eq!(seen.iter().filter(|l| l.starts_with("GET v2/titles")).count(), 1, "the list is kept");
    assert_eq!(seen.iter().filter(|l| l.contains("/connect")).count(), 1);
    assert_eq!(seen.last().unwrap(), "DELETE v5/sessions/cloud/S1 windows");
    // Its owner is not written down, and the pass even less.
    let kept = std::fs::read_to_string(s.dir.join("xbox/stream.json")).unwrap();
    assert!(!kept.contains("someone") && !kept.contains("gs\""));
}

#[test]
fn games_that_are_hard_to_find_or_not_for_windows() {
    let (s, seen) = store("xbox-stream-other");
    let go = |app: &str, title: &str| s.x.stream("stream_start", &json!({ "app": app, "title": title, "language": "en-US" }), &Quiet::default());
    assert_eq!(go(OTHER, "").unwrap()["os"], "tizen");
    assert!(seen.lock().unwrap().iter().any(|l| l == "GET v5/sessions/cloud/S1/state tizen"));
    assert_eq!(s.x.title("9DDDDDDDDDDD", "").unwrap(), "FOUND");
    assert_eq!(s.x.title(NAMED, "The Other - Standard Edition").unwrap(), "THEOTHER");
    assert_eq!(s.x.title(NAMED, "Something else"), Err(says(NOT_HERE)));
    assert_eq!((plain("Forza Horizon 5 Standard Edition").as_str(), plain("PC").as_str()), ("FORZAHORIZON5", "PC"));
    s.x.forget_stream();
    assert!(!s.dir.join("xbox/stream.json").exists());
}

#[test]
fn someone_without_the_right_is_told_so() {
    let s = set("xbox-stream-no", "exit 1", "", vec![]);
    assert_eq!(s.x.stream("stream_start", &json!({ "app": GAME }), &Quiet::default()), Err(Wrong::SignedOut));
    signed_in(&s);
    assert_eq!(s.x.stream("stream_start", &json!({ "app": GAME }), &Quiet::default()), Err(says(NOT_HERE)));
}

#[test]
fn the_library_comes_out_of_the_middle_of_its_package() {
    let d = super::super::super::testing::folder("xbox-webrtc");
    let whole: Vec<u8> = (0..200_000u32).map(|n| (n * 7) as u8).collect();
    let w = whole.clone();
    let url: &'static str = Box::leak(format!("{}x.aar", serve(move |r| Answer::file(&r, &w))).into_boxed_str());
    let right: &'static str = Box::leak(sha2::Sha256::digest(&whole[1000..151_000]).iter().map(|b| format!("{b:02x}")).collect::<String>().into_boxed_str());
    let l = Library { folder: "w", name: "a.so", url, from: 1000, bytes: 150_000, sum: right };
    let at = library(&l, &d, &Quiet::default()).unwrap();
    assert_eq!((at.clone(), std::fs::read(&at).unwrap()), (d.join("w/a.so"), whole[1000..151_000].to_vec()));
    assert_eq!(library(&Library { url: "http://127.0.0.1:9/", ..l }, &d, &Quiet::default()).unwrap(), at);
    let bad = Library { folder: "x", name: "a.so", url, from: 999, bytes: 150_000, sum: right };
    assert!(library(&bad, &d, &Quiet::default()).is_err() && !d.join("x/a.so").exists() && !d.join("x/a.new").exists());
}

#[test]
fn the_library_has_what_can_only_be_streamed() {
    use super::super::tests::{pc, product};
    use crate::shop::Shop;
    let row = |id: &str, by: Value| json!({ "productId": id, "status": "Active", "isTrial": false, "special": false, "sharingSource": "None", "endDate": "9999-12-31T23:59:59Z", "satisfiedByProductId": by });
    // A PC game of Game Pass whose console edition was bought, one only for the PC, and three only for consoles.
    let (pc_game, console, only_pc, pass, bought, twice) = ("9A0000000000", "9B0000000000", "9C0000000000", "9D0000000000", "9E0000000000", "9F0000000000");
    // Two that bring the PC game Zeta: an edition of it, and a game of its own.
    let (edition, another) = ("9G0000000000", "9H0000000000");
    let plan = "CFQ7TTC0KHS0";
    let library = json!({ "schema": 1, "entitlements": [row(pc_game, json!(plan)), row(console, Value::Null), row(only_pc, Value::Null), row(pass, json!(plan)), row(edition, json!(plan)), row(another, json!(plan))], "subscriptions": [{ "productId": plan, "status": "Active", "endDate": "9999-12-31T23:59:59Z" }] });
    let at = serve(move |r| {
        if r.path.starts_with("products/lists") { return Answer::json(if r.path.contains("29a81209") { json!([{ "siglId": "x" }, { "id": pass }, { "id": edition }, { "id": another }]) } else { json!([{ "id": console }, { "id": bought }, { "id": twice }]) }); }
        if r.path == "v2/titles" { return Answer::json(json!({ "results": ([bought, twice].map(|p| json!({ "titleId": p, "details": { "productId": p, "hasEntitlement": true } }))) })); }
        let game = |id: &str, title: &str, own: Value| product(id, title, own, Value::Null);
        let all = [game(pc_game, "Halo: One", json!([pc("22222222-1111-4111-8111-111111111111", "bb", 20)])), game(console, "Halo One", json!([])), game(only_pc, "Zeta", json!([pc("33333333-1111-4111-8111-111111111111", "cc", 5)])),
            game(pass, "Pass", json!([])), game(bought, "Bought", json!([])), game(twice, "BOUGHT!", json!([])),
            product(edition, "Zeta Standard Edition", json!([]), json!([{ "BigId": only_pc }])), product(another, "Zeta: The Second", json!([]), json!([{ "BigId": only_pc }]))];
        Answer::json(json!({ "Products": all.iter().filter(|p| r.path.contains(p["ProductId"].as_str().unwrap())).collect::<Vec<_>>() }))
    });
    let token = json!({ "gsToken": "gs", "userToken": "user", "durationInSeconds": 14400, "regions": [{ "baseUri": at, "isDefault": true }] });
    let mut s = set("xbox-stream-library", &format!("case \"$*\" in *cloud-token*) echo '{token}';; *library*) echo '{library}';; *) exit 1;; esac"), "", vec![]);
    s.x.catalog = format!("{at}products");
    signed_in(&s);
    let all = s.x.owned().unwrap();
    let short: Vec<_> = all.iter().map(|g| (g.app.as_str(), g.data["access"].as_str().unwrap(), g.data["cloud"].as_str().unwrap_or("-"), g.data["content"].is_string())).collect();
    assert_eq!(short, [(bought, "owned", bought, false), (pc_game, "owned", console, true), (pass, "gamepass", pass, false), (only_pc, "owned", edition, true), (another, "gamepass", another, false)]);
    assert_eq!(all[3].title, "Zeta");
    assert_eq!(s.x.offer(&all[0], None), Err(says("This game can only be streamed")));
}
