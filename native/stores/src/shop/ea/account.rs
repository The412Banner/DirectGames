//! Signing in to EA, and what EA's servers say about the account. As EA's own program does it.

use super::code::{date, fnv, hex, hmac, plain64, sha256};
use super::super::{http, says, some, text, Res, Vault, Wrong};
use reqwest::blocking::{Client, RequestBuilder};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

/// The program EA knows us as. Name, secret and the two keys below are the same in every copy of it.
pub const CLIENT: &str = "JUNO_PC_CLIENT";
const SECRET: &str = "4mRLtYMb6vq9qglomWEaT4ChxsXWcyqbQpuBNfMPOYOiDmYYQmjuaBsF2Zp0RyVeWkfqhE9TuGgAw7te";
const SIGN: [(&str, &str); 2] = [("v1", "ISa3dpGOc8wW7Adn4auACSQmaccrOyR2"), ("v2", "nt5FfJbdPzNcl2pkC3zgjO43Knvscxft")];
const AGENT: &str = "Mozilla/5.0 EA Desktop/13.735.2.6250";
const BACK: &str = "qrc:///html/login_successful.html";
/// What the short-lived pass for a game may do.
pub const PASS: &str = "basic.commerce.cartv2 service.atom dp.client.default signin social_recommendation_user basic.optin.write basic.commerce.cartv2.write basic.billing external.social_information_ups_admin";

/// EA finds its questions by their checksum, so these texts stay byte for byte as EA wrote them.
const PLAYER: (&str, &str) = ("GetUserPlayer", include_str!("GetUserPlayer.gql"));
pub const RIGHTS: (&str, &str) = ("sdkEntitlements", include_str!("sdkEntitlements.gql"));

pub struct Account { vault: Arc<dyn Vault>, /// What stands before a host's name; the tests lead it to their own server.
    pub web: String, /// Of the sign-in that is under way: the device and the proof that it is ours.
    pending: Mutex<(String, String)>, fresh: Mutex<()> }

pub fn millis() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64) }
pub fn enc(s: &str) -> String { s.bytes().map(|b| if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect() }
fn dec(s: &str) -> String {
    let b = s.as_bytes();
    let (mut out, mut i) = (vec![], 0);
    while i < b.len() {
        if b[i] == b'%' { if let Some(x) = s.get(i + 1..i + 3).and_then(|h| u8::from_str_radix(h, 16).ok()) { out.push(x); i += 3; continue; } }
        out.push(if b[i] == b'+' { b' ' } else { b[i] });
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}
pub fn query(all: &[(&str, &str)]) -> String { all.iter().map(|(k, v)| format!("{k}={}", enc(v))).collect::<Vec<_>>().join("&") }

/// A value from the address EA leads its program to, behind '?' or '#'.
pub fn value(address: &str, name: &str) -> Option<String> {
    address.split(['?', '#']).skip(1).flat_map(|p| p.split('&')).filter_map(|p| p.split_once('=')).find(|p| p.0 == name).map(|p| dec(p.1)).filter(|v| !v.is_empty())
}

/// Requests whose answer is the address EA leads on to.
pub fn client() -> &'static Client {
    static C: OnceLock<Client> = OnceLock::new();
    C.get_or_init(|| Client::builder().timeout(Duration::from_secs(30)).connect_timeout(Duration::from_secs(15)).redirect(reqwest::redirect::Policy::none()).build().expect("web client"))
}

/// The time as year, month, day, hour, minute, second and thousandth.
pub fn clock(ms: u64) -> (u32, u32, u32, u64, u64, u64, u64) { let s = ms / 1000; let (y, m, d) = date((s / 86_400) as i64); (y, m, d, s / 3600 % 24, s / 60 % 60, s % 60, ms % 1000) }

fn signature(device: &str, ms: u64, which: usize) -> String {
    let (name, key) = SIGN[which];
    let (y, m, d, h, min, s, t) = clock(ms);
    let device = device.to_uppercase();
    let body = format!("{{\"av\":\"v1\",\"bsn\":\"None\",\"gid\":0,\"hsn\":\"None\",\"mid\":\"{}\",\"msn\":\"{device}\",\"sv\":\"{name}\",\"ts\":\"{y:04}-{m:02}-{d:02} {h:02}:{min:02}:{s:02}:{t:03}\"}}", fnv(format!("DirectGames{device}DirectGames").as_bytes()));
    let body = plain64(body.as_bytes());
    format!("{body}.{}", plain64(&hmac(key.as_bytes(), body.as_bytes())))
}

impl Account {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Account { vault, web: "https://".into(), pending: Default::default(), fresh: Default::default() } }
    pub fn read(&self) -> Value { self.vault.read() }
    pub fn name(&self) -> Option<String> { let v = self.read(); some(&v, "refresh")?; some(&v, "name").or_else(|| Some("EA".into())) }
    pub fn out(&self) { let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner()); self.vault.write(&json!({})); }

    /// The page the user signs in on. EA wants to see the same device every time.
    pub fn page(&self) -> String {
        let (device, proof) = (hex(&rand::random::<[u8; 16]>()), plain64(&rand::random::<[u8; 32]>()));
        let url = self.address(&device, CLIENT, "code", &[("code_challenge_method", "S256"), ("code_challenge", &plain64(&sha256(proof.as_bytes())))]);
        *self.pending.lock().unwrap_or_else(|e| e.into_inner()) = (device, proof);
        url
    }
    fn address(&self, device: &str, client: &str, kind: &str, more: &[(&str, &str)]) -> String {
        let sign = signature(device, millis(), rand::random::<bool>() as usize);
        let nonce = rand::random::<i32>().to_string();
        let mut all = vec![("client_id", client), ("sbiod_enabled", "false"), ("response_type", kind), ("locale", "en_US"), ("pc_sign", &sign), ("nonce", &nonce)];
        all.extend_from_slice(more);
        format!("{}accounts.ea.com/connect/auth?{}", self.web, query(&all))
    }

    /// EA's page leads to a file inside EA's program; its address holds the code.
    pub fn signed(&self, url: &str) -> Res<bool> {
        if !url.to_lowercase().starts_with("qrc:") { return Ok(false); }
        let code = value(url, "code").ok_or_else(|| says("That did not work"))?;
        let (device, proof) = self.pending.lock().unwrap_or_else(|e| e.into_inner()).clone();
        let t = self.ask_token(&[("grant_type", "authorization_code"), ("code", &code), ("code_verifier", &proof), ("redirect_uri", BACK), ("token_format", "JWS")])?;
        let access = text(&t, "access_token");
        let me = self.graph(&access, PLAYER, json!({}))?;
        let (me, player) = (&me["me"], &me["me"]["player"]);
        let shown = text(player, "displayName");
        self.vault.write(&json!({
            "access": access, "refresh": text(&t, "refresh_token"), "until": millis() + t["expires_in"].as_u64().unwrap_or(3600) * 1000,
            "user": text(me, "pd"), "persona": text(player, "psd"), "name": some(player, "uniqueName").unwrap_or(shown), "device": device,
        }));
        Ok(true)
    }
    fn ask_token(&self, fields: &[(&str, &str)]) -> Res<Value> {
        let body = query(&[fields, &[("client_id", CLIENT), ("client_secret", SECRET)]].concat());
        let r = client().post(format!("{}accounts.ea.com/connect/token", self.web)).header("User-Agent", AGENT).header("Content-Type", "application/x-www-form-urlencoded").body(body);
        match http::send(r)? {
            Ok(a) => { let v: Value = serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?; some(&v, "access_token").ok_or_else(|| says("That did not work"))?; Ok(v) }
            Err(r) if r.body.contains("invalid_grant") => Err(Wrong::SignedOut),
            Err(r) => Err(http::refusal(&r)),
        }
    }

    /// A pass that is good for at least five more minutes.
    pub fn token(&self) -> Res<String> {
        let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner());
        let mut v = self.vault.read();
        let refresh = some(&v, "refresh").ok_or(Wrong::SignedOut)?;
        let (access, until) = (text(&v, "access"), v["until"].as_u64().unwrap_or(0));
        if !access.is_empty() && until > millis() + 300_000 { return Ok(access); }
        let t = match self.ask_token(&[("grant_type", "refresh_token"), ("refresh_token", &refresh)]) {
            Err(Wrong::SignedOut) => return Err(Wrong::SignedOut),
            // It may still be good for a moment.
            Err(_) if !access.is_empty() && until > millis() => return Ok(access),
            r => r?,
        };
        v["access"] = t["access_token"].clone();
        v["until"] = json!(millis() + t["expires_in"].as_u64().unwrap_or(3600) * 1000);
        if let Some(r) = some(&t, "refresh_token") { v["refresh"] = json!(r); }
        self.vault.write(&v);
        Ok(text(&v, "access"))
    }

    /// A code or a pass for a game's own part of EA, as EA's program gets it for games.
    pub fn mint(&self, client_id: &str, kind: &str, scopes: &str, more: &[(&str, &str)]) -> Option<String> {
        let access = self.token().ok()?;
        let mut all = vec![("access_token", access.as_str())];
        if !scopes.is_empty() { all.push(("scope", scopes)); }
        all.extend_from_slice(more);
        let a = client().get(self.address(&text(&self.read(), "device"), client_id, kind, &all)).header("User-Agent", AGENT).send().ok()?;
        let to = a.headers().get("location")?.to_str().ok()?.to_string();
        if to.contains("signin.ea.com") { return None; }
        value(&to, if kind == "token" { "access_token" } else { kind })
    }

    pub fn graph(&self, token: &str, (name, text): (&str, &str), variables: Value) -> Res<Value> {
        let url = format!("{}service-aggregation-layer.juno.ea.com/graphql", self.web);
        let head = |r: RequestBuilder| r.header("User-Agent", AGENT).header("Authorization", format!("Bearer {token}")).header("Accept", "application/json");
        let known = json!({ "persistedQuery": { "version": 1, "sha256Hash": hex(&sha256(text.as_bytes())) } });
        let short = head(client().get(format!("{url}?{}", query(&[("extensions", &known.to_string()), ("operationName", name), ("variables", &variables.to_string())]))));
        let read = |r: RequestBuilder| -> Res<Value> { match http::send(r)? { Ok(a) => Ok(serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?), Err(r) => Err(http::refusal(&r)) } };
        let v = match read(short) {
            Err(Wrong::SignedOut) => return Err(Wrong::SignedOut),
            Ok(v) if v.get("errors").is_none() && v["data"].is_object() => v,
            // EA does not know the question by its checksum (any more): ask in full.
            _ => read(head(client().post(url)).header("Content-Type", "application/json").body(json!({ "extensions": known, "variables": variables, "operationName": name, "query": text }).to_string()))?,
        };
        if v.get("errors").is_some() || !v["data"].is_object() { return Err(says("The store gave an answer we do not understand")); }
        Ok(v["data"].clone())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn values_come_out_of_addresses() {
        assert_eq!(value("qrc:///html/login_successful.html?code=QU%2BOX&state=1", "code").unwrap(), "QU+OX");
        assert_eq!(value("qrc:/html/login_successful.html#access_token=tok&token_type=Bearer", "access_token").unwrap(), "tok");
        assert_eq!(value("qrc:/html/x?error=1", "code"), None);
        assert_eq!(query(&[("a", "b c"), ("d", "ä/:")]), "a=b%20c&d=%C3%A4%2F%3A");
    }

    #[test]
    fn the_device_signs() {
        let s = signature("ab12", 0, 0);
        let (body, sign) = s.split_once('.').unwrap();
        assert_eq!(sign, plain64(&hmac(SIGN[0].1.as_bytes(), body.as_bytes())));
        let v: Value = serde_json::from_slice(&crate::base64::decode(&format!("{}{}", body.replace('-', "+").replace('_', "/"), "=".repeat((4 - body.len() % 4) % 4))).unwrap()).unwrap();
        assert_eq!((v["ts"].as_str(), v["msn"].as_str(), v["sv"].as_str()), (Some("1970-01-01 00:00:00:000"), Some("AB12"), Some("v1")));
    }
}
