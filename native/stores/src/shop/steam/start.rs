//! The start of a Steam game: what `steam_start` needs from the account and the game, and what
//! comes back while it runs.

use super::super::steam_start::{self as go, Account, Controller, Game, Input, Watch};
use super::super::{door, Res, Start, Task, Wrong};
use super::social::{Friend, Said};
use super::{info, stats, Steam};
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};

/// The game being played.
pub struct Running { app: u32, watch: Arc<Watch>, lite: bool, start: Start, list: Arc<Mutex<Value>> }

/// An achievement as the player reads it.
fn told(app: u32, all: &Value, id: &str, language: &str) -> Value {
    let a = all.as_array().into_iter().flatten().find(|a| a["name"] == id).cloned().unwrap_or(Value::Null);
    let word = |v: &Value| v.as_str().or(v[language].as_str()).or(v["english"].as_str()).unwrap_or_default().to_string();
    let (name, icon) = (word(&a["displayName"]), a["icon"].as_str().and_then(|i| i.strip_prefix("img/")).filter(|i| !i.starts_with("steam_default")).map(|i| stats::picture(app, i)));
    json!({ "id": id, "name": if name.is_empty() { id.into() } else { name }, "text": word(&a["description"]), "icon": icon })
}

fn friend(v: &Value, sure: bool) -> Option<Friend> {
    let n = |k: &str| v[k].as_i64().unwrap_or(0);
    let id = v["sid"].as_str()?.parse().ok()?;
    // Until it has asked, Steam's client calls everybody offline.
    let state = match n("state") { _ if !sure && n("k") == 0 => "offline", 0 | 7 => "offline", _ if n("app") > 0 => "game", 2..=4 => "away", _ => "online" };
    (n("rel") == 3 || n("rel") == 0 && sure).then(|| Friend { id, name: v["name"].as_str().unwrap_or_default().into(), avatar: String::new(), state, game: v["rp"].as_str().filter(|r| !r.is_empty()).map(Into::into) })
}

impl Steam {
    fn me(&self) -> Option<Account> { Some(Account { name: self.s.text("name"), id: self.s.text("id").parse().ok()?, token: Some(self.s.text("token")).filter(|t| !t.is_empty())? }) }

    pub(super) fn begin(&self, start: &mut Start, task: &dyn Task) -> Res<()> {
        self.end(false);
        let f = self.facts(&start.folder);
        let app = if f.app > 0 { f.app } else { start.app.parse().unwrap_or(0) };
        let how = start.options.get("start").and_then(Value::as_str).filter(|h| !h.is_empty()).unwrap_or("lite").to_string();
        let lite = how == "lite";
        // Steam's client needs no server then, and the account stays with us.
        let offline = lite && start.on("offline", false);
        if offline && !go::offline_ready(&start.prefix, self.me().ok_or(Wrong::SignedOut)?.id, app) { return Err(super::super::says(go::NOT_READY)); }
        // Steam's client starts a game only when it believes these to be installed; Wine has its own.
        let parts = if lite && !f.redist.is_empty() { self.lib.info(&self.s, info::REDIST, false).ok().map(|i| (info::build(&i), info::shared(&i, &f.redist))) } else { None };
        let input = match start.options.get("input").and_then(Value::as_str) { Some("on") => Input::On, Some("off") => Input::Off, _ => Input::Auto };
        let (actions, kind) = if lite && input != Input::Off { self.lib.info(&self.s, app, false).map(|i| info::controller(&i)).unwrap_or_default() } else { Default::default() };
        let game = Game {
            servers: if lite && !offline { self.s.near() } else { vec![] }, parts, controller: Controller { input, actions, kind },
            app, title: f.title, folder: f.dir, depots: f.depots, vac: f.vac, language: if lite { f.client_language } else { f.language.clone() }, shared: f.sources.into_iter().map(|s| (s.0, s.1)).collect(), achievements: f.achievements.clone(), dlc: f.dlc,
        };
        let (social, all, language) = (self.social.clone(), f.achievements, f.language);
        let f_language = language.clone();
        // While Steam's own client has the account, the list from before the start is shown.
        let list = Arc::new(Mutex::new(if lite { stats::achievements(&self.s, app, &f_language).unwrap_or(Value::Null) } else { Value::Null }));
        let earned = list.clone();
        let watch = Watch::new(start, app, Arc::new(move |what, v| match what {
            "achievement" => {
                let id = v["id"].as_str().unwrap_or_default();
                let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
                if let Some(a) = earned.lock().unwrap().as_array_mut().and_then(|l| l.iter_mut().find(|a| a["id"] == id)) { a["time"] = json!(now); }
                door::event("STEAM", "achievement", &told(app, &all, id, &language));
            }
            "friends" => for x in v["list"].as_array().into_iter().flatten().filter_map(|x| friend(x, false)) { social.set_friend(x); },
            "persona" => if let Some(x) = friend(if v["friend"].is_object() { &v["friend"] } else { v }, true) { social.set_friend(x); },
            "chat_in" => if let (Some(id), Some(t)) = (v["sid"].as_str().and_then(|i| i.parse().ok()), v["text"].as_str()) { social.message(id, Said { mine: false, text: t.into(), time: v["ts"].as_u64().unwrap_or(0) * 1000 }); },
            _ => { let (text, wrong) = said(what, v); if !text.is_empty() { door::event("STEAM", "start", &json!({ "text": text, "wrong": wrong })); } }
        }));
        match how.as_str() {
            "lite" => {
                if self.s.online() && !offline { self.s.renew(); }
                let me = self.me().ok_or(Wrong::SignedOut)?;
                go::lite(start, &me, &game, self.s.social(), watch.port, task)?;
                // Two sign-ins with one account would push each other out.
                if !offline { self.pause(); }
            }
            "goldberg" => go::goldberg(start, self.me().as_ref(), &game, task)?,
            _ => go::unpatch(&start.folder)?,
        }
        let watch = Arc::new(watch);
        if lite { let w = watch.clone(); self.social.set_relay(Some(Box::new(move |id, text| w.say(&json!({ "cmd": "chat_send", "sid": id.to_string(), "text": text }))))); }
        *self.running.lock().unwrap() = Some(Running { app, watch, lite, start: start.clone(), list });
        Ok(())
    }

    /// After the game, or before the next one.
    pub(super) fn end(&self, share: bool) {
        let Some(r) = self.running.lock().unwrap().take() else { return };
        self.social.set_relay(None);
        if r.lite { let _ = self.resume(); }
        // What was earned with Goldberg counts at Steam, too, as soon as there is a connection.
        else if share && self.s.signed_in() { let ids: Vec<String> = go::earned(&r.start, r.app).into_iter().collect(); if !ids.is_empty() { let _ = stats::unlock(&self.s, r.app, &ids, &Value::Null); } }
        drop(r.watch);
    }

    /// The achievements of the game that Steam's own client runs.
    pub(super) fn list_of_running(&self, app: u32) -> Option<Value> { self.running.lock().unwrap().as_ref().filter(|r| r.lite && r.app == app).map(|r| r.list.lock().unwrap().clone()).filter(Value::is_array) }

    /// Friends were switched on or off while a game runs.
    pub(super) fn tell_running(&self, on: bool) { if let Some(r) = self.running.lock().unwrap().as_ref().filter(|r| r.lite && on) { r.watch.say(&json!({ "cmd": "friends_on" })); } }
}

/// The agent's words for the loading screen, and whether that was the end of it.
fn said(what: &str, v: &Value) -> (String, bool) {
    match what {
        "started" => ("Signing in to Steam".into(), false),
        "logged_in" => ("Starting with Steam".into(), false),
        "login_failed" if v["reason"] == "OfflineNotReady" => (go::NOT_READY.into(), true),
        "login_failed" => (format!("Steam did not accept the sign-in ({})", v["eresult"].as_i64().unwrap_or(0)), true),
        // It is then started without Steam's help, under the same sign-in.
        "launch_refused" => ("Starting the game directly".into(), false),
        "insecure_fallback" if v["vac"] == true => ("Started without Steam's protection. Servers with VAC will refuse".into(), false),
        "session_lost" => ("The connection to Steam broke off".into(), false),
        _ => (String::new(), false),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn news_of_the_agent_is_understood() {
        let all = json!([{ "name": "A", "displayName": { "english": "First", "german": "Erster" }, "description": "Do it", "icon": "img/a.jpg" }]);
        let t = told(480, &all, "A", "german");
        assert_eq!((t["name"].as_str(), t["text"].as_str()), (Some("Erster"), Some("Do it")));
        assert!(t["icon"].as_str().unwrap().ends_with("/apps/480/a.jpg"));
        assert_eq!(told(480, &json!([]), "B", "")["name"], "B");
        let f = friend(&json!({ "sid": "76561198000000005", "name": "x", "state": 1, "rel": 3, "app": 0, "k": 1 }), false).unwrap();
        assert_eq!((f.id, f.state), (76561198000000005, "online"));
        assert!(friend(&json!({ "sid": "76561198000000005", "rel": 1, "k": 1 }), false).is_none());
        assert!(said("login_failed", &json!({ "eresult": 5 })).1);
    }
}
