//! Epic Games. How Epic's services are spoken to comes from Legendary (derrod) by way of GameNative
//! and Bannerlator, all GPL-3.0. The client's name and secret are those of Epic's own launcher, as
//! Legendary publishes them.

mod files;
mod library;
mod saves;
mod start;
#[cfg(test)]
mod tests;

use super::http::{client, refusal, send, Refused};
use super::{says, Cloud, Installed, Offer, Owned, Res, Shop, SignIn, Start, Task, Vault, Wish, Wrong};
use crate::store_dl::epic::USER_AGENT;
use reqwest::blocking::{Client, RequestBuilder, Response};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const CLIENT: &str = "34a02cf8f4414e29b15921876da36f9a";
const SECRET: &str = "daafbccc737745039dffe53d94fc76cf";
const ACCOUNT: &str = "https://account-public-service-prod03.ol.epicgames.com/account/api/oauth";
const REDIRECT: &str = "https://www.epicgames.com/id/api/redirect";
/// A token this close to its end is renewed.
const EARLY: i64 = 5 * 60 * 1000;

pub struct Epic {
    vault: Arc<dyn Vault>,
    renewing: Mutex<()>,
    builds: Mutex<HashMap<String, Arc<files::Build>>>,
    saves: Mutex<saves::Known>,
    /// Instead of Epic's servers, in tests.
    #[cfg_attr(not(test), allow(dead_code))]
    base: Option<String>,
}

/// Epic's name for a game.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Item { pub app: String, pub space: String, pub id: String, pub title: String }

pub fn now() -> i64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64) }
fn hold<T>(m: &Mutex<T>) -> MutexGuard<'_, T> { m.lock().unwrap_or_else(PoisonError::into_inner) }

/// Days since 1970 of a date, and the date of such a day.
fn day(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let (era, moon) = (y.div_euclid(400), (m + 9) % 12);
    let year = y - era * 400;
    era * 146_097 + year * 365 + year / 4 - year / 100 + (153 * moon + 2) / 5 + d - 1 - 719_468
}
fn date(days: i64) -> (i64, i64, i64) {
    let z = days + 719_468;
    let (era, d) = (z.div_euclid(146_097), z.rem_euclid(146_097));
    let year = (d - d / 1460 + d / 36_524 - d / 146_096) / 365;
    let rest = d - (365 * year + year / 4 - year / 100);
    let moon = (5 * rest + 2) / 153;
    let m = if moon < 10 { moon + 3 } else { moon - 9 };
    (year + era * 400 + i64::from(m <= 2), m, rest - (153 * moon + 2) / 5 + 1)
}

/// "2026-03-29T10:00:00.123Z" and "2026.03.29-10.00.00" in milliseconds since 1970.
pub fn time(s: &str) -> Option<i64> {
    let n: Vec<i64> = s.split(|c: char| !c.is_ascii_digit()).take(7).map_while(|p| p.parse().ok()).collect();
    let [y, m, d, h, min, sec, ..] = n[..] else { return None };
    let part = match s.get(19..20) { Some(".") if n.len() > 6 => s[20..].chars().take_while(char::is_ascii_digit).chain("000".chars()).take(3).collect::<String>().parse().unwrap_or(0), _ => 0 };
    (1..=12).contains(&m).then(|| (((day(y, m, d) * 24 + h) * 60 + min) * 60 + sec) * 1000 + part)
}

impl Epic {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Epic { vault, renewing: Mutex::default(), builds: Mutex::default(), saves: Mutex::default(), base: None } }

    /// An address of Epic; in tests one of the local server.
    fn url(&self, url: &str) -> String {
        match &self.base { Some(b) => format!("{b}/{}", url.trim_start_matches("https://")), None => url.into() }
    }

    /// Trades a code or the long-lived token for new ones and keeps them.
    fn trade(&self, form: &[(&str, &str)]) -> Res<()> {
        let r = client().post(self.url(&format!("{ACCOUNT}/token"))).header("User-Agent", USER_AGENT).basic_auth(CLIENT, Some(SECRET)).form(&[form, &[("token_type", "eg1")]].concat());
        let v: Value = match send(r)? {
            Ok(a) => serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?,
            Err(r) => return Err(if r.body.contains("corrective_action") { says("Epic wants you to confirm something on its website first") } else if matches!(r.code, 400 | 401) { Wrong::SignedOut } else { refusal(&r) }),
        };
        let text = |k: &str| v[k].as_str().unwrap_or_default();
        if text("access_token").is_empty() { return Err(says("The store gave an answer we do not understand")); }
        let until = v["expires_in"].as_i64().map(|s| now() + s * 1000).or_else(|| time(text("expires_at"))).unwrap_or(now() + 7_200_000);
        self.vault.write(&json!({ "access": text("access_token"), "refresh": text("refresh_token"), "id": text("account_id"), "name": text("displayName"), "until": until }));
        Ok(())
    }

    /// The token and the account's number; `anew` when Epic has just refused the old one.
    fn token(&self, anew: Option<&str>) -> Res<(String, String)> {
        let _one = hold(&self.renewing);
        let read = |v: &Value| (v["access"].as_str().unwrap_or_default().to_string(), v["id"].as_str().unwrap_or_default().to_string());
        let v = self.vault.read();
        let have = read(&v);
        if have.0.is_empty() { return Err(Wrong::SignedOut); }
        let left = v["until"].as_i64().unwrap_or(0) - now();
        // Somebody else may have renewed it while this one waited.
        if left > EARLY && anew != Some(have.0.as_str()) { return Ok(have); }
        match self.trade(&[("grant_type", "refresh_token"), ("refresh_token", v["refresh"].as_str().unwrap_or_default())]) {
            Ok(()) => Ok(read(&self.vault.read())),
            Err(Wrong::SignedOut) => { self.vault.write(&Value::Null); Err(Wrong::SignedOut) }
            Err(_) if left > 0 && anew.is_none() => Ok(have),
            Err(e) => Err(e),
        }
    }

    /// Asks Epic as the user.
    fn ask(&self, make: impl Fn(&Client, &str) -> RequestBuilder) -> Res<Result<Response, Refused>> {
        let (token, id) = self.token(None)?;
        let go = |t: &str| send(make(client(), &id).header("User-Agent", USER_AGENT).bearer_auth(t));
        match go(&token)? {
            Err(r) if r.code == 401 => match go(&self.token(Some(&token))?.0)? { Err(r) if r.code == 401 => Err(Wrong::SignedOut), a => Ok(a) },
            a => Ok(a),
        }
    }

    fn json(&self, make: impl Fn(&Client, &str) -> RequestBuilder) -> Res<Result<Value, Refused>> {
        Ok(match self.ask(make)? { Ok(a) => Ok(serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?), Err(r) => Err(r) })
    }
}

/// The code in the address or on the page Epic ends its sign-in with. None: not there yet.
fn code(url: &str, page: Option<&str>) -> Res<Option<String>> {
    let ours = url.starts_with(REDIRECT) || url.starts_with("https://localhost/launcher/authorized") || url.starts_with("com.epicgames.");
    if !ours { return Ok(None); }
    let clean = |c: &str| Some(c.to_string()).filter(|c| !c.is_empty() && c.chars().all(|c| c.is_ascii_alphanumeric()));
    let query = url.split_once('?').map_or("", |q| q.1).split('#').next().unwrap_or_default();
    if let Some(c) = query.split('&').find_map(|p| p.strip_prefix("code=")).and_then(clean) { return Ok(Some(c)); }
    // The text of the page; a browser may hand it over with its quotes escaped.
    let Some(page) = page.map(|p| p.replace("\\\"", "\"")).filter(|p| p.contains('{')) else { return Ok(None) };
    let v: Value = page.find('{').zip(page.rfind('}')).and_then(|(a, b)| serde_json::from_str(page.get(a..=b)?).ok()).unwrap_or_default();
    match v["authorizationCode"].as_str().and_then(clean) { Some(c) => Ok(Some(c)), None => Err(says("Epic did not finish the sign-in. Try again")) }
}

impl Shop for Epic {
    fn account(&self) -> Option<String> {
        let v = self.vault.read();
        v["access"].as_str().filter(|a| !a.is_empty())?;
        Some(v["name"].as_str().filter(|n| !n.is_empty()).unwrap_or("Epic Games").into())
    }

    fn sign_in(&self) -> SignIn {
        let back = format!("{REDIRECT}?clientId={CLIENT}&responseType=code").replace(':', "%3A").replace('/', "%2F").replace('?', "%3F").replace('=', "%3D").replace('&', "%26");
        SignIn::Web { url: format!("https://www.epicgames.com/id/login?redirectUrl={back}"), agent: Some(USER_AGENT.into()), reads: true }
    }

    fn signed(&self, url: &str, page: Option<&str>) -> Res<bool> {
        let Some(code) = code(url, page)? else { return Ok(false) };
        // The address and the page may both hold it; it is good for one use.
        let _one = hold(&self.renewing);
        if self.vault.read()["code"] == code.as_str() { return Ok(true); }
        self.trade(&[("grant_type", "authorization_code"), ("code", &code)]).map_err(|e| if e == Wrong::SignedOut { says("Epic did not accept the sign-in. Try again") } else { e })?;
        let mut v = self.vault.read();
        v["code"] = json!(code);
        self.vault.write(&v);
        Ok(true)
    }

    fn sign_out(&self) {
        let token = self.vault.read()["access"].as_str().unwrap_or_default().to_string();
        self.vault.write(&Value::Null);
        if token.is_empty() { return; }
        let r = client().delete(self.url(&format!("{ACCOUNT}/sessions/kill/{token}"))).header("User-Agent", USER_AGENT).bearer_auth(&token).timeout(Duration::from_secs(10));
        std::thread::spawn(move || { let _ = r.send(); });
    }

    fn owned(&self) -> Res<Vec<Owned>> { self.library() }
    fn offer(&self, game: &Owned, language: Option<&str>) -> Res<Offer> { self.would_be(game, language) }
    fn install(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed> { self.bring(game, wish, task) }
    fn newest(&self, game: &Owned) -> Res<Option<String>> { Ok(self.element(&library::item(game))?.and_then(|e| files::version(&e))) }
    fn prepare(&self, start: &mut Start, _: &dyn Task) -> Res<()> { self.ready(start) }
    fn cloud(&self) -> Option<&dyn Cloud> { Some(self) }

    fn more(&self, what: &str, args: &Value, _: &dyn Task) -> Res<Value> {
        match what { "free" => self.free(args["country"].as_str().unwrap_or("US")), _ => Err(says("This store does not have that")) }
    }
}
