use super::super::testing::Box as Safe;
use super::super::web::{serve, Answer};
use super::*;
use std::sync::Arc;

/// GOG as a made-up server; keeps what was asked.
fn world() -> (Gog, Arc<Mutex<Vec<(String, String)>>>) {
    let asked = Arc::new(Mutex::new(Vec::new()));
    let kept = asked.clone();
    let at = serve(move |r| {
        let path = r.path.clone();
        kept.lock().unwrap().push((format!("{} {path}", r.method), String::from_utf8_lossy(&r.body).into_owned()));
        let p = path.trim_start_matches('/');
        if p.starts_with("auth.gog.com/token") { return Answer::json(json!({ "access_token": "game", "user_id": "7", "expires_in": 3600 })); }
        match (r.method.as_str(), p) {
            ("GET", "chat.gog.com/users/7/friends_main") => Answer::json(json!({ "items": [
                { "id": "11", "username": "Zoe", "images": { "medium": "//images.gog.com/z_avm.jpg" } }, { "user_id": 12, "username": "adam" }, { "id": "13", "username": "Mia" }, { "id": "14", "username": "bea" }] })),
            ("GET", "presence.gog.com/statuses?user_id=11,12,13,14") => Answer::json(json!({ "items": [
                { "user_id": "13", "client_id": "46899977096215655", "data": {} }, { "user_id": "12", "game_id": "1413291984", "data": { "status": "Playing - DOOM + DOOM II" } }] })),
            ("GET", "api.gog.com/products/1413291984?locale=en-US") => Answer::json(json!({ "title": "DOOM + DOOM II" })),
            ("GET", "chat.gog.com/users/7/rooms?_version=2") => Answer::json(json!({ "items": [{ "id": "r1", "unread_messages_count": 2, "participants": [{ "id": "7" }, { "id": "12", "username": "adam" }] }] })),
            ("GET", "chat.gog.com/users/7/rooms/r1/messages?_version=2") => Answer::json(json!({ "items": [
                { "id": "m2", "content": "hello back", "from": "7", "date": 1798150000 }, { "id": "m1", "content": "hello", "from": { "id": "12" }, "date": 1798140000 }] })),
            ("POST", "chat.gog.com/users/7/rooms?_version=2") => Answer::json(json!({ "id": "r2" })),
            ("POST", "chat.gog.com/users/7/rooms/r2/messages?_version=2") => Answer::json(json!({ "id": "m9" })),
            ("GET", "chat.gog.com/users/7/invitations") => Answer::json(json!({ "items": [{ "user_id": "15", "username": "New One" }] })),
            ("GET", "users.gog.com/users?username=New+One") => Answer::json(json!({ "id": "15", "username": "New One" })),
            ("GET", "users.gog.com/users?username=nobody") => Answer::code(404),
            ("GET", "gameplay.gog.com/clients/c/users/7/achievements") => Answer::json(json!({ "items": [
                { "name": "First", "description": "Begin", "image_url_unlocked": "https://i/1.jpg", "image_url_locked": "https://i/1g.jpg", "visible": true, "date_unlocked": "2026-12-24T18:22:12+0000", "rarity": 12.5 },
                { "name": "Secret", "description": "?", "image_url_unlocked": "https://i/2.jpg", "image_url_locked": "", "visible": false, "date_unlocked": null, "rarity": 0.4 }] })),
            ("PUT", _) | ("DELETE", _) | ("POST", _) => Answer::code(204),
            _ => Answer::code(404),
        }
    });
    let safe = Arc::new(Safe::default());
    super::super::Vault::write(&*safe, &json!({ "access": "good", "refresh": "r", "until": now() + 9000, "user": "7", "name": "Me" }));
    let mut g = Gog::plain(safe);
    g.web = at;
    g.clients.lock().unwrap().insert("5".into(), Some(("c".into(), "s".into())));
    g.clients.lock().unwrap().insert("6".into(), None);
    (g, asked)
}
fn go(g: &Gog, what: &str, a: Value) -> Res<Value> { g.social_more(what, &a).unwrap() }

#[test]
fn friends_with_games_first_and_what_is_unread() {
    let (g, _) = world();
    let f = go(&g, "friends", json!({})).unwrap();
    let short: Vec<_> = f.as_array().unwrap().iter().map(|f| (text(f, "id"), text(f, "state"), text(f, "game"), f["unread"].as_u64().unwrap())).collect();
    let s = |a: &str, b: &str, c: &str, n| (a.to_string(), b.to_string(), c.to_string(), n);
    assert_eq!(short, [s("12", "game", "DOOM + DOOM II", 2), s("13", "online", "", 0), s("14", "offline", "", 0), s("11", "offline", "", 0)]);
    assert_eq!(f[3]["avatar"], "https://images.gog.com/z_avm.jpg");
}

#[test]
fn chat_in_order_and_read_and_a_new_room() {
    let (g, asked) = world();
    let c = go(&g, "chat", json!({ "id": "12" })).unwrap();
    assert_eq!(c, json!([{ "mine": false, "text": "hello", "time": 1798140000000u64 }, { "mine": true, "text": "hello back", "time": 1798150000000u64 }]));
    assert_eq!(asked.lock().unwrap().last().unwrap().0, "DELETE chat.gog.com/users/7/rooms/r1/unread_messages/m2?_version=2");
    assert_eq!(go(&g, "chat", json!({ "id": "13" })).unwrap(), json!([]));
    go(&g, "say", json!({ "id": "13", "text": "hi \"you\"" })).unwrap();
    let a = asked.lock().unwrap();
    assert_eq!(serde_json::from_str::<Value>(&a[a.len() - 2].1).unwrap()["participants"][0]["id"], "13");
    assert_eq!(a.last().unwrap().1, r#"{"content":"hi \"you\""}"#);
}

#[test]
fn asking_and_being_asked() {
    let (g, asked) = world();
    assert_eq!(go(&g, "requests", json!({})).unwrap()[0]["name"], "New One");
    go(&g, "accept", json!({ "id": "15" })).unwrap();
    assert_eq!(asked.lock().unwrap().last().unwrap(), &("POST chat.gog.com/users/7/friends".to_string(), r#"{"friend_user_id":"15"}"#.to_string()));
    go(&g, "decline", json!({ "id": "15" })).unwrap();
    assert_eq!(go(&g, "invite", json!({ "name": " New One " })).unwrap(), "New One");
    assert_eq!(asked.lock().unwrap().last().unwrap().0, "PUT users.gog.com/users/7/friends/15");
    assert_eq!(go(&g, "invite", json!({ "name": "nobody" })), Err(says("Nobody has this name at GOG")));
}

#[test]
fn achievements_as_the_app_shows_them() {
    let (g, _) = world();
    let a = go(&g, "achievements", json!({ "app": "5", "language": "de-DE" })).unwrap();
    assert_eq!(a[0], json!({ "name": "First", "text": "Begin", "icon": "https://i/1.jpg", "gray": "https://i/1g.jpg", "time": 1798136532u64, "hidden": false, "percent": 12.5 }));
    assert_eq!((&a[1]["hidden"], &a[1]["time"]), (&json!(true), &json!(0)));
    assert_eq!(go(&g, "achievements", json!({ "app": "6" })).unwrap(), json!([]));
}

#[test]
fn news_from_gog() {
    let (g, _) = world();
    let word = |topic: &str, v: Value| g.heard(comet::News::Word { topic: topic.into(), content: v.to_string() });
    let m = json!({ "key": "newChatMessageV2", "data": { "id": "m", "room_id": "r5", "message_content": "yo", "publish_date": "2026-12-24T18:22:12+0000", "sender": { "id": "12", "username": "adam", "platform": "gog" } } });
    assert_eq!(word("chat", m), Some(("message", json!({ "id": "12", "name": "adam", "text": "yo", "time": 1798136532000u64 }))));
    assert_eq!(g.social.rooms.lock().unwrap()["12"], "r5");
    assert_eq!(word("chat", json!({ "key": "newChatMessage", "data": {} })), Some(("friend", json!({}))));
    assert_eq!(word("presence", json!({ "key": "new_presence_status", "data": {} })).unwrap().0, "friend");
    assert_eq!(word("gameplay", json!({ "key": "x" })), None);
    assert_eq!(g.heard(comet::News::Achievement { name: "A".into(), text: "b".into(), icon: "c".into() }).unwrap().0, "achievement");
}
