//! One chunk: header, contents (zlib or plain), SHA-1.
//!  - 41-byte header: magic(4) headerVersion(4) headerSize(4) compressedSize(4) GUID(16) hash(8)
//!    storedAs(1); the contents start at `max(headerSize, 41)`;
//!  - contents = the next `compressedSize` bytes, or whatever the body still has (a short body
//!    is not an error here, the SHA-1 decides);
//!  - `storedAs & 1` → zlib, `& 2` → encrypted (we have no key).

use std::io::{Read, Write};

use sha1::{Digest, Sha1};

use super::manifest::ChunkInfo;

/// What a chunk holds at most.
pub const CHUNK_SIZE: usize = 1 << 20;
/// The error of [`open`] no other server can help with.
pub const ENCRYPTED: &str = "encrypted chunk";

/// Chunk file magic (`0xB1FE3AA2`).
pub const CHUNK_MAGIC: u32 = 0xB1FE_3AA2;

/// Bytes Java reads before looking at the header (`byte[] hdrBuf = new byte[41]`).
pub const CHUNK_HEADER_PREFIX: usize = 41;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ChunkHeader {
    pub header_version: i32,
    pub header_size: i32,
    pub compressed_size: i32,
    pub stored_as: u8,
}

impl ChunkHeader {
    pub fn is_compressed(&self) -> bool {
        (self.stored_as & 1) != 0
    }

    /// Where the payload begins in the body (`if (headerSize > 41) skipFully(headerSize - 41)`).
    pub fn payload_start(&self) -> usize {
        if self.header_size > CHUNK_HEADER_PREFIX as i32 {
            self.header_size as usize
        } else {
            CHUNK_HEADER_PREFIX
        }
    }
}

/// `readFully(hdrBuf)` + header decode. `Err` = the Java `continue`/exception paths
/// (short stream, bad magic).
pub fn parse_chunk_header(body: &[u8]) -> Result<ChunkHeader, String> {
    if body.len() < CHUNK_HEADER_PREFIX {
        return Err(format!(
            "Stream ended after {}/{} bytes",
            body.len(),
            CHUNK_HEADER_PREFIX
        ));
    }
    let le = |o: usize| i32::from_le_bytes([body[o], body[o + 1], body[o + 2], body[o + 3]]);
    let magic = le(0) as u32;
    if magic != CHUNK_MAGIC {
        return Err(format!("Bad chunk magic (streaming): 0x{magic:x}"));
    }
    Ok(ChunkHeader {
        header_version: le(4),
        header_size: le(8),
        compressed_size: le(12),
        stored_as: body[40],
    })
}

/// The payload slice Java's read loop would consume: `compressedSize` bytes after the header,
/// truncated to what the body holds (`if (n <= 0) break;`). `Err` when the header skip runs
/// past the body (`skipFully` throws).
pub fn chunk_payload<'a>(body: &'a [u8], hdr: &ChunkHeader) -> Result<&'a [u8], String> {
    let start = hdr.payload_start();
    if start > body.len() {
        return Err("Stream ended during skip".to_string());
    }
    let want = if hdr.compressed_size <= 0 {
        0
    } else {
        hdr.compressed_size as usize
    };
    let avail = body.len() - start;
    let take = want.min(avail);
    Ok(&body[start..start + take])
}

/// One downloaded body → its contents, checked against the list's SHA-1. An error means "try the
/// next server".
pub fn open(body: &[u8], expected_sha1: Option<&[u8; 20]>) -> Result<Vec<u8>, String> {
    let hdr = parse_chunk_header(body)?;
    if hdr.stored_as & 2 != 0 {
        return Err(ENCRYPTED.to_string());
    }
    let payload = chunk_payload(body, &hdr)?;
    let data = if hdr.is_compressed() {
        // A stream that ends early is caught by the SHA-1 like any other wrong contents.
        let mut out = Vec::with_capacity(CHUNK_SIZE);
        flate2::read::ZlibDecoder::new(payload).read_to_end(&mut out).map_err(|e| format!("inflate: {e}"))?;
        out
    } else {
        payload.to_vec()
    };
    match expected_sha1 {
        Some(want) if Sha1::digest(&data).as_slice() != &want[..] => Err("Chunk SHA-1 mismatch".to_string()),
        _ => Ok(data),
    }
}

pub fn deflate(data: &[u8]) -> Vec<u8> {
    let mut e = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
    let _ = e.write_all(data);
    e.finish().unwrap_or_default()
}

/// Epic's rolling hash (a relative of CRC-64-ECMA; from Legendary's `rolling_hash.py`, GPL-3.0).
fn rolling_hash(data: &[u8]) -> u64 {
    let table: Vec<u64> = (0..256u64).map(|i| (0..8).fold(i, |v, _| if v & 1 == 1 { (v >> 1) ^ 0xC96C_5795_D787_0F42 } else { v >> 1 })).collect();
    data.iter().fold(0, |h: u64, b| h.rotate_left(1) ^ table[*b as usize])
}

/// Up to 1 MiB as a chunk file for the cloud, padded as Epic's launcher does it.
pub fn pack(guid: [u32; 4], data: &[u8]) -> (ChunkInfo, Vec<u8>) {
    let mut data = data.to_vec();
    data.resize(CHUNK_SIZE, 0);
    let ints: Vec<u8> = guid.iter().flat_map(|v| v.to_le_bytes()).collect();
    let sha1: [u8; 20] = Sha1::digest(&data).into();
    let hash = rolling_hash(&data);
    let packed = deflate(&data);
    let mut out = CHUNK_MAGIC.to_le_bytes().to_vec();
    for v in [3u32, 66, packed.len() as u32] { out.extend(v.to_le_bytes()); }
    out.extend(&ints);
    out.extend(hash.to_le_bytes());
    out.push(1);
    out.extend(sha1);
    out.push(3); // both hashes are given
    out.extend((CHUNK_SIZE as u32).to_le_bytes());
    out.extend(packed);
    let info = ChunkInfo { guid, hash, sha1: Some(sha1), group_num: (crc32fast::hash(&ints) % 100) as i32, window_size: CHUNK_SIZE as i32, file_size: out.len() as i64, secret: [0; 4] };
    (info, out)
}

#[cfg(test)]
pub(crate) mod test_support {
    use super::*;

    /// Build a chunk body the way the CDN serves it.
    pub fn build_chunk_body(
        decompressed: &[u8],
        compress: bool,
        extra_header: usize,
        declared_compressed_size: Option<i32>,
    ) -> Vec<u8> {
        let payload = if compress {
            let mut enc =
                flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
            enc.write_all(decompressed).unwrap();
            enc.finish().unwrap()
        } else {
            decompressed.to_vec()
        };
        let header_size = (CHUNK_HEADER_PREFIX + extra_header) as i32;
        let mut out = Vec::new();
        out.extend_from_slice(&CHUNK_MAGIC.to_le_bytes());
        out.extend_from_slice(&3i32.to_le_bytes()); // headerVersion
        out.extend_from_slice(&header_size.to_le_bytes());
        out.extend_from_slice(
            &declared_compressed_size
                .unwrap_or(payload.len() as i32)
                .to_le_bytes(),
        );
        out.extend_from_slice(&[0xAB; 16]); // GUID (unused by the reader)
        out.extend_from_slice(&[0xCD; 8]); // hash (unused by the reader)
        out.push(if compress { 1 } else { 0 });
        out.extend(std::iter::repeat(0x5A).take(extra_header));
        assert_eq!(out.len(), header_size as usize);
        out.extend_from_slice(&payload);
        out
    }

    pub fn sha1_of(data: &[u8]) -> [u8; 20] {
        let mut h = Sha1::new();
        h.update(data);
        let d = h.finalize();
        let mut out = [0u8; 20];
        out.copy_from_slice(&d);
        out
    }
}

#[cfg(test)]
mod tests {
    use super::test_support::*;
    use super::*;

    fn sample_data() -> Vec<u8> {
        (0..200_000u32).map(|i| (i % 251) as u8).collect()
    }

    #[test]
    fn header_parse_matches_java_fields() {
        let body = build_chunk_body(b"hello", true, 5, None);
        let h = parse_chunk_header(&body).unwrap();
        assert_eq!(h.header_version, 3);
        assert_eq!(h.header_size, 46);
        assert!(h.is_compressed());
        assert_eq!(h.payload_start(), 46);
        let short = ChunkHeader {
            header_version: 0,
            header_size: 20,
            compressed_size: 1,
            stored_as: 0,
        };
        assert_eq!(short.payload_start(), 41, "headerSize < 41 → payload still starts at 41");
    }

    #[test]
    fn short_or_wrong_magic_bodies_are_rejected() {
        assert!(parse_chunk_header(&[0u8; 40]).is_err());
        let mut body = build_chunk_body(b"x", false, 0, None);
        body[0] ^= 0xFF;
        assert!(parse_chunk_header(&body).unwrap_err().contains("Bad chunk magic"));
    }

    #[test]
    fn payload_is_truncated_to_the_body_not_an_error() {
        let body = build_chunk_body(b"abcdef", false, 0, Some(100));
        let h = parse_chunk_header(&body).unwrap();
        assert_eq!(chunk_payload(&body, &h).unwrap(), b"abcdef");
        let neg = build_chunk_body(b"abcdef", false, 0, Some(-1));
        let h = parse_chunk_header(&neg).unwrap();
        assert_eq!(chunk_payload(&neg, &h).unwrap(), b"");
        // headerSize past the body → skipFully throws.
        let mut far = build_chunk_body(b"abcdef", false, 0, None);
        far[8..12].copy_from_slice(&5000i32.to_le_bytes());
        let h = parse_chunk_header(&far).unwrap();
        assert!(chunk_payload(&far, &h).is_err());
    }

    #[test]
    fn contents_are_opened_and_checked() {
        let data = sample_data();
        let packed = build_chunk_body(&data, true, 3, None);
        assert_eq!(open(&packed, Some(&sha1_of(&data))).unwrap(), data);
        assert_eq!(open(&packed, None).unwrap(), data);
        assert_eq!(open(&build_chunk_body(b"plain", false, 0, None), Some(&sha1_of(b"plain"))).unwrap(), b"plain");
        assert!(open(&packed, Some(&[0x42; 20])).unwrap_err().contains("SHA-1"));
        assert!(open(&packed[..packed.len() - 1000], Some(&sha1_of(&data))).is_err(), "cut off");
        let mut broken = packed.clone();
        for b in broken.iter_mut().skip(60).take(64) { *b ^= 0x55; }
        assert!(open(&broken, Some(&sha1_of(&data))).is_err());
        let mut secret = packed;
        secret[40] |= 2;
        assert_eq!(open(&secret, None).unwrap_err(), ENCRYPTED);
    }

    #[test]
    fn a_packed_chunk_opens_again() {
        let (info, body) = pack([1, 2, 3, 4], b"a save");
        assert_eq!(info.file_size as usize, body.len());
        let data = open(&body, info.sha1.as_ref()).unwrap();
        assert_eq!((data.len(), &data[..6]), (CHUNK_SIZE, &b"a save"[..]));
        // Python: zlib.crc32(struct.pack('<IIII', 1, 2, 3, 4)) % 100, and Legendary's get_hash.
        assert_eq!(info.group_num, 91);
        assert_eq!(rolling_hash(b"a save"), 0x344a1cedfe966de4);
    }
}
