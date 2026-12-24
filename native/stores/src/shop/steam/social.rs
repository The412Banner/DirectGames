//! Friends and chat. Steam pushes changes by itself; the app hears "friend" (something in the list
//! changed) and "message", and asks for the rest.

use super::info::text;
use super::library::Library;
use super::session::Session;
use crate::cdn_client::hex_encode;
use crate::cm_client::FriendPersonaSnapshot;
use crate::emsg::EMsg;
use crate::pb::cfriendmessages as chat;
use crate::pb::cmsg_client_change_status::CMsgClientChangeStatus;
use crate::pb::cmsg_client_persona::CMsgClientRequestFriendData;
use crate::shop::{door, says, Res};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

const FIRST_ID: u64 = 0x0110_0001_0000_0000;

/// How far a chat is kept.
const KEPT: usize = 100;

/// `state`: "game", "online", "away" or "offline".
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Friend { pub id: u64, pub name: String, pub avatar: String, pub state: &'static str, pub game: Option<String> }
/// Time in milliseconds.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Said { pub mine: bool, pub text: String, pub time: u64 }

/// Sends a message another way than over our own connection.
pub type Relay = Box<dyn Fn(u64, &str) -> bool + Send + Sync>;

#[derive(Default)]
pub struct Social {
    list: Mutex<Vec<Friend>>,
    chats: Mutex<HashMap<u64, Vec<Said>>>,
    unread: Mutex<HashMap<u64, u32>>,
    relay: Mutex<Option<Relay>>,
    /// Names of games friends play; Steam mostly sends only the number.
    games: Mutex<HashMap<u32, String>>,
    /// The last "friend" event, and whether another one is on its way.
    told: Mutex<(Option<Instant>, bool)>,
}

impl Social {
    // ---- the state, whoever brings the news

    /// The whole list anew.
    pub fn set_friends(self: &Arc<Self>, all: Vec<Friend>) { *self.list.lock().unwrap() = all; self.changed(); }
    /// One friend's news; empty name or picture = as before.
    pub fn set_friend(self: &Arc<Self>, mut f: Friend) {
        { let mut l = self.list.lock().unwrap(); match l.iter_mut().find(|x| x.id == f.id) { Some(x) => { if f.name.is_empty() { f.name = x.name.clone(); } if f.avatar.is_empty() { f.avatar = x.avatar.clone(); } *x = f; } None => l.push(f) } }
        self.changed();
    }
    /// A message that came or went.
    pub fn message(&self, id: u64, m: Said) {
        { let mut c = self.chats.lock().unwrap(); let c = c.entry(id).or_default(); c.push(m.clone()); if c.len() > KEPT { c.remove(0); } }
        if m.mine { return; }
        *self.unread.lock().unwrap().entry(id).or_default() += 1;
        let name = self.list.lock().unwrap().iter().find(|f| f.id == id).map(|f| f.name.clone()).unwrap_or_default();
        // From another thread: this one may be the one that brings Steam's answers.
        std::thread::spawn(move || door::event("STEAM", "message", &json!({ "id": id.to_string(), "name": name, "text": m.text, "time": m.time })));
    }
    /// While this is set, `say` goes through it.
    pub fn set_relay(&self, r: Option<Relay>) { *self.relay.lock().unwrap() = r; }

    pub fn forget(&self) { self.list.lock().unwrap().clear(); self.chats.lock().unwrap().clear(); self.unread.lock().unwrap().clear(); }

    /// At most one event a second; the last change is never lost.
    fn changed(self: &Arc<Self>) {
        let mut t = self.told.lock().unwrap();
        if t.1 { return; }
        let wait = t.0.map_or(Duration::ZERO, |t| Duration::from_secs(1).saturating_sub(t.elapsed()));
        t.1 = true;
        let me = self.clone();
        std::thread::spawn(move || { std::thread::sleep(wait); *me.told.lock().unwrap() = (Some(Instant::now()), false); door::event("STEAM", "friend", &json!({})); });
    }

    fn shown(&self) -> Value { shown(&self.list.lock().unwrap(), &self.unread.lock().unwrap()) }

    // ---- our own connection

    pub fn listen(self: &Arc<Self>, s: &Session) {
        let me = self.clone();
        *s.heard.lock().unwrap() = Some(Box::new(move |s, kind, _| match kind {
            EMsg::CLIENT_FRIENDS_LIST | EMsg::CLIENT_PERSONA_STATE if s.social() => me.changed(),
            EMsg::SERVICE_METHOD | EMsg::SERVICE_METHOD_SEND_TO_CLIENT => {
                let Some(l) = s.now() else { return };
                for m in l.rt.core().drain_incoming_messages() { if m.chat_entry_type == chat::CHAT_ENTRY_TYPE_TEXT && !m.from_self && s.social() { me.message(m.friend_id, Said { mine: false, text: plain(&m.message), time: m.timestamp as u64 * 1000 }); } }
            }
            _ => {}
        }));
    }

    pub fn friends(&self, s: &Session, lib: &Library) -> Res<Value> {
        // Another one has the account now; it brings the news.
        if s.is_aside() { return Ok(self.shown()); }
        let core = s.line()?.rt.core().clone();
        // The list comes by itself after the sign-in, the names a moment after they are asked for.
        for go in 0..40 {
            let ids = core.friends_list();
            let missing: Vec<u64> = { let has = core.friend_personas(); ids.iter().copied().filter(|i| !has.iter().any(|p| p.sid == *i)).collect() };
            if go == 10 && !missing.is_empty() { s.tell(EMsg::CLIENT_REQUEST_FRIEND_DATA, CMsgClientRequestFriendData { persona_state_requested: 0xffff, friends: missing.clone() }.serialize())?; }
            if !ids.is_empty() && missing.is_empty() { break; }
            std::thread::sleep(Duration::from_millis(100));
        }
        let ids = core.friends_list();
        let all: Vec<_> = core.friend_personas().into_iter().filter(|p| ids.contains(&p.sid)).collect();
        let mut new: Vec<u32> = { let g = self.games.lock().unwrap(); all.iter().filter(|p| p.game_name.is_empty() && p.game_played_app_id > 0 && !g.contains_key(&p.game_played_app_id)).map(|p| p.game_played_app_id).collect() };
        new.sort_unstable();
        new.dedup();
        if !new.is_empty() { if let Ok(i) = lib.infos(s, &new, false) { let mut g = self.games.lock().unwrap(); for a in new { g.insert(a, i.get(&a).map(|i| text(i, "common/name")).unwrap_or_default()); } } }
        let list = { let g = self.games.lock().unwrap(); all.iter().map(|p| known(p, &g)).collect() };
        *self.list.lock().unwrap() = list;
        Ok(self.shown())
    }

    pub fn chat(&self, s: &Session, id: u64) -> Res<Value> {
        if !s.is_aside() {
            let me = s.line()?.rt.core().steam_id();
            let ask = chat::CFriendMessagesGetRecentMessagesRequest { steamid1: me, steamid2: id, count: 50, most_recent_conversation: false };
            let mut m = chat::CFriendMessagesGetRecentMessagesResponse::deserialize(&s.service("FriendMessages.GetRecentMessages#1", ask.serialize())?).unwrap_or_default().messages;
            m.sort_by_key(|m| (m.timestamp, m.ordinal));
            let mut all: Vec<Said> = m.iter().filter(|m| !m.message.is_empty()).map(|m| Said { mine: m.accountid == me as u32, text: plain(&m.message), time: m.timestamp as u64 * 1000 }).collect();
            let mut chats = self.chats.lock().unwrap();
            let last = all.last().map_or(0, |m| m.time);
            // What came in between is not lost.
            all.extend(chats.remove(&id).unwrap_or_default().into_iter().filter(|m| m.time > last));
            chats.insert(id, all);
        }
        self.unread.lock().unwrap().remove(&id);
        Ok(self.chats.lock().unwrap().get(&id).into_iter().flatten().map(|m| json!({ "mine": m.mine, "text": m.text, "time": m.time })).collect())
    }

    pub fn say(&self, s: &Session, id: u64, words: &str) -> Res<Value> {
        let words = words.trim();
        if words.is_empty() { return Ok(Value::Null); }
        let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
        let time = if let Some(r) = self.relay.lock().unwrap().as_ref() { if !r(id, words) { return Err(says("The running game's Steam did not send it")); } now } else {
            let ask = chat::CFriendMessagesSendMessageRequest { steamid: id, chat_entry_type: chat::CHAT_ENTRY_TYPE_TEXT, message: words.into(), contains_bbcode: false, echo_to_sender: true, low_priority: false };
            // Asked only once: a lost answer must not send it twice.
            let (r, b) = s.service_said("FriendMessages.SendMessage#1", false, ask.serialize())?;
            if r != 1 { return Err(super::session::refused(r)); }
            chat::CFriendMessagesSendMessageResponse::deserialize(&b).map(|a| a.server_timestamp as u64 * 1000).filter(|&t| t > 0).unwrap_or(now)
        };
        self.message(id, Said { mine: true, text: words.into(), time });
        Ok(Value::Null)
    }

    /// Online for friends, or there for nobody.
    pub fn switch(&self, s: &Session, on: bool) -> Res<Value> {
        s.keep(json!({ "social": on }));
        if on { s.line()?; }
        if let Some(l) = s.now() {
            l.rt.set_auto_persona_online(on);
            s.tell(EMsg::CLIENT_CHANGE_STATUS, CMsgClientChangeStatus { persona_state: u32::from(on), player_name: String::new(), persona_set_by_user: true, need_persona_response: on }.serialize())?;
        }
        if !on { self.unread.lock().unwrap().clear(); self.chats.lock().unwrap().clear(); }
        Ok(Value::Null)
    }
}

pub fn friend(id: &Value) -> Res<u64> { id.as_str().and_then(|t| t.parse().ok()).filter(|&n: &u64| n > FIRST_ID).ok_or_else(|| says("This is not a friend")) }

fn known(p: &FriendPersonaSnapshot, games: &HashMap<u32, String>) -> Friend {
    let state = match p.persona_state { 0 | 7 => "offline", _ if p.game_played_app_id > 0 || p.gameid > 0 => "game", 2 | 3 | 4 => "away", _ => "online" };
    // Without a picture Steam sends nothing or only zeros; this is the one it shows then.
    let face = if p.avatar_hash.iter().all(|b| *b == 0) { "fef49e7fa7e1997310d705b2a6158ff8dc1cdfeb".into() } else { hex_encode(&p.avatar_hash) };
    let game = Some(&p.game_name).filter(|n| !n.is_empty()).or_else(|| games.get(&p.game_played_app_id)).filter(|n| state == "game" && !n.is_empty()).cloned();
    Friend { id: p.sid, name: p.player_name.clone(), avatar: format!("https://avatars.steamstatic.com/{face}_medium.jpg"), state, game }
}

fn shown(all: &[Friend], unread: &HashMap<u64, u32>) -> Value {
    let mut all: Vec<_> = all.iter().collect();
    all.sort_by_cached_key(|f| (["game", "online", "away", "offline"].iter().position(|x| *x == f.state), f.name.to_lowercase()));
    all.into_iter().map(|f| json!({ "id": f.id.to_string(), "name": f.name, "avatar": f.avatar, "state": f.state, "game": f.game, "unread": unread.get(&f.id).copied().unwrap_or(0) })).collect()
}

/// Steam's marks ("[img src=...]", "[url=...]x[/url]") are taken out, addresses stay.
fn plain(t: &str) -> String {
    const MARKS: [&str; 20] = ["b", "i", "u", "url", "img", "code", "pre", "quote", "spoiler", "emoticon", "sticker", "tradeoffer", "gameinvite", "lobbyinvite", "invite", "strike", "h1", "og", "roomeffect", "random"];
    let (mut out, mut rest) = (String::new(), t);
    while let Some(i) = rest.find('[') {
        out.push_str(&rest[..i]);
        rest = &rest[i..];
        let mark = rest.find(']').map(|e| (&rest[1..e], e)).filter(|(m, _)| { let n = m.trim_start_matches('/'); MARKS.contains(&n.split([' ', '=']).next().unwrap_or("").to_lowercase().as_str()) });
        match mark {
            Some((m, e)) => { if m.starts_with("img") { if let Some(a) = m.split([' ', '=']).find(|p| p.starts_with("http")) { out.push_str(a.trim_matches('"')); } } rest = &rest[e + 1..]; }
            None => { out.push('['); rest = &rest[1..]; }
        }
    }
    out + rest
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn friends_in_a_game_come_first() {
        let p = |sid, name: &str, state, app| FriendPersonaSnapshot { sid, player_name: name.into(), persona_state: state, game_played_app_id: app, ..Default::default() };
        let v: Vec<_> = [p(1, "zoe", 1, 0), p(2, "Off", 0, 0), p(3, "Away", 3, 0), p(4, "ann", 1, 0), p(76561198000000005, "Player", 3, 480)].iter().map(|p| known(p, &HashMap::from([(480, "Spacewar".to_string())]))).collect();
        let v = shown(&v, &HashMap::from([(4, 2)]));
        assert_eq!(v.as_array().unwrap().iter().map(|f| f["name"].as_str().unwrap()).collect::<Vec<_>>(), ["Player", "ann", "zoe", "Away", "Off"]);
        assert_eq!((&v[0]["id"], &v[0]["state"], &v[0]["game"], &v[1]["unread"], &v[4]["game"]), (&json!("76561198000000005"), &json!("game"), &json!("Spacewar"), &json!(2), &Value::Null));
        assert!(v[0]["avatar"].as_str().unwrap().starts_with("https://"));
    }

    #[test]
    fn marks_go_words_stay() {
        assert_eq!(plain("[b]hey[/b] see [url=https://a.b]this[/url] [x] a[1]"), "hey see this [x] a[1]");
        assert_eq!(plain("[img src=https://a.b/c.png thumbnail_src=https://d][/img]"), "https://a.b/c.png");
        assert_eq!(friend(&json!("76561198000000005")).unwrap(), 76561198000000005);
        assert!(friend(&json!(5)).is_err() && friend(&json!("5")).is_err());
    }
}
