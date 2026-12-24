//! What the account owns, and what Epic gives away this week.

use super::{Epic, Item};
use crate::shop::http::{client, json, refusal};
use crate::shop::{says, Owned, Res};
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Mutex;

const LIBRARY: &str = "https://library-service.live.use1a.on.epicgames.com/library/api/public/items";
const CATALOG: &str = "https://catalog-public-service-prod06.ol.epicgames.com/catalog/api/shared/namespace";
const FREE: &str = "https://store-site-backend-static-ipv4.ak.epicgames.com/freeGamesPromotions";

pub fn text(v: &Value, k: &str) -> String { v[k].as_str().unwrap_or_default().into() }

/// `Owned::data`: "ns", "id"; "needs" ("ubisoft", "ea"); "saves", "saves_in", "saves_out" (Epic's folder
/// pattern for cloud saves and its lists of names); "args"; "ovt", "online" (true or absent); "dlc": [[app, ns, id, title]].
pub fn item(game: &Owned) -> Item { Item { app: game.app.clone(), space: text(&game.data, "ns"), id: text(&game.data, "id"), title: game.title.clone() } }
pub fn dlc(game: &Owned) -> Vec<Item> {
    let words = |v: &Value| v.as_array().and_then(|a| <[Value; 4]>::try_from(a.clone()).ok()).map(|a| a.map(|w| w.as_str().unwrap_or_default().to_string()));
    game.data["dlc"].as_array().into_iter().flatten().filter_map(words).map(|[app, space, id, title]| Item { app, space, id, title }).collect()
}

fn picture(entry: &Value, kinds: &[&str]) -> Option<String> {
    let all = entry["keyImages"].as_array()?;
    kinds.iter().find_map(|k| all.iter().find(|i| i["type"] == *k)?["url"].as_str().filter(|u| u.starts_with("http"))).map(|u| u.replace(' ', "%20"))
}

fn game(it: &Item, entry: &Value) -> Owned {
    let said = |k: &str| entry["customAttributes"][k]["value"].as_str().map(str::trim).filter(|s| !s.is_empty());
    let mut data = Map::from_iter([("ns".to_string(), json!(it.space)), ("id".to_string(), json!(it.id))]);
    let other = said("ThirdPartyManagedApp").or(said("ThirdPartyManagedProvider")).unwrap_or_default().to_lowercase();
    if other.contains("ubisoft") || said("partnerLinkType") == Some("ubisoft") { data.insert("needs".into(), json!("ubisoft")); }
    else if other == "origin" || other.contains("ea app") { data.insert("needs".into(), json!("ea")); }
    for (k, names) in [("saves", ["CloudSaveFolder", "CloudSaveFolder_Windows"]), ("saves_in", ["CloudIncludeList"; 2]), ("saves_out", ["CloudExcludeList"; 2]), ("args", ["AdditionalCommandLine"; 2])] {
        if let Some(v) = names.iter().find_map(|n| said(n)) { data.insert(k.into(), json!(v)); }
    }
    if said("OwnershipToken").is_some_and(|v| v.eq_ignore_ascii_case("true")) { data.insert("ovt".into(), json!(true)); }
    if said("CanRunOffline").is_some_and(|v| v.eq_ignore_ascii_case("false")) { data.insert("online".into(), json!(true)); }
    Owned {
        app: it.app.clone(), title: it.title.clone(), steam: None, data: Value::Object(data),
        cover: picture(entry, &["DieselGameBoxTall", "OfferImageTall", "DieselStoreFrontTall", "Thumbnail"]),
        wide: picture(entry, &["DieselGameBox", "OfferImageWide", "DieselStoreFrontWide", "Featured"]),
        logo: picture(entry, &["DieselGameBoxLogo", "ProductLogo"]),
    }
}

/// Takes the library's entries (with Epic's description of each) apart into games and what belongs to them.
fn sort(items: Vec<Item>, entries: &HashMap<String, Value>) -> Vec<Owned> {
    let none = Value::Null;
    let (mut games, mut extras): (Vec<(Item, Owned)>, Vec<(Item, String)>) = (vec![], vec![]);
    for mut it in items {
        let e = entries.get(&it.id).unwrap_or(&none);
        if let Some(t) = e["title"].as_str().filter(|t| !t.trim().is_empty()) { it.title = t.trim().into(); }
        let is = |kind: &str| e["categories"].as_array().is_some_and(|c| c.iter().any(|c| c["path"].as_str().is_some_and(|p| p.split('/').next() == Some(kind))));
        if is("mods") { continue; }
        let main = e["mainGameItem"].as_object().map(|m| m.get("id").and_then(Value::as_str).unwrap_or_default().to_string());
        match main {
            Some(m) => extras.push((it, m)),
            None if (is("addons") || is("digitalextras")) && !is("games") => extras.push((it, String::new())),
            None => { let g = game(&it, e); games.push((it, g)); }
        }
    }
    let mut dlc: HashMap<usize, Vec<Value>> = HashMap::new();
    for (x, main) in extras {
        // One that does not name its game belongs to the only one in its corner of the shop.
        let mut near = games.iter().enumerate().filter(|(_, g)| if main.is_empty() { g.0.space == x.space } else { g.0.id == main });
        if let (Some((n, _)), None) = (near.next(), near.next()) { dlc.entry(n).or_default().push(json!([x.app, x.space, x.id, x.title])); }
    }
    for (n, d) in dlc { games[n].1.data["dlc"] = Value::Array(d); }
    let mut games: Vec<Owned> = games.into_iter().map(|g| g.1).collect();
    games.sort_by_key(|g| g.title.to_lowercase());
    games
}

/// One page of the library: its games for Windows and where the next page begins.
fn page(v: &Value, out: &mut Vec<Item>, seen: &mut HashSet<String>) -> Res<Option<String>> {
    for r in v["records"].as_array().ok_or_else(|| says("The store gave an answer we do not understand"))? {
        let it = Item { app: text(r, "appName"), space: text(r, "namespace"), id: text(r, "catalogItemId"), title: text(r, "sandboxName") };
        let windows = r["platform"].as_array().map_or(true, |p| p.is_empty() || p.iter().any(|p| p == "Windows" || p == "Win32"));
        // Unreal Engine's own things, and developers' private corners.
        if it.app.is_empty() || it.app == "1" || !windows || matches!(it.space.as_str(), "ue" | "89efe5924d3d467c839449ab6ab52e7f") || r["sandboxType"] == "PRIVATE" { continue; }
        let title = if it.title.is_empty() || it.title == "Live" { it.app.clone() } else { it.title.clone() };
        if seen.insert(it.app.clone()) { out.push(Item { title, ..it }); }
    }
    Ok(v["responseMetadata"]["nextCursor"].as_str().filter(|c| !c.is_empty()).map(Into::into))
}

impl Epic {
    pub(super) fn library(&self) -> Res<Vec<Owned>> {
        let (mut items, mut seen, mut next) = (vec![], HashSet::new(), None::<String>);
        loop {
            let v = self.json(|c, _| {
                let r = c.get(self.url(LIBRARY)).query(&[("includeMetadata", "true")]);
                match &next { Some(n) => r.query(&[("cursor", n)]), None => r }
            })?.map_err(|r| refusal(&r))?;
            let after = page(&v, &mut items, &mut seen)?;
            if after.is_none() || after == next { break; }
            next = after;
        }
        let entries = self.describe(&items)?;
        Ok(sort(items, &entries))
    }

    /// Epic's descriptions by their number, several games of one corner at once, eight questions at a time.
    fn describe(&self, items: &[Item]) -> Res<HashMap<String, Value>> {
        let mut corners: HashMap<&str, Vec<&str>> = HashMap::new();
        for i in items.iter().filter(|i| !i.space.is_empty() && !i.id.is_empty()) { corners.entry(&i.space).or_default().push(&i.id); }
        let work: Vec<(&str, &[&str])> = corners.iter().flat_map(|(s, ids)| ids.chunks(20).map(move |c| (*s, c))).collect();
        let (at, found, wrong) = (AtomicUsize::new(0), Mutex::new(HashMap::new()), Mutex::new(None));
        std::thread::scope(|s| {
            for _ in 0..work.len().min(8) {
                s.spawn(|| while let Some((space, ids)) = work.get(at.fetch_add(1, Ordering::Relaxed)) {
                    if super::hold(&wrong).is_some() { return; }
                    let ask = || self.json(|c, _| {
                        let ids: Vec<(&str, &str)> = ids.iter().map(|i| ("id", *i)).collect();
                        c.get(self.url(&format!("{CATALOG}/{space}/bulk/items"))).query(&ids).query(&[("includeDLCDetails", "false"), ("includeMainGameDetails", "true"), ("country", "US"), ("locale", "en")])
                    });
                    // A hiccup among hundreds of questions is usual.
                    match ask().or_else(|_| ask()) {
                        Ok(Ok(Value::Object(o))) => super::hold(&found).extend(o),
                        Ok(_) => {} // not in the shop any more; the library's own name has to do
                        Err(e) => *super::hold(&wrong) = Some(e),
                    }
                });
            }
        });
        match wrong.into_inner() { Ok(Some(e)) => Err(e), _ => Ok(found.into_inner().unwrap_or_default()) }
    }

    /// This week's gifts: [{title, text, cover, wide, url, until}]. No account needed.
    pub(super) fn free(&self, country: &str) -> Res<Value> {
        Ok(gifts(&json(client().get(self.url(FREE)).query(&[("locale", "en-US"), ("country", country), ("allowCountries", country)]))?))
    }
}

fn gifts(v: &Value) -> Value {
    v["data"]["Catalog"]["searchStore"]["elements"].as_array().into_iter().flatten().filter_map(|e| {
        let offers = e["promotions"]["promotionalOffers"].as_array()?.iter().flat_map(|o| o["promotionalOffers"].as_array().into_iter().flatten());
        let offer = offers.into_iter().find(|o| o["discountSetting"]["discountPercentage"] == 0)?;
        let mapped = |v: &Value| v.as_array().and_then(|m| m.iter().find(|m| m["pageType"] == "productHome")?["pageSlug"].as_str().map(String::from));
        let slug = mapped(&e["catalogNs"]["mappings"]).or_else(|| mapped(&e["offerMappings"])).or_else(|| e["productSlug"].as_str().map(|s| s.trim_end_matches("/home").to_string())).filter(|s| !s.is_empty());
        Some(json!({
            "title": e["title"], "text": e["description"], "until": offer["endDate"],
            "cover": picture(e, &["OfferImageTall", "DieselStoreFrontTall", "DieselGameBoxTall", "Thumbnail"]), "wide": picture(e, &["OfferImageWide", "DieselStoreFrontWide", "Thumbnail"]),
            "url": slug.map_or("https://store.epicgames.com/en-US/free-games".into(), |s| format!("https://store.epicgames.com/en-US/p/{s}")),
        }))
    }).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_library_is_sorted_into_games_and_what_belongs_to_them() {
        let v = json!({ "responseMetadata": { "nextCursor": "x" }, "records": [
            { "appName": "Bird", "namespace": "n1", "catalogItemId": "c1", "platform": ["Windows", "Mac"], "sandboxName": "Bird Game" },
            { "appName": "BirdHat", "namespace": "n1", "catalogItemId": "c2" },
            { "appName": "BirdMusic", "namespace": "n1", "catalogItemId": "c3" },
            { "appName": "Gone", "namespace": "n2", "catalogItemId": "c4", "sandboxName": "Gone Home" },
            { "appName": "MacOnly", "namespace": "n3", "catalogItemId": "c5", "platform": ["Mac"] },
            { "appName": "Engine", "namespace": "ue", "catalogItemId": "c6" },
            { "appName": "Secret", "namespace": "n4", "catalogItemId": "c7", "sandboxType": "PRIVATE" },
            { "appName": "Race", "namespace": "n5", "catalogItemId": "c8" },
            { "appName": "Climb", "namespace": "n6", "catalogItemId": "c9" },
            { "appName": "Bird", "namespace": "n1", "catalogItemId": "c1" },
        ]});
        let (mut items, mut seen) = (vec![], HashSet::new());
        assert_eq!(page(&v, &mut items, &mut seen).unwrap().as_deref(), Some("x"));
        let entries: HashMap<String, Value> = serde_json::from_value(json!({
            "c1": { "title": "The Bird", "categories": [{ "path": "games" }], "keyImages": [{ "type": "DieselGameBoxTall", "url": "https://i/a tall.png" }, { "type": "DieselGameBox", "url": "https://i/w" }, { "type": "DieselGameBoxLogo", "url": "https://i/l" }],
                "customAttributes": { "CloudSaveFolder": { "type": "STRING", "value": "{AppData}/Bird" }, "OwnershipToken": { "value": "true" }, "CanRunOffline": { "value": "false" }, "AdditionalCommandLine": { "value": " -x " } } },
            "c2": { "title": "A Hat", "mainGameItem": { "id": "c1" }, "categories": [{ "path": "addons" }] },
            "c3": { "title": "Songs", "categories": [{ "path": "digitalextras/soundtrack" }] },
            "c8": { "title": "Race", "customAttributes": { "ThirdPartyManagedApp": { "value": "The EA App" } } },
            "c9": { "title": "Climb", "customAttributes": { "partnerLinkType": { "value": "ubisoft" } } },
        })).unwrap();
        let all = sort(items, &entries);
        assert_eq!(all.iter().map(|g| g.title.as_str()).collect::<Vec<_>>(), ["Climb", "Gone Home", "Race", "The Bird"]);
        let bird = &all[3];
        assert_eq!((bird.app.as_str(), bird.cover.as_deref(), bird.wide.as_deref(), bird.logo.as_deref()), ("Bird", Some("https://i/a%20tall.png"), Some("https://i/w"), Some("https://i/l")));
        assert_eq!(bird.data, json!({ "ns": "n1", "id": "c1", "saves": "{AppData}/Bird", "args": "-x", "ovt": true, "online": true, "dlc": [["BirdHat", "n1", "c2", "A Hat"], ["BirdMusic", "n1", "c3", "Songs"]] }));
        assert_eq!(dlc(bird)[0], Item { app: "BirdHat".into(), space: "n1".into(), id: "c2".into(), title: "A Hat".into() });
        assert_eq!((&all[0].data["needs"], &all[2].data["needs"]), (&json!("ubisoft"), &json!("ea")));
    }

    #[test]
    fn only_what_is_free_right_now_is_a_gift() {
        let e = |title: &str, now: Value, soon: Value| json!({ "title": title, "description": "Fly", "catalogNs": { "mappings": [{ "pageSlug": "bird", "pageType": "productHome" }] }, "keyImages": [{ "type": "Thumbnail", "url": "https://i/t" }], "promotions": { "promotionalOffers": now, "upcomingPromotionalOffers": soon } });
        let offer = |p: u32| json!([{ "promotionalOffers": [{ "endDate": "2026-12-30T16:00:00.000Z", "discountSetting": { "discountPercentage": p } }] }]);
        let v = json!({ "data": { "Catalog": { "searchStore": { "elements": [e("Bird", offer(0), json!([])), e("Half", offer(50), json!([])), e("Later", json!([]), offer(0)), { "title": "Never", "promotions": null }] } } } });
        assert_eq!(gifts(&v), json!([{ "title": "Bird", "text": "Fly", "until": "2026-12-30T16:00:00.000Z", "cover": "https://i/t", "wide": "https://i/t", "url": "https://store.epicgames.com/en-US/p/bird" }]));
    }
}
