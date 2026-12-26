//! The licence EA gives for one game on one machine, and the file the game's activation looks for.

use super::super::{find, says, Res};
use super::account::{client, query};
use super::code::{hex, licence_open, licence_seal};
use super::xml::{esc, read, Node};
use std::path::{Path, PathBuf};

pub const NOT_OWNED: &str = "This EA account does not own the game";

pub struct Licence { fields: Node, space: String, sign: String }

/// Beside the program, where EA puts it, or in the game's folder.
pub fn core(folder: &Path, exe: &Path) -> Option<PathBuf> { [exe.parent().unwrap_or(folder), folder].iter().find_map(|d| find(d, "Core").filter(|c| c.is_dir() && (dll(c).is_some() || old(c)))) }
fn dll(core: &Path) -> Option<PathBuf> { ["activation.dll", "awc.dll"].iter().find_map(|n| find(core, n)) }
/// Made for EA's program of 2012, which wants the pass in another form.
pub fn old(core: &Path) -> bool { find(core, "EACore.dll").is_some() }

/// The generation of the activation: it says what the machine's checksum is made of.
pub fn generation(core: &Path) -> u32 {
    let Some((a, b, c)) = dll(core).and_then(|f| std::fs::read(f).ok()).and_then(|b| version(&b)) else { return 1 };
    match (a, b, c) { (5.., ..) => 4, (4, 8.., _) | (4, 7, 6..) => 3, (4, 7, _) => 2, (4, ..) => 1, _ => 0 }
}
fn version(b: &[u8]) -> Option<(u32, u32, u32)> {
    let i = b.windows(4).position(|w| w == [0xbd, 0x04, 0xef, 0xfe])?;
    let n = |at: usize| b.get(i + at..i + at + 4).map(|x| u32::from_le_bytes(x.try_into().unwrap()));
    let (high, low) = (n(16)?, n(20)?);
    Some((high >> 16, high & 0xffff, low >> 16))
}

pub fn ask(web: &str, token: &str, content: &str, machine: &str, more: &[(&str, &str)]) -> Res<Licence> {
    let nonce = hex(&rand::random::<[u8; 4]>());
    let mut all = vec![("contentId", content), ("machineHash", machine), ("nonce", &nonce), ("ea_eadmtoken", token)];
    all.extend(more.iter().filter(|m| !m.1.is_empty()));
    let url = format!("{web}proxy.novafusion.ea.com/licenses?{}", query(&all));
    for again in 0..4 {
        let a = client().get(&url).header("X-Requester-Id", "Origin Online Activation").header("User-Agent", "EACTransaction").send().map_err(|_| says("No connection to the store"))?;
        let (code, sign) = (a.status().as_u16(), a.headers().get("x-signature").and_then(|h| h.to_str().ok()).map(String::from));
        let body = a.bytes().map_err(|_| says("The connection broke off"))?;
        if (200..300).contains(&code) {
            let text = licence_open(&body).ok_or_else(|| says("The store gave an answer we do not understand"))?;
            return parse(&String::from_utf8_lossy(&text), sign.ok_or_else(|| says("The store gave an answer we do not understand"))?).ok_or_else(|| says("The store gave an answer we do not understand"));
        }
        let t = String::from_utf8_lossy(&body);
        // A new pass is not known everywhere at once.
        if again < 3 && t.contains("cause=\"AUTHENTICATION_FAILED\"") && t.contains("field=\"ea_eadmtoken\"") { continue; }
        // The reason without what stands beside it: that can be the pass.
        let why = t.split("cause=\"").nth(1).and_then(|r| r.split('"').next()).filter(|w| w.len() < 60).unwrap_or("").to_string();
        return Err(says(match why.as_str() { "NOT_ENTITLED" => NOT_OWNED.into(), "CG_LIMIT_EXCEEDED" => "EA allows no more devices today. Try again tomorrow".into(), "" => format!("EA refused the licence ({code})"), w => format!("EA refused the licence ({code} {w})") }));
    }
    Err(says("EA refused the licence"))
}

fn parse(t: &str, sign: String) -> Option<Licence> { let fields = read(t)?; Some(Licence { space: fields.attr("xmlns").into(), fields, sign }) }

impl Licence {
    pub fn token(&self) -> &str { self.fields.of("GameToken") }
    fn blob(&self, encoded: bool) -> Vec<u8> {
        let sign = if encoded { self.sign.clone().into_bytes() } else { crate::base64::decode(&self.sign).unwrap_or_default() };
        let mut out = sign[..sign.len().min(65)].to_vec();
        out.resize(65, 0);
        let mut t = format!("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><License xmlns=\"{}\">", esc(&self.space));
        for k in ["CipherKey", "MachineHash", "ContentId", "UserId", "GameToken", "GrantTime", "StartTime", "Nonce"] {
            let Some(n) = self.fields.child(k) else { continue };
            if k == "GameToken" && n.text.is_empty() { continue; }
            t += &format!("<{k}>{}</{k}>", esc(&n.text));
        }
        out.extend(licence_seal((t + "</License>").as_bytes()));
        out
    }
    /// Puts it where the game's activation looks.
    pub fn write(&self, core: &Path, drive_c: &Path) -> Res<()> {
        let id = self.fields.of("ContentId");
        if id.is_empty() || !id.bytes().all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b)) || id.starts_with('.') { return Err(says("The store gave an answer we do not understand")); }
        let d = drive_c.join("ProgramData/Electronic Arts/EA Services/License");
        std::fs::create_dir_all(&d)?;
        let b = self.blob(find(core, "activation.exe").is_some());
        for n in [format!("{id}.dlf"), format!("{id}_cached.dlf")] { std::fs::write(d.join(n), &b)?; }
        Ok(())
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    pub const TEXT: &str = "<?xml version=\"1.0\"?><License xmlns=\"http://ea.com/license\"><CipherKey>k</CipherKey><MachineHash>h</MachineHash><ContentId>71628</ContentId><UserId>9</UserId><GameToken>tok</GameToken><GrantTime>g</GrantTime><StartTime>s</StartTime><Nonce>n</Nonce></License>";

    #[test]
    fn the_file_holds_signature_and_licence() {
        let l = parse(TEXT, "c2ln".into()).unwrap();
        assert_eq!(l.token(), "tok");
        let b = l.blob(true);
        assert_eq!((&b[..4], b[64]), (&b"c2ln"[..], 0));
        assert_eq!(&l.blob(false)[..4], b"sig\0");
        let back = String::from_utf8(licence_open(&b[65..]).unwrap()).unwrap();
        assert!(back.starts_with("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><License xmlns=\"http://ea.com/license\"><CipherKey>k</CipherKey>") && back.contains("<GameToken>tok</GameToken>"), "{back}");
        let d = super::super::super::testing::folder("ea-licence");
        std::fs::create_dir_all(d.join("Core")).unwrap();
        l.write(&d.join("Core"), &d).unwrap();
        assert_eq!(std::fs::read(d.join("ProgramData/Electronic Arts/EA Services/License/71628_cached.dlf")).unwrap()[..3], *b"sig");
    }

    #[test]
    fn generations() {
        let of = |a: u32, b: u32, c: u32| { let mut v = vec![7u8; 9]; v.extend([0xbd, 0x04, 0xef, 0xfe]); v.extend([0; 12]); v.extend((a << 16 | b).to_le_bytes()); v.extend((c << 16).to_le_bytes()); v };
        let d = super::super::super::testing::folder("ea-generation");
        for (v, g) in [((5, 0, 2), 4), ((4, 8, 0), 3), ((4, 7, 6), 3), ((4, 7, 5), 2), ((4, 1, 0), 1), ((3, 0, 0), 0)] { std::fs::write(d.join("Activation.dll"), of(v.0, v.1, v.2)).unwrap(); assert_eq!(generation(&d), g, "{v:?}"); }
        std::fs::write(d.join("Activation.dll"), "short").unwrap();
        assert_eq!(generation(&d), 1);
    }
}
