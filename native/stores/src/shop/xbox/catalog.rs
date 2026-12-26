//! What the account may play, and what Microsoft's public catalog says about it. The rules for
//! owned / Game Pass come from Bannerlator's and DroidDeck's XboxCatalog.kt (GPL-3.0).

use super::super::{http, says, Owned, Res};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashSet};

pub const CATALOG: &str = "https://displaycatalog.mp.microsoft.com/v7.0/products";
pub const LISTS: &str = "https://catalog.gamepass.com/sigls/v2";
/// PC Game Pass and Game Pass Ultimate.
const PLANS: [&str; 6] = ["CFQ7TTC0KGQ8", "CFQ7TTC0KHS0", "CFQ7TTC0P85B", "CFQ7TTC0K5DJ", "CFQ7TTC0K6L8", "CFQ7TTC10QFD"];

pub fn is_id(s: &str) -> bool { s.len() == 12 && s.bytes().all(|b| b.is_ascii_uppercase() || b.is_ascii_digit()) }
pub fn list(v: &Value) -> &[Value] { v.as_array().map_or(&[], Vec::as_slice) }

/// Seconds since 1970 of "2026-12-23T17:00:00.123Z" or with "+01:00".
pub fn time(s: &str) -> Option<i64> {
    let n = |a: usize, b: usize| s.get(a..b)?.parse::<i64>().ok();
    let (y, m, d) = (n(0, 4)?, n(5, 7)?, n(8, 10)?);
    let (y, m) = if m > 2 { (y, m - 3) } else { (y - 1, m + 9) };
    let days = 365 * y + y.div_euclid(4) - y.div_euclid(100) + y.div_euclid(400) + (153 * m + 2) / 5 + d - 1 - 719_468;
    let zone = s.get(19..)?.trim_start_matches(|c: char| c == '.' || c.is_ascii_digit());
    let off = if zone == "Z" { 0 } else { let sign = match zone.get(..1)? { "+" => 1, "-" => -1, _ => return None }; sign * (zone.get(1..3)?.parse::<i64>().ok()? * 3600 + zone.get(4..6)?.parse::<i64>().ok()? * 60) };
    Some(days * 86_400 + n(11, 13)? * 3600 + n(14, 16)? * 60 + n(17, 19)? - off)
}

/// The products of an account: id -> "owned" or "gamepass". What is unclear counts as not owned.
pub fn access(library: &Value, now: i64) -> Res<BTreeMap<String, &'static str>> {
    if library["schema"] != 1 || !library["entitlements"].is_array() { return Err(says("Xbox gave an answer we do not understand")); }
    let lasts = |r: &Value| r["status"] == "Active" && r["endDate"].as_str().and_then(time).is_some_and(|t| t > now);
    let plan = |id: &str| PLANS.contains(&id);
    let (mut rows, mut twice) = (BTreeMap::new(), HashSet::new());
    for r in list(&library["entitlements"]) {
        let Some(id) = r["productId"].as_str().filter(|i| is_id(i)) else { continue };
        if rows.insert(id, r).is_some() { twice.insert(id); }
    }
    rows.retain(|id, _| !twice.contains(id));
    let good = |r: &Value| lasts(r) && r["isTrial"] == false && r["special"] == false && r["sharingSource"] == "None";
    // The list of subscriptions counts where the plan itself is not among the products.
    let subscribed = |id: &str| rows.get(id).map_or_else(|| list(&library["subscriptions"]).iter().any(|s| s["productId"] == id && lasts(s)), |r| good(r));
    let kind = |id: &str| -> Option<&'static str> {
        let mut at = id;
        for _ in 0..16 {
            let r = rows.get(at).filter(|r| good(r))?;
            match r["satisfiedByProductId"].as_str().filter(|p| !p.is_empty()) {
                None => return (!plan(at)).then_some("owned"),
                Some(p) if plan(p) => return subscribed(p).then_some("gamepass"),
                Some(p) => at = p,
            }
        }
        None
    };
    Ok(rows.keys().filter_map(|id| Some((id.to_string(), kind(id)?))).collect())
}

/// An entry without what nobody here reads: prices and rights, ten times the rest. There may be a thousand.
fn slim(mut p: Value) -> Value {
    let skus = p["DisplaySkuAvailabilities"].as_array_mut().map(std::mem::take).unwrap_or_default();
    let skus: Vec<Value> = skus.into_iter().map(|mut s| { let mut p = s["Sku"]["Properties"].take(); json!({ "Sku": { "Properties": { "IsTrial": p["IsTrial"], "IsPreOrder": p["IsPreOrder"], "Packages": p["Packages"].take(), "BundledSkus": p["BundledSkus"].take() } } }) }).collect();
    let text = json!({ "ProductTitle": p["LocalizedProperties"][0]["ProductTitle"], "Images": p["LocalizedProperties"][0]["Images"].take() });
    json!({ "ProductId": p["ProductId"], "ProductType": p["ProductType"], "LocalizedProperties": [text], "DisplaySkuAvailabilities": skus })
}

/// The catalog's entries for these products, in the phone's language where there is one.
pub fn products(base: &str, ids: &[String], market: &str, language: &str) -> Res<Vec<Value>> {
    let ids: Vec<&str> = ids.iter().map(String::as_str).filter(|i| is_id(i)).collect();
    let batches: Vec<_> = ids.chunks(20).collect();
    let next = std::sync::atomic::AtomicUsize::new(0);
    let work = || -> Res<Vec<Value>> {
        let mut out = vec![];
        while let Some(b) = batches.get(next.fetch_add(1, std::sync::atomic::Ordering::Relaxed)) {
            let mut a = http::json(http::client().get(format!("{base}?bigIds={}&market={market}&languages={language},{},en-us,neutral", b.join(","), language.split('-').next().unwrap_or("en"))))?;
            let all = a["Products"].as_array_mut().map(std::mem::take).unwrap_or_default();
            out.extend(all.into_iter().filter(|p| p["ProductId"].as_str().is_some_and(|i| b.contains(&i))).map(slim));
        }
        Ok(out)
    };
    std::thread::scope(|s| {
        let all: Vec<_> = (0..batches.len().min(6)).map(|_| s.spawn(work)).collect();
        let mut out = vec![];
        for t in all { out.extend(t.join().unwrap_or_else(|_| Err(says("The catalog could not be read")))?); }
        Ok(out)
    })
}

/// The PC package: what it is called, which build of it, and its size.
#[derive(Debug, Clone, PartialEq)]
pub struct Package { pub content: String, pub build: String, pub bytes: u64 }

pub fn package(product: &Value) -> Option<Package> {
    if product["ProductType"] != "Game" { return None; }
    let skus = list(&product["DisplaySkuAvailabilities"]).iter().map(|a| &a["Sku"]["Properties"]).filter(|p| p["IsTrial"] != true && p["IsPreOrder"] != true);
    skus.flat_map(|p| list(&p["Packages"]))
        .filter(|p| p["PackageFormat"].as_str().is_some_and(|f| f.eq_ignore_ascii_case("msixvc")) && list(&p["PlatformDependencies"]).iter().any(|d| d["PlatformName"] == "Windows.Desktop"))
        .filter_map(|p| {
            let id = |k: &str| p[k].as_str().filter(|s| s.len() == 36 && s.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-')).map(str::to_ascii_lowercase);
            let bytes = p["MaxDownloadSizeInBytes"].as_u64().unwrap_or(0);
            // The catalog has no version numbers for these packages, but each build has a name of its own.
            Some(Package { content: id("ContentId")?, build: id("PackageId").map_or_else(|| bytes.to_string(), |b| b[..8].into()), bytes })
        }).max_by_key(|p| p.bytes)
}

/// The games a bundle ("Standard Edition") stands for; the package is theirs.
pub fn bundled(product: &Value) -> Vec<String> {
    let all: Vec<&Value> = list(&product["DisplaySkuAvailabilities"]).iter().flat_map(|a| list(&a["Sku"]["Properties"]["BundledSkus"])).collect();
    let mut out = vec![];
    for b in all { if let Some(id) = b["BigId"].as_str().filter(|i| is_id(i)) { if !out.iter().any(|o| o == id) { out.push(id.to_string()); } } }
    out
}

fn picture(product: &Value, kinds: &[&str], size: &str) -> Option<String> {
    let all = list(&product["LocalizedProperties"][0]["Images"]);
    let uri = kinds.iter().find_map(|k| all.iter().find(|i| i["ImagePurpose"] == *k)?["Uri"].as_str())?;
    let uri = if uri.starts_with("//") { format!("https:{uri}") } else { uri.to_string() };
    uri.starts_with("https://store-images.").then(|| format!("{uri}?q=90&{size}"))
}

/// What Microsoft streams: to everyone with Game Pass, and all that can be streamed by whoever owns it.
#[derive(Debug, Default)]
pub struct Cloud { pub pass: HashSet<String>, pub all: HashSet<String> }
impl Cloud {
    /// The public lists, by the numbers Better xCloud (redphx, MIT) knows them by.
    pub fn load(base: &str, market: &str) -> Res<Cloud> {
        let read = |id: &str| -> Res<HashSet<String>> {
            let a = http::json(http::client().get(format!("{base}?id={id}&language=en-us&market={market}")))?;
            Ok(list(&a).iter().filter_map(|p| p["id"].as_str()).map(str::to_uppercase).filter(|i| is_id(i)).collect())
        };
        Ok(Cloud { pass: read("29a81209-df6f-41fd-a528-2ae6b91f719c")?, all: read("ce573635-7c18-4d0c-9d68-90b932393470")? })
    }
    fn streams(&self, id: &str, access: &str) -> bool { self.pass.contains(id) || access == "owned" && self.all.contains(id) }
}

fn join(g: &mut Owned, cloud: Option<&str>, access: &str) {
    if g.data["cloud"].is_null() { g.data["cloud"] = json!(cloud); }
    if access == "owned" { g.data["access"] = json!("owned"); }
}

/// "Gears 5 Game of the Year Edition" is Gears 5, but "Call of Duty: Black Ops 7" not the program "Call of Duty".
fn same_game(a: &str, b: &str) -> bool {
    let k = |t: &str| t.to_lowercase().chars().filter(|c| c.is_alphanumeric()).collect::<String>();
    let (a, b) = (k(a), k(b));
    let rest = a.strip_prefix(b.as_str()).or(b.strip_prefix(a.as_str()));
    rest.is_some_and(|r| r.is_empty() || ["edition", "basegame", "chapters", "gamepreview"].iter().any(|w| r.contains(w)))
}

/// All games of the account, one per package, and those that can only be streamed. `data`: `content` when it can
/// be installed, `cloud` (the product that is streamed) when it can be streamed, `access` "owned" or "gamepass".
pub fn games(base: &str, access: &BTreeMap<String, &'static str>, cloud: &Cloud, market: &str, language: &str) -> Res<Vec<Owned>> {
    let mut known: BTreeMap<String, Value> = BTreeMap::new();
    let load = |ids: Vec<String>| -> Res<Vec<Value>> { products(base, &ids, market, language) };
    for p in load(access.keys().cloned().collect())? { known.insert(p["ProductId"].as_str().unwrap_or_default().into(), p); }
    let inner: HashSet<String> = known.values().filter(|p| p["ProductType"] == "Game" && package(p).is_none()).flat_map(bundled).filter(|i| !known.contains_key(i)).collect();
    let more = load(inner.into_iter().collect())?;
    let own: Vec<String> = known.keys().cloned().collect();
    for p in more { known.insert(p["ProductId"].as_str().unwrap_or_default().into(), p); }

    let title = |p: &Value| p["LocalizedProperties"][0]["ProductTitle"].as_str().map(str::trim).filter(|t| !t.is_empty()).map(String::from);
    let entry = |app: &str, shown: &Value, data: Value| Some(Owned {
        app: app.into(), title: title(shown)?,
        cover: picture(shown, &["Poster", "TitledPoster", "BrandedKeyArt", "BoxArt"], "w=600"), wide: picture(shown, &["SuperHeroArt", "Hero", "TitledHeroArt"], "w=1280"), logo: None, steam: None, data,
    });
    let mut out: BTreeMap<String, Owned> = BTreeMap::new();
    let mut streamed: Vec<Owned> = vec![];
    // First those with a package of their own, then what only bundles bring.
    for direct in [true, false] {
        for id in &own {
            let whole = &known[id];
            if package(whole).is_some() != direct { continue; }
            let games: Vec<&Value> = if direct { vec![whole] } else { bundled(whole).iter().filter_map(|i| known.get(i)).filter(|p| package(p).is_some()).collect() };
            let mut left = true;
            for g in &games {
                let Some(p) = package(g) else { continue };
                let app = g["ProductId"].as_str().unwrap_or_default();
                let cloud = [app, id.as_str()].into_iter().find(|i| cloud.streams(i, access[id]));
                let shown = if games.len() == 1 { whole } else { *g };
                // What is streamed or owned of a game that is here already may be an edition of it.
                let edition = direct || games.len() == 1 && same_game(&title(whole).unwrap_or_default(), &title(g).unwrap_or_default());
                let cloud = cloud.filter(|_| edition || cloud == Some(app));
                if edition { left = false; }
                match out.get_mut(&p.content) {
                    Some(o) => join(o, cloud, if games.len() == 1 { access[id] } else { "" }),
                    None => if let Some(o) = entry(app, if edition { shown } else { g }, json!({ "content": p.content, "market": market, "access": access[id], "cloud": cloud })) { out.insert(p.content, o); },
                }
            }
            // Only for consoles, or something of its own that merely comes with a game for the PC.
            if left && whole["ProductType"] == "Game" && cloud.streams(id, access[id]) { streamed.extend(entry(id, whole, json!({ "market": market, "access": access[id], "cloud": id }))); }
        }
    }
    let mut out: Vec<Owned> = out.into_values().collect();
    // Microsoft lists a game's editions for PC and console apart. Here they are one, and owned when either is.
    let key = |t: &str| t.to_lowercase().chars().filter(|c| c.is_alphanumeric()).collect::<String>();
    streamed.sort_by_key(|g| g.data["access"] != "owned");
    let here = out.len();
    for s in streamed {
        let k = key(&s.title);
        let (mut found, more) = (false, out.len());
        for (i, g) in out.iter_mut().enumerate().take(more) {
            if key(&g.title) != k { continue; }
            found = true;
            if i >= here { continue; }
            join(g, s.data["cloud"].as_str(), s.data["access"].as_str().unwrap_or_default());
        }
        if !found { out.push(s); }
    }
    out.sort_by_key(|g| g.title.to_lowercase());
    Ok(out)
}
