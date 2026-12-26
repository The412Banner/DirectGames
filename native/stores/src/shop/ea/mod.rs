//! EA's games without EA's program: we sign the user in, get the licence for this phone and answer the
//! game in the program's place while it runs. EA's servers and the game notice no difference.
//!
//! The protocols are as DroidDeck (Kurt Himebauch, GPL-3.0) speaks them, which rests on Maxima by
//! ArmchairDevelopers (GPL-3.0); the questions in the .gql files are EA's own.

mod account;
mod code;
mod game;
mod licence;
mod lsx;
mod machine;
mod xml;

use super::{says, text, Installed, Offer, Owned, Res, Shop, SignIn, Start, Task, Vault, Wish, Wrong};
use account::{millis, Account, CLIENT, PASS};
use serde_json::{json, Value};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

pub struct Ea { me: Arc<Account>, port: u16, live: Mutex<Option<lsx::Server>> }

/// Lines for the game's log; they never hold a pass or a name.
fn log(to: PathBuf) -> impl Fn(&str) + Send + Sync + Clone + 'static {
    let at = std::time::Instant::now();
    move |t: &str| if !to.as_os_str().is_empty() { if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(&to) { let _ = writeln!(f, "{:8.3} {t}", at.elapsed().as_secs_f32()); } }
}

/// The running game's player.
struct Player { me: Arc<Account>, name: (String, String, String), content: String, machine: Option<String>, pass: (String, u64) }
impl lsx::Who for Player {
    fn me(&self) -> (String, String, String) { self.name.clone() }
    fn code(&self, client: &str, scope: &str) -> Option<String> { self.me.mint(client, "code", scope, &[]) }
    fn pass(&self) -> Option<String> { if !self.pass.0.is_empty() && self.pass.1 > millis() { return Some(self.pass.0.clone()); } self.me.mint(CLIENT, "token", PASS, &[("token_format", "OPAQUE"), ("expires_in", "14400")]) }
    fn licence(&self, ticket: &str, engine: &str) -> Option<String> {
        let l = licence::ask(&self.me.web, &self.me.token().ok()?, &self.content, self.machine.as_ref()?, &[("requestToken", ticket), ("requestType", engine)]).ok()?;
        Some(l.token().to_string()).filter(|t| !t.is_empty())
    }
    fn rights(&self, group: &str) -> Vec<Value> {
        let ask = json!({ "productIds": [], "includeChildGroups": false, "groupNames": [group], "entitlementTag": "", "pageSize": 100, "pageNumber": 1 });
        self.me.token().and_then(|t| self.me.graph(&t, account::RIGHTS, ask)).ok().and_then(|v| v["me"]["sdkEntitlements"]["entitlements"].as_array().cloned()).unwrap_or_default()
    }
}

impl Ea {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Ea { me: Arc::new(Account::new(vault)), port: lsx::PORT, live: Default::default() } }

    /// Everything the game of `start` needs; ours answers from now on. `machine`: see [`machine`].
    fn begin(&self, start: &mut Start, machine: &Value, to: PathBuf) -> Res<()> {
        let log = log(to);
        *self.live.lock().unwrap_or_else(|e| e.into_inner()) = None;
        let g = game::look(&start.folder, &start.language).ok_or_else(|| says("This is not a game of EA"))?;
        let mut content = g.contents[0].clone();
        log(&format!("{} {}, contents {}, offers {}, {}", g.title, g.version, g.contents.join(" "), g.offers.join(" "), g.locale));
        let access = self.me.token()?;
        let core = licence::core(&start.folder, &start.exe);
        let old = core.as_deref().is_some_and(licence::old);
        let generation = core.as_deref().map_or(1, licence::generation);
        let lacks = machine::missing(machine);
        log(&format!("activation {}, generation {generation}{}{}", if core.is_some() { "yes" } else { "no" }, if old { ", of 2012" } else { "" }, if lacks.is_empty() { String::new() } else { format!(", Windows did not say: {}", lacks.join(" ")) }));
        let sum = lacks.is_empty().then(|| machine::hash(machine, generation));

        let life: u64 = if old { 14_400 } else { 550 };
        let pass = self.me.mint(CLIENT, "token", PASS, &[("token_format", "OPAQUE"), ("expires_in", &life.to_string())]).unwrap_or_default();
        log(if pass.is_empty() { "no pass from EA" } else { "pass from EA" });
        if let Some(core) = &core {
            let sum = sum.as_ref().ok_or_else(|| says("Windows did not answer"))?;
            // A game has numbers for all its editions, and the account owns one or two of them.
            let all: Vec<Res<()>> = std::thread::scope(|t| {
                let one = |c: &String| { let (c, access, web, d) = (c.clone(), &access, &self.me.web, start.drive_c()); t.spawn(move || licence::ask(web, access, &c, sum, &[]).and_then(|l| l.write(core, &d))) };
                g.contents.iter().map(one).collect::<Vec<_>>().into_iter().map(|h| h.join().unwrap_or_else(|_| Err(says("EA refused the licence")))).collect()
            });
            for (c, r) in g.contents.iter().zip(&all) { log(&match r { Ok(()) => format!("licence for {c}"), Err(e) => format!("no licence for {c}: {e}") }); }
            match all.iter().position(Res::is_ok) {
                Some(i) => content = g.contents[i].clone(),
                // That it is not owned says the least.
                None => return Err(all.into_iter().filter_map(Res::err).min_by_key(|e| *e == says(licence::NOT_OWNED)).unwrap_or_else(|| says("EA refused the licence"))),
            }
        }

        let v = self.me.read();
        let (user, persona, name) = (text(&v, "user"), text(&v, "persona"), text(&v, "name"));
        let served = lsx::Served { title: g.title.clone(), version: g.version.clone(), locale: g.locale.clone(), ids: [g.contents.clone(), g.offers.clone()].concat() };
        let who = Player { me: self.me.clone(), name: (name.clone(), user.clone(), persona), content: content.clone(), machine: sum, pass: (pass.clone(), millis() + (life - 30) * 1000) };
        let server = lsx::Server::start(self.port, served, Box::new(who), Box::new(log.clone())).map_err(|_| says("Another app is in the way of EA's games"))?;
        *self.live.lock().unwrap_or_else(|e| e.into_inner()) = Some(server);

        start.registry.extend(game::registry(&g, &start.folder));
        game::sleeper(start)?;
        let (y, m, d, ..) = account::clock(millis());
        let id = code::hex(&rand::random::<[u8; 16]>());
        let id = [&id[..8], &id[8..12], &id[12..16], &id[16..20], &id[20..]].join("-");
        let offer = &g.offers[0];
        for (k, v) in [
            ("EAAuthCode", "unavailable"), ("EAEgsProxyIpcPort", "0"), ("EAEntitlementSource", "EA"), ("EAExternalSource", "EA"), ("EAFreeTrialGame", "false"), ("EAGameLocale", &g.locale),
            ("EAGenericAuthToken", if old && !pass.is_empty() { &pass } else { &access }), ("EALaunchCode", "unavailable"), ("EALaunchOwner", "EA"), ("EALaunchEAID", &name), ("EALaunchEnv", "production"), ("EALaunchOfflineMode", "false"),
            ("EALsxPort", &self.port.to_string()), ("EARtPLaunchCode", &code::day_code(y, m, d).to_string()), ("EASecureLaunchTokenTemp", &user), ("EASteamProxyIpcPort", "0"), ("OriginSessionKey", &id), ("ContentId", &content),
            ("EAOnErrorExitRetCode", "1"), ("EAConnectionId", offer), ("EALicenseToken", offer), ("EALaunchUserAuthToken", &pass), ("EAAccessTokenJWS", &access),
        ] { start.env.push((k.into(), v.into())); }
        Ok(())
    }
}

impl Shop for Ea {
    fn account(&self) -> Option<String> { self.me.name() }
    fn sign_in(&self) -> SignIn { SignIn::Web { url: self.me.page(), agent: None, reads: false } }
    fn signed(&self, url: &str, _page: Option<&str>) -> Res<bool> { self.me.signed(url) }
    fn sign_out(&self) { self.me.out(); }
    fn owned(&self) -> Res<Vec<Owned>> { self.me.token().map(|_| vec![]) }
    fn offer(&self, _: &Owned, _: Option<&str>) -> Res<Offer> { Err(says("This store does not have that")) }
    fn install(&self, _: &Owned, _: &Wish, _: &dyn Task) -> Res<Installed> { Err(says("This store does not have that")) }
    fn newest(&self, _: &Owned) -> Res<Option<String>> { Ok(None) }

    /// "game": the folder of the EA game a program belongs to, or nothing. "ask": the file with the questions
    /// for Windows, or nothing when it has answered before. "begin": as `prepare`. "ended": ours goes.
    fn more(&self, what: &str, args: &Value, _: &dyn Task) -> Res<Value> {
        let prefix = PathBuf::from(text(args, "prefix"));
        let key = text(args, "machine");
        Ok(match what {
            "game" => json!(game::folder(Path::new(&text(args, "exe"))).filter(|f| game::look(f, "").is_some())),
            "ask" => if machine::known(&prefix, &key).is_some() { Value::Null } else { json!(machine::questions(&prefix)?) },
            "begin" => {
                let mut s = Start::read(args);
                let machine = machine::known(&prefix, &key).unwrap_or_else(|| machine::answers(&prefix, &key));
                self.begin(&mut s, &machine, text(args, "log").into()).inspect_err(|_| *self.live.lock().unwrap_or_else(|e| e.into_inner()) = None)?;
                s.write()
            }
            "ended" => { *self.live.lock().unwrap_or_else(|e| e.into_inner()) = None; Value::Null }
            _ => return Err(says("This store does not have that")),
        })
    }
}

#[cfg(test)]
mod tests;
