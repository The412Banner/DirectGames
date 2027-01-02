//! Signing in to Rockstar on its own page, and staying signed in.

use super::super::ea::xml::{self, Node};
use super::super::{http, says, some, text, Res, Vault, Wrong};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};

const HOST: &str = "https://signin.rockstargames.com";
/// The launcher's sign-in page wants the launcher around it. So a plain page of the same place is opened, and [`SCRIPT`] puts the form into it.
pub const START: &str = "https://signin.rockstargames.com/robots.txt";
/// Where [`SCRIPT`] goes with the code; nothing is ever loaded from there.
const DONE: &str = "https://signin.rockstargames.com/directgames/";
const LAUNCHER: &str = "https://rgl.rockstargames.com";
const AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";

/// The launcher's side of the talk with the page, after DroidDeck.
const SCRIPT: &str = r#"(function(){
  if (window.__dg || location.href !== @START@) return '';
  window.__dg = true;
  var back = @DONE@, n = 0;
  function later(f, v){ setTimeout(function(){ try { if (f) f(v); } catch (e) {} }, 0); }
  function leave(q){ setTimeout(function(){ location.replace(back + q); }, 50); }
  var known = {
    GetWindowConfig: { serviceInfo: { rosPlatform: 'pc' }, platformInfo: {} },
    GetDeviceId: { fingerprintKvp: @WHO@ },
    GetVersionInfo: { isDebugSdk: false },
    GetProfileList: { profiles: [] },
    GetCommandLineArguments: { arguments: [] }
  };
  window.rgscQueryCancel = function(){};
  window.rgscQuery = function(q){
    q = q || {};
    var p = q.params || {}, own = Object.prototype.hasOwnProperty.call(known, q.method);
    later(q.onSuccess, own ? known[q.method] : {});
    if (q.method === 'CallAuthResult' && p.authCode) leave('?code=' + encodeURIComponent(p.authCode));
    else if ((q.method === 'CallAuthResult' && p.result === 3) || (q.method === 'CallSetWindowState' && p.state === 3)) leave('?left=1');
    else if (q.method === 'CallLaunchExternalBrowser' && p.url) window.open(p.url, '_blank');
    return ++n;
  };
  window.rgscAddSubscription = function(s){
    s = s || {};
    if (s.method === 'OnStartAuth') later(s.onSuccess, { launchPlatform: 0, titleLaunchInfo: { activeTitleName: 'launcher', externalPlatformInfo: {} }, profile: null, errorMessage: null });
    return ++n;
  };
  var form = '/signin/user-form?cid=launcher&lang=' + @LANG@;
  fetch(form, { credentials: 'include' }).then(function(r){ return r.text(); }).then(function(h){
    history.replaceState(null, '', form);
    document.open(); document.write(h); document.close();
    var c = document.createElement('style');
    c.textContent = '[data-ui-name="launcherSettings"]{display:none!important}';
    (document.head || document.documentElement).appendChild(c);
  });
  return '';
})()"#;

pub struct Account { vault: Arc<dyn Vault>, services: String, gateway: String, fresh: Mutex<()>, used: Mutex<Option<String>>, #[cfg(test)] pub kept: Option<PathBuf> }

/// A sign-in at Rockstar's servers: for us, and as the game's own part wants to see it.
#[derive(Debug, Clone, PartialEq)]
pub struct Ticket { pub ticket: String, pub user: String, pub name: String, pub mail: String, pub game: String }

pub fn millis() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64) }

fn part(url: &str, name: &str) -> Option<String> {
    let q = url.split_once('?')?.1.split('#').next()?;
    let v = q.split('&').find_map(|p| p.split_once('=').filter(|(k, _)| *k == name))?.1;
    let (b, mut out, mut i) = (v.as_bytes(), vec![], 0);
    while i < b.len() {
        match (b[i], b.get(i + 1..i + 3).and_then(|h| std::str::from_utf8(h).ok()).and_then(|h| u8::from_str_radix(h, 16).ok())) { (b'%', Some(c)) => { out.push(c); i += 3; } (b'+', _) => { out.push(b' '); i += 1; } (c, _) => { out.push(c); i += 1; } }
    }
    String::from_utf8(out).ok().filter(|v| !v.is_empty())
}

/// Below `n`, the first of that name, however deep.
pub fn first<'a>(n: &'a Node, name: &str) -> Option<&'a Node> { let mut all = vec![]; n.all(name, &mut all); all.first().copied() }
pub fn word(n: &Node, name: &str) -> String { first(n, name).map_or(String::new(), |n| n.text.trim().into()) }

fn write(n: &Node, out: &mut String) {
    let secret = |name: &str| ["scauthtoken", "accesstoken", "refreshtoken", "rememberedmachinetoken", "loginguid", "password"].contains(&name.to_ascii_lowercase().as_str());
    if secret(&n.name) { return; }
    *out += &format!("<{}", n.name);
    for (k, v) in n.attrs.iter().filter(|a| !secret(&a.0)) { *out += &format!(" {k}=\"{}\"", xml::esc(v)); }
    *out += ">";
    if n.nodes.is_empty() { *out += &xml::esc(n.text.trim()); }
    for c in &n.nodes { write(c, out); }
    *out += &format!("</{}>", n.name);
}

/// The answer to a sign-in as the game's part of the Social Club takes it: without what is good for more than playing.
fn for_game(all: &Node) -> String {
    let mut out = String::from("<Response>");
    for f in ["Status", "Ticket", "SessionKey", "SessionTicket", "SecsUntilExpiration", "PlayerAccountId", "PlayerAccountRuid", "Region", "Privileges", "Privs", "Services", "SslServices", "Hosts", "DisabledSecurityFlags", "SessionId", "CloudKey", "PublicIp", "PosixTime", "IsSubAccount"] {
        if let Some(n) = first(all, f) { write(n, &mut out); }
    }
    if let Some(a) = first(all, "RockstarAccount") {
        out += "<RockstarAccount>";
        for f in ["RockstarId", "Nickname", "Email", "Age", "CountryCode", "LanguageCode", "AvatarUrl", "ZipCode", "Ruid"] { if let Some(n) = first(a, f) { write(n, &mut out); } }
        out += "</RockstarAccount>";
    }
    out + "</Response>"
}

/// Why Rockstar said no: "AuthenticationFailed/..." and the like.
fn refused(code: &str) -> Wrong { if code.starts_with("AuthenticationFailed") || code.starts_with("NotAuthenticated") { Wrong::SignedOut } else { says(format!("The store refused ({})", if code.is_empty() { "?" } else { code })) } }

impl Account {
    pub fn new(vault: Arc<dyn Vault>) -> Self {
        Account { vault, services: "https://rgl-prod.ros.rockstargames.com/launcher/11/launcherservices/".into(), gateway: format!("{LAUNCHER}/api/connect/gateway"), fresh: Default::default(), used: Default::default(), #[cfg(test)] kept: None }
    }
    #[cfg(test)]
    pub fn at(vault: Arc<dyn Vault>, web: &str, kept: PathBuf) -> Self { Account { services: format!("{web}services/"), gateway: format!("{web}gateway"), kept: Some(kept), ..Account::new(vault) } }

    fn place(&self) -> PathBuf {
        #[cfg(test)]
        if let Some(k) = &self.kept { return k.clone(); }
        PathBuf::from(super::super::door::files()).join("rockstar.json")
    }
    /// The computer as Rockstar knows it. It stays the same, whoever signs in and as often as they do.
    pub fn who(&self) -> Value {
        let file = self.place();
        if let Some(v) = std::fs::read_to_string(&file).ok().and_then(|t| serde_json::from_str::<Value>(&t).ok()).filter(|v| some(v, "volume_serial").is_some()) { return v; }
        let hex = |b: &[u8]| b.iter().map(|b| format!("{b:02x}")).collect::<String>();
        let v = json!({ "device_name": "DIRECTGAMES", "machine_name": "DIRECTGAMES", "os_version": "10.0.19045", "volume_serial": hex(&rand::random::<[u8; 4]>()), "cpu_info": hex(&rand::random::<[u8; 8]>()) });
        let _ = std::fs::write(&file, v.to_string());
        v
    }
    fn print(&self) -> String { json!({ "fp": self.who() }).to_string() }

    pub fn script(&self) -> String { SCRIPT.replace("@START@", &json!(START).to_string()).replace("@DONE@", &json!(DONE).to_string()).replace("@LANG@", "'en-US'").replace("@WHO@", &self.who().to_string()) }
    pub fn name(&self) -> Option<String> { let v = self.vault.read(); some(&v, "token")?; some(&v, "name").or_else(|| Some("Rockstar".into())) }
    pub fn out(&self) { let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner()); self.vault.write(&json!({})); }

    /// Every address the page goes to comes by here, the one with the code more than once.
    pub fn signed(&self, url: &str) -> Res<bool> {
        if !url.starts_with(DONE) || !DONE.starts_with(HOST) { return Ok(false); }
        let Some(code) = part(url, "code") else { return Err(says("That did not work")) };
        let mut used = self.used.lock().unwrap_or_else(|e| e.into_inner());
        if used.as_deref() == Some(&code) { return Ok(self.name().is_some()); }
        *used = Some(code.clone());
        let r = http::client().get(&self.gateway).query(&[("code", code.as_str()), ("fingerprint", &self.print())])
            .header("User-Agent", AGENT).header("Accept", "application/json").header("X-Requested-With", "XMLHttpRequest").header("Origin", LAUNCHER).header("Referer", format!("{LAUNCHER}/"));
        let v = match http::send(r)? { Ok(a) => serde_json::from_str::<Value>(&a.text().unwrap_or_default()).unwrap_or(Value::Null), Err(r) => return Err(says(format!("The store refused ({})", r.code))) };
        let token = some(&v, "ScAuthToken").ok_or_else(|| says("Rockstar has changed something. This needs a newer version of the app"))?;
        self.vault.write(&json!({ "token": token, "machine": some(&v, "RememberedMachineToken") }));
        // Only a sign-in that opens the door counts.
        if let Err(e) = self.fresh(&self.vault.read()) { self.vault.write(&json!({})); return Err(if e == Wrong::SignedOut { says("That did not work") } else { e }); }
        Ok(true)
    }

    fn post(&self, method: &str, fields: &[(&str, &str)], print: bool) -> Res<Node> {
        let mut r = http::client().post(format!("{}{method}", self.services)).header("User-Agent", AGENT).form(fields);
        if print { r = r.header("SCS-MFAMachineFingerPrint", self.print()); }
        let t = match http::send(r)? { Ok(a) => a.text().map_err(|_| says("The connection broke off"))?, Err(r) => return Err(http::refusal(&r)) };
        let n = xml::read(&t).ok_or_else(|| says("The store gave an answer we do not understand"))?;
        if word(&n, "Status") == "1" { return Ok(n); }
        let e = first(&n, "Error").map(|e| [e.attr("Code"), e.attr("CodeEx")].into_iter().filter(|c| !c.is_empty()).collect::<Vec<_>>().join("/")).unwrap_or_default();
        Err(refused(&e))
    }

    fn fresh(&self, v: &Value) -> Res<Ticket> {
        let token = some(v, "token").ok_or(Wrong::SignedOut)?;
        let n = self.post("auth.asmx/CreateTicketScAuthToken2", &[("ticket", ""), ("platformName", "pcros"), ("scAuthToken", &token), ("rememberedMachineToken", &text(v, "machine"))], true)?;
        let a = first(&n, "RockstarAccount").cloned().unwrap_or_default();
        let or = |k: &str| { let w = word(&a, k); if w.is_empty() { word(&n, k) } else { w } };
        let t = Ticket { ticket: word(&n, "Ticket"), user: or("RockstarId"), name: word(&a, "Nickname"), mail: word(&a, "Email"), game: for_game(&n) };
        if t.ticket.is_empty() { return Err(says("The store gave an answer we do not understand")); }
        let until = millis() + word(&n, "SecsUntilExpiration").parse::<u64>().unwrap_or(3600) * 1000;
        self.vault.write(&json!({ "token": token, "machine": v["machine"], "name": t.name, "user": t.user, "mail": t.mail, "ticket": t.ticket, "game": t.game, "until": until }));
        Ok(t)
    }

    /// One that is good for a quarter of an hour at least.
    pub fn ticket(&self) -> Res<Ticket> {
        let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner());
        let v = self.vault.read();
        if some(&v, "ticket").is_some() && v["until"].as_u64().unwrap_or(0) > millis() + 900_000 {
            return Ok(Ticket { ticket: text(&v, "ticket"), user: text(&v, "user"), name: text(&v, "name"), mail: text(&v, "mail"), game: text(&v, "game") });
        }
        self.fresh(&v)
    }

    /// The answer to a sign-in that is made out for one game.
    pub fn for_title(&self, number: u32, platform: u32) -> Res<String> {
        let a = self.ask("app.asmx/GetTitleAccessToken2", &[("titleId", &number.to_string()), ("platformId", &platform.to_string())])?;
        let pass = word(&a, "Result");
        if pass.is_empty() { return Err(says("The store gave an answer we do not understand")); }
        let n = self.ask("auth.asmx/ExchangeTitleAccessToken", &[("titleAccessToken", &pass), ("payload", "")])?;
        if word(&n, "Ticket").is_empty() { return Err(says("The store gave an answer we do not understand")); }
        Ok(for_game(&n))
    }

    /// The user's lasting sign-in and what says that they have been on this computer before.
    pub fn tokens(&self) -> (String, String) { let v = self.vault.read(); (text(&v, "token"), text(&v, "machine")) }

    /// Asks as the user. A ticket that has gone bad before its time is replaced once.
    pub fn ask(&self, method: &str, fields: &[(&str, &str)]) -> Res<Node> {
        let go = |t: &Ticket| self.post(method, &[&[("ticket", t.ticket.as_str())], fields].concat(), false);
        match go(&self.ticket()?) {
            Err(Wrong::SignedOut) => { let t = { let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner()); self.fresh(&self.vault.read())? }; go(&t) }
            r => r,
        }
    }
}
