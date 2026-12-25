//! The line to Steam: one connection that stays open, the account on it, and questions with their
//! answers. The connection itself is Bannerlator's engine (`cm_runtime`), as are the rules for
//! trying again (BlSteamEngine, SteamSessionManager).

use crate::cm_client::{CMClientCore, ClientState};
use crate::cm_runtime::CMClientRuntime;
use crate::emsg::EMsg;
use crate::pb::cauthentication as auth;
use crate::proto_wire::Reader;
use crate::shop::{says, Res, Vault, Wrong};
use crate::transport::Transport;
use serde_json::{json, Value};
use std::sync::atomic::{AtomicBool, AtomicI32, Ordering};
use std::sync::{mpsc, Arc, Mutex, Weak};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

const ANSWER: Duration = Duration::from_secs(25);
/// EResults after which the kept sign-in is worth nothing: wrong, expired, revoked, refused.
const DEAD: [i32; 6] = [5, 15, 18, 26, 27, 65];
/// Too many tries.
pub const PAUSE: [i32; 2] = [84, 87];
/// Somebody else signed in with this account's place: no fight over it.
const TAKEN: [i32; 2] = [6, 34];

/// One connection. `said` is Steam's last word on the sign-in (an EResult, 0 = none yet).
#[derive(Clone)]
pub struct Line { pub rt: Arc<CMClientRuntime>, said: Arc<AtomicI32> }

impl Line {
    pub fn state(&self) -> ClientState { self.rt.core().state() }
    /// Waits for an answer to one job; None = there was none.
    pub fn job(&self, wire: impl FnOnce(&CMClientCore, u64) -> Option<Vec<u8>>, stop: &AtomicBool) -> Option<(i32, Vec<u8>)> {
        let id = self.rt.next_job_id();
        let wire = wire(self.rt.core(), id)?;
        let (tx, rx) = mpsc::channel();
        self.rt.track_job(id, move |j| { let _ = tx.send((!j.synthetic_failure).then_some((j.eresult, j.body))); }, Some(ANSWER));
        self.rt.core().enqueue_wire(wire);
        self.rt.flush_outbound();
        let end = Instant::now() + ANSWER;
        loop {
            match rx.recv_timeout(Duration::from_millis(100)) {
                Ok(a) => return a,
                Err(mpsc::RecvTimeoutError::Timeout) if Instant::now() < end && !stop.load(Ordering::Relaxed) => {}
                _ => return None,
            }
        }
    }
    fn wait(&self, seconds: u64, stop: &AtomicBool, done: impl Fn(&Line) -> bool) -> bool {
        let end = Instant::now() + Duration::from_secs(seconds);
        while Instant::now() < end && !stop.load(Ordering::Relaxed) { if done(self) { return true; } std::thread::sleep(Duration::from_millis(20)); }
        done(self)
    }
}

type Heard = Box<dyn Fn(&Session, EMsg, &[u8]) + Send + Sync>;

pub struct Session {
    vault: Arc<dyn Vault>,
    kept: Mutex<Option<Value>>,
    live: Mutex<Option<Line>>,
    joining: Mutex<()>,
    aside: AtomicBool,
    /// The servers of the last connection, the one that answered first.
    near: Mutex<Vec<String>>,
    /// Pushed messages (friends, chat) go here.
    pub heard: Mutex<Option<Heard>>,
    servers: Box<dyn Fn(u32) -> Vec<String> + Send + Sync>,
    transport: Box<dyn Fn() -> Box<dyn Transport> + Send + Sync>,
    me: Weak<Session>,
}

/// The nearest servers as Steam names them, and some fixed ones for when it does not.
fn servers(cell: u32) -> Vec<String> {
    let mut all = crate::steam_directory::SteamDirectoryClient::new("").fetch(cell, Duration::from_secs(10)).servers;
    all.truncate(4);
    all.extend(crate::cm_server_list::hardcoded_fallback_servers().into_iter().take(3));
    all.iter().map(|s| s.websocket_url()).filter(|u| !u.is_empty()).collect()
}

/// "wss://name:port/cmsocket/" as "name:port".
fn place(url: &str) -> Option<String> {
    let host = url.split_once("://").map_or(url, |u| u.1).split('/').next().filter(|h| !h.is_empty())?;
    Some(if host.contains(':') { host.into() } else { format!("{host}:443") })
}

impl Session {
    pub fn new(vault: Arc<dyn Vault>) -> Arc<Session> { Session::with(vault, Box::new(servers), Box::new(|| Box::new(crate::ws_connection::WsConnection::new()))) }
    pub fn with(vault: Arc<dyn Vault>, servers: Box<dyn Fn(u32) -> Vec<String> + Send + Sync>, transport: Box<dyn Fn() -> Box<dyn Transport> + Send + Sync>) -> Arc<Session> {
        Arc::new_cyclic(|me| Session { vault, kept: Mutex::new(None), live: Mutex::new(None), joining: Mutex::new(()), aside: AtomicBool::new(false), near: Mutex::new(vec![]), heard: Mutex::new(None), servers, transport, me: me.clone() })
    }

    // ---- what is kept

    pub fn kept(&self, key: &str) -> Value { self.kept.lock().unwrap().get_or_insert_with(|| self.vault.read())[key].clone() }
    pub fn text(&self, key: &str) -> String { self.kept(key).as_str().unwrap_or_default().to_string() }
    pub fn keep(&self, new: Value) {
        let mut kept = self.kept.lock().unwrap();
        let k = kept.get_or_insert_with(|| self.vault.read());
        if !k.is_object() { *k = json!({}); }
        let before = k.clone();
        for (n, v) in new.as_object().into_iter().flatten() { k[n.as_str()] = v.clone(); }
        if *k != before { self.vault.write(k); }
    }
    pub fn forget(&self) { *self.kept.lock().unwrap() = Some(Value::Null); self.vault.write(&Value::Null); }
    pub fn signed_in(&self) -> bool { !self.text("token").is_empty() }
    pub fn id(&self) -> u64 { self.text("id").parse().unwrap_or(0) }
    pub fn social(&self) -> bool { self.kept("social").as_bool().unwrap_or(false) }

    // ---- the connection

    /// Connects without signing in.
    pub fn open(&self, stop: &AtomicBool) -> Res<Line> {
        // The wanted place first; if nobody answers there, whom Steam names.
        let first: Vec<String> = super::places::wanted(self).map(|p| super::places::urls(&p)).unwrap_or_default();
        let all: Vec<String> = first.iter().cloned().chain((self.servers)(self.kept("cell").as_u64().unwrap_or(0) as u32)).collect();
        for url in &all {
            if stop.load(Ordering::Relaxed) { return Err(Wrong::Stopped); }
            let l = Line { rt: CMClientRuntime::new(Arc::new(CMClientCore::default()), (self.transport)()), said: Default::default() };
            l.rt.set_auto_persona_online(self.social());
            let (me, said) = (self.me.clone(), l.said.clone());
            l.rt.set_on_client_message(move |kind, _, body| { if let Some(s) = me.upgrade() { s.hear(kind, body, &said); } });
            let (me, core) = (self.me.clone(), Arc::downgrade(l.rt.core()));
            l.rt.set_on_state(move |state| if state == ClientState::Disconnected { if let (Some(s), Some(c)) = (me.upgrade(), core.upgrade()) { s.lost(&c); } });
            if l.rt.connect(url) && l.wait(10, stop, |l| l.state() != ClientState::Connecting) && l.state() == ClientState::Connected {
                if !first.is_empty() && !first.contains(url) { self.keep(json!({ "fastest": null })); }
                *self.near.lock().unwrap() = std::iter::once(url).chain(all.iter().filter(|u| *u != url)).filter_map(|u| place(u)).collect();
                return Ok(l);
            }
            l.rt.disconnect();
        }
        Err(if stop.load(Ordering::Relaxed) { Wrong::Stopped } else { says("No connection to Steam") })
    }

    /// Signs in on an open connection with a kept token; the error is Steam's EResult (0 = no answer).
    pub fn enter(&self, l: &Line, name: &str, token: &str, id: u64, stop: &AtomicBool) -> Result<(), i32> {
        l.said.store(0, Ordering::Relaxed);
        if !l.rt.core().enqueue_proto_message(l.rt.core().build_logon_with_refresh_token(token, name, id)) { return Err(0); }
        l.rt.flush_outbound();
        l.wait(20, stop, |l| l.state() != ClientState::Connected || l.said.load(Ordering::Relaxed) != 0);
        if l.state() != ClientState::LoggedOn { return Err(l.said.load(Ordering::Relaxed)); }
        *self.live.lock().unwrap() = Some(l.clone());
        Ok(())
    }

    fn up(&self) -> Option<Line> { self.live.lock().unwrap().clone().filter(|l| l.state() == ClientState::LoggedOn) }
    /// The connection if there is one; asks for none.
    pub fn now(&self) -> Option<Line> { self.up() }
    pub fn online(&self) -> bool { self.up().is_some() }

    /// The signed-in connection; makes one when there is none.
    pub fn line(&self) -> Res<Line> {
        if let Some(l) = self.up() { return Ok(l); }
        let _one = self.joining.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(l) = self.up() { return Ok(l); }
        if self.aside.load(Ordering::Relaxed) { return Err(says("Steam is in use by the running game")); }
        let (name, token) = (self.text("name"), self.text("token"));
        if token.is_empty() { return Err(Wrong::SignedOut); }
        self.drop_line();
        let stop = AtomicBool::new(false);
        for _ in 0..3 {
            let l = self.open(&stop)?;
            match self.enter(&l, &name, &token, self.id(), &stop) {
                Ok(()) => {
                    // The game may have been started meanwhile: its Steam client has the account now.
                    if self.aside.load(Ordering::Relaxed) { self.drop_line(); return Err(says("Steam is in use by the running game")); }
                    return Ok(l);
                }
                Err(e) => {
                    l.rt.disconnect();
                    if DEAD.contains(&e) { self.keep(json!({ "token": "" })); return Err(Wrong::SignedOut); }
                    if PAUSE.contains(&e) { return Err(says("Steam wants a pause. Try again in a few minutes")); }
                    if self.aside.load(Ordering::Relaxed) { return Err(says("Steam is in use by the running game")); }
                }
            }
        }
        Err(says("Steam does not answer"))
    }

    /// Servers that are known to answer from here, as "name:port", best first.
    pub fn near(&self) -> Vec<String> { self.near.lock().unwrap().clone() }

    /// Closes the connection; the sign-in stays.
    pub fn drop_line(&self) {
        let Some(l) = self.live.lock().unwrap().take() else { return };
        if l.state() == ClientState::LoggedOn { l.rt.core().enqueue_proto_message(l.rt.core().build_logoff()); l.rt.flush_outbound(); std::thread::sleep(Duration::from_millis(300)); }
        l.rt.disconnect();
    }

    /// Steps aside while Steam's own client plays with the account, and comes back.
    pub fn aside(&self, on: bool) { self.aside.store(on, Ordering::Relaxed); if on { self.drop_line(); } }

    pub fn is_aside(&self) -> bool { self.aside.load(Ordering::Relaxed) }

    fn hear(&self, kind: EMsg, body: &[u8], said: &AtomicI32) {
        match kind {
            EMsg::CLIENT_LOGON_RESPONSE => {
                let (mut result, mut cell) = (2, 0);
                let mut r = Reader::new(body);
                while let Some(t) = r.next_tag() { match t.field_number { 1 => result = r.i32().unwrap_or(2), 7 => cell = r.u32().unwrap_or(0), _ => if !r.skip(t.wire_type) { break } } }
                if result == 1 && cell > 0 { self.keep(json!({ "cell": cell })); }
                said.store(result, Ordering::Relaxed);
            }
            EMsg::CLIENT_LOGGED_OFF => {
                let mut r = Reader::new(body);
                let result = match r.next_tag() { Some(t) if t.field_number == 1 => r.i32().unwrap_or(2), _ => 2 };
                said.store(result, Ordering::Relaxed);
                if !TAKEN.contains(&result) { self.come_back(); }
            }
            EMsg::CLIENT_ACCOUNT_INFO => {
                let mut r = Reader::new(body);
                while let Some(t) = r.next_tag() { if t.field_number == 1 { if let Some(n) = r.string().filter(|n| !n.is_empty()) { self.keep(json!({ "persona": n })); } break; } if !r.skip(t.wire_type) { break; } }
            }
            _ => if let Some(h) = self.heard.lock().unwrap().as_ref() { h(self, kind, body) },
        }
    }

    fn lost(&self, core: &Arc<CMClientCore>) {
        let ours = self.live.try_lock().map_or(false, |l| l.as_ref().map_or(false, |l| Arc::ptr_eq(l.rt.core(), core)));
        if ours { self.come_back(); }
    }

    /// Only friends and chat need a connection nobody asked for.
    fn come_back(&self) {
        if !self.social() || self.aside.load(Ordering::Relaxed) || !self.signed_in() { return; }
        let me = self.me.clone();
        std::thread::spawn(move || for wait in [5, 20, 60, 300] {
            std::thread::sleep(Duration::from_secs(wait));
            let Some(s) = me.upgrade() else { return };
            if !s.social() || s.aside.load(Ordering::Relaxed) || !s.signed_in() || s.online() || s.line().is_ok() { return; }
        });
    }

    // ---- questions

    /// Asks once more on a new connection when `again` and nothing came back.
    fn job(&self, again: bool, wire: impl Fn(&CMClientCore, u64) -> Option<Vec<u8>>) -> Res<(i32, Vec<u8>)> {
        let never = AtomicBool::new(false);
        for go in 0..2 {
            let l = self.line()?;
            if let Some(a) = l.job(&wire, &never) { return Ok(a); }
            if go == 1 || !again { break; }
            self.drop_line();
        }
        Err(says("Steam does not answer"))
    }
    pub fn ask(&self, kind: EMsg, app: u32, body: Vec<u8>) -> Res<Vec<u8>> { self.job(true, |c, j| c.build_job_proto_message(kind, j, body.clone(), app).map(|m| m.wire)).map(|a| a.1) }
    pub fn ask_once(&self, kind: EMsg, app: u32, body: Vec<u8>) -> Res<Vec<u8>> { self.job(false, |c, j| c.build_job_proto_message(kind, j, body.clone(), app).map(|m| m.wire)).map(|a| a.1) }
    /// One of Steam's named services, with its EResult.
    pub fn service_said(&self, name: &str, again: bool, body: Vec<u8>) -> Res<(i32, Vec<u8>)> { self.job(again, |c, j| c.build_authed_service_call(name, j, body.clone()).map(|m| m.wire)) }
    pub fn service(&self, name: &str, body: Vec<u8>) -> Res<Vec<u8>> { self.service_said(name, true, body).and_then(|(r, b)| if r == 1 { Ok(b) } else { Err(refused(r)) }) }
    pub fn tell(&self, kind: EMsg, body: Vec<u8>) -> Res<()> { let l = self.line()?; l.rt.core().enqueue_proto_message(l.rt.core().build_outbound_proto_message(kind, body, 0)); l.rt.flush_outbound(); Ok(()) }
    pub fn tell_service(&self, name: &str, body: Vec<u8>) -> Res<()> { let l = self.line()?; let id = l.rt.next_job_id(); l.rt.core().enqueue_service_call(l.rt.core().build_authed_service_call(name, id, body)); l.rt.flush_outbound(); Ok(()) }

    /// A new token when the kept one runs out within two weeks.
    pub fn renew(&self) {
        let token = self.text("token");
        let end = claims(&token)["exp"].as_u64().unwrap_or(0);
        let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs());
        if token.is_empty() || end == 0 || end > now + 14 * 86_400 { return; }
        let ask = auth::AccessTokenGenerateForAppRequest { refresh_token: token, steamid: self.id(), renewal_type: auth::EAuthTokenRenewalType::Allow };
        let Ok(b) = self.service("Authentication.GenerateAccessTokenForApp#1", ask.serialize()) else { return };
        if let Some(t) = auth::AccessTokenGenerateForAppResponse::deserialize(&b).map(|r| r.refresh_token).filter(|t| !t.is_empty()) { self.keep(json!({ "token": t })); }
    }
}

pub fn refused(result: i32) -> Wrong {
    match result { r if PAUSE.contains(&r) => says("Steam wants a pause. Try again in a few minutes"), 8 | 9 | 42 => says("Steam does not know that"), 15 | 24 => says("Steam does not allow that with this account"), 3 | 16 | 20 | 48 => says("Steam does not answer right now"), r => says(format!("Steam refused ({r})")) }
}

/// What a token says about itself (its account, its end).
pub fn claims(token: &str) -> Value {
    crate::base64::decode(token.split('.').nth(1).unwrap_or("")).and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null)
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_token_tells_its_account() {
        assert_eq!(super::claims("a.eyJzdWIiOiI3NiIsImV4cCI6NX0.b"), serde_json::json!({ "sub": "76", "exp": 5 }));
        assert!(super::claims("nonsense").is_null() && super::claims("").is_null());
    }

    /// Reads Steam's public list of servers: `cargo test --lib live_servers -- --ignored`.
    #[test]
    #[ignore]
    fn live_servers() {
        let s = super::servers(0);
        println!("{s:?}");
        assert!(s.len() >= 5 && s.iter().all(|u| u.starts_with("wss://")));
    }
}
