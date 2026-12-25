//! Steam's servers stand in many cities. Which one is used, how fast each answers from here, and
//! whether this network lets online games through. After Bannerlator's SteamRegion and NetworkProbe (GPL-3.0).

use super::session::Session;
use serde_json::{json, Value};
use std::collections::BTreeSet;
use std::net::{Ipv4Addr, SocketAddr, TcpStream, ToSocketAddrs, UdpSocket};
use std::sync::mpsc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// Steam's short name of a place, its country, and the city.
const PLACES: &[(&str, &str, &str)] = &[
    ("iad1", "US", "Virginia"), ("ord1", "US", "Chicago"), ("atl3", "US", "Atlanta"), ("dfw2", "US", "Dallas"), ("lax1", "US", "Los Angeles"), ("sea1", "US", "Seattle"),
    ("lhr1", "GB", "London"), ("fra1", "DE", "Frankfurt"), ("fra2", "DE", "Frankfurt 2"), ("par1", "FR", "Paris"), ("ams1", "NL", "Amsterdam"), ("mad1", "ES", "Madrid"),
    ("sto2", "SE", "Stockholm"), ("vie1", "AT", "Vienna"), ("waw1", "PL", "Warsaw"), ("gru1", "BR", "São Paulo"), ("lim1", "PE", "Lima"), ("scl1", "CL", "Santiago"),
    ("syd1", "AU", "Sydney"), ("sgp1", "SG", "Singapore"), ("hkg1", "HK", "Hong Kong"), ("tyo1", "JP", "Tokyo"), ("seo1", "KR", "Seoul"), ("bom1", "IN", "Mumbai"),
    ("maa1", "IN", "Chennai"), ("jnb1", "ZA", "Johannesburg"), ("dxb1", "AE", "Dubai"),
];
const DAY: u64 = 24 * 3600;

fn now() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()) }
fn known(id: &str) -> bool { PLACES.iter().any(|p| p.0 == id) }

/// The place to use: the chosen one, else the one that was the fastest within a day. None = as Steam says.
pub fn wanted(s: &Session) -> Option<String> {
    let chosen = s.text("place");
    if known(&chosen) { return Some(chosen); }
    let f = s.kept("fastest");
    f["id"].as_str().filter(|i| known(i) && now().saturating_sub(f["at"].as_u64().unwrap_or(0)) < DAY).map(Into::into)
}

/// The servers of a place, all named after it.
pub fn urls(id: &str) -> Vec<String> { ["cmp1", "cmp2"].iter().map(|n| format!("wss://{n}-{id}.steamserver.net:443/cmsocket/")).collect() }

/// The place a download server stands at is in its name, too: cache3-fra1.steamcontent.com.
pub fn stands_at(host: &str, id: &str) -> bool { host.split('.').next().is_some_and(|h| h.ends_with(&format!("-{id}"))) }

pub fn list(s: &Session) -> Value {
    json!({ "chosen": Some(s.text("place")).filter(|p| known(p)).unwrap_or_default(), "fastest": s.kept("fastest"), "places": PLACES.iter().map(|p| json!({ "id": p.0, "country": p.1, "city": p.2 })).collect::<Vec<_>>() })
}

/// Takes a place for everything from now on; "" leaves it to the app.
pub fn choose(s: &Session, id: &str) {
    s.keep(json!({ "place": if known(id) { id } else { "" } }));
    if !s.is_aside() { s.drop_line(); }
}

fn reach(host: &str) -> Option<u64> {
    let at = (host, 443).to_socket_addrs().ok()?.next()?;
    let began = Instant::now();
    TcpStream::connect_timeout(&at, Duration::from_millis(2500)).ok().map(|_| began.elapsed().as_millis().max(1) as u64)
}

/// Asks all places at once how long they take; the fastest is remembered.
pub fn test(s: &Session) -> Value { test_with(s, |id| ["cmp1", "cmp2"].iter().find_map(|n| reach(&format!("{n}-{id}.steamserver.net")))) }

fn test_with(s: &Session, ask: impl Fn(&str) -> Option<u64> + Send + Sync + Clone + 'static) -> Value {
    let (tx, rx) = mpsc::channel();
    for p in PLACES { let (tx, ask, id) = (tx.clone(), ask.clone(), p.0); std::thread::spawn(move || { let _ = tx.send((id, ask(id))); }); }
    drop(tx);
    let end = Instant::now() + Duration::from_secs(8);
    let mut all = vec![];
    while let Ok(a) = rx.recv_timeout(end.saturating_duration_since(Instant::now())) { all.push(a); }
    let mut there: Vec<(u64, &str)> = all.into_iter().filter_map(|(id, ms)| Some((ms?, id))).collect();
    there.sort_unstable();
    if let Some((ms, id)) = there.first() { s.keep(json!({ "fastest": { "id": id, "ms": ms, "at": now() } })); }
    json!(there.iter().map(|(ms, id)| (id.to_string(), json!(ms))).collect::<serde_json::Map<_, _>>())
}

/// How this network treats online games: they need the same port to be seen from everywhere (a STUN question to
/// several servers from one port). "open", "strict", "blocked", or "" when it cannot be said.
pub fn network() -> &'static str {
    let there: Vec<SocketAddr> = [("stun.l.google.com", 19302), ("stun1.l.google.com", 19302), ("stun.cloudflare.com", 3478)].iter()
        .map(|a| std::thread::spawn(move || a.to_socket_addrs().ok().and_then(|mut l| l.find(SocketAddr::is_ipv4)))).collect::<Vec<_>>().into_iter().filter_map(|t| t.join().ok().flatten()).collect();
    ask_network(&there, Duration::from_millis(2500))
}

fn ask_network(there: &[SocketAddr], wait: Duration) -> &'static str {
    if there.is_empty() { return ""; }
    let Ok(socket) = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0)) else { return "" };
    let seed = SystemTime::now().duration_since(UNIX_EPOCH).map_or(1, |d| d.as_nanos() as u64);
    let question = |n: usize| { let mut q = vec![0, 1, 0, 0, 0x21, 0x12, 0xa4, 0x42]; q.extend(seed.to_be_bytes()); q.extend((n as u32).to_be_bytes()); q };
    let (began, mut ports, mut heard, mut sent) = (Instant::now(), BTreeSet::new(), BTreeSet::new(), 0);
    let mut b = [0u8; 1500];
    while began.elapsed() < wait && heard.len() < there.len() {
        // What gets lost is sent again after half a second and after one and a half.
        if sent < 3 && began.elapsed() >= Duration::from_millis([0, 500, 1500][sent]) {
            for (n, a) in there.iter().enumerate() { if !heard.contains(&n) { let _ = socket.send_to(&question(n), a); } }
            sent += 1;
        }
        let _ = socket.set_read_timeout(Some(Duration::from_millis(100)));
        let Ok((len, _)) = socket.recv_from(&mut b) else { continue };
        if let Some((n, port)) = answer(&b[..len], &question(0)[4..16]) { if n < there.len() { heard.insert(n); ports.insert(port); } }
    }
    match ports.len() { 0 => "blocked", 1 => "open", _ => "strict" }
}

/// Which question this answers, and the port it was seen with.
fn answer(b: &[u8], ours: &[u8]) -> Option<(usize, u16)> {
    if b.len() < 20 || b[..2] != [1, 1] || b[4..16] != *ours { return None; }
    let n = u32::from_be_bytes(b[16..20].try_into().ok()?) as usize;
    let mut i = 20;
    while i + 4 <= b.len() {
        let (kind, len) = (u16::from_be_bytes([b[i], b[i + 1]]), u16::from_be_bytes([b[i + 2], b[i + 3]]) as usize);
        let v = b.get(i + 4..i + 4 + len)?;
        if len >= 4 && (kind == 0x20 || kind == 1) { let p = u16::from_be_bytes([v[2], v[3]]); return Some((n, if kind == 0x20 { p ^ 0x2112 } else { p })); }
        i += 4 + (len + 3) / 4 * 4;
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::{Arc, Mutex};

    struct Kept(Mutex<Value>);
    impl super::super::super::Vault for Kept { fn read(&self) -> Value { self.0.lock().unwrap().clone() } fn write(&self, v: &Value) { *self.0.lock().unwrap() = v.clone(); } }

    #[test]
    fn the_chosen_place_comes_before_the_fastest() {
        let s = Session::new(Arc::new(Kept(Mutex::new(Value::Null))));
        assert_eq!(wanted(&s), None);
        let r = test_with(&s, |id| match id { "fra1" => Some(38), "lhr1" => Some(57), _ => None });
        assert_eq!(r, json!({ "fra1": 38, "lhr1": 57 }));
        assert_eq!(wanted(&s).as_deref(), Some("fra1"));
        choose(&s, "tyo1");
        assert_eq!((wanted(&s).as_deref(), &list(&s)["chosen"], &list(&s)["fastest"]["ms"]), (Some("tyo1"), &json!("tyo1"), &json!(38)));
        assert_eq!(urls("tyo1")[0], "wss://cmp1-tyo1.steamserver.net:443/cmsocket/");
        choose(&s, "nowhere");
        assert_eq!(wanted(&s).as_deref(), Some("fra1"));
        s.keep(json!({ "fastest": { "id": "fra1", "ms": 1, "at": now() - DAY - 5 } }));
        assert_eq!(wanted(&s), None, "a day later it is asked anew");
        assert!(stands_at("cache3-fra1.steamcontent.com", "fra1") && !stands_at("cache3-fra2.steamcontent.com", "fra1") && !stands_at("fra1.example", "fra1"));
    }

    #[test]
    fn a_network_is_judged_by_the_ports_it_shows() {
        let there = |shift: u16| {
            let u = UdpSocket::bind("127.0.0.1:0").unwrap();
            let at = u.local_addr().unwrap();
            std::thread::spawn(move || { let mut b = [0u8; 100]; while let Ok((n, from)) = u.recv_from(&mut b) {
                let mut a = vec![1, 1, 0, 12]; a.extend(&b[4..n]); a.extend([0, 0x20, 0, 8, 0, 1]); a.extend(((from.port().wrapping_add(shift)) ^ 0x2112).to_be_bytes()); a.extend([0; 4]);
                let _ = u.send_to(&a, from);
            } });
            at
        };
        let w = Duration::from_millis(700);
        assert_eq!(ask_network(&[there(0), there(0)], w), "open");
        assert_eq!(ask_network(&[there(0), there(7)], w), "strict");
        let silent = UdpSocket::bind("127.0.0.1:0").unwrap();
        assert_eq!(ask_network(&[silent.local_addr().unwrap()], w), "blocked");
        assert_eq!(ask_network(&[], w), "");
    }
}
