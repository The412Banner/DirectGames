//! What Ubisoft Connect answers a game with, pipe by pipe. The numbers are those of Ubisoft's own
//! messages as DroidDeck (GPL-3.0) describes them in docs/development/ubisoft-launch.md; this follows its launcher.

use super::account::Who;
use super::demux::Product;
use super::wire::{Fields, Msg};

/// The pipes a game may open. Those we have no answer for stay open and silent, as Ubisoft Connect's do.
pub const START: &str = "game_start_ipc_pipe_";
pub const PROCESS: &str = "uplay_api_process_ipc_pipe_";
pub const SESSION: &str = "uplay_ipc_pipe_";
pub const AUX: &str = "uplay_aux_ipc_pipe_";
pub const SERVICE: &str = "uplay_service_ipc_pipe_";
pub const ORBIT: &str = "orbit_ipc_pipe_";

const NO_OVERLAY: u64 = 1;
const SCORE: &str = "C:/ProgramData/Ubisoft/Ubisoft Game Launcher/cache//statistics/hwscore";

/// The game as Windows sees it; `root` ends with '/'.
#[derive(Debug, Clone, Default)]
pub struct Game { pub exe: String, pub root: String, pub language: String, pub saves: String }

/// What a game is told about the account, for one product.
#[derive(Debug, Clone, Default)]
pub struct Session { pub product: u64, pub who: Who, pub ticket: String, pub app: String, pub all: Vec<Product> }

/// Which parts of the session a game asks for; one that did not ask cannot take them.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Wants { pub storage: bool, pub install: bool }

impl Game {
    /// The program as Ubisoft Connect gives it back: the folder, one more '/', and the way from there.
    fn program(&self, asked: &str) -> String {
        let (base, exe) = (self.root.trim_end_matches('/'), asked.replace('\\', "/"));
        let rel = if exe.to_lowercase().starts_with(&(base.to_lowercase() + "/")) { &exe[base.len() + 1..] } else { &exe };
        format!("{}/{rel}", self.root)
    }
    /// Lets the starter go on with the game it asks for. With the product, if it names one.
    pub fn start(&self, b: &[u8]) -> (Vec<u8>, Option<u64>) {
        let ask = Fields::of(b).sub(1).and_then(|f| f.sub(1)).unwrap_or_default();
        let asked = Some(ask.text(10)).filter(|s| !s.is_empty()).unwrap_or_else(|| self.exe.clone());
        let step = |v: [u64; 5]| v.iter().enumerate().fold(Msg::new(), |m, (i, &v)| m.uint(i as u32 + 1, v));
        let yes = Msg::new().uint(1, 0).uint(2, 0).text(3, &self.program(&asked)).text(4, &self.root).uint(8, 3).msg(9, Msg::new().msg(1, step([1, 113, 0, 1, 0])).msg(1, step([3, 123, 0, 0, 0])));
        (Msg::new().msg(2, Msg::new().msg(1, yes)).0, ask.num(2).filter(|&p| p > 0))
    }
    fn saves(&self, who: &Who, product: u64) -> String { format!("{}{}/{product}/", self.saves, who.id) }
}

/// The product and the process a game says it is.
pub fn process(b: &[u8]) -> (Option<u64>, Option<u32>) {
    let f = Fields::of(b).sub(2).unwrap_or_default();
    (f.num(1).filter(|&n| n > 0), f.num(2).filter(|&n| n > 0).map(|n| n as u32))
}
pub fn process_known() -> Vec<u8> { Msg::new().msg(13, Msg::new().uint(1, 1).uint(3, 0).uint(4, NO_OVERLAY).uint(6, 0)).0 }
pub fn service() -> Vec<u8> { Msg::new().msg(3, Msg::new().uint(1, 1).msg(3, Msg::new().text(1, SCORE))).0 }

/// The product a game signs in with.
pub fn signs_in(b: &[u8]) -> Option<(Option<u64>, Option<Wants>)> {
    let i = Fields::of(b).sub(1)?;
    let on = |n| i.num(n).unwrap_or(0) != 0;
    Some((i.num(1).filter(|&n| n > 0), (4..=11).any(|n| i.has(n)).then(|| Wants { storage: on(7), install: on(8) })))
}

/// Questions that get only their number back and how it went: question, its kind, answer, its kind, result (1 = done, 4 = there is none).
const SHORT: [(u32, u32, u32, u32, u64); 16] = [
    (8, 1, 5, 1, 1), (8, 2, 5, 2, 4), (8, 3, 5, 3, 1), // achievements: list, picture, earned
    (9, 1, 6, 1, 1), (9, 2, 6, 2, 1), (9, 4, 6, 3, 1), (9, 5, 6, 4, 1), (9, 6, 6, 5, 1), (9, 7, 6, 6, 1), (9, 8, 6, 8, 1), // the overlay's pages
    (10, 1, 7, 1, 4), (20, 1, 14, 1, 1), (23, 3, 15, 5, 1), (25, 1, 17, 1, 4), (25, 3, 17, 3, 1), (25, 4, 17, 4, 1), // picture, shop, extras, friends
];

impl Session {
    fn key(&self) -> &str { self.all.iter().find(|p| p.id == self.product).map_or("", |p| &p.key) }
    fn install(&self, g: &Game) -> Msg { Msg::new().uint(1, 1).msg(2, Msg::new()).text(3, &g.language) }

    pub fn begin(&self, g: &Game, wants: Option<Wants>) -> Vec<u8> {
        let w = &self.who;
        let who = Msg::new().text(1, &w.id).text(2, &w.name).text(3, &w.shown).text(4, &w.mail).text(5, "").text(6, &w.country);
        let mut m = Msg::new().uint(1, 1).msg(2, who).uint(3, 1).uint(4, self.product);
        let mut told: Vec<u64> = self.all.iter().filter(|p| p.told()).map(|p| p.id).collect();
        if !told.contains(&self.product) { told.push(self.product); }
        for id in told { m = m.uint(5, id); }
        m = m.msg(6, Msg::new().uint(1, self.product).text(2, self.key())).uint(7, 0).text(8, &self.ticket);
        if wants.is_none_or(|w| w.install) { m = m.msg(14, self.install(g)); }
        m = m.msg(11, Msg::new().uint(1, 0)).uint(12, 0).msg(15, Msg::new().uint(1, 0).uint(2, NO_OVERLAY)).msg(16, Msg::new().uint(1, 6211).uint(2, 22395).float(3, 1.0));
        if wants.is_none_or(|w| w.storage) { m = m.msg(17, Msg::new().text(1, &g.saves(w, self.product))); }
        m = m.bytes(18, b"").msg(19, Msg::new().uint(1, 1).uint(2, 1)).msg(21, Msg::new().uint(2, 1));
        if wants.is_some() { m = m.bytes(20, b""); }
        if !self.app.is_empty() { m = m.msg(22, Msg::new().text(1, &self.app)); }
        Msg::new().msg(1, m.bytes(23, b"")).0
    }

    /// Everything a game asks after it has signed in, and what to call it in the log. None: nothing we know.
    pub fn answer(&self, g: &Game, b: &[u8]) -> Option<(Vec<u8>, String)> {
        let f = Fields::of(b);
        if f.sub(13).is_some_and(|i| i.has(1)) { return Some((Msg::new().msg(10, Msg::new().msg(1, self.install(g))).0, "installation".into())); }
        let leaf = |q, k| f.sub(q).and_then(|r| r.sub(k));
        let number = |f: &Fields| f.num(1).unwrap_or(0);
        if let Some(q) = leaf(11, 1) {
            let w = &self.who;
            return Some((Msg::new().msg(8, Msg::new().msg(1, Msg::new().uint(1, number(&q)).text(2, &w.name).text(3, "").text(4, &w.id).text(5, &w.mail))).0, "account".into()));
        }
        if let Some(q) = leaf(23, 1) {
            let l = self.all.iter().filter(|p| p.told()).fold(Msg::new().uint(1, number(&q)).uint(2, 1), |m, p| m.msg(3, Msg::new().uint(1, p.id).uint(2, 1 + p.kind).uint(3, 1).uint(4, 3).uint(6, 1)));
            return Some((Msg::new().msg(15, Msg::new().msg(1, l)).0, "products".into()));
        }
        if let Some(q) = f.sub(27) {
            // Whether the game is streamed: it is not. All else about streaming is unknown.
            let m = Msg::new().uint(1, number(&q));
            return Some((Msg::new().msg(20, if q.has(3) { m.uint(2, 1).msg(4, Msg::new().uint(1, 0)) } else { m.uint(2, 4) }).0, "streaming".into()));
        }
        SHORT.iter().find_map(|&(q, k, a, ak, r)| { let l = leaf(q, k)?; Some((Msg::new().msg(a, Msg::new().msg(ak, Msg::new().uint(1, number(&l)).uint(2, r))).0, format!("question {q}.{k}"))) })
    }

    /// The oldest games ask here first of all where their saves go.
    pub fn orbit(&self, g: &Game, b: &[u8]) -> Option<(Vec<u8>, String)> {
        let f = Fields::of(b);
        let m = Msg::new().uint(1, f.num(1)?);
        Some(if f.has(12) { (m.msg(12, Msg::new().text(1, &g.saves(&self.who, self.product)).uint(2, 1)).0, "orbit: saves".into()) }
            else if f.has(2) { (m.msg(2, Msg::new().text(1, &self.who.name).text(2, "").text(3, "")).0, "orbit: account".into()) }
            else if f.has(3) { (m.msg(3, Msg::new().uint(2, 1)).0, "orbit: services, none".into()) }
            else { return None })
    }
}

/// Denuvo's questions; the number leads back to each.
#[derive(Debug, PartialEq)]
pub enum Aux<'a> { Hello(u64), Licence(u64, &'a [u8]), /// The licence it had is no good any more.
    Stale(u64), Burn(u64), Other }

pub fn aux(b: &[u8]) -> Aux<'_> {
    let f = Fields::of(b);
    let n = f.num(1).unwrap_or(0);
    let Some(a) = f.sub(3) else { return if f.has(2) { Aux::Hello(n) } else { Aux::Other } };
    match a.sub(2) {
        Some(t) => t.bytes(2).map_or(Aux::Other, |c| Aux::Licence(n, c)),
        None if a.has(1) => Aux::Stale(n),
        None if a.has(3) => Aux::Burn(n),
        None => Aux::Other,
    }
}
pub fn aux_hello(n: u64, process: u32) -> Vec<u8> { Msg::new().uint(1, n).msg(2, [3367, 3368, 3962].iter().fold(Msg::new().uint(1, 1).uint(2, process as u64), |m, &a| m.uint(3, a))).0 }
pub fn aux_stale(n: u64) -> Vec<u8> { Msg::new().uint(1, n).msg(3, Msg::new()).0 }
pub fn aux_burn(n: u64) -> Vec<u8> { Msg::new().uint(1, n).msg(3, Msg::new().msg(3, Msg::new().uint(2, 3).uint(3, 3))).0 }
pub fn aux_licence(n: u64, token: &[u8]) -> Vec<u8> { Msg::new().uint(1, n).msg(3, Msg::new().msg(2, Msg::new().uint(2, 1).uint(3, 0).bytes(4, token).bytes(5, b""))).0 }

#[cfg(test)]
mod tests {
    use super::*;

    fn game() -> Game { Game { exe: "Z:/g/sc/system/sc.exe".into(), root: "Z:/g/sc/".into(), language: "en-US".into(), saves: "C:/s/".into() } }
    fn session() -> Session {
        let p = |id, kind, key: &str| Product { id, kind, state: 3, owned: true, key: key.into(), ..Default::default() };
        Session { product: 109, who: Who { id: "u1".into(), name: "name".into(), shown: "shown".into(), mail: "e@x".into(), country: "US".into() }, ticket: "T".into(), app: "a-b".into(), all: vec![p(82, 1, "EXTRA"), p(109, 0, "KEY"), Product { id: 7, kind: 4, owned: true, ..Default::default() }] }
    }

    #[test]
    fn the_starter_may_go_on() {
        let ask = Msg::new().msg(1, Msg::new().msg(1, Msg::new().uint(1, 13389).uint(2, 109).text(10, "Z:\\g\\sc\\system\\sc.exe")));
        let (b, product) = game().start(&ask.0);
        let y = Fields::of(&b).sub(2).unwrap().sub(1).unwrap();
        assert_eq!((product, y.num(1), y.text(3), y.text(4), y.num(8)), (Some(109), Some(0), "Z:/g/sc//system/sc.exe".into(), "Z:/g/sc/".into(), Some(3)));
        assert_eq!(Fields::of(&game().start(b"").0).sub(2).unwrap().sub(1).unwrap().text(3), "Z:/g/sc//system/sc.exe");
        assert_eq!(process(&Msg::new().msg(2, Msg::new().uint(1, 109).uint(2, 4242).uint(5, 1)).0), (Some(109), Some(4242)));
        assert_eq!(process(&[0x12, 0x05, 0x10, 0x88, 0x04, 0x28, 0x01]), (None, Some(520)));
    }

    #[test]
    fn a_session_holds_account_products_and_ticket() {
        let b = session().begin(&game(), None);
        let i = Fields::of(&b).sub(1).unwrap();
        assert_eq!((i.num(1), i.num(4), i.nums(5), i.text(8)), (Some(1), Some(109), vec![82, 109], "T".into()));
        assert_eq!((i.sub(6).unwrap().num(1), i.sub(6).unwrap().text(2), i.sub(17).unwrap().text(1), i.sub(22).unwrap().text(1)), (Some(109), "KEY".into(), "C:/s/u1/109/".into(), "a-b".into()));
        assert_eq!((i.sub(2).unwrap().text(1), i.sub(2).unwrap().bytes(5), i.sub(14).unwrap().text(3), i.has(20)), ("u1".into(), Some(&b""[..]), "en-US".into(), false));
        // A game that names what it wants gets no more than that.
        let ask = Msg::new().msg(1, Msg::new().uint(1, 6145).uint(4, 1).uint(7, 1).uint(8, 0));
        let (product, wants) = signs_in(&ask.0).unwrap();
        assert_eq!((product, wants), (Some(6145), Some(Wants { storage: true, install: false })));
        let b = session().begin(&game(), wants);
        let i = Fields::of(&b).sub(1).unwrap();
        assert_eq!((i.has(14), i.has(17), i.has(20)), (false, true, true));
        assert_eq!(signs_in(&Msg::new().msg(1, Msg::new().uint(1, 5)).0), Some((Some(5), None))); assert_eq!(signs_in(&Msg::new().msg(13, Msg::new()).0), None);
    }

    #[test]
    fn questions_are_answered_with_their_number() {
        let (s, g) = (session(), game());
        let ask = |b: &[u8]| s.answer(&g, b).map(|a| a.0);
        let b = ask(&[0xba, 0x01, 0x06, 0x0a, 0x04, 0x08, 0x80, 0x80, 0x04]).unwrap();
        let l = Fields::of(&b).sub(15).unwrap().sub(1).unwrap();
        assert_eq!((l.num(1), l.num(2), l.subs(3).len(), Fields::of(l.subs(3)[0]).num(2), Fields::of(l.subs(3)[1]).num(2)), (Some(65536), Some(1), 2, Some(2), Some(1)));
        let b = ask(&[0x42, 0x08, 0x0a, 0x06, 0x08, 0x80, 0x80, 0x08, 0x10, 0x00]).unwrap();
        assert_eq!((Fields::of(&b).sub(5).unwrap().sub(1).unwrap().num(1), Fields::of(&b).sub(5).unwrap().sub(1).unwrap().num(2)), (Some(0x20000), Some(1)));
        let b = ask(&[0xda, 0x01, 0x06, 0x08, 0x80, 0x80, 0x08, 0x1a, 0x00]).unwrap();
        assert_eq!((Fields::of(&b).sub(20).unwrap().num(2), Fields::of(&b).sub(20).unwrap().sub(4).unwrap().num(1)), (Some(1), Some(0)));
        let b = ask(&[0x5a, 0x04, 0x0a, 0x02, 0x08, 0x07]).unwrap();
        let a = Fields::of(&b).sub(8).unwrap().sub(1).unwrap();
        assert_eq!((a.num(1), a.text(2), a.bytes(3), a.text(4), a.text(5)), (Some(7), "name".into(), Some(&b""[..]), "u1".into(), "e@x".into()));
        assert_eq!(Fields::of(&ask(&Msg::new().msg(13, Msg::new().bytes(1, b"")).0).unwrap()).sub(10).unwrap().sub(1).unwrap().num(1), Some(1));
        assert!(ask(&Msg::new().msg(40, Msg::new().uint(1, 1)).0).is_none());
        let o = |b: &[u8]| s.orbit(&g, b).unwrap().0;
        assert_eq!(Fields::of(&o(&[0x08, 0x01, 0x62, 0x03, 0x08, 0xcd, 0x01])).sub(12).unwrap().text(1), "C:/s/u1/109/");
        assert_eq!(Fields::of(&o(&Msg::new().uint(1, 3).msg(3, Msg::new().uint(1, 7)).0)).sub(3).unwrap().num(2), Some(1));
        assert!(s.orbit(&g, &Msg::new().uint(1, 4).0).is_none());
    }

    #[test]
    fn denuvo_is_told_apart() {
        let act = |m: Msg| Msg::new().uint(1, 5).msg(3, m).0;
        assert_eq!(aux(&Msg::new().uint(1, 1).msg(2, Msg::new().uint(1, 109)).0), Aux::Hello(1));
        assert_eq!(aux(&act(Msg::new().msg(2, Msg::new().bytes(2, b"c").uint(3, 0)))), Aux::Licence(5, b"c"));
        assert_eq!(aux(&act(Msg::new().msg(1, Msg::new()))), Aux::Stale(5)); assert_eq!(aux(&act(Msg::new().msg(3, Msg::new().bytes(2, b"t")))), Aux::Burn(5)); assert_eq!(aux(b""), Aux::Other);
        let b = aux_licence(5, b"token"); let a = Fields::of(&b).sub(3).unwrap().sub(2).unwrap();
        assert_eq!((a.num(2), a.num(3), a.bytes(4), a.bytes(5)), (Some(1), Some(0), Some(&b"token"[..]), Some(&b""[..])));
        assert_eq!(Fields::of(&aux_stale(5)).bytes(3), Some(&b""[..])); assert_eq!(Fields::of(&aux_burn(6)).sub(3).unwrap().sub(3).unwrap().num(3), Some(3));
        assert_eq!(Fields::of(&aux_hello(1, 9)).sub(2).unwrap().nums(3), [3367, 3368, 3962]);
    }
}
