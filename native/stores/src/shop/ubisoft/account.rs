//! Signing in to Ubisoft on its own page, and staying signed in.

use super::super::{http, says, some, text, Res, Vault, Wrong};
use reqwest::blocking::RequestBuilder;
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};

/// Ubisoft Connect's number at Ubisoft, and the ones its page in the browser goes by.
const APP: &str = "f68a4bb5-608a-4ff2-8123-be8ef797e0a6";
const WEB: (&str, &str) = ("f35adcb5-1911-440c-b1c9-48fdc1701c68", "5b36b900-65d8-47f3-93c8-86bdaa48ab50");
const DONE: &str = "https://connect.ubisoft.com/logged-in.html";
const AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";
/// The page keeps the sign-in for itself; this reads it there.
pub const LOOK: &str = "(function(){try{var o={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(/loginData|rememberMe|lastProfile/i.test(k))o[k]=localStorage.getItem(k);}return JSON.stringify(o);}catch(e){return '';}})()";

pub struct Account { vault: Arc<dyn Vault>, web: String, fresh: Mutex<()> }

pub fn millis() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64) }

/// "2026-12-26T07:31:04.1234567Z" in milliseconds since 1970.
fn when(s: &str) -> Option<u64> {
    let n = |a: usize, b: usize| s.get(a..b)?.parse::<i64>().ok();
    let (y, m, d) = (n(0, 4)?, n(5, 7)?, n(8, 10)?);
    let (yy, mm) = if m > 2 { (y, m - 3) } else { (y - 1, m + 9) };
    let days = 365 * yy + yy.div_euclid(4) - yy.div_euclid(100) + yy.div_euclid(400) + (153 * mm + 2) / 5 + d - 719_469;
    u64::try_from((days * 86_400 + n(11, 13)? * 3600 + n(14, 16)? * 60 + n(17, 19)?) * 1000).ok()
}

/// What the page has kept, wherever it is packed.
fn unpack(v: &Value, out: &mut Vec<(String, String)>) {
    match v {
        Value::Object(o) => for (k, v) in o { match v.as_str() {
            Some(t) if t.starts_with(['{', '[']) => { if let Ok(v) = serde_json::from_str(t) { unpack(&v, out); } }
            Some(t) if !t.is_empty() => out.push((k.clone(), t.into())),
            _ => unpack(v, out),
        } },
        Value::Array(a) => a.iter().for_each(|v| unpack(v, out)),
        _ => {}
    }
}

impl Account {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Account { vault, web: "https://public-ubiservices.ubi.com/".into(), fresh: Default::default() } }
    #[cfg(test)]
    pub fn at(vault: Arc<dyn Vault>, web: String) -> Self { Account { web, ..Account::new(vault) } }
    pub fn read(&self) -> Value { self.vault.read() }
    pub fn name(&self) -> Option<String> { let v = self.read(); some(&v, "remember").or_else(|| some(&v, "ticket"))?; some(&v, "name").or_else(|| Some("Ubisoft".into())) }
    pub fn out(&self) { let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner()); self.vault.write(&json!({})); }
    pub fn page() -> String {
        let after = format!("{DONE}?appId={}&lang=en-US&genomeId={}", WEB.0, WEB.1).replace(':', "%3A").replace('/', "%2F").replace('?', "%3F").replace('=', "%3D").replace('&', "%26");
        format!("https://connect.ubisoft.com/login?appId={}&genomeId={}&lang=en-US&nextUrl={after}", WEB.0, WEB.1)
    }

    fn head(&self, r: RequestBuilder) -> RequestBuilder { r.header("Ubi-AppId", APP).header("Ubi-RequestedPlatformType", "uplay").header("User-Agent", AGENT).header("Content-Type", "application/json") }
    /// A new sign-in in exchange for an old one or for the lasting one.
    fn session(&self, by: &str) -> Res<Value> {
        let ask = |more: Option<&str>| {
            let r = self.head(http::client().post(format!("{}v3/profiles/sessions", self.web))).header("Authorization", by).body("{\"rememberMe\":true}");
            let a = more.map_or(r.try_clone(), |c| r.try_clone().map(|r| r.header("Ubi-Challenge", c))).unwrap_or(r).send().map_err(|e| says(if e.is_timeout() { "The store does not answer" } else { "No connection to the store" }))?;
            let (code, again) = (a.status().as_u16(), a.headers().get("ubi-challenge").and_then(|v| v.to_str().ok()).map(String::from));
            Ok::<_, Wrong>((code, again, a.text().unwrap_or_default()))
        };
        let (mut code, again, mut body) = ask(None)?;
        if let Some(c) = again { (code, _, body) = ask(Some(&c))?; }
        let v: Value = serde_json::from_str(&body).unwrap_or(Value::Null);
        match code { 200..=299 if some(&v, "ticket").is_some() => Ok(v), 401 | 403 => Err(Wrong::SignedOut), 200..=299 => Err(says("That did not work")), c => Err(http::refusal(&http::Refused { code: c, body })) }
    }
    fn keep(&self, s: &Value, old: &Value) -> Value {
        let pick = |new: &str, was: &str| some(s, new).unwrap_or_else(|| text(old, was));
        let v = json!({ "ticket": text(s, "ticket"), "session": text(s, "sessionId"), "until": when(&text(s, "expiration")).unwrap_or_else(|| millis() + 3_600_000), "remember": pick("rememberMeTicket", "remember"), "user": pick("userId", "user"), "name": pick("nameOnPlatform", "name") });
        self.vault.write(&v);
        v
    }

    /// `page`: what [`LOOK`] found.
    pub fn signed(&self, url: &str, page: Option<&str>) -> Res<bool> {
        let (true, Some(page)) = (url.starts_with(DONE), page) else { return Ok(false) };
        let mut found = vec![];
        unpack(&serde_json::from_str(page).unwrap_or(Value::Null), &mut found);
        let get = |k: &str| found.iter().find(|(n, _)| n == k).map(|(_, v)| v.clone());
        let lasting = get("rememberMeTicket");
        let mut s = get("ticket").and_then(|t| self.session(&format!("ubi_v1 t={t}")).ok());
        if s.is_none() { if let Some(r) = &lasting { s = Some(self.session(&format!("rm_v1 t={r}"))?); } }
        let Some(s) = s else { return Ok(false) };
        self.keep(&s, &json!({ "remember": lasting }));
        Ok(true)
    }

    /// A ticket that is good for ten more minutes at least, with the number of the sign-in.
    pub fn ticket(&self) -> Res<(String, String)> {
        let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner());
        let v = self.read();
        let good = |more: u64| some(&v, "ticket").filter(|_| v["until"].as_u64().unwrap_or(0) > millis() + more).map(|t| (t, text(&v, "session")));
        if let Some(t) = good(600_000) { return Ok(t); }
        let lasting = some(&v, "remember").ok_or(Wrong::SignedOut)?;
        match self.session(&format!("rm_v1 t={lasting}")) {
            Ok(s) => { let v = self.keep(&s, &v); Ok((text(&v, "ticket"), text(&v, "session"))) }
            Err(e) => good(0).ok_or(e),
        }
    }

    fn get(&self, path: &str) -> Res<Value> {
        let (t, s) = self.ticket()?;
        http::json(self.head(http::client().get(format!("{}{path}", self.web))).header("Authorization", format!("Ubi_v1 t={t}")).header("Ubi-SessionId", s))
    }
    /// Who plays, as games are told.
    pub fn me(&self) -> Who {
        let (v, me) = (self.read(), self.get("v3/users/me").unwrap_or(Value::Null));
        let or = |k: &str| some(&me, k).unwrap_or_else(|| text(&v, "name"));
        Who { id: text(&v, "user"), name: or("username"), shown: or("nameOnPlatform"), mail: text(&me, "email"), country: some(&me, "country").unwrap_or_else(|| "US".into()) }
    }
    /// The number a game goes by at Ubisoft's servers.
    pub fn app(&self, product: u64) -> Option<String> {
        let v = self.get("v1/profiles/me/global/ubiconnect/entitlement/api/entitlements").ok()?;
        ["items", "entitlements", "products", "games", "results"].iter().find_map(|k| v[*k].as_array())?.iter().find(|e| e["productId"].as_u64() == Some(product)).and_then(|e| some(e, "applicationId"))
    }
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Who { pub id: String, pub name: String, pub shown: String, pub mail: String, pub country: String }

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn times_are_read() {
        assert_eq!(when("1970-01-01T00:00:01.0000000Z"), Some(1000)); assert_eq!(when("2024-02-29T12:00:00Z"), Some(1_709_208_000_000)); assert_eq!(when("2026-12-26T04:35:00.123Z"), Some(1_798_259_700_000)); assert_eq!(when("soon"), None);
    }

    #[derive(Default)]
    struct Kept(Mutex<Value>);
    impl Vault for Kept { fn read(&self) -> Value { self.0.lock().unwrap().clone() } fn write(&self, v: &Value) { *self.0.lock().unwrap() = v.clone(); } }

    #[test]
    fn a_sign_in_lasts() {
        use super::super::super::web::{serve, Answer};
        let asked = Arc::new(Mutex::new(vec![]));
        let seen = asked.clone();
        let at = serve(move |r| {
            let by = r.header("authorization").unwrap_or_default().to_string();
            seen.lock().unwrap().push(format!("{} {} {}", r.path, by, r.header("ubi-challenge").unwrap_or("-")));
            match by.as_str() {
                // Ubisoft wants to be asked twice now and then.
                "ubi_v1 t=PAGE" if r.header("ubi-challenge").is_none() => Answer { code: 412, headers: vec![("Ubi-Challenge".into(), "c1".into())], body: vec![] },
                "ubi_v1 t=PAGE" => Answer::json(json!({ "ticket": "T1", "sessionId": "S1", "expiration": "2001-01-01T00:00:00Z", "userId": "u", "nameOnPlatform": "Player", "rememberMeTicket": "R1" })),
                "rm_v1 t=R1" => Answer::json(json!({ "ticket": "T2", "sessionId": "S2", "expiration": "2101-01-01T00:00:00Z" })),
                "Ubi_v1 t=T2" => Answer::json(json!({ "username": "player", "nameOnPlatform": "Player", "email": "e@x", "country": "DE" })),
                _ => Answer::code(401),
            }
        });
        let me = Account::at(Arc::new(Kept::default()), at);
        assert_eq!((me.name(), me.ticket()), (None, Err(Wrong::SignedOut)));
        assert_eq!(me.signed("https://connect.ubisoft.com/login?x", Some("{}")), Ok(false)); assert_eq!(me.signed(DONE, None), Ok(false));
        assert_eq!(me.signed(&format!("{DONE}?a=1"), Some(r#"{"a":"{\"ticket\":\"PAGE\"}"}"#)), Ok(true));
        assert_eq!(me.name(), Some("Player".into()));
        // The first ticket is over already, so there is a new one, and that one is kept.
        assert_eq!((me.ticket(), me.ticket()), (Ok(("T2".into(), "S2".into())), Ok(("T2".into(), "S2".into()))));
        assert_eq!(me.me(), Who { id: "u".into(), name: "player".into(), shown: "Player".into(), mail: "e@x".into(), country: "DE".into() });
        assert_eq!(asked.lock().unwrap().len(), 4);
        me.out(); assert_eq!(me.name(), None);
    }

    #[test]
    fn the_page_gives_up_its_sign_in() {
        let mut v = vec![];
        unpack(&serde_json::from_str(r#"{"PRODloginData":"{\"ticket\":\"T\",\"profile\":{\"userId\":\"u\"}}","PRODrememberMe":"{\"rememberMeTicket\":\"R\"}","n":3}"#).unwrap(), &mut v);
        v.sort();
        assert_eq!(v, [("rememberMeTicket", "R"), ("ticket", "T"), ("userId", "u")].map(|(a, b)| (a.to_string(), b.to_string())));
        assert!(Account::page().ends_with("nextUrl=https%3A%2F%2Fconnect.ubisoft.com%2Flogged-in.html%3FappId%3Df35adcb5-1911-440c-b1c9-48fdc1701c68%26lang%3Den-US%26genomeId%3D5b36b900-65d8-47f3-93c8-86bdaa48ab50"));
    }
}
