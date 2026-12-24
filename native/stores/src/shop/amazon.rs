//! Amazon Games. Addresses, formats and the order of steps from Bannerlator, whose Amazon part
//! rests on the work of the GameNative team and of nile (GPL-3.0).

use super::disk::{self, Notes, Pace, Want};
use super::{find, http, inside, says, some, text, Installed, Offer, Owned, Res, Shop, SignIn, Start, Task, Vault, Wish, Wrong};
use crate::proto_wire::Reader;
use crate::store_dl::whole::{self, Entry};
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// The kind of device Amazon's own launcher signs in as.
const DEVICE: &str = "A2UMVHOX7UP4V7";
const BROWSER: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";
const LAUNCHER: &str = "com.amazon.agslauncher.win/3.0.9202.1";
const LOADER: &str = "nile/0.1 Amazon";
const KEY: &str = "d5dc8b8b-86c8-4fc4-ae93-18c0def5314d";
const CODE: &str = "openid.oa2.authorization_code";
/// Where Amazon keeps the libraries its games ask for the licence.
const SDK: &str = "gaming.amazon.com/api/distribution/v2/public/download/channel/87d38116-4cbf-4af0-a371-a5b498975346";
const SERVICES: &str = "Amazon Games Services";

/// A sign-in that is under way.
#[derive(Default)]
struct Pending { serial: String, proof: String, code: String }

pub struct Amazon {
    vault: Arc<dyn Vault>,
    /// What stands before a host's name; the tests lead it to their own server.
    web: String,
    pending: Mutex<Pending>,
    fresh: Mutex<()>,
    sdk_tried: AtomicBool,
}

fn hex(b: &[u8]) -> String { crate::store_dl::gog::to_hex(b) }
fn now() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs()) }
/// Base64 for addresses, without '='.
fn plain64(b: &[u8]) -> String { crate::base64::encode(b).replace('+', "-").replace('/', "_").trim_end_matches('=').into() }
fn client(serial: &str) -> String { hex(format!("{serial}#{DEVICE}").as_bytes()) }

/// Puts a name behind an address and before its signature.
fn below(address: &str, name: &str) -> String { match address.split_once('?') { Some((a, q)) => format!("{a}/{name}?{q}"), None => format!("{address}/{name}") } }

/// Amazon's list of files: a head that says how the rest is packed, then packages with files.
fn read_list(b: &[u8]) -> Option<Vec<Entry>> {
    let head = u32::from_be_bytes(b.get(..4)?.try_into().ok()?) as usize;
    let (head, body) = (b.get(4..4usize.checked_add(head)?)?, b.get(4 + head..)?);
    let mut packing = 1;
    fields(head, |n, v| if let (1, Field::Bytes(b)) = (n, v) { fields(b, |n, v| if let (1, Field::Number(x)) = (n, v) { packing = x; }) });
    let mut out = Vec::new();
    if body.starts_with(&[0xfd, 0x37]) { lzma_rs::xz_decompress(&mut &body[..], &mut out).ok()?; } else if packing == 0 { out = body.to_vec(); } else { lzma_rs::lzma_decompress(&mut &body[..], &mut out).ok()?; }
    let mut files = Vec::new();
    fields(&out, |n, v| if let (1, Field::Bytes(package)) = (n, v) {
        fields(package, |n, v| if let (2, Field::Bytes(file)) = (n, v) {
            let (mut e, mut kind) = (Entry { path: String::new(), url: String::new(), start: None, size: 0, hash: vec![] }, 0);
            fields(file, |n, v| match (n, v) {
                (1, Field::Bytes(b)) => e.path = String::from_utf8_lossy(b).replace('\\', "/"),
                (3, Field::Number(x)) => e.size = x,
                (5, Field::Bytes(b)) => fields(b, |n, v| match (n, v) { (1, Field::Number(x)) => kind = x, (2, Field::Bytes(b)) => e.hash = b.to_vec(), _ => {} }),
                _ => {}
            });
            // Its address is made of the hash; only SHA-256 can be checked.
            e.url = format!("files/{}", hex(&e.hash));
            if kind != 0 { e.hash.clear(); }
            if !e.path.is_empty() { files.push(e); }
        })
    });
    Some(files)
}

enum Field<'a> { Number(u64), Bytes(&'a [u8]) }
fn fields<'a>(b: &'a [u8], mut f: impl FnMut(i32, Field<'a>)) {
    use crate::proto_wire::WireType::*;
    let mut r = Reader::new(b);
    while let Some(t) = r.next_tag() {
        match t.wire_type {
            Varint => match r.varint() { Some(v) => f(t.field_number, Field::Number(v)), None => return },
            LengthDelimited => match r.bytes() { Some(v) => f(t.field_number, Field::Bytes(v)), None => return },
            w => if !r.skip(w) { return },
        }
    }
}

/// fuel.json is written by hand: it may hold comments and a comma too many.
fn loose(t: &str) -> Option<Value> {
    let mut out = String::with_capacity(t.len());
    let mut c = t.trim_start_matches('\u{feff}').chars().peekable();
    let mut inside = false;
    while let Some(x) = c.next() {
        match x {
            '\\' if inside => { out.push(x); out.extend(c.next()); }
            '"' => { inside = !inside; out.push(x); }
            '/' if !inside && c.peek() == Some(&'/') => { while c.next_if(|&n| n != '\n').is_some() {} }
            '/' if !inside && c.peek() == Some(&'*') => { let mut last = ' '; c.next(); for n in c.by_ref() { if last == '*' && n == '/' { break; } last = n; } }
            ']' | '}' if !inside => { let end = out.trim_end().len(); if out[..end].ends_with(',') { out.truncate(end - 1); } out.push(x); }
            _ => out.push(x),
        }
    }
    serde_json::from_str(&out).ok()
}

/// One entitlement as a game; None for extras and empty ones.
fn game(e: &Value) -> Option<Owned> {
    let p = &e["product"];
    let (detail, more) = (&p["productDetail"], &p["productDetail"]["details"]);
    let kind = some(p, "productType").or_else(|| some(p, "type")).or_else(|| some(more, "productType")).unwrap_or_default();
    let parent = ["parentProductId", "baseProductId", "parentId"].iter().any(|k| some(p, k).is_some()) || some(more, "parentProductId").is_some();
    if parent || !(kind.is_empty() || kind.eq_ignore_ascii_case("game")) { return None; }
    let logo = some(more, "logoUrl");
    Some(Owned {
        app: some(p, "id")?, title: some(p, "title")?, cover: some(detail, "iconUrl").or_else(|| logo.clone()), wide: some(more, "backgroundUrl1").or_else(|| some(more, "backgroundUrl2")), logo, steam: None,
        data: json!({ "entitlement": text(e, "id"), "sku": text(p, "sku") }),
    })
}

impl Amazon {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Amazon { vault, web: "https://".into(), pending: Default::default(), fresh: Default::default(), sdk_tried: AtomicBool::new(false) } }

    fn auth(&self, what: &str, body: Value) -> reqwest::blocking::RequestBuilder {
        http::client().post(format!("{}api.amazon.com/auth/{what}", self.web)).header("User-Agent", BROWSER).header("Accept", "application/json").header("Content-Type", "application/json").body(body.to_string())
    }

    fn token(&self) -> Res<String> {
        let _one = self.fresh.lock().unwrap_or_else(|e| e.into_inner());
        let mut v = self.vault.read();
        let refresh = some(&v, "refresh").ok_or(Wrong::SignedOut)?;
        if v["until"].as_u64().unwrap_or(0) > now() + 300 { return Ok(text(&v, "access")); }
        let ask = json!({ "source_token": refresh, "source_token_type": "refresh_token", "requested_token_type": "access_token", "app_name": "AGSLauncher for Windows", "app_version": "1.0.0" });
        let a: Value = match http::send(self.auth("token", ask).header("x-amzn-identity-auth-domain", "api.amazon.com"))? {
            Ok(a) => serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?,
            Err(r) if r.code < 500 && r.code != 429 => return Err(Wrong::SignedOut),
            Err(r) => return Err(http::refusal(&r)),
        };
        let access = some(&a, "access_token").ok_or(Wrong::SignedOut)?;
        v["access"] = json!(access);
        v["until"] = json!(now() + seconds(&a["expires_in"]));
        self.vault.write(&v);
        Ok(access)
    }

    fn ask(&self, place: &str, what: &str, body: Value) -> Res<Value> {
        http::json(http::client().post(format!("{}gaming.amazon.com/api/distribution/{place}", self.web)).header("X-Amz-Target", format!("com.amazon.animusdistributionservice.{what}")).header("x-amzn-token", self.token()?)
            .header("User-Agent", LAUNCHER).header("Content-Type", "application/json").header("Content-Encoding", "amz-1.0").body(body.to_string()))
    }

    /// The version now in the store and where it lies; the address is good for a while.
    fn version(&self, game: &Owned) -> Res<(String, String)> {
        let e = some(&game.data, "entitlement").ok_or_else(|| says("Load the list of your games again"))?;
        let v = self.ask("v2/public", "external.AnimusDistributionService.GetGameDownload", json!({ "entitlementId": e, "Operation": "GetGameDownload" }))?;
        Ok((text(&v, "versionId"), some(&v, "downloadUrl").ok_or_else(|| says("Amazon has no files for this game"))?))
    }

    fn list(&self, address: &str) -> Res<Vec<Entry>> {
        let r = http::client().get(below(address, "manifest.proto")).header("User-Agent", LOADER).header("x-amzn-token", self.token()?);
        let b = http::send(r)?.map_err(|r| http::refusal(&r))?.bytes().map_err(|_| says("The connection broke off"))?;
        read_list(&b).filter(|l| !l.is_empty()).ok_or_else(|| says("The store gave an answer we do not understand"))
    }

    /// Amazon's licence libraries, kept once for all games in `keep`.
    fn sdk(&self, keep: &Path) -> Res<()> {
        let v = http::json(http::client().get(format!("{}{SDK}", self.web)).timeout(Duration::from_secs(15)).header("x-amzn-token", self.token()?).header("User-Agent", LAUNCHER))?;
        let address = text(&v, "downloadUrl");
        let mut all: Vec<Entry> = self.list(&address)?.into_iter().filter(|e| e.path.contains(SERVICES)).filter_map(|mut e| {
            let name = e.path.rsplit('/').next()?.to_string();
            let sub = if name == "FuelSDK_x64.dll" { "Legacy" } else if name.starts_with("AmazonGamesSDK") { "AmazonGamesSDK" } else { return None };
            e.path = format!("{sub}/{name}");
            e.url = below(&address, &e.url);
            Some(e)
        }).collect();
        if all.is_empty() { return Err(says("Amazon has no libraries")); }
        let go = AtomicBool::new(false);
        all = whole::missing(all, keep, &go, &|_| {});
        whole::run(&all, keep, LOADER, &http::certificates(), &go, &|_| {}).map_err(|e| disk::broken(&e).0)?;
        Ok(std::fs::write(keep.join("version"), text(&v, "versionId"))?)
    }
}

fn seconds(v: &Value) -> u64 { v.as_u64().or_else(|| v.as_str().and_then(|s| s.parse().ok())).unwrap_or(3600) }

/// What fuel.json says: program, arguments, folder to start in, installers of others.
fn program(folder: &Path) -> (Option<String>, String, Option<String>, Vec<String>) {
    let Some(v) = find(folder, "fuel.json").and_then(|p| std::fs::read_to_string(p).ok()).and_then(|t| loose(&t)) else { return Default::default() };
    let main = &v["Main"];
    let here = |p: PathBuf| p.strip_prefix(folder).ok().map(|p| p.to_string_lossy().into_owned());
    let known = |k: &str| some(main, k).map(|n| n.trim().to_string()).filter(|n| inside(folder, n).is_ok()).and_then(|n| find(folder, &n));
    let quoted = |a: &str| if a.contains(' ') && !a.contains('"') { format!("\"{a}\"") } else { a.to_string() };
    let arguments = main["Args"].as_array().into_iter().flatten().filter_map(Value::as_str).filter(|a| !a.is_empty()).map(quoted).collect::<Vec<_>>().join(" ");
    let others = v["PostInstall"].as_array().into_iter().flatten().filter_map(|p| Some(some(p, "Command")?.replace('\\', "/").rsplit('/').next()?.to_string())).collect();
    (known("Command").filter(|p| p.is_file()).and_then(here), arguments, known("WorkingSubdirOverride").filter(|p| p.is_dir()).and_then(here), others)
}

/// Copies what is not there yet with the same size.
fn copy(from: &Path, to: &Path) -> std::io::Result<()> {
    std::fs::create_dir_all(to)?;
    for e in std::fs::read_dir(from)?.flatten() {
        let (m, t) = (e.metadata()?, to.join(e.file_name()));
        if m.is_file() && t.metadata().map_or(true, |x| x.len() != m.len()) { std::fs::copy(e.path(), t)?; }
    }
    Ok(())
}

impl Shop for Amazon {
    fn account(&self) -> Option<String> { let v = self.vault.read(); some(&v, "refresh").map(|_| some(&v, "name").unwrap_or_else(|| "Amazon".into())) }

    fn sign_in(&self) -> SignIn {
        let (serial, proof) = (hex(&rand::random::<[u8; 16]>()).to_uppercase(), plain64(&rand::random::<[u8; 32]>()));
        let url = format!("https://www.amazon.com/ap/signin?openid.ns=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0&openid.claimed_id=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0%2Fidentifier_select\
            &openid.identity=http%3A%2F%2Fspecs.openid.net%2Fauth%2F2.0%2Fidentifier_select&openid.mode=checkid_setup&openid.oa2.scope=device_auth_access&openid.ns.oa2=http%3A%2F%2Fwww.amazon.com%2Fap%2Fext%2Foauth%2F2\
            &openid.oa2.response_type=code&openid.oa2.code_challenge_method=S256&openid.oa2.client_id=device%3A{}&language=en_US&marketPlaceId=ATVPDKIKX0DER&openid.return_to=https%3A%2F%2Fwww.amazon.com\
            &openid.pape.max_auth_age=0&openid.ns.pape=http%3A%2F%2Fspecs.openid.net%2Fextensions%2Fpape%2F1.0&openid.assoc_handle=amzn_sonic_games_launcher&pageId=amzn_sonic_games_launcher&openid.oa2.code_challenge={}",
            client(&serial), plain64(&Sha256::digest(&proof)));
        *self.pending.lock().unwrap_or_else(|e| e.into_inner()) = Pending { serial, proof, code: String::new() };
        SignIn::Web { url, agent: Some(BROWSER.into()), reads: false }
    }

    fn signed(&self, url: &str, _: Option<&str>) -> Res<bool> {
        if !url.starts_with("https://www.amazon.") { return Ok(false); }
        let Some(code) = reqwest::Url::parse(url).ok().and_then(|u| u.query_pairs().find(|(k, _)| k == CODE).map(|(_, v)| v.into_owned())) else { return Ok(false) };
        let mut p = self.pending.lock().unwrap_or_else(|e| e.into_inner());
        // The page may report the same address twice, but a code is good for once.
        if p.code == code { return Ok(true); }
        if p.serial.is_empty() { return Err(says("Start the sign-in again")); }
        let ask = json!({
            "auth_data": { "authorization_code": code, "client_domain": "DeviceLegacy", "client_id": client(&p.serial), "code_algorithm": "SHA-256", "code_verifier": p.proof, "use_global_authentication": false },
            "registration_data": { "app_name": "AGSLauncher for Windows", "app_version": "1.0.0", "device_model": "Windows", "device_name": null, "device_serial": p.serial, "device_type": DEVICE, "domain": "Device", "os_version": "10.0.19044.0" },
            "requested_extensions": ["customer_info", "device_info"], "requested_token_type": ["bearer", "mac_dms"], "user_context_map": {},
        });
        let a: Value = match http::send(self.auth("register", ask))? {
            Ok(a) => serde_json::from_str(&a.text().map_err(|_| says("The connection broke off"))?)?,
            Err(r) if r.code < 500 && r.code != 429 => return Err(says("Amazon did not let you in. Try again")),
            Err(r) => return Err(http::refusal(&r)),
        };
        let done = &a["response"]["success"];
        let t = &done["tokens"]["bearer"];
        let (Some(access), Some(refresh)) = (some(t, "access_token"), some(t, "refresh_token")) else { return Err(says("Amazon did not let you in. Try again")) };
        let who = &done["extensions"]["customer_info"];
        self.vault.write(&json!({ "access": access, "refresh": refresh, "until": now() + seconds(&t["expires_in"]), "serial": p.serial, "name": some(who, "given_name").or_else(|| some(who, "name")) }));
        p.code = code;
        Ok(true)
    }

    fn sign_out(&self) {
        let token = some(&self.vault.read(), "access");
        self.vault.write(&Value::Null);
        // Takes this phone off the account's list of devices. Without the net it stays there.
        if let Some(t) = token { let _ = self.auth("deregister", json!({ "requested_extensions": ["device_info", "customer_info"] })).bearer_auth(t).timeout(Duration::from_secs(5)).send(); }
    }

    fn owned(&self) -> Res<Vec<Owned>> {
        self.token()?;
        let device = hex(&Sha256::digest(text(&self.vault.read(), "serial"))).to_uppercase();
        let mut all: Vec<Owned> = Vec::new();
        let mut next = Value::Null;
        loop {
            let v = self.ask("entitlements", "entitlement.AnimusEntitlementsService.GetEntitlements", json!({ "Operation": "GetEntitlements", "clientId": "Sonic", "syncPoint": null, "nextToken": next, "maxResults": 50, "productIdFilter": null, "keyId": KEY, "hardwareHash": device }))?;
            for g in v["entitlements"].as_array().into_iter().flatten().filter_map(game) { if !all.iter().any(|o| o.app == g.app) { all.push(g); } }
            match some(&v, "nextToken") { Some(n) if next != n => next = json!(n), _ => break }
        }
        Ok(all)
    }

    fn offer(&self, game: &Owned, _: Option<&str>) -> Res<Offer> {
        let (version, address) = self.version(game)?;
        let bytes = self.list(&address)?.iter().map(|e| e.size).sum();
        Ok(Offer { version, bytes, download: bytes, ..Default::default() })
    }

    fn install(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed> {
        self.token()?;
        let mut notes = Notes::read(&wish.folder, "AMAZON", &game.app)?;
        task.says(Some("Reading the list of files"));
        let (version, mut address) = self.version(game)?;
        let mut files = self.list(&address)?;
        notes.spell(files.iter_mut().map(|e| &mut e.path));
        // One of each name, the last one counts.
        let mut seen = std::collections::HashSet::new();
        files = files.into_iter().rev().filter(|e| seen.insert(e.path.to_lowercase())).collect();
        files.sort_by(|a, b| b.size.cmp(&a.size).then_with(|| a.path.cmp(&b.path)));
        // What is in a file: its hash is part of its address.
        fn want(e: &Entry) -> Want<'_> { Want { name: &e.path, mark: e.url.strip_prefix("files/").unwrap_or(&e.url), bytes: e.size } }
        for e in &files { inside(&wish.folder, &e.path)?; }

        let check = notes.is(&version, "");
        let mut left: Vec<Entry> = files.iter().filter(|e| check || !notes.same(&want(e))).cloned().collect();
        notes.begin(&left.iter().map(want).collect::<Vec<_>>())?;
        let total: u64 = files.iter().map(|e| e.size).sum();
        let pace = Pace::new(task, total);
        let mut tries = 0;
        loop {
            task.says(Some("Checking files"));
            let done = AtomicU64::new(total - left.iter().map(|e| e.size).sum::<u64>());
            pace.at(done.load(Ordering::Relaxed));
            let before = left.len();
            left = whole::missing(left, &wish.folder, task.stop(), &|n| pace.at(n + done.fetch_add(n, Ordering::Relaxed)));
            task.check()?;
            if tries > 0 && left.len() < before { tries = 1; }
            task.says(None);
            let there = done.load(Ordering::Relaxed);
            let load: Vec<Entry> = left.iter().map(|e| Entry { url: below(&address, &e.url), ..e.clone() }).collect();
            let r = whole::run(&load, &wish.folder, LOADER, &http::certificates(), task.stop(), &|n| pace.at(there + n));
            task.check()?;
            let Err(error) = r else { break };
            let (wrong, code) = disk::broken(&error);
            tries += 1;
            if tries > 3 || (code.is_none() && !error.contains("begun wrong")) { return Err(wrong); }
            // The address has run out; a new one, if it is still the same version.
            let (now, fresh) = self.version(game)?;
            if now != version { return Err(says("There is a new version. Start again")); }
            address = fresh;
        }
        pace.at(total);
        notes.finish(&version, "", &files.iter().map(want).collect::<Vec<_>>())?;

        let (exe, arguments, folder, others) = program(&wish.folder);
        let mut options = Map::new();
        for k in ["entitlement", "sku"] { if let Some(x) = some(&game.data, k) { options.insert(k.into(), json!(x)); } }
        if let Some(f) = folder { options.insert("folder".into(), json!(f)); }
        if !others.is_empty() { options.insert("redist".into(), json!(others.join(","))); }
        Ok(Installed { version, exe, arguments, options })
    }

    fn newest(&self, game: &Owned) -> Res<Option<String>> {
        let v = self.ask("v2/public", "external.AnimusDistributionService.GetLiveVersionIds", json!({ "adgProductIds": [game.app], "Operation": "GetLiveVersionIds" }))?;
        Ok(some(&v["versionIds"], &game.app))
    }

    /// The names under which the game asks for its licence, and the libraries for that.
    fn prepare(&self, start: &mut Start, _: &dyn Task) -> Res<()> {
        let options = Value::Object(start.options.clone());
        let mut set = |k: &str, v: String| start.env.push((k.into(), v));
        set("FUEL_DIR", format!("C:\\ProgramData\\{SERVICES}\\Legacy"));
        set("AMAZON_GAMES_SDK_PATH", format!("C:\\ProgramData\\{SERVICES}\\AmazonGamesSDK"));
        set("AMAZON_GAMES_FUEL_ENTITLEMENT_ID", text(&options, "entitlement"));
        set("AMAZON_GAMES_FUEL_PRODUCT_SKU", text(&options, "sku"));
        set("AMAZON_GAMES_FUEL_DISPLAY_NAME", self.account().unwrap_or_else(|| "Player".into()));
        if start.parts.as_os_str().is_empty() { return Ok(()); }
        // Most games start without them, so nothing here stops a start.
        let keep = start.parts.join("amazon");
        if !keep.join("version").is_file() && !self.sdk_tried.swap(true, Ordering::Relaxed) { let _ = self.sdk(&keep); }
        if keep.join("version").is_file() {
            let to = start.drive_c().join("ProgramData").join(SERVICES);
            for sub in ["Legacy", "AmazonGamesSDK"] { let _ = copy(&keep.join(sub), &to.join(sub)); }
        }
        Ok(())
    }
}

#[cfg(test)]
#[path = "amazon_tests.rs"]
mod tests;
