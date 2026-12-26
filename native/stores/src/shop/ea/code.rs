//! The small calculations of EA's protocols.

use aes::cipher::{block_padding::Pkcs7, BlockDecryptMut, BlockEncryptMut, KeyInit, KeyIvInit};
use sha2::{Digest, Sha256};

pub fn hex(b: &[u8]) -> String { crate::store_dl::gog::to_hex(b) }
pub fn unhex(t: &str) -> Vec<u8> {
    let d: Vec<u8> = t.bytes().filter_map(|c| (c as char).to_digit(16).map(|d| d as u8)).collect();
    if d.len() % 2 != 0 { return vec![]; }
    d.chunks(2).map(|p| p[0] << 4 | p[1]).collect()
}
pub fn sha256(b: &[u8]) -> Vec<u8> { Sha256::digest(b).to_vec() }
pub fn sha1(b: &[u8]) -> Vec<u8> { use sha1::Digest; sha1::Sha1::digest(b).to_vec() }
/// Base64 for addresses, without '='.
pub fn plain64(b: &[u8]) -> String { crate::base64::encode(b).replace('+', "-").replace('/', "_").trim_end_matches('=').into() }

pub fn hmac(key: &[u8], text: &[u8]) -> Vec<u8> {
    let mut k = [0u8; 64];
    if key.len() > 64 { k[..32].copy_from_slice(&sha256(key)); } else { k[..key.len()].copy_from_slice(key); }
    let pad = |x: u8| k.iter().map(|b| b ^ x).collect::<Vec<u8>>();
    sha256(&[pad(0x5c), sha256(&[pad(0x36), text.to_vec()].concat())].concat())
}

pub fn fnv(b: &[u8]) -> u64 { b.iter().fold(0xcbf2_9ce4_8422_2325, |h, &x| (h ^ x as u64).wrapping_mul(0x100_0000_01b3)) }

// ---- what the game and EA's program tell each other

/// The key everything begins with: 0, 1, 2 ... 15.
pub fn first_key() -> [u8; 16] { std::array::from_fn(|i| i as u8) }
pub fn seal(b: &[u8], key: &[u8; 16]) -> Vec<u8> { Ecb(aes::Aes128::new(key.into())).seal(b) }
pub fn open(b: &[u8], key: &[u8; 16]) -> Option<Vec<u8>> { Ecb(aes::Aes128::new(key.into())).open(b) }

/// Each block for itself; there is no crate for so little.
struct Ecb(aes::Aes128);
impl Ecb {
    fn seal(&self, b: &[u8]) -> Vec<u8> {
        use aes::cipher::BlockEncrypt;
        let fill = 16 - b.len() % 16;
        let mut out = b.to_vec();
        out.resize(b.len() + fill, fill as u8);
        for c in out.chunks_mut(16) { self.0.encrypt_block(c.into()); }
        out
    }
    fn open(&self, b: &[u8]) -> Option<Vec<u8>> {
        use aes::cipher::BlockDecrypt;
        if b.is_empty() || b.len() % 16 != 0 { return None; }
        let mut out = b.to_vec();
        for c in out.chunks_mut(16) { self.0.decrypt_block(c.into()); }
        let fill = *out.last()? as usize;
        if fill == 0 || fill > 16 || out[out.len() - fill..].iter().any(|&x| x as usize != fill) { return None; }
        out.truncate(out.len() - fill);
        Some(out)
    }
}

/// The key both sides go on with, from a number in the game's answer.
pub fn session_key(seed: u32) -> [u8; 16] {
    if seed == 0 { return first_key(); }
    let mut state = 7u32;
    fn next(s: &mut u32) -> u32 { *s = s.wrapping_mul(214_013).wrapping_add(2_531_011); *s >> 16 & 0xffff }
    state = next(&mut state).wrapping_add(seed);
    std::array::from_fn(|_| next(&mut state) as u8)
}
pub fn challenge(key: &str) -> String { hex(&seal(key.as_bytes(), &first_key())) }
pub fn seed(version: &str, answer: &str) -> u32 { let b = answer.as_bytes(); if version == "3" && b.len() > 1 { (b[0] as u32) << 8 | b[1] as u32 } else { 0 } }

/// A number that changes with the day; the game compares it with its own.
pub fn day_code(year: u32, month: u32, day: u32) -> u32 {
    let t = 104_729u32.wrapping_mul(year) ^ month.wrapping_mul(224_737) ^ day.wrapping_mul(350_377);
    t ^ t << 16 ^ t >> 16
}

/// Days since 1970 as year, month and day.
pub fn date(days: i64) -> (u32, u32, u32) {
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let d = z.rem_euclid(146_097);
    let y = (d - d / 1460 + d / 36_524 - d / 146_096) / 365;
    let n = d - (365 * y + y / 4 - y / 100);
    let m = (5 * n + 2) / 153;
    let month = if m < 10 { m + 3 } else { m - 9 };
    ((y + era * 400 + (month <= 2) as i64) as u32, month as u32, (n - (153 * m + 2) / 5 + 1) as u32)
}

// ---- licences

const LICENCE: [u8; 16] = [65, 50, 114, 45, 208, 130, 239, 176, 220, 100, 87, 197, 118, 104, 202, 9];
pub fn licence_seal(b: &[u8]) -> Vec<u8> { cbc::Encryptor::<aes::Aes128>::new(&LICENCE.into(), &[0; 16].into()).encrypt_padded_vec_mut::<Pkcs7>(b) }
pub fn licence_open(b: &[u8]) -> Option<Vec<u8>> { cbc::Decryptor::<aes::Aes128>::new(&LICENCE.into(), &[0; 16].into()).decrypt_padded_vec_mut::<Pkcs7>(b).ok() }

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_values() {
        assert_eq!(day_code(2026, 11, 7), 1_196_115_787);
        assert_eq!(hex(&session_key(0x6162)), "f057eb86a0bf8c57537b1aa6b98c6495");
        assert_eq!(session_key(0), first_key());
        let a = challenge("abc");
        assert_eq!(open(&unhex(&a), &first_key()).unwrap(), b"abc");
        assert_eq!(seed("3", &a), (a.as_bytes()[0] as u32) << 8 | a.as_bytes()[1] as u32);
        assert_eq!((seed("2", &a), seed("9", &a), seed("3", "")), (0, 0, 0));
        assert_eq!(hex(&hmac(b"key", b"The quick brown fox jumps over the lazy dog")), "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
        assert_eq!(fnv(b"a"), 0xaf63_dc4c_8601_ec8c);
        assert_eq!((date(0), date(20_764), date(-1), date(11_016)), ((1970, 1, 1), (2026, 11, 7), (1969, 12, 31), (2000, 2, 29)));
    }

    #[test]
    fn a_licence_opens_again() { assert_eq!(licence_open(&licence_seal(b"<License/>")).unwrap(), b"<License/>"); assert!(licence_open(b"short").is_none()); }
}
