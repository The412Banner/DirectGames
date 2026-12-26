//! Xbox Cloud Gaming: a game that runs on one of Microsoft's consoles, of which only picture and sound
//! come here. The engine finds the game, gets a console and passes the two sides' offers along; the app
//! (play/StreamActivity.kt) holds the connection itself.
//!
//! From the native player of Even Better Xcloud (The412Banner, GPL-3.0). The requests are as Greenlight
//! and xbox-xcloud-player by unknownskl (MIT) and Better xCloud by redphx (MIT) make them.

use super::super::{http, says, some, text, Res, Task, Wrong};
use super::Xbox;
use serde_json::{json, Value};
use sha2::Digest;
use std::collections::BTreeMap;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

const AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/119.0.0.0 Safari/537.36 Edg/119.0.0.0";
const NOT_HERE: &str = "This game cannot be streamed with this account";
const AFRESH: u64 = 12 * 3600;

/// Google's WebRTC, the part in machine code, straight from its publisher's package: one file out of the
/// middle of it, where it lies unpacked. The app has the rest of the same version (app/build.gradle.kts).
const LIBRARY: Library = Library { folder: "webrtc-125.6422.07", name: "libjingle_peerconnection_so.so", url: "https://repo1.maven.org/maven2/io/github/webrtc-sdk/android/125.6422.07/android-125.6422.07.aar",
    from: 7_495_595, bytes: 11_377_336, sum: "3e3394bc81f84994cea9ceb5814b6dcd09eae3a0ae8516549d47f3bcaa605757" };
struct Library { folder: &'static str, name: &'static str, url: &'static str, from: u64, bytes: u64, sum: &'static str }

/// The right to stream, good for some hours; only kept in memory.
#[derive(Clone)]
pub struct Pass { base: String, token: String, user: Option<String>, until: Instant }
/// A console that is ours. `os`: what we say we are; it decides how large the picture is.
pub struct Console { pass: Pass, path: String, os: String }

fn now() -> u64 { std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs()) }

/// How Better xCloud introduces itself: a browser on a PC, of which only the system changes.
fn device(os: &str) -> String {
    json!({
        "appInfo": { "env": { "clientAppId": "www.xbox.com", "clientAppType": "browser", "clientAppVersion": "21.1.98", "clientSdkVersion": "8.5.3", "httpEnvironment": "prod", "sdkInstallId": "" } },
        "dev": { "hw": { "make": "Microsoft", "model": "unknown", "sdktype": "web" }, "os": { "name": os, "ver": "22631.2715", "platform": "desktop" },
            "displayInfo": { "dimensions": { "widthInPixels": 1920, "heightInPixels": 1080 }, "pixelDensity": { "dpiX": 2, "dpiY": 2 } }, "browser": { "browserName": "chrome", "browserVersion": "119.0" } },
    }).to_string()
}

struct Reply { code: u16, body: String }
impl Reply {
    fn good(&self) -> bool { (200..300).contains(&self.code) }
    fn json(&self) -> Value { serde_json::from_str(&self.body).unwrap_or(Value::Null) }
    fn or_wrong(self) -> Res<Reply> {
        if self.good() { return Ok(self); }
        Err(match self.code { 401 | 403 => says(NOT_HERE), 429 | 500..=599 => says("Xbox does not answer right now"), c => says(format!("Xbox refused ({c})")) })
    }
}

fn ask(pass: &Pass, os: &str, method: &str, path: &str, body: Option<Value>) -> Res<Reply> {
    let c = http::client();
    let url = format!("{}{path}", pass.base);
    let mut r = match method { "POST" => c.post(url), "DELETE" => c.delete(url), _ => c.get(url) }.timeout(Duration::from_secs(30))
        .header("Authorization", format!("Bearer {}", pass.token)).header("Accept", "application/json").header("Content-Type", "application/json")
        .header("X-Gssv-Client", "XboxComBrowser").header("X-MS-Device-Info", device(os)).header("User-Agent", AGENT);
    if let Some(b) = body { r = r.body(b.to_string()); }
    Ok(match http::send(r)? {
        Ok(a) => Reply { code: a.status().as_u16(), body: a.text().map_err(|_| says("The connection broke off"))? },
        Err(r) => Reply { code: r.code, body: r.body },
    })
}

/// "Forza Horizon 5 Standard Edition" as Microsoft names it for streaming: FORZAHORIZON5.
fn plain(name: &str) -> String {
    let mut k: String = name.to_uppercase().chars().filter(char::is_ascii_alphanumeric).collect();
    for _ in 0..3 {
        for end in ["GAMEPREVIEW", "FORWINDOWS10", "FORWINDOWS", "XBOXSERIESXS", "XBOXONE", "PC", "GAMEOFTHEYEAREDITION", "GOTYEDITION", "STANDARDEDITION", "DELUXEEDITION", "PREMIUMEDITION", "ULTIMATEEDITION", "GOLDEDITION", "COMPLETEEDITION", "DEFINITIVEEDITION", "ENHANCEDEDITION", "ANNIVERSARYEDITION", "EDITION"] {
            if k.len() > end.len() && k.ends_with(end) { k.truncate(k.len() - end.len()); }
        }
    }
    k
}

impl Xbox {
    fn pass(&self) -> Res<Pass> {
        let mut kept = self.pass.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(p) = kept.as_ref().filter(|p| p.until > Instant::now()) { return Ok(p.clone()); }
        let v = self.account_backend()?.ask(&["cloud-token"], Duration::from_secs(60)).map_err(|e| match e { Wrong::Says(_) => says(NOT_HERE), e => e })?;
        let regions = v["regions"].as_array().cloned().unwrap_or_default();
        let base = regions.iter().find(|r| r["isDefault"] == true).or(regions.first()).map(|r| text(r, "baseUri")).filter(|b| b.starts_with("http")).ok_or_else(|| says(NOT_HERE))?;
        let life = v["durationInSeconds"].as_u64().unwrap_or(0).clamp(0, 24 * 3600).saturating_sub(300);
        let p = Pass { base: base.trim_end_matches('/').into(), token: some(&v, "gsToken").ok_or_else(|| says(NOT_HERE))?, user: some(&v, "userToken"), until: Instant::now() + Duration::from_secs(life) };
        *kept = Some(p.clone());
        Ok(p)
    }

    fn list_file(&self) -> PathBuf { self.home.join("stream.json") }
    /// What Microsoft streams to this account: the store's number of a game with its name for streaming.
    /// `right`: only what the account may play, which is what the app offers. Asked twice a day.
    fn titles(&self, right: bool, only_known: bool) -> Res<BTreeMap<String, String>> {
        let read = |v: &Value| -> BTreeMap<String, String> { v[if right { "right" } else { "all" }].as_object().into_iter().flatten().filter_map(|(k, v)| Some((k.clone(), v.as_str()?.to_string()))).collect() };
        let who = text(&self.slots.vault.read(), "user");
        let kept: Value = std::fs::read(self.list_file()).ok().and_then(|b| serde_json::from_slice(&b).ok()).filter(|v: &Value| v["who"] == sum(&who)).unwrap_or(Value::Null);
        if only_known || kept["at"].as_u64().is_some_and(|t| now().saturating_sub(t) < AFRESH) { return Ok(read(&kept)); }
        let answer = self.pass().and_then(|p| ask(&p, "windows", "GET", "/v2/titles", None)?.or_wrong());
        // Yesterday's list is better than none.
        let answer = match answer { Err(_) if kept.is_object() => return Ok(read(&kept)), a => a?.json() };
        let (mut all, mut mine) = (serde_json::Map::new(), serde_json::Map::new());
        for t in answer["results"].as_array().into_iter().flatten() {
            let (id, d) = (text(t, "titleId"), &t["details"]);
            let product = text(d, "productId").to_uppercase();
            if !super::catalog::is_id(&product) || id.is_empty() || id.len() > 64 { continue; }
            if d["hasEntitlement"] == true || d["isFreeInStore"] == true { mine.entry(product.clone()).or_insert_with(|| json!(id)); }
            all.entry(product).or_insert_with(|| json!(id));
        }
        let v = json!({ "at": now(), "who": sum(&who), "all": all, "right": mine });
        let next = self.list_file().with_extension("new");
        std::fs::create_dir_all(&self.home)?;
        std::fs::write(&next, v.to_string())?;
        std::fs::rename(next, self.list_file())?;
        Ok(read(&v))
    }

    /// The name for streaming of one game. The list lacks some that can be streamed; Microsoft's look-up has them.
    fn title(&self, product: &str, name: &str) -> Res<String> {
        let product = product.to_uppercase();
        let all = self.titles(false, false)?;
        if let Some(t) = all.get(&product) { return Ok(t.clone()); }
        let r = ask(&self.pass()?, "windows", "POST", "/v2/titles", Some(json!({ "alternateIds": [product], "alternateIdType": "productId" })))?;
        if let Some(t) = r.json()["results"][0]["titleId"].as_str().filter(|t| r.good() && !t.is_empty() && t.len() <= 64) { return Ok(t.into()); }
        let key = plain(name);
        let mut same: Vec<&String> = all.values().filter(|t| key.len() >= 4 && t.to_uppercase() == key).collect();
        same.dedup();
        match same[..] { [one] => Ok(one.clone()), _ => Err(says(NOT_HERE)) }
    }

    /// Gets a console with the game on it; that can take a minute, or longer when many wait.
    fn start_stream(&self, args: &Value, task: &dyn Task) -> Res<Value> {
        self.stop_stream();
        let title = self.title(&text(args, "app"), &text(args, "title"))?;
        let pass = self.pass()?;
        task.says(Some("Looking for a free console…"));
        let play = |os: &str| ask(&pass, os, "POST", "/v5/sessions/cloud/play", Some(json!({
            "clientSessionId": "", "titleId": title, "systemUpdateGroup": "", "serverId": "", "fallbackRegionNames": [],
            "settings": { "nanoVersion": "V3;WebrtcTransport.dll", "enableOptionalDataCollection": false, "enableTextToSpeech": false, "highContrast": 0, "locale": text(args, "language"), "useIceConnection": false, "timezoneOffsetMinutes": args["minutes"].as_i64().unwrap_or(0), "sdkType": "web", "osName": os },
        })));
        // Windows gets the largest picture. Some games are not streamed to it, but to televisions or phones.
        let (mut os, mut r) = ("windows", play("windows")?);
        for other in ["tizen", "android"] { if r.code == 400 && r.body.contains("DeviceTypeNotAllowed") { (os, r) = (other, play(other)?); } }
        if r.code == 400 && r.body.contains("DeviceTypeNotAllowed") { return Err(says("Microsoft streams this game to consoles only")); }
        let path = r.or_wrong()?.json()["sessionPath"].as_str().map(|p| p.trim_matches('/').to_string()).filter(|p| !p.is_empty()).ok_or_else(|| says("Xbox gave an answer we do not understand"))?;
        *self.stream.lock().unwrap_or_else(|e| e.into_inner()) = Some(Console { pass, path, os: os.into() });
        let ready = self.wait_for_console(&title, task);
        if ready.is_err() { self.stop_stream(); }
        ready.map(|_| json!({ "os": os }))
    }

    fn wait_for_console(&self, title: &str, task: &dyn Task) -> Res<()> {
        let (mut known, began, mut queue) = (false, Instant::now(), None);
        loop {
            task.check()?;
            if began.elapsed() > Duration::from_secs(45 * 60) { return Err(says("Xbox does not answer right now")); }
            let v = self.console("GET", "state", None)?.or_wrong()?.json();
            match v["state"].as_str().unwrap_or_default() {
                "Provisioned" => { task.says(None); return Ok(()); }
                "Failed" => return Err(says("The console could not start the game")),
                "ReadyToConnect" if !known => {
                    known = true;
                    let user = self.pass()?.user.ok_or_else(|| says(NOT_HERE))?;
                    self.console("POST", "connect", Some(json!({ "userToken": user })))?.or_wrong()?;
                }
                "WaitingForResources" => {
                    let left = *queue.get_or_insert_with(|| self.pass().and_then(|p| ask(&p, "windows", "GET", &format!("/v1/waittime/{title}"), None)).ok().filter(Reply::good).and_then(|r| r.json()["estimatedTotalWaitTimeInSeconds"].as_u64()));
                    task.says(Some(&match left.map(|l| l.saturating_sub(began.elapsed().as_secs()).div_ceil(60)) { Some(m) if m > 0 => format!("In the queue, about {m} min"), _ => "In the queue…".into() }));
                }
                _ => task.says(Some("The console starts the game…")),
            }
            std::thread::sleep(if cfg!(test) { Duration::from_millis(5) } else { Duration::from_secs(1) });
        }
    }

    fn console(&self, method: &str, what: &str, body: Option<Value>) -> Res<Reply> {
        let (pass, path, os) = self.stream.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|c| (c.pass.clone(), c.path.clone(), c.os.clone())).ok_or(Wrong::Stopped)?;
        ask(&pass, &os, method, &if what.is_empty() { format!("/{path}") } else { format!("/{path}/{what}") }, body)
    }

    /// Hands something to the console and waits for what it says to that.
    fn exchange(&self, what: &str, body: Value, task: &dyn Task) -> Res<Value> {
        self.console("POST", what, Some(body))?.or_wrong()?;
        for _ in 0..60 {
            task.check()?;
            let r = self.console("GET", what, None)?;
            if r.code != 204 { return serde_json::from_str(r.or_wrong()?.json()["exchangeResponse"].as_str().unwrap_or_default()).map_err(|_| says("Xbox gave an answer we do not understand")); }
            std::thread::sleep(Duration::from_millis(if cfg!(test) { 5 } else { 500 }));
        }
        Err(says("The console does not answer"))
    }

    pub(super) fn stop_stream(&self) {
        if self.stream.lock().unwrap_or_else(|e| e.into_inner()).is_some() { let _ = self.console("DELETE", "", None); }
        *self.stream.lock().unwrap_or_else(|e| e.into_inner()) = None;
    }
    pub(super) fn forget_stream(&self) { self.stop_stream(); *self.pass.lock().unwrap_or_else(|e| e.into_inner()) = None; let _ = std::fs::remove_file(self.list_file()); }

    /// "stream_list": which games of the store can be streamed (`known`: without asking Microsoft).
    /// "stream_library": the part of WebRTC that is loaded when it is first needed. "stream_start", then
    /// "stream_offer" and "stream_paths" for the connection, "stream_alive" twice a minute, "stream_stop".
    pub(super) fn stream(&self, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
        Ok(match what {
            "stream_list" => self.titles(true, args["known"] == true)?.into_keys().collect(),
            "stream_library" => { self.parts_at(Path::new(args["parts"].as_str().unwrap_or_default())); let to = self.parts.lock().unwrap_or_else(|e| e.into_inner()).clone(); json!(library(&LIBRARY, &to, task)?) }
            "stream_start" => self.start_stream(args, task)?,
            "stream_offer" => {
                let v = |a: u32, b: u32| json!({ "minVersion": a, "maxVersion": b });
                let a = self.exchange("sdp", json!({ "messageType": "offer", "sdp": text(args, "sdp"), "requestId": "1", "configuration": {
                    "chatConfiguration": { "bytesPerSample": 2, "expectedClipDurationMs": 20, "format": { "codec": "opus", "container": "webm" }, "numChannels": 1, "sampleFrequencyHz": 24000 },
                    "chat": v(1, 1), "control": v(1, 3), "input": v(1, 9), "message": v(1, 1), "reliableinput": v(9, 9), "unreliableinput": v(9, 9) } }), task)?;
                if a["status"].as_str().is_some_and(|s| s != "success") { return Err(says("The console refused the connection")); }
                json!(some(&a, "sdp").ok_or_else(|| says("Xbox gave an answer we do not understand"))?)
            }
            "stream_paths" => {
                // Each one is a text of its own.
                let ours: Vec<Value> = args["paths"].as_array().into_iter().flatten().map(|p| json!(p.to_string())).collect();
                self.exchange("ice", json!({ "candidates": ours }), task)?.as_array().into_iter().flatten().flat_map(paths).collect()
            }
            "stream_alive" => { self.console("POST", "keepalive", Some(json!({})))?; Value::Null }
            "stream_stop" => { self.stop_stream(); Value::Null }
            _ => return Err(says("This store does not have that")),
        })
    }
}

fn sum(t: &str) -> String { sha2::Sha256::digest(t).iter().take(8).map(|b| format!("{b:02x}")).collect() }

/// One way to the console, and before it the plain address that hides in an address of Teredo.
fn paths(c: &Value) -> Vec<Value> {
    let line = text(c, "candidate").trim_start_matches("a=").to_string();
    if line.is_empty() || line == "end-of-candidates" { return vec![]; }
    let (mid, index) = (text(c, "sdpMid"), c["sdpMLineIndex"].as_u64().or_else(|| c["sdpMLineIndex"].as_str()?.parse().ok()).unwrap_or(0));
    let one = |l: String| json!({ "line": l, "mid": if mid.is_empty() { "0" } else { &mid }, "index": index });
    let mut out = vec![];
    if let Some(ip) = line.split(' ').nth(4).filter(|a| a.starts_with("2001:")).and_then(|a| a.parse::<std::net::Ipv6Addr>().ok()).map(|a| a.segments()).filter(|s| s[1] == 0) {
        let (host, port) = (!((ip[6] as u32) << 16 | ip[7] as u32), !ip[5]);
        let host = std::net::Ipv4Addr::from(host);
        for (n, p) in [(10, 9002), (11, port)] { out.push(one(format!("candidate:{n} 1 UDP 1 {host} {p} typ host "))); }
    }
    out.push(one(line));
    out
}

fn library(l: &Library, parts: &Path, task: &dyn Task) -> Res<PathBuf> {
    let to = parts.join(l.folder).join(l.name);
    if to.metadata().is_ok_and(|m| m.len() == l.bytes) { return Ok(to); }
    task.says(Some("Xbox"));
    std::fs::create_dir_all(parts.join(l.folder))?;
    let next = to.with_extension("new");
    let done = (|| {
        let r = http::send(http::client().get(l.url).timeout(Duration::from_secs(1800)).header("Range", format!("bytes={}-{}", l.from, l.from + l.bytes - 1)))?.map_err(|r| http::refusal(&r))?;
        if r.status().as_u16() != 206 { return Err(says("The download is damaged. Try again")); }
        let (mut from, mut file, mut hash, mut got, mut b) = (r.take(l.bytes), std::fs::File::create(&next)?, sha2::Sha256::new(), 0u64, vec![0u8; 1 << 16]);
        loop {
            task.check()?;
            let n = from.read(&mut b).map_err(|_| says("The connection broke off"))?;
            if n == 0 { break; }
            file.write_all(&b[..n])?;
            hash.update(&b[..n]);
            got += n as u64;
            task.at(got, l.bytes);
        }
        if hash.finalize().iter().map(|b| format!("{b:02x}")).collect::<String>() != l.sum { return Err(says("The download is damaged. Try again")); }
        Ok(std::fs::rename(&next, &to)?)
    })();
    let _ = std::fs::remove_file(&next);
    task.says(None);
    done.map(|_| to)
}

#[cfg(test)]
#[path = "stream_tests.rs"]
mod tests;
