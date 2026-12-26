//! The line to Ubisoft's servers that Ubisoft Connect uses: which games the account owns, and the
//! ticket a game asks for. The protocol is as DroidDeck (GPL-3.0) speaks it.

use super::wire::{Fields, Msg};
use super::super::{says, Res, Wrong};
use rustls::{pki_types::ServerName, ClientConfig, ClientConnection, RootCertStore, StreamOwned};
use serde_json::{json, Value};
use std::io::{Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::sync::Arc;
use std::time::Duration;

const HOST: &str = "dmx.upc.ubisoft.com";
/// The number of the Ubisoft Connect version we speak as; too old a one is turned away.
const VERSION: u64 = 13247;
const WAIT: Duration = Duration::from_secs(20);

fn silent() -> Wrong { says("The store does not answer") }

pub struct Demux { line: StreamOwned<ClientConnection, TcpStream>, next: u64, ownership: Option<(u64, u64)> }

/// A product of the account.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Product { pub id: u64, pub kind: u64, pub state: u64, pub owned: bool, pub key: String, pub app: String, /// What Ubisoft Connect knows about it, as YAML text.
    pub about: String }

impl Product {
    fn read(b: &[u8]) -> Product {
        let f = Fields::of(b);
        Product { id: f.num(1).unwrap_or(0), kind: f.num(8).unwrap_or(0), state: f.num(13).unwrap_or(0), owned: f.num(20).is_none_or(|v| v == 1), key: f.text(2), app: f.text(31), about: f.text(17) }
    }
    /// Whether Ubisoft Connect tells games about it: what is out and owned, games and extras.
    pub fn told(&self) -> bool { self.owned && self.kind <= 1 && matches!(self.state, 0 | 3) }
    /// The name in what Ubisoft Connect knows; some games have a mere code there and the name further down.
    pub fn name(&self) -> String {
        let value = |key: &str| self.about.lines().map(str::trim).find_map(|l| l.strip_prefix(key)).map(|v| v.trim().trim_matches(['"', '\'']).to_string()).filter(|v| !v.is_empty());
        match value("name:") {
            Some(n) if n.len() < 24 && n.bytes().all(|b| b.is_ascii_uppercase() || b.is_ascii_digit() || b == b'_') => value(&format!("{n}:")).unwrap_or(n),
            n => n.unwrap_or_default(),
        }
    }
    pub fn write(&self) -> Value { json!({ "id": self.id, "kind": self.kind, "key": self.key, "app": self.app, "name": self.name(), "told": self.told(), "owned": self.owned }) }
}

impl Demux {
    pub fn connect(ticket: &str) -> Res<Demux> {
        let mut roots = RootCertStore::empty();
        roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
        let set = ClientConfig::builder_with_provider(Arc::new(rustls::crypto::ring::default_provider())).with_safe_default_protocol_versions().map_err(|_| silent())?.with_root_certificates(roots).with_no_client_auth();
        let at = (HOST, 443).to_socket_addrs().map_err(|_| says("No connection to the store"))?.next().ok_or_else(|| says("No connection to the store"))?;
        let tcp = TcpStream::connect_timeout(&at, WAIT).map_err(|_| says("No connection to the store"))?;
        tcp.set_read_timeout(Some(WAIT))?;
        tcp.set_write_timeout(Some(WAIT))?;
        let tls = ClientConnection::new(Arc::new(set), ServerName::try_from(HOST).map_err(|_| silent())?).map_err(|_| silent())?;
        let mut d = Demux { line: StreamOwned::new(tls, tcp), next: 1, ownership: None };
        d.send(&Msg::new().msg(2, Msg::new().msg(4, Msg::new().uint(1, VERSION))))?;
        let id = d.id();
        d.send(&Msg::new().msg(1, Msg::new().uint(1, id).msg(2, Msg::new().msg(1, Msg::new().text(3, ticket)).text(2, "uplay_pc").uint(4, 0))))?;
        let r = d.answer(id)?;
        let a = Fields::of(&r).sub(2).ok_or_else(silent)?;
        if a.num(1) != Some(1) { return Err(if a.num(2) == Some(1) { Wrong::SignedOut } else { says("Ubisoft refused the sign-in") }); }
        Ok(d)
    }

    fn id(&mut self) -> u64 { self.next += 1; self.next - 1 }
    fn send(&mut self, m: &Msg) -> Res<()> {
        let mut b = (m.0.len() as u32).to_be_bytes().to_vec();
        b.extend_from_slice(&m.0);
        self.line.write_all(&b).and_then(|_| self.line.flush()).map_err(|_| says("The connection broke off"))
    }
    fn frame(&mut self) -> Res<Vec<u8>> {
        let mut n = [0u8; 4];
        self.line.read_exact(&mut n).map_err(|_| silent())?;
        let n = u32::from_be_bytes(n) as usize;
        if n > 64 << 20 { return Err(silent()); }
        let mut b = vec![0u8; n];
        self.line.read_exact(&mut b).map_err(|_| silent())?;
        // Told without being asked: this version is too old.
        if Fields::of(&b).sub(2).is_some_and(|p| p.has(5)) { return Err(says("Ubisoft wants a newer version of this app")); }
        Ok(b)
    }
    fn answer(&mut self, id: u64) -> Res<Vec<u8>> {
        for _ in 0..64 { let b = self.frame()?; if let Some(r) = Fields::of(&b).bytes(1) { if Fields::of(r).num(1) == Some(id) { return Ok(r.to_vec()); } } }
        Err(silent())
    }
    fn open(&mut self, service: &str) -> Res<u64> {
        let id = self.id();
        self.send(&Msg::new().msg(1, Msg::new().uint(1, id).msg(3, Msg::new().text(2, service))))?;
        let r = self.answer(id)?;
        let o = Fields::of(&r).sub(3).ok_or_else(silent)?;
        o.num(1).filter(|_| o.num(2) == Some(1)).ok_or_else(|| says("The store refused"))
    }
    /// One question to a service; both ways it is packed once more with its length.
    fn ask(&mut self, to: u64, m: Msg) -> Res<Vec<u8>> {
        let mut b = (m.0.len() as u32).to_be_bytes().to_vec();
        b.extend_from_slice(&m.0);
        self.send(&Msg::new().msg(2, Msg::new().msg(1, Msg::new().uint(1, to).bytes(2, &b))))?;
        for _ in 0..64 {
            let b = self.frame()?;
            let Some(p) = Fields::of(&b).sub(2) else { continue };
            if p.sub(2).is_some_and(|c| c.num(1) == Some(to)) { return Err(says("The store refused")); }
            let Some(d) = p.sub(1).filter(|d| d.num(1) == Some(to)) else { continue };
            return Ok(d.bytes(2).and_then(|b| b.get(4..)).unwrap_or_default().to_vec());
        }
        Err(silent())
    }

    /// The account's products. Tickets can be had afterwards.
    pub fn products(&mut self, ticket: &str, session: &str) -> Res<Vec<Product>> {
        let to = self.open("ownership_service")?;
        let mut m = Msg::new().uint(1, 1).msg(2, Msg::new().uint(2, 1).uint(3, 7)).text(30, ticket);
        if !session.is_empty() { m = m.text(31, session); }
        let r = self.ask(to, Msg::new().msg(1, m))?;
        let a = Fields::of(&r).sub(1).and_then(|a| a.sub(2)).ok_or_else(silent)?;
        if a.num(1) != Some(1) { return Err(says("The store refused")); }
        self.ownership = Some((to, 2));
        Ok(a.sub(2).map(|l| l.subs(1).into_iter().map(Product::read).collect()).unwrap_or_default())
    }
    fn own(&mut self, m: impl FnOnce(Msg) -> Msg) -> Res<Vec<u8>> {
        let (to, id) = self.ownership.ok_or_else(silent)?;
        self.ownership = Some((to, id + 1));
        self.ask(to, Msg::new().msg(1, m(Msg::new().uint(1, id))))
    }
    /// What a game shows Ubisoft's servers to prove that it was bought.
    pub fn ticket(&mut self, product: u64, ticket: &str, session: &str) -> Res<String> {
        let r = self.own(|m| { let m = m.msg(14, Msg::new().uint(1, product).uint(2, 0).uint(3, product)).text(30, ticket); if session.is_empty() { m } else { m.text(31, session) } })?;
        let t = Fields::of(&r).sub(1).and_then(|a| a.sub(13)).ok_or_else(silent)?;
        Some(t.text(2)).filter(|s| t.num(1) == Some(1) && !s.is_empty()).ok_or_else(|| says("Ubisoft gave no ticket for this game"))
    }
    /// Denuvo asks once for a phone; Ubisoft answers for a game that is owned.
    pub fn denuvo(&mut self, product: u64, challenge: &[u8]) -> Res<Vec<u8>> {
        let r = self.own(|m| m.msg(28, Msg::new().uint(1, product)))?;
        let t = Fields::of(&r).sub(1).and_then(|a| a.sub(27)).ok_or_else(silent)?;
        let token = Some(t.text(2)).filter(|s| t.num(1) == Some(1) && !s.is_empty()).ok_or_else(|| says(super::NOT_OWNED))?;
        let to = self.open("denuvo_service")?;
        let r = self.ask(to, Msg::new().msg(1, Msg::new().uint(1, 1).msg(2, Msg::new().text(1, &token).bytes(2, challenge))))?;
        let a = Fields::of(&r).sub(1).ok_or_else(silent)?;
        match a.num(2).unwrap_or(0) { 0 => {} 1 => return Err(says(super::NOT_OWNED)), 3 => return Err(says("This game was started on too many computers today")), _ => return Err(says("Ubisoft refused the licence")) }
        a.sub(3).and_then(|t| t.bytes(1).map(<[u8]>::to_vec)).filter(|b| !b.is_empty()).ok_or_else(|| says("Ubisoft refused the licence"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_product_has_a_name() {
        let p = |about: &str| Product { about: about.into(), ..Default::default() }.name();
        assert_eq!(p("version: 2.0\nroot:\n  name: \"Trackmania\"\n"), "Trackmania");
        assert_eq!(p("root:\n  name: GAMENAME\nlocalizations:\n  default:\n    GAMENAME: 'Far Cry 3'\n"), "Far Cry 3");
        assert_eq!(p("root:\n  name: TETRIS\n"), "TETRIS"); assert_eq!(p(""), "");
    }

    #[test]
    fn only_what_is_out_is_told() {
        let p = |m: Msg| Product::read(&m.0);
        assert!(p(Msg::new().uint(1, 5).uint(13, 3)).told() && p(Msg::new().uint(1, 5).uint(8, 1).uint(20, 1)).told());
        assert!(!p(Msg::new().uint(1, 5).uint(20, 0)).told() && !p(Msg::new().uint(1, 5).uint(8, 2)).told() && !p(Msg::new().uint(1, 5).uint(13, 1)).told());
    }
}
