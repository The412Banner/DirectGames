//! Signing in: name and password with Steam's second step, or a code for the phone app. Both wait
//! until it is done or the user stops it.

use super::session::{claims, Line, Session, PAUSE};
use crate::auth_session as begin;
use crate::pb::cauthentication as pb;
use crate::shop::{door, says, Res, Task, Wrong};
use pb::EAuthSessionGuardType as Guard;
use serde_json::{json, Value};
use std::sync::Mutex;
use std::time::{Duration, Instant};

const NAME: &str = "DirectGames";
/// A code that was wrong, or came too late.
const WRONG_CODE: [i32; 3] = [65, 71, 88];

/// Where `guard` leaves a code for the sign-in that waits for it.
#[derive(Default)]
pub struct Code(Mutex<Option<String>>);
impl Code {
    pub fn give(&self, code: &str) { *self.0.lock().unwrap() = Some(code.trim().to_uppercase()); }
    fn take(&self) -> Option<String> { self.0.lock().unwrap().take().filter(|c| !c.is_empty()) }
}

fn call(l: &Line, name: &str, body: Vec<u8>, task: &dyn Task) -> Res<(i32, Vec<u8>)> {
    let a = l.job(|c, j| Some(c.build_service_method_call(&format!("Authentication.{name}#1"), false, j, &body)), task.stop());
    task.check()?;
    a.ok_or_else(|| says("Steam does not answer"))
}

fn no(result: i32) -> Wrong {
    match result {
        5 | 18 => says("The name or the password is wrong"),
        r if PAUSE.contains(&r) => says("Too many tries. Steam wants a pause of some minutes"),
        9 | 27 | 71 => says("That took too long. Try again"),
        r => super::session::refused(r),
    }
}
fn good(a: (i32, Vec<u8>)) -> Res<Vec<u8>> { if a.0 == 1 { Ok(a.1) } else { Err(no(a.0)) } }
fn odd() -> Wrong { says("Steam gave an answer we do not understand") }

/// Name and password.
pub fn password(s: &Session, code: &Code, name: &str, password: &str, task: &dyn Task) -> Res<Value> {
    if name.trim().is_empty() || password.is_empty() { return Err(says("Name and password are needed")); }
    code.take();
    let l = s.open(task.stop())?;
    let done = (|| {
        // The token of an earlier second step spares the next one, on the same account.
        let guard = if s.text("name").eq_ignore_ascii_case(name.trim()) || s.text("name").is_empty() { s.text("guard") } else { String::new() };
        let mut ask = begin::CredentialsAuthConfig { username: name.trim().into(), password: password.into(), device_friendly_name: NAME.into(), guard_data: guard, persistent_session: true };
        let key = pb::GetPasswordRsaPublicKeyResponse::deserialize(&good(call(&l, "GetPasswordRSAPublicKey", begin::build_password_rsa_request(&ask).serialize(), task)?)?).ok_or_else(odd)?;
        let ask = begin::build_credentials_begin_request(&mut ask, &key).map_err(|_| odd())?;
        let a = pb::BeginAuthSessionViaCredentialsResponse::deserialize(&good(call(&l, "BeginAuthSessionViaCredentials", ask.serialize(), task)?)?).ok_or_else(odd)?;
        if a.client_id == 0 { return Err(no(5)); }
        let ways: Vec<Guard> = a.allowed_confirmations.iter().map(|c| c.confirmation_type).collect();
        let typed = ways.iter().copied().find(|w| matches!(w, Guard::DeviceCode | Guard::EmailCode));
        let first = begin::choose_guard_confirmation(&a.allowed_confirmations);
        let kind = match first { Guard::DeviceConfirmation => "app", Guard::DeviceCode => "phone", Guard::EmailCode => "mail", _ => "" };
        if kind.is_empty() && ways.contains(&Guard::EmailConfirmation) { return Err(says("Steam sent a mail. Confirm the sign-in there and try again")); }
        if !kind.is_empty() { door::event("STEAM", "guard", &json!({ "kind": kind, "again": false, "typed": typed.is_some() })); }
        finish(s, &l, Pending { client: a.client_id, request: a.request_id, every: a.interval, id: a.steamid, typed, name: name.trim().into() }, code, task)
    })();
    // The connection of a sign-in that came to nothing is not kept.
    if done.is_err() { l.rt.disconnect(); }
    done
}

/// A code for the Steam app on the phone; every new address goes to the app as an event.
pub fn qr(s: &Session, code: &Code, task: &dyn Task) -> Res<Value> {
    let l = s.open(task.stop())?;
    let done = (|| {
        let ask = begin::build_qr_begin_request(&begin::QrAuthConfig { device_friendly_name: NAME.into() });
        let a = pb::BeginAuthSessionViaQrResponse::deserialize(&good(call(&l, "BeginAuthSessionViaQR", ask.serialize(), task)?)?).ok_or_else(odd)?;
        if a.client_id == 0 || a.challenge_url.is_empty() { return Err(odd()); }
        door::event("STEAM", "qr", &json!({ "url": a.challenge_url }));
        finish(s, &l, Pending { client: a.client_id, request: a.request_id, every: a.interval, id: 0, typed: None, name: String::new() }, code, task)
    })();
    if done.is_err() { l.rt.disconnect(); }
    done
}

struct Pending { client: u64, request: Vec<u8>, every: f32, id: u64, typed: Option<Guard>, name: String }

/// Hands codes on and asks Steam again and again until the account is there.
fn finish(s: &Session, l: &Line, mut p: Pending, code: &Code, task: &dyn Task) -> Res<Value> {
    let every = Duration::from_secs_f32(p.every.clamp(0.2, 30.0));
    let (mut next, mut lost, mut tries) = (Instant::now() + every.min(Duration::from_secs(1)), 0, 0);
    loop {
        task.check()?;
        std::thread::sleep(Duration::from_millis(50));
        if let (Some(way), Some(c)) = (p.typed, code.take()) {
            tries += 1;
            let (r, _) = call(l, "UpdateAuthSessionWithSteamGuardCode", begin::build_guard_code_request(p.client, p.id, way, c).serialize(), task)?;
            // 29: the same code came twice.
            if WRONG_CODE.contains(&r) && tries < 5 { door::event("STEAM", "guard", &json!({ "kind": if way == Guard::EmailCode { "mail" } else { "phone" }, "again": true, "typed": true })); }
            else if r != 1 && r != 29 { return Err(if WRONG_CODE.contains(&r) { says("The code was wrong too often") } else { no(r) }); }
            else { next = Instant::now(); }
        }
        if Instant::now() < next { continue; }
        next = Instant::now() + every;
        let a = match call(l, "PollAuthSessionStatus", begin::build_poll_request(p.client, p.request.clone()).serialize(), task) {
            Ok(a) => { lost = 0; good(a)? }
            Err(Wrong::Stopped) => return Err(Wrong::Stopped),
            Err(e) => { lost += 1; if lost > 1 { return Err(e); } continue; }
        };
        let a = pb::PollAuthSessionStatusResponse::deserialize(&a).ok_or_else(odd)?;
        if a.new_client_id != 0 { p.client = a.new_client_id; }
        if !a.new_challenge_url.is_empty() { door::event("STEAM", "qr", &json!({ "url": a.new_challenge_url })); }
        if a.refresh_token.is_empty() { continue; }
        // A sign-in by phone names the account only in its token.
        let id = if p.id > 0 { p.id } else { claims(&a.refresh_token)["sub"].as_str().and_then(|t| t.parse().ok()).unwrap_or(0) };
        let name = if a.account_name.is_empty() { p.name } else { a.account_name };
        s.drop_line();
        s.keep(json!({ "persona": "" }));
        s.enter(l, &name, &a.refresh_token, id, task.stop()).map_err(|r| if r == 0 { says("Steam does not answer") } else { no(r) })?;
        let id = if id > 0 { id } else { l.rt.core().steam_id() };
        let mut keep = json!({ "name": name, "id": id.to_string(), "token": a.refresh_token });
        if !a.new_guard_data.is_empty() { keep["guard"] = json!(a.new_guard_data); }
        s.keep(keep);
        return Ok(json!({ "account": name }));
    }
}
