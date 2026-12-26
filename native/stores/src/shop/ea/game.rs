//! What an EA game's own files say about it, and what it looks for in Windows before it starts.

use super::super::{find, Start};

use super::xml::{read, Node};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Game {
    pub title: String,
    pub version: String,
    /// The numbers EA's licences are for, the main one first, and what was bought ("OFB-EAST:46851").
    pub contents: Vec<String>,
    pub offers: Vec<String>,
    pub locale: String,
}

fn good(id: &str) -> bool { !id.is_empty() && id.len() <= 64 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b)) }

/// EA writes these files in UTF-8 or UTF-16.
pub fn words(b: &[u8]) -> String {
    let wide = |f: fn([u8; 2]) -> u16| String::from_utf16_lossy(&b.chunks_exact(2).map(|c| f([c[0], c[1]])).collect::<Vec<_>>());
    match b { [0xff, 0xfe, ..] => wide(u16::from_le_bytes), [0xfe, 0xff, ..] => wide(u16::from_be_bytes), [_, 0, ..] => wide(u16::from_le_bytes), _ => String::from_utf8_lossy(b).into_owned() }.trim_start_matches('\u{feff}').to_string()
}

/// A file's name in __Installer/LOC names what it belongs to.
fn offer(name: &str) -> Option<String> {
    let n = name.strip_suffix(".dat").or_else(|| name.strip_suffix(".DAT"))?;
    let digits = |s: &str| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit());
    let upper = n.to_ascii_uppercase();
    if let Some(r) = upper.strip_prefix("ORIGIN.OFR.") { return r.split_once('.').filter(|(a, b)| digits(a) && digits(b)).map(|_| format!("Origin.OFR.{r}")); }
    ["OFB-EAST", "DR"].iter().find_map(|k| upper.strip_prefix(k).filter(|r| digits(r)).map(|r| format!("{k}:{r}")))
}

/// The folder of the EA game that `exe` belongs to: the one with EA's installer data.
pub fn folder(exe: &Path) -> Option<PathBuf> { exe.ancestors().skip(1).take(5).find(|d| find(d, "__Installer/installerdata.xml").is_some_and(|f| f.is_file())).map(Into::into) }

/// None where the game has nothing to do with EA's program.
pub fn look(folder: &Path, language: &str) -> Option<Game> {
    let x = read(&words(&std::fs::read(find(folder, "__Installer/installerdata.xml")?).ok()?))?;
    let all = |n: &str| { let mut v: Vec<&Node> = vec![]; x.all(n, &mut v); v };
    let contents: Vec<String> = all("contentID").iter().map(|n| n.text.trim().to_string()).filter(|c| good(c)).collect();
    let mut offers: Vec<String> = find(folder, "__Installer/LOC").and_then(|d| std::fs::read_dir(d).ok()).into_iter().flatten().flatten().filter_map(|e| offer(&e.file_name().to_string_lossy())).collect();
    offers.sort();
    if contents.is_empty() || offers.is_empty() { return None; }
    let mut titles: Vec<(&str, &str)> = all("gameTitle").iter().map(|n| (n.attr("locale"), n.text.trim())).collect();
    if titles.is_empty() { titles = all("localeInfo").iter().map(|n| (n.attr("locale"), n.of("title"))).collect(); }
    let title = titles.iter().find(|t| t.0 == "en_US").or(titles.first()).map_or("", |t| t.1);
    let version = all("gameVersion").iter().map(|n| n.attr("version")).find(|v| !v.is_empty()).unwrap_or(x.attr("gameVersion")).to_string();
    let listed: Vec<String> = all("locales").iter().flat_map(|n| n.text.split(',')).map(|l| l.trim().to_string()).filter(|l| !l.is_empty()).collect();
    let locales = if listed.is_empty() { titles.iter().map(|t| t.0.to_string()).collect() } else { listed };
    Some(Game { title: if title.is_empty() { folder.file_name()?.to_string_lossy().into() } else { title.into() }, version, contents, offers, locale: locale(&locales, language) })
}

/// Steam's names of languages.
const NAMES: [(&str, &str); 31] = [("arabic", "ar_SA"), ("brazilian", "pt_BR"), ("bulgarian", "bg_BG"), ("czech", "cs_CZ"), ("danish", "da_DK"), ("dutch", "nl_NL"), ("english", "en_US"), ("finnish", "fi_FI"), ("french", "fr_FR"), ("german", "de_DE"),
    ("greek", "el_GR"), ("hungarian", "hu_HU"), ("indonesian", "id_ID"), ("italian", "it_IT"), ("japanese", "ja_JP"), ("koreana", "ko_KR"), ("latam", "es_MX"), ("malay", "ms_MY"), ("norwegian", "no_NO"), ("polish", "pl_PL"), ("portuguese", "pt_PT"),
    ("romanian", "ro_RO"), ("russian", "ru_RU"), ("schinese", "zh_CN"), ("spanish", "es_ES"), ("swedish", "sv_SE"), ("tchinese", "zh_TW"), ("thai", "th_TH"), ("turkish", "tr_TR"), ("ukrainian", "uk_UA"), ("vietnamese", "vi_VN")];

/// The game's language that fits `wanted` ("german", "de-DE") best.
fn locale(have: &[String], wanted: &str) -> String {
    let w = NAMES.iter().find(|n| n.0.eq_ignore_ascii_case(wanted)).map_or_else(|| wanted.replace('-', "_"), |n| n.1.into());
    let short = |l: &str| l.split('_').next().unwrap_or_default().to_lowercase();
    have.iter().find(|l| l.eq_ignore_ascii_case(&w)).or_else(|| have.iter().find(|l| short(l) == short(&w))).or_else(|| have.iter().find(|l| short(l) == "en")).cloned().unwrap_or_else(|| "en_US".into())
}

/// The path as a Windows program sees it.
pub fn windows(p: &Path) -> String { format!("Z:{}", p.to_string_lossy().replace('/', "\\")) }

pub const CLIENT: &str = "C:\\Program Files (x86)\\Origin\\Origin.exe";

/// What says that EA's program is there, and where the game lies: in both halves of the registry.
pub fn registry(game: &Game, folder: &Path) -> Vec<(String, String, Option<String>, String)> {
    let at = format!("{}\\", windows(folder).trim_end_matches('\\'));
    let mut all: Vec<(String, &str, &str)> = vec![
        ("Electronic Arts\\EA Desktop".into(), "InstallSuccessful", "true"), ("Electronic Arts\\Origin".into(), "InstallSuccessful", "true"),
        ("Electronic Arts\\Origin".into(), "ClientPath", CLIENT), ("Origin".into(), "ClientPath", CLIENT),
    ];
    for c in &game.contents { for (k, v) in [("DisplayName", game.title.as_str()), ("Install Dir", &at), ("Locale", &game.locale)] { all.push((format!("Origin Games\\{c}"), k, v)); } }
    let script = script(folder, &at, &game.locale);
    all.extend(script.iter().map(|(k, n, v)| (k.clone(), n.as_str(), v.as_str())));
    let quoted = |v: &str| format!("\"{}\"", v.replace('\\', "\\\\").replace('"', "\\\""));
    ["Software\\", "Software\\Wow6432Node\\"].iter().flat_map(|half| all.iter().map(move |(k, n, v)| ("system".to_string(), format!("{half}{k}"), Some(n.to_string()), quoted(v)))).collect()
}

/// Steam's script for the game's installation has the keys the game was made for ("EA Games\Need for Speed...").
fn script(folder: &Path, at: &str, locale: &str) -> Vec<(String, String, String)> {
    let Some(text) = find(folder, "installscript.vdf").and_then(|f| std::fs::read(f).ok()).map(|b| words(&b)) else { return vec![] };
    let name = NAMES.iter().find(|n| n.1 == locale).map_or("english", |n| n.0);
    let (mut path, mut last, mut out): (Vec<String>, Option<String>, Vec<_>) = (vec![], None, vec![]);
    let mut chars = text.chars();
    while let Some(c) = chars.next() {
        match c {
            '{' => path.push(last.take().unwrap_or_default()),
            '}' => { path.pop(); last = None; }
            '"' => {
                let mut w = String::new();
                while let Some(c) = chars.next() { match c { '"' => break, '\\' => w.extend(chars.next().map(|n| match n { 'n' => '\n', 't' => '\t', n => n })), c => w.push(c) } }
                let Some(k) = last.take() else { last = Some(w); continue };
                // InstallScript > Registry > key > string > (language >) name, value
                let deep = path.get(1).is_some_and(|p| p.eq_ignore_ascii_case("Registry")) && path.get(3).is_some_and(|p| p.eq_ignore_ascii_case("string"));
                if !deep || !(path.len() == 4 || path.len() == 5 && path[4].eq_ignore_ascii_case(name)) || k == "(Default)" { continue; }
                let key = &path[2];
                let Some(i) = key.to_uppercase().find("\\SOFTWARE\\").filter(|_| key.to_uppercase().starts_with("HKEY_LOCAL_MACHINE")) else { continue };
                let key = key[i + 10..].to_string();
                // Only the game's own keys, nothing of Windows.
                if key.to_lowercase().starts_with("microsoft") || key.to_lowercase().starts_with("wow6432node") { continue; }
                out.push((key, k, w.replace("%INSTALLDIR%\\", at).replace("%INSTALLDIR%", at)));
            }
            _ => {}
        }
    }
    out
}

/// A program of EA's older kind looks for Origin among the running ones: ours only sleeps.
pub fn sleeper(start: &Start) -> std::io::Result<()> {
    let to = start.drive_c().join("Program Files (x86)/Origin/Origin.exe");
    let b = super::machine::sleeper();
    if std::fs::read(&to).ok().as_deref() == Some(&b) { return Ok(()); }
    std::fs::create_dir_all(to.parent().unwrap_or(&to))?;
    std::fs::write(&to, b)
}

#[cfg(test)]
pub mod tests {
    use super::*;
    use super::super::super::testing::folder as temp;

    pub fn game(name: &str) -> PathBuf {
        let d = temp(name);
        std::fs::create_dir_all(d.join("__Installer/LOC")).unwrap();
        std::fs::write(d.join("__Installer/LOC/OFB-EAST46851.dat"), "").unwrap();
        std::fs::write(d.join("__Installer/installerdata.xml"), "\u{feff}<?xml version=\"1.0\" encoding=\"utf-8\"?><game gameVersion=\"1.5.0.0\" manifestVersion=\"2.1\"><contentIDs><contentID>71628</contentID><contentID>71530</contentID><contentID>a b</contentID></contentIDs><metadata>\
            <localeInfo locale=\"de_DE\"><title>NFS de</title></localeInfo><localeInfo locale=\"en_US\"><title>Need for Speed™</title></localeInfo></metadata></game>").unwrap();
        d
    }

    #[test]
    fn a_game_of_2012_is_known() {
        let d = game("ea-look");
        let g = look(&d, "german").unwrap();
        assert_eq!(g, Game { title: "Need for Speed™".into(), version: "1.5.0.0".into(), contents: vec!["71628".into(), "71530".into()], offers: vec!["OFB-EAST:46851".into()], locale: "de_DE".into() });
        assert_eq!((look(&d, "pt-BR").unwrap().locale, look(&d, "de-AT").unwrap().locale), ("en_US".into(), "de_DE".into()));
        std::fs::create_dir_all(d.join("bin")).unwrap();
        assert_eq!((folder(&d.join("bin/Game.exe")), folder(Path::new("/nowhere/a.exe"))), (Some(d.clone()), None));
        std::fs::remove_dir_all(d.join("__Installer/LOC")).unwrap();
        assert_eq!(look(&d, "german"), None);
    }

    #[test]
    fn newer_data_and_names() {
        let d = temp("ea-new");
        std::fs::create_dir_all(d.join("__installer/loc")).unwrap();
        std::fs::write(d.join("__installer/loc/Origin.OFR.50.0004640.dat"), "").unwrap();
        let t = "<DiPManifest version=\"4.0\"><buildMetaData><gameVersion version=\"1.0.64\"/></buildMetaData><contentIDs><contentID>198300</contentID></contentIDs><gameTitles><gameTitle locale=\"en_US\">Jedi</gameTitle></gameTitles><installMetaData><locales>en_US,fr_FR</locales></installMetaData></DiPManifest>";
        std::fs::write(d.join("__installer/InstallerData.xml"), [vec![0xff, 0xfe], t.encode_utf16().flat_map(u16::to_le_bytes).collect()].concat()).unwrap();
        let g = look(&d, "fr-CA").unwrap();
        assert_eq!((g.offers[0].as_str(), g.version.as_str(), g.title.as_str(), g.locale.as_str()), ("Origin.OFR.50.0004640", "1.0.64", "Jedi", "fr_FR"));
        assert_eq!((offer("DR12.dat"), offer("en_US.dat"), offer("OFB-EAST.dat"), offer("Origin.OFR.1.dat")), (Some("DR:12".into()), None, None, None));
    }

    #[test]
    fn the_registry_has_both_halves() {
        let d = game("ea-reg");
        std::fs::write(d.join("installScript.vdf"), "\"InstallScript\"\n{\n\"Registry\"\n{\n\"HKEY_LOCAL_MACHINE_WOW64_32\\\\SOFTWARE\\\\EA Games\\\\NFS\"\n{\n\"string\"\n{\n\"Install Dir\"\t\"%INSTALLDIR%\"\n\"(Default)\" \"\"\n\"german\"\n{\n\"Locale\" \"de_DE\"\n\"GDF\" \"%INSTALLDIR%\\\\a.dll\"\n}\n\"french\"\n{\n\"Locale\" \"fr_FR\"\n}\n}\n}\n\
            \"HKEY_LOCAL_MACHINE\\\\SOFTWARE\\\\Microsoft\\\\Windows\"\n{\n\"string\"\n{\n\"x\" \"y\"\n}\n}\n}\n\"Run Process\"\n{\n\"a\" \"b\"\n}\n}\n").unwrap();
        let r = registry(&look(&d, "german").unwrap(), &d);
        let of = |k: &str, n: &str| r.iter().find(|r| r.1 == k && r.2.as_deref() == Some(n)).map(|r| r.3.clone());
        let at = format!("\"Z:{}\\\\\"", d.to_string_lossy().replace('/', "\\\\"));
        assert_eq!((of("Software\\EA Games\\NFS", "Install Dir"), of("Software\\Wow6432Node\\Origin Games\\71530", "Install Dir")), (Some(at.clone()), Some(at.clone())));
        assert_eq!((of("Software\\Wow6432Node\\EA Games\\NFS", "Locale"), of("Software\\Wow6432Node\\EA Games\\NFS", "GDF")), (Some("\"de_DE\"".into()), Some(format!("{}a.dll\"", &at[..at.len() - 1]))));
        assert_eq!(of("Software\\Origin", "ClientPath"), Some("\"C:\\\\Program Files (x86)\\\\Origin\\\\Origin.exe\"".into()));
        assert!(!r.iter().any(|r| r.1.contains("Microsoft") || r.3.contains("fr_FR")));
    }
}
