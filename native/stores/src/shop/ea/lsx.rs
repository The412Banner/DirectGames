//! What an EA game asks EA's program for while it runs: XML over a local connection, sealed after a
//! short greeting. We answer in its place, for the one game that was just started.

use super::account::clock;
use super::code::{challenge, hex, open, seal, seed, session_key, unhex};
use super::xml::{esc, read, Node};
use std::io::{ErrorKind, Read, Write};
use std::net::{Shutdown, TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub const PORT: u16 = 3216;
const TONGUES: &str = "ar_SA,de_DE,en_US,es_ES,es_MX,fr_FR,it_IT,ja_JP,ko_KR,pl_PL,pt_BR,ru_RU,zh_CN,zh_TW";
/// EA's parts and what each is asked for.
const PARTS: [(&str, &str); 5] = [
    ("EbisuSDK", "SDK PROFILE RECENTPLAYER IGO MISC UTILITY IGO_EVENT LOGIN_EVENT PROFILE_EVENT DOWNLOAD_EVENT PERMISSION RESOURCES BLOCKED_USERS BLOCKED_USER_EVENT GET_USERID ONLINE_STATUS_EVENT ACHIEVEMENT ACHIEVEMENT_EVENT BROADCAST_EVENT CONTENT"),
    ("XMPP", "PRESENCE FRIENDS XMPP CHAT INVITE_EVENT PRESENCE_EVENT FRIENDS_EVENT CHAT_EVENT"), ("Commerce", "COMMERCE COMMERCE_EVENT"), ("EALS", "LOGIN EALS_EVENTS"), ("PI", "PROGRESSIVE_INSTALLATION PROGRESSIVE_INSTALLATION_EVENT"),
];

/// The player, and what only EA can say.
pub trait Who: Send + Sync {
    /// Name, account and persona.
    fn me(&self) -> (String, String, String);
    fn code(&self, client: &str, scope: &str) -> Option<String>;
    fn pass(&self) -> Option<String>;
    fn licence(&self, ticket: &str, engine: &str) -> Option<String>;
    fn rights(&self, group: &str) -> Vec<serde_json::Value>;
}

pub struct Served { pub title: String, pub version: String, pub locale: String, /// Contents and offers: a game that names one of them is the right one.
    pub ids: Vec<String> }

struct Inner { game: Served, who: Box<dyn Who>, log: Box<dyn Fn(&str) + Send + Sync>, over: AtomicBool, held: AtomicBool, open: AtomicUsize, streams: Mutex<Vec<TcpStream>> }
pub struct Server { inner: Arc<Inner>, port: u16 }

impl Server {
    pub fn start(port: u16, game: Served, who: Box<dyn Who>, log: Box<dyn Fn(&str) + Send + Sync>) -> std::io::Result<Server> {
        let door = listen(port)?;
        let port = door.local_addr()?.port();
        let inner = Arc::new(Inner { game, who, log, over: Default::default(), held: Default::default(), open: Default::default(), streams: Default::default() });
        let i = inner.clone();
        std::thread::Builder::new().name("ea".into()).spawn(move || for s in door.incoming() {
            if i.over.load(Ordering::SeqCst) { return; }
            let Ok(s) = s else { std::thread::sleep(Duration::from_millis(50)); continue };
            // Everything of the game runs under this app's number; another app has no business here.
            let owner = s.peer_addr().ok().and_then(|p| owner(p.port(), port));
            if owner.is_some_and(|o| o != unsafe { libc::getuid() }) { (i.log)("another app was turned away"); continue; }
            if i.open.fetch_add(1, Ordering::SeqCst) >= 8 { i.open.fetch_sub(1, Ordering::SeqCst); continue; }
            if let (Ok(c), Ok(mut all)) = (s.try_clone(), i.streams.lock()) { all.push(c); }
            let i = i.clone();
            let _ = std::thread::Builder::new().name("ea game".into()).spawn(move || { let mut t = Talk { i: &i, key: None, trusted: false }; let why = t.run(s); if t.trusted { i.held.store(false, Ordering::SeqCst); } (i.log)(&format!("the game has gone ({why})")); i.open.fetch_sub(1, Ordering::SeqCst); });
        })?;
        Ok(Server { inner, port })
    }
}
impl Drop for Server {
    fn drop(&mut self) {
        self.inner.over.store(true, Ordering::SeqCst);
        if let Ok(all) = self.inner.streams.lock() { for s in all.iter() { let _ = s.shutdown(Shutdown::Both); } }
        // Wakes the door so that it sees.
        let _ = TcpStream::connect_timeout(&([127, 0, 0, 1], self.port).into(), Duration::from_secs(1));
    }
}

/// The last game's connection may not have faded yet.
fn listen(port: u16) -> std::io::Result<TcpListener> {
    let until = Instant::now() + Duration::from_secs(3);
    loop { match TcpListener::bind(("127.0.0.1", port)) { Err(e) if e.kind() == ErrorKind::AddrInUse && Instant::now() < until => std::thread::sleep(Duration::from_millis(100)), r => return r } }
}

/// Whose connection it is; many phones do not tell.
fn owner(theirs: u16, ours: u16) -> Option<u32> {
    let port = |a: &str| a.rsplit(':').next().and_then(|p| u16::from_str_radix(p, 16).ok());
    ["/proc/net/tcp6", "/proc/net/tcp"].iter().filter_map(|f| std::fs::read_to_string(f).ok()).find_map(|t| t.lines().skip(1).find_map(|l| { let f: Vec<&str> = l.split_whitespace().collect(); (port(f.get(1)?)? == theirs && port(f.get(2)?)? == ours).then(|| f.get(7)?.parse().ok()).flatten() }))
}

struct Talk<'a> { i: &'a Inner, key: Option<[u8; 16]>, trusted: bool }

fn tag(name: &str, attrs: &[(&str, &str)], body: Option<&str>) -> String {
    let a: String = attrs.iter().map(|(k, v)| format!(" {k}=\"{}\"", esc(v))).collect();
    match body { Some(b) => format!("<{name}{a}>{b}</{name}>"), None => format!("<{name}{a}/>") }
}

impl Talk<'_> {
    fn send(&self, s: &mut TcpStream, text: &str) -> std::io::Result<()> { let mut b = match &self.key { Some(k) => hex(&seal(text.as_bytes(), k)).into_bytes(), None => text.as_bytes().to_vec() }; b.push(0); s.write_all(&b) }

    fn run(&mut self, mut s: TcpStream) -> String {
        let _ = s.set_nodelay(true);
        (self.i.log)("the game is here");
        let began = Instant::now();
        if self.send(&mut s, "<LSX><Event sender=\"EALS\"><Challenge build=\"release\" key=\"cacf897a20b6d612ad0c05e011df52bb\" version=\"10,5,30,15625\"/></Event></LSX>").is_err() { return "closed".into(); }
        let (mut pending, mut chunk, mut told) = (Vec::<u8>::new(), vec![0u8; 16 << 10], Vec::<String>::new());
        loop {
            // Who does not greet within a quarter of a minute is no game.
            let left = if self.key.is_none() { match Duration::from_secs(15).checked_sub(began.elapsed()) { Some(l) if !l.is_zero() => Some(l), _ => return "no greeting".into() } } else if self.trusted { None } else { Some(Duration::from_secs(600)) };
            let _ = s.set_read_timeout(left);
            let n = match s.read(&mut chunk) { Ok(0) => return "closed by the game".into(), Ok(n) => n, Err(e) if e.kind() == ErrorKind::Interrupted => continue, Err(e) => return e.kind().to_string() };
            pending.extend(&chunk[..n]);
            if pending.len() > 4 << 20 { return "too much at once".into(); }
            for text in self.take(&mut pending) {
                let Some(m) = read(&text).and_then(|x| x.child("Request").cloned()) else { continue };
                let Some(what) = m.nodes.first() else { continue };
                if !told.contains(&what.name) { (self.i.log)(&format!("asks {}", what.name)); told.push(what.name.clone()); }
                let mut key = None;
                if let Some(a) = self.answer(what, &mut key) {
                    if self.send(&mut s, &format!("<LSX>{}</LSX>", tag("Response", &[("sender", m.attr("recipient")), ("id", m.attr("id"))], Some(&a)))).is_err() { return "closed".into(); }
                }
                if key.is_some() { self.key = key; }
            }
        }
    }

    /// Whole messages of what has come so far. They end with a zero; one without counts once it is complete.
    fn take(&self, pending: &mut Vec<u8>) -> Vec<String> {
        let plain = |b: &[u8]| -> Option<String> {
            let t = String::from_utf8_lossy(b).trim().to_string();
            if t.is_empty() { None } else if t.starts_with('<') { Some(t) } else { String::from_utf8(open(&unhex(&t), self.key.as_ref()?)?).ok() }
        };
        let mut out = vec![];
        while let Some(i) = pending.iter().position(|&b| b == 0) { out.extend(plain(&pending[..i])); pending.drain(..=i); }
        if let Some(t) = plain(pending).filter(|t| t.contains("</LSX>")) { out.push(t); pending.clear(); }
        // Two may have come in one piece.
        out.iter().flat_map(|t| t.split_inclusive("</LSX>").filter(|p| p.contains("<LSX>")).map(|p| p[p.find("<LSX>").unwrap()..].to_string()).collect::<Vec<_>>()).collect()
    }

    fn answer(&mut self, m: &Node, key: &mut Option<[u8; 16]>) -> Option<String> {
        let (g, who) = (&self.i.game, &self.i.who);
        let (name, user, persona) = if self.trusted { who.me() } else { Default::default() };
        let one = |n: &str, k: &str, v: &str| Some(tag(n, &[(k, v)], None));
        Some(match m.name.as_str() {
            "ChallengeResponse" => {
                let a = challenge(m.attr("key"));
                let content = m.of("ContentId");
                let right = !content.is_empty() && g.ids.iter().any(|i| i == content);
                // One connection at a time speaks for the account.
                if right && !self.trusted { self.trusted = !self.i.held.swap(true, Ordering::SeqCst); }
                (self.i.log)(&format!("greeting {}, content {content}: {}", m.attr("version"), if self.trusted { "the game that was started" } else if right { "a second connection" } else { "not the game that was started" }));
                *key = Some(session_key(seed(m.attr("version"), &a)));
                tag("ChallengeAccepted", &[("response", &a)], None)
            }
            "GetConfig" => tag("GetConfigResponse", &[], Some(&PARTS.iter().flat_map(|(n, all)| all.split(' ').map(move |f| tag("Service", &[("Name", n), ("Facility", f)], None))).collect::<String>())),
            "GetProfile" => tag("GetProfileResponse", &[("Persona", &name), ("SubscriberLevel", "0"), ("CommerceCurrency", "USD"), ("IsTrialSubscriber", "false"), ("Country", "US"), ("UserId", &user), ("GeoCountry", "US"), ("AvatarId", ""), ("IsSubscriber", "false"), ("IsSteamSubscriber", "false"), ("PersonaId", &persona), ("IsUnderAge", "false"), ("UserIndex", "0")], None),
            "GetSetting" => return one("GetSettingResponse", "Setting", match m.attr("SettingId") { "ENVIRONMENT" => "production", "LANGUAGE" => &g.locale, _ => "false" }),
            "GetSettings" => tag("GetSettingsResponse", &[("IsIGOAvailable", "false"), ("IsIGOEnabled", "false"), ("IsTelemetryEnabled", "false"), ("IsManualOffline", "false")], None),
            "GetGameInfo" => return one("GetGameInfoResponse", "GameInfo", match m.attr("GameInfoId") { "FREETRIAL" => "false", "LANGUAGES" => TONGUES, "INSTALLED_LANGUAGE" => &g.locale, "INSTALLED_VERSION" | "AVAILABLE_VERSION" => &g.version, _ => "" }),
            "GetAllGameInfo" => {
                let (y, mo, d, h, mi, s, _) = clock(super::account::millis());
                let (now, v) = (format!("{y:04}-{mo:02}-{d:02}T{h:02}:{mi:02}:{s:02}"), if g.version.is_empty() { "0" } else { &g.version });
                tag("GetAllGameInfoResponse", &[("FullGamePurchased", "true"), ("FullGameReleased", "true"), ("InstalledVersion", v), ("MaxGroupSize", "16"), ("Languages", TONGUES), ("Expiration", "0000-00-00T00:00:00"), ("UpToDate", "true"), ("HasExpiration", "false"), ("EntitlementSource", "EA"),
                    ("AvailableVersion", v), ("DisplayName", &g.title), ("FreeTrial", "false"), ("InstalledLanguage", &g.locale), ("FullGameReleaseDate", "2000-01-01T00:00:00"), ("SystemTime", &now)], None)
            }
            "GetInternetConnectedState" => return one("InternetConnectedState", "connected", "1"),
            "IsProgressiveInstallationAvailable" => tag("IsProgressiveInstallationAvailableResponse", &[("ItemId", m.attr("ItemId")), ("Available", "false")], None),
            "AreChunksInstalled" => tag("AreChunksInstalledResponse", &[("ItemId", m.attr("ItemId")), ("Installed", "true")], Some(&m.nodes.iter().map(|n| tag(&n.name, &[], Some(&esc(n.text.trim())))).collect::<String>())),
            "GetAuthCode" => return one("AuthCode", "value", &self.trusted.then(|| who.code(m.attr("ClientId"), m.attr("Scope"))).flatten().unwrap_or_else(|| "invalid".into())),
            "GetAuthToken" => return one("AuthToken", "value", &self.trusted.then(|| who.pass()).flatten().unwrap_or_default()),
            "RequestLicense" => return one("RequestLicenseResponse", "License", &self.trusted.then(|| who.licence(m.attr("RequestTicket"), m.attr("TicketEngine"))).flatten().unwrap_or_default()),
            "QueryEntitlements" => {
                let group = m.attr("Group");
                let all = if self.trusted { who.rights(group) } else { vec![] };
                tag("QueryEntitlementsResponse", &[], Some(&all.iter().map(|e| {
                    let t = |k: &str| match &e[k] { serde_json::Value::String(s) => s.clone(), serde_json::Value::Null => String::new(), v => v.to_string() };
                    let or = |k: &str, o: &str| Some(t(k)).filter(|v| !v.is_empty()).unwrap_or_else(|| o.into());
                    tag("Entitlement", &[("LastModifiedDate", "0000-00-00T00:00:00"), ("EntitlementId", &t("id")), ("UseCount", &or("useCount", "0")), ("Version", &or("version", "0")), ("ItemId", &t("productId")), ("ResourceId", ""), ("GrantDate", &t("grantDate")),
                        ("Group", group), ("EntitlementTag", &t("entitlementTag")), ("Type", &t("entitlementType")), ("Expiration", &or("terminationDate", "0000-00-00T00:00:00")), ("Source", "")], None)
                }).collect::<String>()))
            }
            "GetPresence" => tag("GetPresenceResponse", &[("UserId", &user), ("Presence", "INGAME")], None),
            n @ ("QueryPresence" | "QueryFriends" | "QueryOffers") => tag(&format!("{n}Response"), &[], Some("")),
            "GetBlockList" => tag("GetBlockListResponse", &[("Return", "Success")], Some("")),
            "QueryImage" => tag("QueryImageResponse", &[("Result", "0")], Some("")),
            "GetVoipStatus" => tag("GetVoipStatusResponse", &[("Available", "false"), ("Active", "false")], None),
            "ShowIGOWindow" | "SetDownloaderUtilization" => return None,
            _ => tag("ErrorSuccess", &[("Code", "0"), ("Description", "")], None),
        })
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use serde_json::json;

    struct Me;
    impl Who for Me {
        fn me(&self) -> (String, String, String) { ("Ann \"A\"".into(), "7".into(), "8".into()) }
        fn code(&self, c: &str, s: &str) -> Option<String> { Some(format!("{c}/{s}")) }
        fn pass(&self) -> Option<String> { Some("pass".into()) }
        fn licence(&self, t: &str, e: &str) -> Option<String> { Some(format!("{t}{e}")) }
        fn rights(&self, g: &str) -> Vec<serde_json::Value> { vec![json!({ "id": "1", "entitlementTag": g, "useCount": 0, "terminationDate": null })] }
    }

    /// A game as EA's own library does it.
    pub struct Game { s: TcpStream, key: Option<[u8; 16]> }
    impl Game {
        pub fn greet(port: u16, content: &str) -> (Game, Node) {
            let mut g = Game { s: TcpStream::connect(("127.0.0.1", port)).unwrap(), key: None };
            g.s.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
            let c = g.hear();
            assert_eq!(c.child("Event").unwrap().child("Challenge").unwrap().attr("version"), "10,5,30,15625");
            let a = g.ask(&format!("<ChallengeResponse key=\"abc\" version=\"3\"><ContentId>{content}</ContentId><Title>x</Title></ChallengeResponse>"));
            g.key = Some(session_key(seed("3", a.attr("response"))));
            (g, a)
        }
        fn hear(&mut self) -> Node {
            let mut b = vec![];
            loop { let mut c = [0]; self.s.read_exact(&mut c).unwrap(); if c[0] == 0 { break; } b.push(c[0]); }
            let t = match &self.key { Some(k) => String::from_utf8(open(&unhex(std::str::from_utf8(&b).unwrap()), k).unwrap()).unwrap(), None => String::from_utf8(b).unwrap() };
            read(&t).unwrap()
        }
        pub fn ask(&mut self, what: &str) -> Node {
            let t = format!("<LSX><Request recipient=\"EbisuSDK\" id=\"4\">{what}</Request></LSX>");
            let mut b = match &self.key { Some(k) => hex(&seal(t.as_bytes(), k)).into_bytes(), None => t.into_bytes() };
            b.push(0);
            self.s.write_all(&b).unwrap();
            let r = self.hear();
            let r = r.child("Response").unwrap();
            assert_eq!((r.attr("sender"), r.attr("id")), ("EbisuSDK", "4"));
            r.nodes[0].clone()
        }
    }

    fn server() -> Server { Server::start(0, Served { title: "NFS".into(), version: "1.5".into(), locale: "de_DE".into(), ids: vec!["71628".into()] }, Box::new(Me), Box::new(|_| {})).unwrap() }

    #[test]
    fn the_right_game_gets_answers() {
        let s = server();
        let (mut g, a) = Game::greet(s.port, "71628");
        assert_eq!((a.name.as_str(), a.attr("response")), ("ChallengeAccepted", challenge("abc").as_str()));
        assert_eq!(g.ask("<GetProfile index=\"0\"/>").attr("Persona"), "Ann \"A\"");
        assert_eq!(g.ask("<GetSetting SettingId=\"LANGUAGE\"/>").attr("Setting"), "de_DE");
        assert_eq!(g.ask("<GetAuthCode ClientId=\"c\" Scope=\"s\"/>").attr("value"), "c/s");
        assert_eq!(g.ask("<RequestLicense RequestTicket=\"t\" TicketEngine=\"e\"/>").attr("License"), "te");
        assert_eq!(g.ask("<QueryEntitlements Group=\"G\"/>").nodes[0].attr("Expiration"), "0000-00-00T00:00:00");
        assert_eq!(g.ask("<GetConfig/>").nodes.len(), 34);
        assert_eq!(g.ask("<Something/>").name, "ErrorSuccess");
        // A second connection hears nothing of the account.
        let (mut h, _) = Game::greet(s.port, "71628");
        assert_eq!((h.ask("<GetAuthToken/>").attr("value"), h.ask("<GetProfile/>").attr("UserId")), ("", ""));
    }

    #[test]
    fn a_stranger_learns_nothing_and_the_end_is_the_end() {
        let s = server();
        let port = s.port;
        let (mut g, _) = Game::greet(port, "999");
        assert_eq!((g.ask("<GetAuthCode ClientId=\"c\"/>").attr("value"), g.ask("<RequestLicense/>").attr("License"), g.ask("<QueryEntitlements Group=\"G\"/>").nodes.len()), ("invalid", "", 0));
        drop(s);
        assert_eq!(g.s.read(&mut [0]).unwrap_or(0), 0);
        std::thread::sleep(Duration::from_millis(100));
        assert!(TcpStream::connect(("127.0.0.1", port)).is_err());
    }
}
