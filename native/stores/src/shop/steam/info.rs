//! What Steam's description of an app ("appinfo") means for us: its files (depots), languages,
//! programs and cloud rules. The rules are Bannerlator's (SteamRepository, SteamSharedDepots,
//! SteamLaunchEntries, SteamUfsConfig), and those come from DepotDownloader and GameNative.

use crate::vdf::KVNode;
use serde_json::{json, Value};
use std::collections::HashSet;

/// Steam's shared Windows parts (Visual C++, DirectX ...); never loaded with a game.
pub const REDIST: u32 = 228980;
/// Programs that are no games but wanted all the same (Lossless Scaling), and depots that only repeat others in an older state.
const WANTED: [u32; 1] = [993090];
const STALE: [u32; 1] = [993092];

/// Steam's name of a language, the phone's, and what it calls itself.
const LANGUAGES: [(&str, &str, &str); 31] = [
    ("english", "en", "English"), ("german", "de", "Deutsch"), ("french", "fr", "Français"), ("italian", "it", "Italiano"), ("spanish", "es", "Español"), ("latam", "es-419", "Español (Latinoamérica)"),
    ("portuguese", "pt", "Português"), ("brazilian", "pt-BR", "Português (Brasil)"), ("dutch", "nl", "Nederlands"), ("polish", "pl", "Polski"), ("russian", "ru", "Русский"), ("ukrainian", "uk", "Українська"),
    ("turkish", "tr", "Türkçe"), ("czech", "cs", "Čeština"), ("hungarian", "hu", "Magyar"), ("romanian", "ro", "Română"), ("bulgarian", "bg", "Български"), ("greek", "el", "Ελληνικά"), ("danish", "da", "Dansk"),
    ("finnish", "fi", "Suomi"), ("norwegian", "nb", "Norsk"), ("swedish", "sv", "Svenska"), ("japanese", "ja", "日本語"), ("koreana", "ko", "한국어"), ("korean", "ko", "한국어"), ("schinese", "zh", "简体中文"),
    ("tchinese", "zh-TW", "繁體中文"), ("thai", "th", "ไทย"), ("vietnamese", "vi", "Tiếng Việt"), ("indonesian", "id", "Bahasa Indonesia"), ("arabic", "ar", "العربية"),
];

/// Steam's name for what the app calls a language ("german", "de", "de-AT").
pub fn language(l: &str) -> String {
    let l = l.trim().replace('_', "-");
    if l.is_empty() { return "english".into(); }
    if let Some(x) = LANGUAGES.iter().find(|x| x.0.eq_ignore_ascii_case(&l) || x.1.eq_ignore_ascii_case(&l)) { return x.0.into(); }
    let low = l.to_lowercase();
    if low.starts_with("zh-hant") || low == "zh-hk" || low == "zh-mo" { return "tchinese".into(); }
    if low.starts_with("es-") && low != "es-es" { return "latam".into(); }
    let first = low.split('-').next().unwrap_or("");
    let first = if first == "no" || first == "nn" { "nb" } else { first };
    LANGUAGES.iter().find(|x| x.1 == first).map_or("english", |x| x.0).into()
}
pub fn language_name(l: &str) -> String { LANGUAGES.iter().find(|x| x.0 == l).map_or_else(|| l.to_string(), |x| x.2.into()) }

pub fn at<'a>(n: &'a KVNode, path: &str) -> Option<&'a KVNode> { path.split('/').try_fold(n, |n, p| n.child(p)) }
pub fn text(n: &KVNode, path: &str) -> String { at(n, path).map(|n| n.as_string("")).unwrap_or_default().trim().to_string() }
pub fn number(n: &KVNode, path: &str) -> u64 { text(n, path).parse().unwrap_or(0) }
fn yes(n: &KVNode, path: &str) -> bool { let t = text(n, path); t == "1" || t.eq_ignore_ascii_case("true") }
fn children<'a>(n: &'a KVNode, path: &str) -> &'a [KVNode] { at(n, path).map_or(&[], |n| &n.children) }
fn listed(csv: &str, what: &str) -> bool { csv.split(',').any(|x| x.trim().eq_ignore_ascii_case(what)) }
/// "" stands for every system.
fn windows(os: &str) -> bool { os.trim().is_empty() || listed(os, "windows") }
fn numbers(csv: &str) -> Vec<u32> { csv.split(',').filter_map(|s| s.trim().parse().ok()).filter(|&n| n > 0).collect() }

pub fn build(info: &KVNode) -> String { text(info, "depots/branches/public/buildid") }
pub fn dlcs(info: &KVNode) -> Vec<u32> { numbers(&text(info, "extended/listofdlc")) }
/// Games and trial versions that run on Windows; no tools, films or music.
pub fn playable(app: u32, info: &KVNode) -> bool {
    let kind = text(info, "common/type").to_lowercase();
    WANTED.contains(&app) || ((kind == "game" || kind == "demo") && windows(&text(info, "common/oslist")))
}
/// The full game a trial version belongs to.
pub fn trial_of(info: &KVNode) -> Option<u32> {
    if !text(info, "common/type").eq_ignore_ascii_case("demo") { return None; }
    Some(["extended/demoofappid", "common/parent"].iter().map(|p| number(info, p) as u32).find(|&n| n > 0).unwrap_or(0))
}
pub fn vac(info: &KVNode) -> bool {
    let c = text(info, "common/category/category_8");
    (!c.is_empty() && c != "0") || children(info, "extended").iter().any(|n| n.name.to_lowercase().starts_with("vac"))
}

/// The game's own list of actions for Steam Input, and Steam's number for the kind of layout.
pub fn controller(info: &KVNode) -> (String, Option<u32>) { (text(info, "config/steaminputmanifestpath"), text(info, "config/steamcontrollertemplateindex").trim().parse().ok()) }

/// A part of a game's files.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Depot {
    pub id: u32,
    /// Its present content; 0 while that stands with another app (`from`).
    pub manifest: u64,
    pub size: u64,
    pub download: u64,
    pub language: String,
    /// The extra it belongs to, 0 = the game itself.
    pub dlc: u32,
    /// Steam loads it only when asked for.
    pub optional: bool,
    pub from: u32,
    /// The app Steam is asked about its content.
    pub app: u32,
    pub old: bool,
}

/// The content on the public branch.
fn content(d: &KVNode) -> Option<(u64, u64, u64)> {
    let m = at(d, "manifests/public");
    let id = [m.map(|m| text(m, "gid")), m.map(|m| m.as_string("")), Some(text(d, "manifest"))].into_iter().flatten().find_map(|t| t.trim().parse().ok()).filter(|&n: &u64| n > 0)?;
    let size = m.map_or(0, |m| number(m, "size"));
    let size = if size > 0 { size } else { number(d, "maxsize") };
    Some((id, size, m.map(|m| number(m, "download")).filter(|&n| n > 0).unwrap_or(size)))
}

/// The content of `depot` as app `info` has it, or the next app to look at.
pub fn elsewhere(info: &KVNode, depot: u32) -> Result<(u64, u64, u64), u32> {
    let Some(d) = at(info, &format!("depots/{depot}")) else { return Err(0) };
    content(d).ok_or_else(|| number(d, "depotfromapp") as u32)
}

/// All parts for Windows (32 and 64 bit), in the order they have to be written: what comes from
/// other apps first, then 32 bit, so that the game's own and newer files win.
pub fn depots(app: u32, info: &KVNode) -> Vec<Depot> {
    let known: HashSet<u32> = dlcs(info).into_iter().collect();
    let mut out: Vec<Depot> = children(info, "depots").iter().filter_map(|d| {
        let id: u32 = d.name.parse().ok()?;
        let arch = text(d, "config/osarch");
        if STALE.contains(&id) || !windows(&text(d, "config/oslist")) || !(arch.is_empty() || arch == "32" || arch == "64") || yes(d, "config/lowviolence") { return None; }
        let from = number(d, "depotfromapp") as u32;
        let (manifest, size, download) = match content(d) { Some(c) => c, None if from > 0 && from != REDIST && !yes(d, "sharedinstall") => (0, 0, 0), None => return None };
        let optional = number(d, "config/optionaldlc") as u32;
        let dlc = [optional, number(d, "dlcappid") as u32, number(d, "config/dlcappid") as u32, if known.contains(&id) { id } else { 0 }].into_iter().find(|&n| n > 0).unwrap_or(0);
        Some(Depot { id, manifest, size, download, language: text(d, "config/language").to_lowercase(), dlc, optional: optional > 0, from: if manifest > 0 { 0 } else { from }, app, old: arch == "32" })
    }).collect();
    out.sort_by_key(|d| (d.from == 0, !d.old));
    out
}

/// Which of Steam's shared Windows parts the game asks for.
pub fn redists(info: &KVNode) -> Vec<u32> { children(info, "depots").iter().filter(|d| number(d, "depotfromapp") as u32 == REDIST).filter_map(|d| d.name.parse().ok()).collect() }

/// The parts [`redists`] asked for as Steam keeps them now: number, manifest and size.
pub fn shared(info: &KVNode, ids: &[u32]) -> Vec<(u32, u64, u64)> { children(info, "depots").iter().filter_map(|d| { let id: u32 = d.name.parse().ok().filter(|i| ids.contains(i))?; let c = content(d)?; Some((id, c.0, c.1)) }).collect() }

/// All languages of the game, English first.
pub fn languages(info: &KVNode) -> Vec<String> {
    let mut out: Vec<String> = children(info, "common/supported_languages").iter().filter(|l| at(l, "supported").is_none() || yes(l, "supported")).map(|l| l.name.to_lowercase()).collect();
    if out.is_empty() { out = children(info, "common/languages").iter().filter(|l| l.as_string("") != "0").map(|l| l.name.to_lowercase()).collect(); }
    for d in children(info, "depots") { let l = text(d, "config/language").to_lowercase(); if !l.is_empty() { out.push(l); } }
    let mut seen = HashSet::new();
    out.retain(|l| !l.is_empty() && seen.insert(l.clone()));
    out.sort_by_key(|l| l != "english");
    out
}

/// The language the files are taken in: the wanted one when it has files of its own, else English.
pub fn pack(depots: &[Depot], wanted: &str) -> String { if depots.iter().any(|d| d.language == wanted) { wanted.into() } else { "english".into() } }

/// A way to start the game, as Steam has it. `exe` and `folder` below the game's folder with '/'.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Program { pub name: String, pub exe: String, pub arguments: String, pub folder: String, pub kind: String }
impl Program { pub fn write(&self) -> Value { json!({ "name": self.name, "exe": self.exe, "arguments": self.arguments, "folder": self.folder, "kind": self.kind }) } }

fn slashes(p: &str) -> String { p.replace('\\', "/").split('/').filter(|x| !x.is_empty() && *x != ".").collect::<Vec<_>>().join("/") }

/// The programs for Windows on the public branch, the usual one first.
pub fn programs(info: &KVNode, has: &HashSet<u32>) -> Vec<Program> {
    let mut all: Vec<(u8, Program)> = children(info, "config/launch").iter().filter_map(|e| {
        let exe = text(e, "executable");
        let branch = text(e, "config/betakey");
        let needs = number(e, "config/ownsdlc") as u32;
        if exe.is_empty() || exe.contains("://") || !windows(&text(e, "config/oslist")) || !(branch.is_empty() || listed(&branch, "public")) || (needs > 0 && !has.contains(&needs)) { return None; }
        let kind = text(e, "type").to_lowercase();
        let usual = match kind.as_str() { "" | "default" | "none" => 0, k if k.starts_with("option") => 2, "vr" | "othervr" | "openxr" | "osvr" | "openvroverlay" => 6, "server" | "editor" | "manual" | "config" => 4, _ => 3 };
        let usual = usual + u8::from(usual == 0 && text(e, "config/osarch") == "32");
        let arguments: String = text(e, "arguments").chars().filter(|c| !c.is_control()).collect();
        Some((usual, Program { name: [text(e, "description"), text(e, "description_loc/english")].into_iter().find(|s| !s.is_empty()).unwrap_or_default(), exe: slashes(&exe), arguments, folder: slashes(&text(e, "workingdir")), kind }))
    }).collect();
    all.sort_by_key(|x| x.0);
    let mut out: Vec<Program> = Vec::new();
    for (_, p) in all { if !out.iter().any(|o| o.exe.eq_ignore_ascii_case(&p.exe) && o.arguments == p.arguments) { out.push(p); } }
    out
}

/// Which files Steam keeps in the cloud by itself: root ("WinMyDocuments"), folder below it, names.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Rule { pub root: String, pub path: String, pub pattern: String, pub deep: bool, /// Where they lie on Windows, when that is not the root itself.
    pub instead: Option<(String, String)> }

/// None when the game keeps nothing in the cloud; an empty list when it does so by itself, through Steam.
pub fn cloud(info: &KVNode, account: u64) -> Option<Vec<Rule>> {
    let files = children(info, "ufs/savefiles");
    if files.is_empty() && number(info, "ufs/quota") == 0 && number(info, "ufs/maxnumfiles") == 0 { return None; }
    let fill = |p: String| p.replace("{64BitSteamID}", &account.to_string()).replace("{Steam3AccountID}", &(account as u32).to_string());
    Some(files.iter().filter_map(|f| {
        let root = text(f, "root").trim_matches('%').to_string();
        let on = children(f, "platforms");
        if root.is_empty() || !(on.is_empty() || on.iter().any(|p| { let p = p.as_string(""); p.eq_ignore_ascii_case("windows") || p.eq_ignore_ascii_case("all") })) { return None; }
        let mut path = slashes(&fill(text(f, "path")));
        let pattern = text(f, "pattern").replace('\\', "/");
        let pattern = match pattern.rsplit_once('/') { Some((dir, name)) => { path = slashes(&format!("{path}/{dir}")); name.to_string() } None => pattern };
        if path.split('/').any(|p| p == "..") { return None; }
        let instead = children(info, "ufs/rootoverrides").iter().find(|o| text(o, "root").trim_matches('%').eq_ignore_ascii_case(&root) && text(o, "os").eq_ignore_ascii_case("windows") && matches!(text(o, "oscompare").as_str(), "" | "=")).map(|o| {
            let mut p = path.clone();
            for t in children(o, "pathtransforms") { let find = slashes(&fill(text(t, "find"))); if !find.is_empty() { p = slashes(&p.replace(&find, &slashes(&fill(text(t, "replace"))))); } }
            (text(o, "useinstead").trim_matches('%').to_string(), slashes(&format!("{}/{p}", fill(text(o, "addpath")))))
        }).filter(|(r, p)| !r.is_empty() && !p.split('/').any(|x| x == ".."));
        Some(Rule { root, path, pattern: if pattern.is_empty() { "*".into() } else { pattern }, deep: yes(f, "recursive"), instead })
    }).collect())
}

#[cfg(test)]
pub mod tests {
    use super::*;
    pub fn vdf(t: &str) -> KVNode { crate::vdf::parse_text(t.as_bytes()).unwrap() }

    pub const GAME: &str = r#""appinfo" {
        "common" { "name" "Made Up" "type" "Game" "oslist" "windows,linux"
            "category" { "category_8" "1" }
            "supported_languages" { "german" { "supported" "true" } "english" { "supported" "true" "full_audio" "true" } "polish" { "supported" "false" } }
            "library_assets_full" { "library_capsule" { "image2x" { "english" "abc/library_600x900_2x.jpg" } } } }
        "extended" { "listofdlc" "5001,5002,5003" }
        "config" { "installdir" "MadeUp" "launch" {
            "0" { "executable" "run.sh" "config" { "oslist" "linux" } }
            "1" { "executable" "bin32\\game.exe" "type" "default" "config" { "oslist" "windows" "osarch" "32" } }
            "2" { "executable" ".\\bin\\Game.exe" "arguments" "-steam" "workingdir" "bin" "config" { "oslist" "windows" "osarch" "64" } }
            "3" { "executable" "editor.exe" "type" "editor" "description" "Editor" }
            "4" { "executable" "beta.exe" "config" { "betakey" "secret" } }
            "5" { "executable" "vr.exe" "type" "vr" } } }
        "depots" {
            "1001" { "manifests" { "public" { "gid" "11" "size" "100" "download" "60" } } }
            "1002" { "config" { "oslist" "windows" "osarch" "32" } "manifests" { "public" { "gid" "12" "size" "50" "download" "30" } } }
            "1003" { "config" { "oslist" "linux" } "manifests" { "public" { "gid" "13" "size" "999" "download" "999" } } }
            "1004" { "config" { "language" "german" } "manifests" { "public" { "gid" "14" "size" "7" "download" "6" } } }
            "1005" { "config" { "language" "english" } "manifests" { "public" { "gid" "15" "size" "8" "download" "7" } } }
            "5001" { "manifests" { "public" { "gid" "16" "size" "20" "download" "10" } } }
            "1007" { "dlcappid" "5002" "manifests" { "public" { "gid" "17" "size" "21" "download" "11" } } }
            "1008" { "config" { "optionaldlc" "5003" } "manifests" { "public" { "gid" "18" "size" "22" "download" "12" } } }
            "70" { "depotfromapp" "4000" }
            "228990" { "depotfromapp" "228980" "sharedinstall" "1" }
            "branches" { "public" { "buildid" "777" } }
        }
        "ufs" { "quota" "1000" "maxnumfiles" "10" "savefiles" {
            "0" { "root" "WinMyDocuments" "path" "My Games\\MadeUp\\{Steam3AccountID}" "pattern" "*.sav" "recursive" "1" }
            "1" { "root" "gameinstall" "path" "" "pattern" "save/slot?.dat" "platforms" { "1" "Windows" } }
            "2" { "root" "MacHome" "path" "x" "pattern" "*" "platforms" { "1" "MacOS" } }
            "3" { "root" "WinAppDataLocal" "path" "Old" "pattern" "*" } }
            "rootoverrides" { "0" { "root" "WinAppDataLocal" "os" "Windows" "useinstead" "WinAppDataRoaming" "addpath" "New" } } }
    }"#;

    #[test]
    fn languages_have_one_name() {
        for (a, b) in [("de-AT", "german"), ("german", "german"), ("pt-BR", "brazilian"), ("pt-PT", "portuguese"), ("es-MX", "latam"), ("es-ES", "spanish"), ("zh-Hant-TW", "tchinese"), ("zh-CN", "schinese"), ("no", "norwegian"), ("xx", "english"), ("", "english")] { assert_eq!(language(a), b, "{a}"); }
        assert_eq!(language_name("german"), "Deutsch");
    }

    #[test]
    fn only_windows_files_count_and_extras_are_known() {
        let i = vdf(GAME);
        let d = depots(480, &i);
        assert_eq!(d.iter().map(|d| (d.id, d.dlc)).collect::<Vec<_>>(), [(70, 0), (1002, 0), (1001, 0), (1004, 0), (1005, 0), (5001, 5001), (1007, 5002), (1008, 5003)]);
        assert!(d[0].from == 4000 && d[0].manifest == 0 && d[7].optional && !d[6].optional);
        assert_eq!((pack(&d, "german"), pack(&d, "french")), ("german".into(), "english".into()));
        assert_eq!(languages(&i), ["english", "german"]);
        assert_eq!(redists(&i), [228990]);
        assert!(vac(&i) && playable(480, &i) && trial_of(&i).is_none());
        assert_eq!(build(&i), "777");
    }

    #[test]
    fn older_descriptions_name_the_content_directly() {
        let i = vdf(r#""a" { "depots" { "5" { "manifests" { "public" "99" } "maxsize" "4" } "6" { "manifest" "98" } "7" { "depotfromapp" "12" } } }"#);
        assert_eq!(elsewhere(&i, 5), Ok((99, 4, 4)));
        assert_eq!((elsewhere(&i, 6), elsewhere(&i, 7), elsewhere(&i, 8)), (Ok((98, 0, 0)), Err(12), Err(0)));
    }

    #[test]
    fn the_usual_program_comes_first() {
        let p = programs(&vdf(GAME), &HashSet::new());
        assert_eq!(p.iter().map(|p| p.exe.as_str()).collect::<Vec<_>>(), ["bin/Game.exe", "bin32/game.exe", "editor.exe", "vr.exe"]);
        assert_eq!((p[0].arguments.as_str(), p[0].folder.as_str(), p[2].name.as_str()), ("-steam", "bin", "Editor"));
    }

    #[test]
    fn cloud_rules_for_windows() {
        let r = cloud(&vdf(GAME), 76561197960265728 + 42).unwrap();
        assert_eq!(r.len(), 3);
        assert_eq!((r[0].path.as_str(), r[0].deep, r[0].pattern.as_str()), ("My Games/MadeUp/42", true, "*.sav"));
        assert_eq!((r[1].path.as_str(), r[1].pattern.as_str(), r[1].deep), ("save", "slot?.dat", false));
        assert_eq!(r[2].instead, Some(("WinAppDataRoaming".into(), "New/Old".into())));
        assert_eq!(cloud(&vdf(r#""a" { "ufs" { "quota" "5" } }"#), 1), Some(vec![]));
        assert_eq!(cloud(&vdf(r#""a" { "common" { } }"#), 1), None);
    }
}
