//! MicrosoftGame.config, the description every Xbox game for the PC brings: here only the program to start.

use super::super::{find, inside, says, Res};
use std::path::Path;

/// The elements of an XML text with their attributes. Enough for this file; its values hold no markup.
fn elements(xml: &str) -> Vec<(&str, Vec<(&str, &str)>)> {
    let mut out = vec![];
    let mut rest = xml;
    while let Some(i) = rest.find('<') {
        rest = &rest[i + 1..];
        if rest.starts_with("!--") { rest = rest.find("-->").map_or("", |e| &rest[e + 3..]); continue; }
        // The end is the first '>' outside of quotes.
        let mut quote = None;
        let Some(end) = rest.bytes().position(|b| match quote { Some(q) => { if b == q { quote = None; } false } None => { if b == b'"' || b == b'\'' { quote = Some(b); } b == b'>' } }) else { break };
        let (tag, after) = (&rest[..end], &rest[end + 1..]);
        rest = after;
        if tag.starts_with(['/', '?', '!']) { continue; }
        let name = tag.split(|c: char| c.is_whitespace() || c == '/').next().unwrap_or_default();
        let (mut attributes, mut a) = (vec![], &tag[name.len()..]);
        while let Some(e) = a.find('=') {
            let (key, value) = (a[..e].trim(), a[e + 1..].trim_start());
            let Some(q) = value.chars().next().filter(|c| *c == '"' || *c == '\'') else { break };
            let Some(n) = value[1..].find(q) else { break };
            attributes.push((key, &value[1..n + 1]));
            a = &value[n + 2..];
        }
        out.push((name, attributes));
    }
    out
}

/// The text of the game's description.
pub fn read(folder: &Path) -> Res<String> {
    let file = find(folder, "MicrosoftGame.config").ok_or_else(|| says("The game's description is missing. Repair the game"))?;
    if file.metadata()?.len() > 1 << 20 { return Err(says("The game's description is damaged")); }
    let b = std::fs::read(file)?;
    Ok(if b.starts_with(&[0xff, 0xfe]) { String::from_utf16_lossy(&b[2..].chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect::<Vec<_>>()) } else { String::from_utf8_lossy(&b).into_owned() })
}

/// The first program for the PC that is there, relative to `folder` and spelled as on disk.
pub fn program(folder: &Path) -> Res<String> {
    let xml = read(folder)?;
    for (_, a) in elements(&xml).iter().filter(|(n, _)| *n == "Executable") {
        let get = |k: &str| a.iter().find(|(n, _)| *n == k).map_or("", |(_, v)| *v);
        let name = get("Name").replace("&amp;", "&").replace("&apos;", "'");
        if !name.to_ascii_lowercase().ends_with(".exe") || !["", "PC", "Windows.Desktop"].contains(&get("TargetDeviceFamily")) || get("IsDevOnly").eq_ignore_ascii_case("true") { continue; }
        inside(folder, &name)?;
        if let Some(f) = find(folder, &name).filter(|f| f.is_file()) { return Ok(f.strip_prefix(folder).unwrap_or(&f).to_string_lossy().into_owned()); }
    }
    Err(says("The game brings no program for the PC"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use super::super::super::testing::folder;

    #[test]
    fn the_right_program_is_found() {
        let d = folder("xbox-config");
        std::fs::create_dir_all(d.join("bin/X64")).unwrap();
        for f in ["bin/X64/Game & Co.exe", "tool.exe", "xbox.exe"] { std::fs::write(d.join(f), "MZ").unwrap(); }
        std::fs::write(d.join("microsoftgame.Config"), r#"<?xml version="1.0"?><Game configVersion="1"><!-- <Executable Name="no.exe"/> --><Identity Name="A.B" Version="1.2.0.0"/>
          <ExecutableList><Executable Name="xbox.exe" TargetDeviceFamily="Scarlett" Id="G"/><Executable Name='tool.exe' IsDevOnly="true"/><Executable Name="gone.exe"/>
          <Executable Id="a>b" Name="Bin\x64\game &amp; co.exe" TargetDeviceFamily="PC"/></ExecutableList></Game>"#).unwrap();
        assert_eq!(program(&d).unwrap(), "bin/X64/Game & Co.exe");
        // Two bytes per letter, and a name that leads out.
        let mut b = vec![0xff, 0xfe];
        for u in r#"<Game><Executable Name="..\..\x.exe"/></Game>"#.encode_utf16() { b.extend(u.to_le_bytes()); }
        std::fs::write(d.join("microsoftgame.Config"), b).unwrap();
        assert!(program(&d).is_err());
    }
}
