//! What GOG Galaxy shows beside a game: achievements, friends, their requests and chat. Addresses and
//! formats are those of GOG's own chat page (chat.gog.com). News comes over comet's connection.

use super::gog::{now, Gog, AGENT};
use super::{door, http, says, some, text, Res, Wrong};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::Mutex;

#[derive(Default)]
pub struct Social {
    /// Names and pictures by number, for news that come without.
    known: Mutex<HashMap<String, (String, String)>>,
    /// Titles of games friends play.
    games: Mutex<HashMap<String, String>>,
    /// The room of each friend.
    rooms: Mutex<HashMap<String, String>>,
}

fn list(v: &Value) -> impl Iterator<Item = &Value> { v["items"].as_array().or_else(|| v.as_array()).into_iter().flatten() }
/// GOG writes numbers as numbers or as text.
fn id(v: &Value) -> Option<String> { v.as_str().filter(|s| !s.is_empty()).map(Into::into).or_else(|| v.as_u64().map(|n| n.to_string())) }
fn first(v: &Value, keys: &[&str]) -> Option<String> { keys.iter().find_map(|k| id(v.pointer(k)?)) }
/// A person's number; the chat server and the user server name it differently.
fn person(v: &Value) -> Option<String> { first(v, &["/id", "/user_id", "/friend_user_id", "/user/id", "/from_user/id"]) }
fn called(v: &Value) -> String { first(v, &["/username", "/name", "/user/username", "/from_user/username"]).unwrap_or_default() }
fn picture(v: &Value) -> String {
    let p = first(v, &["/images/medium", "/avatar/medium", "/images/medium_2x", "/user/avatar/medium", "/from_user/images/medium", "/avatar"]).unwrap_or_default();
    let p = p.replace("{formatter}", "_avm").replace("{ext}", "jpg");
    if p.starts_with("//") { format!("https:{p}") } else { p }
}

/// Seconds since 1970 of "2026-12-24T18:22:12+0000", of a number of seconds or of milliseconds.
fn time(v: &Value) -> u64 {
    if let Some(n) = v.as_u64() { return if n > 100_000_000_000 { n / 1000 } else { n }; }
    let Some(s) = v.as_str().filter(|s| s.len() >= 19) else { return 0 };
    let n = |a: usize, b: usize| s.get(a..b).and_then(|x| x.parse::<i64>().ok()).unwrap_or(0);
    let (y, m, d) = (n(0, 4), n(5, 7), n(8, 10));
    if y < 1970 || !(1..=12).contains(&m) { return 0; }
    // Days since 1970, counted from March so that the leap day comes last.
    let (y2, m2) = if m <= 2 { (y - 1, m + 9) } else { (y, m - 3) };
    let days = 365 * y2 + y2 / 4 - y2 / 100 + y2 / 400 + (m2 * 306 + 5) / 10 + d - 1 - 719_468;
    (days * 86400 + n(11, 13) * 3600 + n(14, 16) * 60 + n(17, 19)).max(0) as u64
}

impl Gog {
    fn call(&self, kind: reqwest::Method, at: &str, body: Option<Value>) -> Res<Value> {
        let mut r = http::client().request(kind, format!("{}{at}", self.web)).header("User-Agent", AGENT).header("Accept", "application/json").bearer_auth(self.token()?);
        if let Some(b) = body { r = r.header("Content-Type", "application/json").body(b.to_string()); }
        let a = http::send(r)?.map_err(|e| http::refusal(&e))?;
        // Much of it is answered with nothing at all.
        Ok(a.text().ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or(Value::Null))
    }
    fn ask_get(&self, at: &str) -> Res<Value> { self.call(reqwest::Method::GET, at, None) }
    fn me(&self) -> Res<String> { self.token()?; some(&self.vault.read(), "user").ok_or(Wrong::SignedOut) }

    /// The game's achievements as the user has them, in the form the app shows.
    fn achievements(&self, app: &str, language: &str) -> Res<Value> {
        let Some((client, _)) = self.client(app)? else { return Ok(json!([])) };
        let (user, token) = self.pass(app)?;
        let r = self.get(&format!("gameplay.gog.com/clients/{client}/users/{user}/achievements")).header("X-Gog-Lc", if language.contains('-') { language } else { "en-US" }).bearer_auth(token);
        let v = match http::send(r)? { Ok(a) => serde_json::from_str::<Value>(&a.text().map_err(|_| says("The connection broke off"))?)?, Err(e) if e.code == 404 => return Ok(json!([])), Err(e) => return Err(http::refusal(&e)) };
        Ok(list(&v).map(|a| json!({
            "name": text(a, "name"), "text": text(a, "description"), "icon": text(a, "image_url_unlocked"), "gray": text(a, "image_url_locked"),
            "time": time(&a["date_unlocked"]), "hidden": a["visible"] == json!(false), "percent": a["rarity"].as_f64(),
        })).collect())
    }

    /// Everybody's state: absent means offline.
    fn presence(&self, who: &[String]) -> HashMap<String, (&'static str, String)> {
        let mut out = HashMap::new();
        for some_of in who.chunks(50) {
            let Ok(v) = self.ask_get(&format!("presence.gog.com/statuses?user_id={}", some_of.join(","))) else { continue };
            for p in list(&v) {
                let Some(u) = first(p, &["/user_id"]) else { continue };
                let game = first(p, &["/game_id"]).map(|g| self.title(&g)).or_else(|| first(p, &["/data/status"])).unwrap_or_default();
                out.insert(u, (if p["game_id"].is_null() { "online" } else { "game" }, game));
            }
        }
        out
    }

    fn title(&self, game: &str) -> String {
        if let Some(t) = self.social.games.lock().ok().and_then(|g| g.get(game).cloned()) { return t; }
        let t = http::json(self.get(&format!("api.gog.com/products/{game}?locale=en-US"))).map(|v| text(&v, "title")).unwrap_or_default();
        if let Ok(mut g) = self.social.games.lock() { g.insert(game.into(), t.clone()); }
        t
    }

    fn remember(&self, who: &str, name: &str, picture: &str) { if let Ok(mut k) = self.social.known.lock() { k.insert(who.into(), (name.into(), picture.into())); } }

    /// The rooms, by the other person's number; the second value is how much of it is unread.
    fn rooms(&self, me: &str) -> Res<HashMap<String, (String, u64)>> {
        let v = self.ask_get(&format!("chat.gog.com/users/{me}/rooms?_version=2"))?;
        let all: HashMap<_, _> = list(&v).filter_map(|r| {
            let other = r["participants"].as_array()?.iter().filter_map(person).find(|p| p != me)?;
            Some((other, (id(&r["id"])?, r["unread_messages_count"].as_u64().unwrap_or(0))))
        }).collect();
        if let Ok(mut m) = self.social.rooms.lock() { for (k, (r, _)) in &all { m.insert(k.clone(), r.clone()); } }
        Ok(all)
    }

    fn friends(&self) -> Res<Value> {
        let me = self.me()?;
        let v = self.ask_get(&format!("chat.gog.com/users/{me}/friends_main"))?;
        let who: Vec<(String, String, String)> = list(&v).filter_map(|f| Some((person(f)?, called(f), picture(f)))).collect();
        for (i, n, p) in &who { self.remember(i, n, p); }
        let on = self.presence(&who.iter().map(|w| w.0.clone()).collect::<Vec<_>>());
        let rooms = if who.is_empty() { HashMap::new() } else { self.rooms(&me).unwrap_or_default() };
        let mut all: Vec<Value> = who.into_iter().map(|(i, name, avatar)| {
            let (state, game) = on.get(&i).cloned().unwrap_or(("offline", String::new()));
            let unread = rooms.get(&i).map_or(0, |r| r.1);
            json!({ "id": i, "name": name, "avatar": avatar, "state": state, "game": game, "unread": unread })
        }).collect();
        all.sort_by_cached_key(|f| (["game", "online", "offline"].iter().position(|s| f["state"] == *s), text(f, "name").to_lowercase()));
        Ok(Value::Array(all))
    }

    /// Who wants to be a friend.
    fn requests(&self) -> Res<Value> {
        let me = self.me()?;
        let v = self.ask_get(&format!("chat.gog.com/users/{me}/invitations"))?;
        Ok(list(&v).filter_map(|f| { let i = person(f)?; let (n, p) = (called(f), picture(f)); self.remember(&i, &n, &p); Some(json!({ "id": i, "name": n, "avatar": p })) }).collect())
    }

    /// Asks somebody by exact name to be a friend.
    fn invite(&self, name: &str) -> Res<Value> {
        let me = self.me()?;
        let r = http::client().get(format!("{}users.gog.com/users", self.web)).query(&[("username", name.trim())]).header("User-Agent", AGENT).bearer_auth(self.token()?);
        let v = match http::send(r)? { Ok(a) => serde_json::from_str::<Value>(&a.text().unwrap_or_default())?, Err(e) if e.code == 404 || e.code == 400 => return Err(says("Nobody has this name at GOG")), Err(e) => return Err(http::refusal(&e)) };
        let who = person(&v).ok_or_else(|| says("Nobody has this name at GOG"))?;
        if who == me { return Err(says("That is you")); }
        self.call(reqwest::Method::PUT, &format!("users.gog.com/users/{me}/friends/{who}"), Some(json!({})))?;
        Ok(json!(called(&v)))
    }

    fn answer(&self, who: &str, yes: bool) -> Res<Value> {
        let me = self.me()?;
        if yes { self.call(reqwest::Method::POST, &format!("chat.gog.com/users/{me}/friends"), Some(json!({ "friend_user_id": who }))) }
        else { self.call(reqwest::Method::DELETE, &format!("chat.gog.com/users/{me}/invitations/{who}"), None) }
    }

    fn room(&self, me: &str, who: &str) -> Res<Option<String>> {
        if let Some(r) = self.social.rooms.lock().ok().and_then(|r| r.get(who).cloned()) { return Ok(Some(r)); }
        Ok(self.rooms(me)?.remove(who).map(|r| r.0))
    }

    fn chat(&self, who: &str) -> Res<Value> {
        let me = self.me()?;
        let Some(room) = self.room(&me, who)? else { return Ok(json!([])) };
        let v = self.ask_get(&format!("chat.gog.com/users/{me}/rooms/{room}/messages?_version=2"))?;
        let mut all: Vec<(u64, String, Value)> = list(&v).filter_map(|m| {
            let from = first(m, &["/from", "/from/id", "/sender/id", "/sender_id", "/user_id"]).unwrap_or_default();
            let said = first(m, &["/content", "/message_content"])?;
            let when = time(if m["date"].is_null() { &m["publish_date"] } else { &m["date"] });
            Some((when, id(&m["id"]).unwrap_or_default(), json!({ "mine": from == me, "text": said, "time": when * 1000 })))
        }).collect();
        all.sort_by(|a, b| a.0.cmp(&b.0));
        // Seen now.
        if let Some((_, last, _)) = all.last().filter(|l| !l.1.is_empty()) { let _ = self.call(reqwest::Method::DELETE, &format!("chat.gog.com/users/{me}/rooms/{room}/unread_messages/{last}?_version=2"), None); }
        Ok(all.into_iter().map(|m| m.2).collect())
    }

    fn say(&self, who: &str, what: &str) -> Res<Value> {
        let me = self.me()?;
        let room = match self.room(&me, who)? {
            Some(r) => r,
            None => {
                let (name, picture) = self.social.known.lock().ok().and_then(|k| k.get(who).cloned()).unwrap_or_default();
                let v = self.call(reqwest::Method::POST, &format!("chat.gog.com/users/{me}/rooms?_version=2"), Some(json!({ "participants": [{ "id": who, "platform": "gog", "username": name, "avatar": picture }] })))?;
                let r = id(&v["id"]).ok_or_else(|| says("GOG did not open the chat"))?;
                if let Ok(mut m) = self.social.rooms.lock() { m.insert(who.into(), r.clone()); }
                r
            }
        };
        self.call(reqwest::Method::POST, &format!("chat.gog.com/users/{me}/rooms/{room}/messages?_version=2"), Some(json!({ "content": what })))
    }

    /// Shows friends that the user is here, and in which game. GOG forgets it by itself after a while.
    pub(super) fn show(&self, app: Option<&str>) -> Res<()> {
        let me = self.me()?;
        let b = match app { Some(a) => json!({ "presence": "online", "game_id": a }), None => json!({ "presence": "online" }) };
        self.call(reqwest::Method::POST, &format!("presence.gog.com/users/{me}/status"), Some(b)).map(|_| ())
    }
    pub(super) fn hide(&self) { if let Ok(me) = self.me() { let _ = self.call(reqwest::Method::DELETE, &format!("presence.gog.com/users/{me}/status"), None); } }

    /// Word from GOG while it listens.
    pub(super) fn news(&self, n: comet::News) { if let Some((what, data)) = self.heard(n) { door::event("GOG", what, &data); } }

    pub(super) fn heard(&self, n: comet::News) -> Option<(&'static str, Value)> {
        let (topic, content) = match n {
            comet::News::Achievement { name, text, icon } => return Some(("achievement", json!({ "name": name, "text": text, "icon": icon }))),
            comet::News::Word { topic, content } => (topic, content),
        };
        let v: Value = serde_json::from_str(&content).ok()?;
        let (key, d) = (text(&v, "key"), &v["data"]);
        match topic.as_str() {
            // The older form of the same message comes along; one is enough.
            "chat" if key == "newChatMessageV2" => {
                let who = first(d, &["/sender/id", "/sender_id"])?;
                if some(&self.vault.read(), "user").as_ref() == Some(&who) { return Some(("friend", json!({}))); }
                if let (Some(r), Ok(mut m)) = (id(&d["room_id"]), self.social.rooms.lock()) { m.insert(who.clone(), r); }
                let name = first(d, &["/sender/username", "/sender_username"]).or_else(|| self.social.known.lock().ok()?.get(&who).map(|k| k.0.clone())).unwrap_or_default();
                Some(("message", json!({ "id": who, "name": name, "text": text(d, "message_content"), "time": time(&d["publish_date"]) * 1000 })))
            }
            "chat" if key == "gameInvitation" => Some(("message", json!({ "id": first(d, &["/sender_id"]), "name": text(d, "sender_username"), "text": format!("Invites you to {}", text(d, "product_name")), "time": now() * 1000 }))),
            "chat" | "friends" | "friends:removed" | "presence" => Some(("friend", json!({}))),
            _ => None,
        }
    }

    pub(super) fn social_more(&self, what: &str, args: &Value) -> Option<Res<Value>> {
        let who = || id(&args["id"]).ok_or_else(|| says("Nobody was named"));
        Some(match what {
            "achievements" => self.achievements(&text(args, "app"), &text(args, "language")),
            "friends" => self.friends(),
            "requests" => self.requests(),
            "invite" => self.invite(&text(args, "name")),
            "accept" => who().and_then(|w| self.answer(&w, true)),
            "decline" => who().and_then(|w| self.answer(&w, false)),
            "chat" => who().and_then(|w| self.chat(&w)),
            "say" => who().and_then(|w| self.say(&w, &text(args, "text"))),
            _ => return None,
        })
    }
}

#[cfg(test)]
#[path = "gog_social_tests.rs"]
mod tests;
