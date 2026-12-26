//! Stands behind native/ubi, the small Windows program that opens Ubisoft Connect's pipes while a game
//! runs: every question a game writes there comes here, and what we say goes back.
//!
//! A line first: the key, the pipe, the number of the process on it. Then pieces with their length
//! in front (4 bytes, the small end first), one question and one answer in turn; an empty answer is none.
//! On the pipe of the process an answer begins with the number of the process that is the game.

use super::answers::{self as say, Aux, Game, Session};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{Shutdown, TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// Where account, tickets and licences come from.
pub trait Source: Send + Sync {
    fn session(&self, product: u64) -> Result<Session, String>;
    /// `fresh`: not the one kept from before.
    fn licence(&self, product: u64, challenge: &[u8], fresh: bool) -> Result<Vec<u8>, String>;
}

struct Inner { key: String, game: Game, from: Box<dyn Source>, log: Box<dyn Fn(&str) + Send + Sync>, over: AtomicBool, product: AtomicU64, session: Mutex<Option<Session>>, stale: AtomicBool, streams: Mutex<Vec<TcpStream>> }
pub struct Server { inner: Arc<Inner>, pub port: u16 }

fn piece(s: &mut impl Read) -> Option<Vec<u8>> {
    let mut n = [0u8; 4];
    s.read_exact(&mut n).ok()?;
    let n = u32::from_le_bytes(n) as usize;
    if n > 16 << 20 { return None; }
    let mut b = vec![0u8; n];
    s.read_exact(&mut b).ok()?;
    Some(b)
}

impl Server {
    /// `product`: the one the game most likely is, or 0.
    pub fn start(key: &str, game: Game, product: u64, from: Box<dyn Source>, log: Box<dyn Fn(&str) + Send + Sync>) -> std::io::Result<Server> {
        let door = TcpListener::bind("127.0.0.1:0")?;
        let port = door.local_addr()?.port();
        let inner = Arc::new(Inner { key: key.into(), game, from, log, over: Default::default(), product: AtomicU64::new(product), session: Default::default(), stale: Default::default(), streams: Default::default() });
        let i = inner.clone();
        std::thread::Builder::new().name("ubisoft".into()).spawn(move || for s in door.incoming() {
            if i.over.load(Ordering::SeqCst) { return; }
            let Ok(s) = s else { std::thread::sleep(Duration::from_millis(50)); continue };
            if let (Ok(c), Ok(mut all)) = (s.try_clone(), i.streams.lock()) { all.push(c); }
            let i = i.clone();
            let _ = std::thread::Builder::new().name("ubisoft game".into()).spawn(move || { let _ = i.talk(s); });
        })?;
        Ok(Server { inner, port })
    }
}
impl Drop for Server {
    fn drop(&mut self) {
        self.inner.over.store(true, Ordering::SeqCst);
        if let Ok(all) = self.inner.streams.lock() { for s in all.iter() { let _ = s.shutdown(Shutdown::Both); } }
        let _ = TcpStream::connect_timeout(&([127, 0, 0, 1], self.port).into(), Duration::from_secs(1));
    }
}

fn hex(b: &[u8]) -> String { b.iter().take(48).map(|b| format!("{b:02x}")).collect() }

impl Inner {
    fn talk(&self, s: TcpStream) -> Option<()> {
        s.set_nodelay(true).ok()?;
        // Another app does not know the key, and does not get to try long.
        s.set_read_timeout(Some(Duration::from_secs(5))).ok()?;
        let mut out = s.try_clone().ok()?;
        let mut from = BufReader::new(s);
        let mut line = String::new();
        (&mut from).take(300).read_line(&mut line).ok()?;
        let mut words = line.split_whitespace();
        if words.next()? != self.key { return None; }
        let (pipe, client) = (words.next()?.to_string(), words.next().and_then(|n| n.parse().ok()).unwrap_or(0u32));
        from.get_ref().set_read_timeout(None).ok()?;
        let mut give = |b: &[u8]| -> Option<()> { let mut p = (b.len() as u32).to_le_bytes().to_vec(); p.extend_from_slice(b); out.write_all(&p).ok() };
        if pipe == "log" { while let Some(b) = piece(&mut from) { (self.log)(&String::from_utf8_lossy(&b)); give(b"")?; } return None; }
        (self.log)(&format!("{pipe} opened by {client}"));
        if pipe == say::SERVICE { give(&say::service())?; }
        while let Some(b) = piece(&mut from) { let a = self.answer(&pipe, client, &b); give(&a)?; }
        (self.log)(&format!("{pipe} closed"));
        None
    }

    fn names(&self, product: Option<u64>) -> u64 { if let Some(p) = product { self.product.store(p, Ordering::SeqCst); } self.product.load(Ordering::SeqCst) }
    fn session(&self, product: Option<u64>) -> Option<Session> {
        let p = self.names(product);
        // The others wait here until the first one has it.
        let mut kept = self.session.lock().unwrap_or_else(|e| e.into_inner());
        if kept.as_ref().is_none_or(|s| s.product != p) {
            *kept = match self.from.session(p) { Ok(s) => { (self.log)(&format!("ticket for product {p}")); Some(s) } Err(e) => { (self.log)(&format!("no ticket for product {p}: {e}")); None } };
        }
        kept.clone()
    }

    fn answer(&self, pipe: &str, client: u32, b: &[u8]) -> Vec<u8> {
        let log = &self.log;
        let unknown = || { log(&format!("{pipe}: {} bytes without an answer: {}", b.len(), hex(b))); vec![] };
        let told = |a: Option<(Vec<u8>, String)>| a.map(|(a, what)| { log(&what); a });
        match pipe {
            say::START => { let (a, p) = self.game.start(b); let p = self.names(p); log(&format!("start of product {p}")); a }
            say::PROCESS => {
                let (p, named) = say::process(b);
                let (p, game) = (self.names(p), named.unwrap_or(client));
                log(&format!("product {p} is process {game}"));
                [game.to_le_bytes().to_vec(), say::process_known()].concat()
            }
            say::SESSION => {
                if let Some((p, wants)) = say::signs_in(b) {
                    log(&format!("sign-in with product {p:?}, {wants:?}: {}", hex(b)));
                    return self.session(p).map_or(vec![], |s| s.begin(&self.game, wants));
                }
                self.session(None).and_then(|s| told(s.answer(&self.game, b))).unwrap_or_else(unknown)
            }
            say::ORBIT => self.session(None).and_then(|s| told(s.orbit(&self.game, b))).unwrap_or_else(unknown),
            say::AUX => match say::aux(b) {
                Aux::Hello(n) => say::aux_hello(n, client),
                Aux::Licence(n, challenge) => match self.from.licence(self.names(None), challenge, self.stale.swap(false, Ordering::SeqCst)) {
                    Ok(t) => { log(&format!("licence of {} bytes", t.len())); say::aux_licence(n, &t) }
                    Err(e) => { log(&format!("no licence: {e}")); vec![] }
                },
                Aux::Stale(n) => { self.stale.store(true, Ordering::SeqCst); log("the kept licence is no good"); say::aux_stale(n) }
                Aux::Burn(n) => say::aux_burn(n),
                Aux::Other => unknown(),
            },
            _ => unknown(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::super::wire::{Fields, Msg};
    use super::*;

    struct Fake(Arc<Mutex<Vec<String>>>);
    impl Source for Fake {
        fn session(&self, p: u64) -> Result<Session, String> { self.0.lock().unwrap().push(format!("session {p}")); if p == 9 { Err("not owned".into()) } else { Ok(Session { product: p, ticket: "T".into(), ..Default::default() }) } }
        fn licence(&self, p: u64, c: &[u8], fresh: bool) -> Result<Vec<u8>, String> { self.0.lock().unwrap().push(format!("licence {p} {} {fresh}", c.len())); Ok(b"L".to_vec()) }
    }
    struct Pipe(TcpStream);
    impl Pipe {
        fn open(port: u16, line: &str) -> Pipe { let mut s = TcpStream::connect(("127.0.0.1", port)).unwrap(); s.set_read_timeout(Some(Duration::from_secs(3))).unwrap(); s.write_all(format!("{line}\n").as_bytes()).unwrap(); Pipe(s) }
        fn ask(&mut self, b: &[u8]) -> Vec<u8> { self.0.write_all(&[&(b.len() as u32).to_le_bytes(), b].concat()).unwrap(); piece(&mut self.0).unwrap() }
    }

    #[test]
    fn a_game_is_served() {
        let asked = Arc::new(Mutex::new(vec![]));
        let game = Game { exe: "Z:/g/a.exe".into(), root: "Z:/g/".into(), language: "en-US".into(), saves: "C:/s/".into() };
        let s = Server::start("key", game, 0, Box::new(Fake(asked.clone())), Box::new(|_| {})).unwrap();
        // Without the key there is nothing to hear.
        let mut other = Pipe::open(s.port, "wrong uplay_ipc_pipe_ 1");
        assert!(piece(&mut other.0).is_none());

        let mut start = Pipe::open(s.port, "key game_start_ipc_pipe_ 30");
        assert_eq!(Fields::of(&start.ask(&Msg::new().msg(1, Msg::new().msg(1, Msg::new().uint(2, 5595))).0)).sub(2).unwrap().sub(1).unwrap().text(4), "Z:/g/");
        let mut process = Pipe::open(s.port, "key uplay_api_process_ipc_pipe_ 40");
        let a = process.ask(&Msg::new().msg(2, Msg::new().uint(5, 1)).0);
        assert_eq!((&a[..4], Fields::of(&a[4..]).sub(13).unwrap().num(1)), (&40u32.to_le_bytes()[..], Some(1)));
        let mut ipc = Pipe::open(s.port, "key uplay_ipc_pipe_ 40");
        let a = ipc.ask(&Msg::new().msg(1, Msg::new().uint(2, 3)).0);
        assert_eq!((Fields::of(&a).sub(1).unwrap().num(4), Fields::of(&a).sub(1).unwrap().text(8)), (Some(5595), "T".into()));
        assert!(!ipc.ask(&Msg::new().msg(23, Msg::new().msg(1, Msg::new().uint(1, 2))).0).is_empty() && ipc.ask(b"?").is_empty());
        let mut aux = Pipe::open(s.port, "key uplay_aux_ipc_pipe_ 40");
        let ask = |m: Msg| Msg::new().uint(1, 2).msg(3, m).0;
        let licence = ask(Msg::new().msg(2, Msg::new().bytes(2, b"abc")));
        assert!(!aux.ask(&licence).is_empty() && !aux.ask(&ask(Msg::new().msg(1, Msg::new()))).is_empty() && !aux.ask(&licence).is_empty());
        // Another product gets its own ticket, or none.
        assert!(ipc.ask(&Msg::new().msg(1, Msg::new().uint(1, 9)).0).is_empty());
        assert_eq!(*asked.lock().unwrap(), ["session 5595", "licence 5595 3 false", "licence 5595 3 true", "session 9"]);
        let mut service = Pipe::open(s.port, "key uplay_service_ipc_pipe_ 1");
        assert_eq!(Fields::of(&piece(&mut service.0).unwrap()).sub(3).unwrap().num(1), Some(1));
        drop(s);
        assert!(piece(&mut ipc.0).is_none());
    }
}
