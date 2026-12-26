//! Steam. The connection and the depot files are Bannerlator's engine (GPL-3.0, from WinNative's
//! `wn-steam-client`, see NOTICE.md); this folder puts it to use.

mod cloud;
mod guides;
mod info;
pub mod install;
mod library;
mod login;
mod places;
mod session;
mod start;
pub mod social;
mod stats;
#[cfg(test)]
mod tests;

use super::{says, text, Cloud, Installed, Offer, Owned, Res, Shop, SignIn, Start, Task, Vault, Wish};
use crate::emsg::EMsg;
use crate::pb::cmsg_client_get_app_ownership_ticket as own;
use crate::pb::cmsg_client_request_encrypted_app_ticket as sealed;
use serde_json::{json, Value};
use std::sync::Arc;

pub struct Steam { s: Arc<session::Session>, lib: Arc<library::Library>, sky: cloud::Sky, code: login::Code, social: Arc<social::Social>, running: std::sync::Mutex<Option<start::Running>> }

impl Steam {
    pub fn new(vault: Arc<dyn Vault>) -> Self { Steam::on(session::Session::new(vault)) }
    fn on(s: Arc<session::Session>) -> Self {
        let lib = Arc::new(library::Library::default());
        let social = Arc::new(social::Social::default());
        social.listen(&s);
        Steam { sky: cloud::Sky { session: s.clone(), library: lib.clone(), seen: Default::default() }, s, lib, code: Default::default(), social, running: Default::default() }
    }

    // ---- for the start of a game

    /// Our sign-in steps aside while Steam's own client plays with the account.
    pub fn pause(&self) { self.s.aside(true); }
    /// And comes back; at once when friends are to see it.
    pub fn resume(&self) -> Res<()> { self.s.aside(false); if self.s.social() { self.s.line()?; } Ok(()) }
    /// What an installed game's folder says about it. Asks Steam only for achievements it does not have yet.
    pub fn facts(&self, folder: &std::path::Path) -> install::Facts { install::facts(&self.s, folder) }
    /// Friends and chats; whoever runs Steam's own client fills them in meanwhile.
    pub fn social(&self) -> &Arc<social::Social> { &self.social }

    /// The proofs that the account has the game: Steam's plain one, and the one only the game's maker can open.
    fn ticket(&self, app: u32) -> Res<Value> {
        let b64 = |t: Vec<u8>| if t.is_empty() { Value::Null } else { json!(crate::base64::encode(&t)) };
        let plain = own::CMsgClientGetAppOwnershipTicketResponse::deserialize(&self.s.ask_once(EMsg::CLIENT_GET_APP_OWNERSHIP_TICKET, 0, own::CMsgClientGetAppOwnershipTicket { app_id: app }.serialize())?).filter(|t| t.eresult == 1).map(|t| t.ticket).unwrap_or_default();
        if plain.is_empty() { return Err(says("This account does not have the game")); }
        let sealed = self.s.ask_once(EMsg::CLIENT_REQUEST_ENCRYPTED_APP_TICKET, 0, sealed::CMsgClientRequestEncryptedAppTicket { app_id: app }.serialize()).ok().and_then(|b| sealed::CMsgClientRequestEncryptedAppTicketResponse::deserialize(&b)).map(|t| t.encrypted_app_ticket).unwrap_or_default();
        Ok(json!({ "ownership": b64(plain), "encrypted": b64(sealed) }))
    }
}

fn app(args: &Value) -> Res<u32> { args["app"].as_u64().map(|n| n as u32).or_else(|| args["app"].as_str()?.parse().ok()).filter(|&n| n > 0).ok_or_else(|| says("This is not a Steam game")) }

impl Shop for Steam {
    fn account(&self) -> Option<String> {
        if !self.s.signed_in() { return None; }
        Some([self.s.text("persona"), self.s.text("name")].into_iter().find(|n| !n.is_empty()).unwrap_or_else(|| "Steam".into()))
    }
    fn sign_in(&self) -> SignIn { SignIn::Steam }
    fn sign_out(&self) { self.s.forget(); self.s.drop_line(); self.social.forget(); }
    fn owned(&self) -> Res<Vec<Owned>> { let o = self.lib.owned(&self.s)?; self.s.renew(); Ok(o) }
    fn offer(&self, game: &Owned, language: Option<&str>) -> Res<Offer> { install::offer(&self.s, &self.lib, install::app(game)?, language) }
    fn install(&self, game: &Owned, wish: &Wish, task: &dyn Task) -> Res<Installed> { install::install(&self.s, &self.lib, install::app(game)?, wish, task) }
    fn newest(&self, game: &Owned) -> Res<Option<String>> { Ok(Some(info::build(self.lib.info(&self.s, install::app(game)?, true)?.as_ref())).filter(|b| !b.is_empty())) }
    fn prepare(&self, start: &mut Start, task: &dyn Task) -> Res<()> { self.begin(start, task) }
    fn cloud(&self) -> Option<&dyn Cloud> { Some(&self.sky) }

    fn more(&self, what: &str, args: &Value, task: &dyn Task) -> Res<Value> {
        let s = &self.s;
        match what {
            "login" => login::password(s, &self.code, &text(args, "name"), &text(args, "password"), task),
            "qr" => login::qr(s, &self.code, task),
            "guard" => { self.code.give(&text(args, "code")); Ok(Value::Null) }
            "free" => self.lib.add_free(s, app(args)?).map(|_| Value::Null),
            "achievements" if s.is_aside() && self.list_of_running(app(args)?).is_some() => Ok(self.list_of_running(app(args)?).unwrap_or_default()),
            "achievements" => stats::achievements(s, app(args)?, &text(args, "language")),
            "unlock" => stats::unlock(s, app(args)?, &stats::ids(args), &args["stats"]),
            "schema" => stats::schema(s, app(args)?),
            "friends" => self.social.friends(s, &self.lib),
            "chat" => self.social.chat(s, social::friend(&args["id"])?),
            "say" => self.social.say(s, social::friend(&args["id"])?, &text(args, "text")),
            // Whether the connection stands; "connect" makes it first.
            "connect" | "status" => {
                if what == "connect" && s.signed_in() && !s.is_aside() { s.line()?; }
                Ok(json!(if s.is_aside() { "game" } else if s.online() { "online" } else { "offline" }))
            }
            "social" => { let on = args["on"].as_bool().unwrap_or(false); if s.is_aside() { s.keep(json!({ "social": on })); self.tell_running(on); return Ok(Value::Null); } self.social.switch(s, on) }
            "file" => { let to = text(args, "to"); if to.is_empty() { return Err(says("The folder cannot be written")); } install::file(s, &self.lib, app(args)?, &text(args, "name"), to.as_ref(), task).map(|_| Value::Null) }
            // Where Steam's servers stand, which one is wanted, and how they and the network do.
            "places" => Ok(places::list(s)),
            "place" => { places::choose(s, &text(args, "id")); Ok(Value::Null) }
            "place_test" => Ok(places::test(s)),
            "network_test" => Ok(json!(places::network())),
            "guides" => guides::list(app(args)?),
            "guide" => guides::one(&text(args, "id")),
            "ticket" => self.ticket(app(args)?),
            // The only answer with the token in it; for the start of Steam's own client.
            "launch" => {
                if !s.signed_in() { return Err(super::Wrong::SignedOut); }
                if s.online() { s.renew(); }
                Ok(json!({ "name": s.text("name"), "id": s.text("id"), "token": s.text("token") }))
            }
            // Whether a game can start with Steam's client but without its servers.
            "offline" => Ok(json!(super::steam_start::offline_ready(text(args, "prefix").as_ref(), s.text("id").parse().unwrap_or(0), app(args)?))),
            "ended" => { self.end(true); Ok(Value::Null) }
            "pause" => { self.pause(); Ok(Value::Null) }
            "resume" => self.resume().map(|_| Value::Null),
            _ => Err(says("Steam does not have that")),
        }
    }
}
