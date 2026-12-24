//! What the account has: its licences, the apps in them, and Steam's descriptions of apps. The
//! steps are Bannerlator's (BlLibraryCrawler): licences, packages, tokens, descriptions.

use super::info::{self, Depot};
use super::session::Session;
use crate::cdn_client::CdnClient;
use crate::emsg::EMsg;
use crate::pb::cmsg_client_pics as pics;
use crate::pb::cmsg_client_request_free_license as free;
use crate::shop::{says, Owned, Res};
use crate::vdf::{self, KVNode};
use serde_json::json;
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Licences that ran out or were taken back: expired, cancelled (twice), locked.
const GONE: u32 = 0x8 | 0x10 | 0x20 | 0x400;
const FRESH: Duration = Duration::from_secs(600);

#[derive(Default)]
pub struct Library {
    /// The apps in each package; they hardly ever change while the app runs.
    packages: Mutex<HashMap<u32, Vec<u32>>>,
    infos: Mutex<HashMap<u32, (Instant, Arc<KVNode>)>>,
}

fn odd() -> crate::shop::Wrong { says("Steam gave an answer we do not understand") }

impl Library {
    /// All apps of the account; true = only borrowed from the family.
    pub fn licensed(&self, s: &Session) -> Res<HashMap<u32, bool>> {
        let me = s.id() as u32;
        let end = Instant::now() + Duration::from_secs(15);
        // Steam sends the list by itself after the sign-in.
        let all = loop {
            let l = s.line()?.rt.core().license_list();
            if !l.is_empty() || Instant::now() > end { break l; }
            std::thread::sleep(Duration::from_millis(100));
        };
        if all.is_empty() { return Err(says("Steam did not send your games. Try again")); }
        let all: Vec<_> = all.into_iter().filter(|l| l.flags & GONE == 0).collect();
        let new: Vec<_> = { let p = self.packages.lock().unwrap(); all.iter().filter(|l| !p.contains_key(&l.package_id)).map(|l| pics::PicsPackageInfoReq { packageid: l.package_id, access_token: l.access_token }).collect() };
        for some in new.chunks(100) {
            let a = products(s, some.to_vec(), vec![])?;
            let mut p = self.packages.lock().unwrap();
            for x in a.unknown_packageids { p.entry(x).or_default(); }
            for x in a.packages {
                let Some((_, root)) = vdf::parse_binary_package(&x.buffer) else { continue };
                p.insert(x.packageid, root.child("appids").map(|n| n.children.iter().map(|c| c.as_uint(0) as u32).filter(|&n| n > 0).collect()).unwrap_or_default());
            }
        }
        let p = self.packages.lock().unwrap();
        let mut out = HashMap::new();
        for l in &all {
            let lent = l.owner_id != 0 && me != 0 && l.owner_id != me;
            for a in p.get(&l.package_id).into_iter().flatten() { out.entry(*a).and_modify(|x| *x &= lent).or_insert(lent); }
        }
        Ok(out)
    }

    /// Steam's descriptions, in small portions; what Steam does not tell is left out.
    fn read(&self, s: &Session, apps: &[u32], mut each: impl FnMut(u32, KVNode)) -> Res<()> {
        let mut tokens = HashMap::new();
        for some in apps.chunks(200) {
            let a = s.ask(EMsg::CLIENT_PICS_ACCESS_TOKEN_REQUEST, 0, pics::CMsgClientPICSAccessTokenRequest { packageids: vec![], appids: some.to_vec() }.serialize())?;
            for t in pics::CMsgClientPICSAccessTokenResponse::deserialize(&a).ok_or_else(odd)?.app_access_tokens { tokens.insert(t.appid, t.access_token); }
        }
        for some in apps.chunks(25) {
            let ask = some.iter().map(|&appid| pics::PicsAppInfoReq { appid, access_token: tokens.get(&appid).copied().unwrap_or(0), only_public_obsolete: false }).collect();
            for a in products(s, vec![], ask)?.apps {
                let Some(root) = vdf::parse_auto(&a.buffer) else { continue };
                let root = if root.name.eq_ignore_ascii_case("appinfo") { root } else { root.child("appinfo").cloned().unwrap_or(root) };
                each(a.appid, root);
            }
        }
        Ok(())
    }

    /// Descriptions of a few apps; `new` = not from memory.
    pub fn infos(&self, s: &Session, apps: &[u32], new: bool) -> Res<HashMap<u32, Arc<KVNode>>> {
        let mut out = HashMap::new();
        if !new { let m = self.infos.lock().unwrap(); for a in apps { if let Some((t, i)) = m.get(a) { if t.elapsed() < FRESH { out.insert(*a, i.clone()); } } } }
        let missing: Vec<u32> = apps.iter().copied().filter(|a| !out.contains_key(a)).collect();
        if !missing.is_empty() { self.read(s, &missing, |a, i| { out.insert(a, Arc::new(i)); })?; }
        let mut m = self.infos.lock().unwrap();
        m.retain(|_, x| x.0.elapsed() < FRESH);
        for a in missing { if let Some(i) = out.get(&a) { m.insert(a, (Instant::now(), i.clone())); } }
        Ok(out)
    }
    pub fn info(&self, s: &Session, app: u32, new: bool) -> Res<Arc<KVNode>> { self.infos(s, &[app], new)?.remove(&app).ok_or_else(|| says("Steam does not know this game any more")) }

    pub fn owned(&self, s: &Session) -> Res<Vec<Owned>> {
        let has = self.licensed(s)?;
        let mut apps: Vec<u32> = has.keys().copied().collect();
        apps.sort_unstable();
        let mut out = vec![];
        self.read(s, &apps, |app, i| {
            let title = info::text(&i, "common/name");
            // A trial version is of no use beside the full game.
            if title.is_empty() || !info::playable(app, &i) || info::trial_of(&i).is_some_and(|g| has.contains_key(&g)) { return; }
            let mut data = json!({});
            if has[&app] { data["lent"] = json!(true); }
            if info::trial_of(&i).is_some() { data["trial"] = json!(true); }
            let art = |slot: &str, file: &str| Some(picture(app, &i, slot, file));
            out.push(Owned { app: app.to_string(), title, cover: art("library_capsule", "library_600x900_2x.jpg"), wide: art("library_hero", "library_hero.jpg"), logo: art("library_logo", "logo.png"), steam: Some(app), data });
        })?;
        out.sort_by_cached_key(|g| g.title.to_lowercase());
        Ok(out)
    }

    /// Fills in the content of parts that stand with another app.
    pub fn follow(&self, s: &Session, depots: &mut Vec<Depot>) -> Res<()> {
        for d in depots.iter_mut().filter(|d| d.manifest == 0) {
            let mut from = d.from;
            for _ in 0..4 {
                if from == 0 { break; }
                let Some(i) = self.infos(s, &[from], false)?.remove(&from) else { break };
                match info::elsewhere(&i, d.id) { Ok((m, size, load)) => { (d.manifest, d.size, d.download, d.app) = (m, size, load, from); break; } Err(next) => from = next }
            }
        }
        depots.retain(|d| d.manifest > 0);
        Ok(())
    }

    /// Adds a game that costs nothing to the account.
    pub fn add_free(&self, s: &Session, app: u32) -> Res<()> {
        let a = s.ask(EMsg::CLIENT_REQUEST_FREE_LICENSE, 0, free::CMsgClientRequestFreeLicense { appids: vec![app] }.serialize())?;
        let a = free::CMsgClientRequestFreeLicenseResponse::deserialize(&a).ok_or_else(odd)?;
        if !a.is_granted() { return Err(says("Steam does not give this game for free here")); }
        // The new licence comes by itself, a moment later.
        for _ in 0..80 {
            let l = s.line()?.rt.core().license_list();
            if a.granted_packageids.iter().all(|p| l.iter().any(|x| x.package_id == *p)) { break; }
            std::thread::sleep(Duration::from_millis(100));
        }
        Ok(())
    }
}

/// The published picture, else the name it usually has.
fn picture(app: u32, i: &KVNode, slot: &str, usual: &str) -> String {
    let one = |size: &str| info::at(i, &format!("common/library_assets_full/{slot}/{size}")).and_then(|n| n.child("english").map(|e| e.as_string("")).or_else(|| n.children.first().map(|c| c.as_string("")))).filter(|p| !p.is_empty() && p.contains('.') && !p.contains("..") && !p.contains(':') && !p.starts_with('/'));
    format!("https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/{app}/{}", one("image2x").or_else(|| one("image")).unwrap_or_else(|| usual.into()))
}

fn products(s: &Session, packages: Vec<pics::PicsPackageInfoReq>, apps: Vec<pics::PicsAppInfoReq>) -> Res<pics::CMsgClientPICSProductInfoResponse> {
    let ask = pics::CMsgClientPICSProductInfoRequest { packages, apps, ..Default::default() }.serialize();
    let mut a = pics::CMsgClientPICSProductInfoResponse::deserialize(&s.ask(EMsg::CLIENT_PICS_PRODUCT_INFO_REQUEST, 0, ask)?).ok_or_else(odd)?;
    // Long descriptions come over the web instead.
    let host = a.http_host.clone();
    let far: Vec<_> = a.apps.iter_mut().filter(|x| !x.missing_token && x.buffer.is_empty() && !x.sha.is_empty() && !host.is_empty()).collect();
    let far = Mutex::new(far.into_iter());
    std::thread::scope(|t| for _ in 0..6 { t.spawn(|| {
        let web = CdnClient::new("");
        let mut line = web.open_connection();
        loop {
            let Some(x) = far.lock().unwrap().next() else { break };
            if let Some(b) = web.fetch_appinfo_with_connection(&mut line, &host, x.appid, &x.sha, Duration::from_secs(30)) { x.buffer = b; }
        }
    }); });
    Ok(a)
}

/// The set of apps, for asking whether an extra belongs to the account.
pub fn ids(has: &HashMap<u32, bool>) -> HashSet<u32> { has.keys().copied().collect() }
