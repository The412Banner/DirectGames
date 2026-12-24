//! Achievements and stats of the account, and what Goldberg needs to know about them. How Steam
//! keeps them (bits in stats) is as in Bannerlator's SteamAchievementStore; Goldberg's files are as
//! its own `generate_emu_config` and GameNative write them.

use super::info::{at, language, number, text};
use super::session::{refused, Session};
use crate::emsg::EMsg;
use crate::pb::cinventory as items;
use crate::pb::cmsg_client_get_user_stats as get;
use crate::pb::cmsg_client_store_user_stats as set;
use crate::shop::{http, says, strings, Res};
use crate::vdf::{self, KVNode};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashMap};

struct One { stat: u32, bit: u32, name: String, title: Texts, about: Texts, hidden: bool, icon: String, gray: String }
/// The same words in several languages.
type Texts = Vec<(String, String)>;

struct Stats { crc: u32, now: HashMap<u32, u32>, times: HashMap<u32, Vec<u32>>, root: Option<KVNode> }

fn texts(n: Option<&KVNode>) -> Texts {
    let Some(n) = n else { return vec![] };
    if n.is_object() { n.children.iter().map(|c| (c.name.to_lowercase(), c.as_string(""))).filter(|t| t.0 != "token" && !t.1.is_empty()).collect() } else { vec![("english".into(), n.as_string(""))] }
}
fn say(t: &Texts, l: &str) -> String { t.iter().find(|t| t.0 == l).or_else(|| t.iter().find(|t| t.0 == "english")).or(t.first()).map(|t| t.1.clone()).unwrap_or_default() }

impl Stats {
    fn load(s: &Session, app: u32) -> Res<Stats> {
        let ask = get::CMsgClientGetUserStats { game_id: app as u64, steam_id_for_user: { s.line()?; s.id() } };
        Stats::read(&s.ask(EMsg::CLIENT_GET_USER_STATS, 0, ask.serialize())?)
    }
    fn read(b: &[u8]) -> Res<Stats> {
        let a = get::CMsgClientGetUserStatsResponse::deserialize(b).ok_or_else(|| says("Steam gave an answer we do not understand"))?;
        // A game without any says so with "fail" and no list.
        if a.eresult != 1 && a.eresult != 2 { return Err(refused(a.eresult)); }
        Ok(Stats { crc: a.crc_stats, now: a.stats.iter().map(|s| (s.stat_id, s.stat_value)).collect(), times: a.achievement_blocks.into_iter().map(|b| (b.achievement_id, b.unlock_time)).collect(), root: vdf::parse_binary(&a.schema) })
    }
    fn entries(&self) -> &[KVNode] { self.root.as_ref().and_then(|r| r.child("stats").or_else(|| r.children.iter().find_map(|c| c.child("stats")))).map_or(&[], |n| &n.children) }
    fn all(&self) -> Vec<One> {
        self.entries().iter().filter_map(|s| Some((s.name.parse::<u32>().ok()?, s.child("bits")?))).flat_map(|(stat, bits)| bits.children.iter().filter_map(move |b| {
            let name = text(b, "name");
            let pic = |k: &str| [text(b, &format!("display/{k}")), text(b, k)].into_iter().find(|t| !t.is_empty()).unwrap_or_default();
            Some(One { stat, bit: b.name.parse().ok().filter(|&n| n < 32)?, title: texts(at(b, "display/name")), about: texts(at(b, "display/desc")), hidden: text(b, "display/hidden") == "1", icon: pic("icon"), gray: pic("icon_gray"), name }).filter(|o| !o.name.is_empty())
        })).collect()
    }
    /// When it was unlocked, in seconds; 0 = it is not.
    fn time(&self, o: &One) -> u32 {
        let t = self.times.get(&o.stat).and_then(|t| t.get(o.bit as usize)).copied().unwrap_or(0);
        if t == 0 && self.now.get(&o.stat).copied().unwrap_or(0) >> o.bit & 1 == 1 { 1 } else { t }
    }
}

pub fn picture(app: u32, file: &str) -> Value { if file.is_empty() { Value::Null } else { json!(format!("https://cdn.fastly.steamstatic.com/steamcommunity/public/images/apps/{app}/{file}")) } }

pub fn achievements(s: &Session, app: u32, lang: &str) -> Res<Value> {
    let st = Stats::load(s, app)?;
    let all = st.all();
    let share = if all.is_empty() { HashMap::new() } else { percent(&http::json(http::client().get(format!("https://api.steampowered.com/ISteamUserStats/GetGlobalAchievementPercentagesForApp/v2/?gameid={app}"))).unwrap_or(Value::Null)) };
    Ok(shown(app, &st, &all, &share, &language(lang)))
}
fn shown(app: u32, st: &Stats, all: &[One], share: &HashMap<String, f64>, l: &str) -> Value {
    all.iter().map(|o| { let title = say(&o.title, l); json!({ "id": o.name, "name": if title.is_empty() { &o.name } else { &title }, "text": say(&o.about, l), "icon": picture(app, &o.icon), "gray": picture(app, &o.gray), "time": st.time(o) as u64 * 1000, "hidden": o.hidden, "percent": share.get(&o.name) }) }).collect()
}
fn percent(v: &Value) -> HashMap<String, f64> {
    // Steam sends the number as text at times.
    v["achievementpercentages"]["achievements"].as_array().into_iter().flatten().filter_map(|a| Some((a["name"].as_str()?.to_string(), a["percent"].as_f64().or_else(|| a["percent"].as_str()?.parse().ok())?))).collect()
}

/// Which stats change to unlock `ids` and to reach `more`; and the ids Steam does not know.
fn changes(st: &Stats, ids: &[String], more: &Value) -> (BTreeMap<u32, u32>, Vec<String>) {
    let all = st.all();
    let (mut out, mut unknown) = (BTreeMap::new(), vec![]);
    for id in ids {
        let Some(o) = all.iter().find(|o| o.name == *id) else { unknown.push(id.clone()); continue };
        let now = st.now.get(&o.stat).copied().unwrap_or(0);
        if now >> o.bit & 1 == 0 { *out.entry(o.stat).or_insert(now) |= 1 << o.bit; }
    }
    for (name, v) in more.as_object().into_iter().flatten() {
        let Some((e, id)) = st.entries().iter().find(|e| e.child("bits").is_none() && text(e, "name") == *name).and_then(|e| Some((e, e.name.parse::<u32>().ok()?))) else { unknown.push(name.clone()); continue };
        let Some(v) = v.as_f64() else { continue };
        let now = st.now.get(&id).copied();
        let (bits, less) = if matches!(kind(e), "int") { (v as i32 as u32, now.is_some_and(|n| (v as i32) < n as i32)) } else { ((v as f32).to_bits(), now.is_some_and(|n| (v as f32) < f32::from_bits(n))) };
        if now != Some(bits) && !(less && number(e, "incrementonly") == 1) { out.insert(id, bits); }
    }
    (out, unknown)
}
fn kind(e: &KVNode) -> &'static str { match text(e, "type").to_lowercase().as_str() { "2" | "float" => "float", "3" | "avgrate" => "avgrate", _ => "int" } }

/// Unlocks on the account what was earned without Steam. Nothing is ever locked again.
pub fn unlock(s: &Session, app: u32, ids: &[String], more: &Value) -> Res<Value> {
    let st = Stats::load(s, app)?;
    let (new, unknown) = changes(&st, ids, more);
    if !new.is_empty() {
        let me = s.id();
        let ask = set::CMsgClientStoreUserStats2 { game_id: app as u64, settor_steam_id: me, settee_steam_id: me, crc_stats: st.crc, stats: new.iter().map(|(&stat_id, &stat_value)| set::Stat { stat_id, stat_value }).collect() };
        let a = set::CMsgClientStoreUserStatsResponse::deserialize(&s.ask(EMsg::CLIENT_STORE_USER_STATS_2, app, ask.serialize())?).map_or(2, |a| a.eresult);
        if a != 1 { return Err(refused(a)); }
    }
    Ok(json!({ "stored": ids.iter().filter(|i| !unknown.contains(i)).collect::<Vec<_>>(), "unknown": unknown }))
}

/// Goldberg's files as JSON, and the addresses of the pictures they name.
pub fn schema(s: &Session, app: u32) -> Res<Value> {
    let st = Stats::load(s, app)?;
    let mut out = files(app, &st);
    // Things of Steam's inventory; most games have none.
    let digest = s.service("Inventory.GetItemDefMeta#1", items::CInventoryGetItemDefMetaRequest { appid: app }.serialize()).ok().and_then(|b| items::CInventoryGetItemDefMetaResponse::deserialize(&b)).map(|m| m.digest).filter(|d| !d.is_empty());
    let archive = digest.and_then(|d| crate::cdn_client::CdnClient::new("").fetch_item_def_archive(app, &d, std::time::Duration::from_secs(30))).and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or(Value::Null);
    (out["items"], out["default_items"]) = inventory(&archive);
    Ok(out)
}
/// Goldberg's achievements.json alone.
pub fn achievements_file(s: &Session, app: u32) -> Res<Value> { Ok(files(app, &Stats::load(s, app)?)["achievements"].take()) }
fn files(app: u32, st: &Stats) -> Value {
    let all = st.all();
    let mut pictures = Map::new();
    let mut img = |f: &str, usual: &str| { if f.is_empty() { return format!("img/{usual}"); } let n = format!("img/{f}"); pictures.insert(n.clone(), picture(app, f)); n };
    let words = |t: &Texts| Value::Object(t.iter().map(|(l, w)| (l.clone(), json!(w))).collect());
    let achievements: Vec<Value> = all.iter().map(|o| json!({ "name": o.name, "displayName": words(&o.title), "description": words(&o.about), "hidden": u8::from(o.hidden), "icon": img(&o.icon, "steam_default_icon_unlocked.jpg"), "icon_gray": img(&o.gray, "steam_default_icon_locked.jpg") })).collect();
    let stats: Vec<Value> = st.entries().iter().filter(|e| e.child("bits").is_none() && !text(e, "name").is_empty()).map(|e| json!({ "name": text(e, "name"), "type": kind(e), "default": Some(text(e, "default")).filter(|d| !d.is_empty()).unwrap_or_else(|| "0".into()), "global": "0" })).collect();
    let earned: Map<String, Value> = all.iter().map(|o| (o.name.clone(), json!({ "earned": st.time(o) > 0, "earned_time": st.time(o) }))).collect();
    let values: Map<String, Value> = st.entries().iter().filter(|e| e.child("bits").is_none()).filter_map(|e| { let v = *st.now.get(&e.name.parse().ok()?)?; Some((text(e, "name"), if kind(e) == "int" { json!(v as i32) } else { json!(f32::from_bits(v)) })) }).collect();
    json!({ "achievements": achievements, "stats": stats, "earned": earned, "values": values, "pictures": pictures })
}
fn inventory(a: &Value) -> (Value, Value) {
    let (mut all, mut first) = (Map::new(), Map::new());
    for i in a.as_array().into_iter().flatten() {
        let Some(id) = i["itemdefid"].as_u64().or_else(|| i["itemdefid"].as_str()?.parse().ok()) else { continue };
        all.insert(id.to_string(), i.as_object().into_iter().flatten().map(|(k, v)| (k.clone(), json!(v.as_str().map_or_else(|| v.to_string(), Into::into)))).collect::<Map<_, _>>().into());
        if matches!(i["type"].as_str(), None | Some("item")) { first.insert(id.to_string(), json!(1)); }
    }
    (all.into(), first.into())
}

pub fn ids(args: &Value) -> Vec<String> { strings(&args["ids"]) }

#[cfg(test)]
pub mod tests {
    use super::*;
    use crate::proto_wire::Writer;

    /// Binary VDF as Steam sends it: texts and folders are enough.
    pub fn binary(n: &KVNode) -> Vec<u8> {
        fn go(n: &KVNode, out: &mut Vec<u8>) {
            out.push(u8::from(!n.is_object()));
            out.extend(n.name.bytes().chain([0]));
            if n.is_object() { for c in &n.children { go(c, out); } out.push(8); } else { out.extend(n.as_string("").bytes().chain([0])); }
        }
        let mut out = vec![];
        go(n, &mut out);
        out.push(8);
        out
    }

    pub fn answer() -> Vec<u8> {
        let schema = super::super::info::tests::vdf(r#""480" { "stats" {
            "1" { "type" "4" "bits" {
                "0" { "name" "FIRST" "display" { "name" { "english" "First" "german" "Erster" } "desc" { "english" "Do it" } "hidden" "0" "icon" "a.jpg" "icon_gray" "b.jpg" } }
                "3" { "name" "SECRET" "display" { "name" "Hidden one" "hidden" "1" } } } }
            "2" { "type" "1" "name" "kills" "default" "5" "incrementonly" "1" }
            "3" { "type" "2" "name" "speed" } } }"#);
        let mut out = vec![];
        let mut w = Writer::new(&mut out);
        w.int32_field(2, 1);
        w.uint32_field(3, 99);
        w.bytes_field(4, &binary(&schema));
        for (id, v) in [(1u32, 1u32), (2, 10)] { let mut b = vec![]; let mut s = Writer::new(&mut b); s.uint32_field(1, id); s.uint32_field(2, v); w.submessage_field(5, &b); }
        let mut b = vec![];
        let mut s = Writer::new(&mut b);
        s.uint32_field(1, 1);
        for t in [1_700_000_000u32, 0, 0, 0] { s.tag(2, crate::proto_wire::WireType::Fixed32); s.raw_bytes(&t.to_le_bytes()); }
        w.submessage_field(6, &b);
        out
    }

    #[test]
    fn achievements_are_read_and_shown() {
        let st = Stats::read(&answer()).unwrap();
        let all = st.all();
        let v = shown(480, &st, &all, &percent(&json!({ "achievementpercentages": { "achievements": [{ "name": "FIRST", "percent": "12.5" }] } })), "german");
        assert_eq!(v[0], json!({ "id": "FIRST", "name": "Erster", "text": "Do it", "icon": "https://cdn.fastly.steamstatic.com/steamcommunity/public/images/apps/480/a.jpg", "gray": "https://cdn.fastly.steamstatic.com/steamcommunity/public/images/apps/480/b.jpg", "time": 1_700_000_000_000u64, "hidden": false, "percent": 12.5 }));
        assert_eq!((&v[1]["name"], &v[1]["time"], &v[1]["hidden"], &v[1]["percent"]), (&json!("Hidden one"), &json!(0), &json!(true), &Value::Null));
    }

    #[test]
    fn unlocking_only_adds() {
        let st = Stats::read(&answer()).unwrap();
        let (c, unknown) = changes(&st, &["FIRST", "SECRET", "NOPE"].map(String::from), &json!({ "kills": 3, "speed": 1.5 }));
        assert_eq!(c, BTreeMap::from([(1, 0b1001), (3, 1.5f32.to_bits())]));
        assert_eq!(unknown, ["NOPE"]);
        assert_eq!(changes(&st, &["FIRST".into()], &json!({ "kills": 11 })).0, BTreeMap::from([(2, 11)]));
    }

    #[test]
    fn goldberg_gets_its_files() {
        let f = files(480, &Stats::read(&answer()).unwrap());
        assert_eq!(f["achievements"][0]["displayName"]["german"], "Erster");
        assert_eq!((&f["achievements"][0]["icon"], &f["achievements"][1]["icon"]), (&json!("img/a.jpg"), &json!("img/steam_default_icon_unlocked.jpg")));
        assert_eq!(f["stats"], json!([{ "name": "kills", "type": "int", "default": "5", "global": "0" }, { "name": "speed", "type": "float", "default": "0", "global": "0" }]));
        assert_eq!((&f["earned"]["FIRST"]["earned"], &f["earned"]["SECRET"]["earned"], &f["values"]["kills"]), (&json!(true), &json!(false), &json!(10)));
        let (all, first) = inventory(&json!([{ "itemdefid": 7, "type": "item", "tradable": true }, { "itemdefid": "8", "type": "generator" }]));
        assert_eq!((all["7"]["tradable"].as_str(), first), (Some("true"), json!({ "7": 1 })));
    }
}
