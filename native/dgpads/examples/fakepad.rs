//! Stands in for the app: fakepad FILE SECONDS [still] writes a controller file and keeps pressing A
//! (half a second down, half a second up) with the left stick to the right; "still" touches nothing,
//! "sticks" moves the left stick to and fro and the cross, without buttons.
use std::os::unix::fs::FileExt;
use std::time::{Duration, Instant};

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let f = std::fs::OpenOptions::new().read(true).write(true).create(true).truncate(true).open(&a[1]).unwrap();
    let mut b = vec![0u8; 4096];
    b[..8].copy_from_slice(b"BANNERIN");
    let mut put = |at: usize, v: u32| b[at..at + 4].copy_from_slice(&v.to_le_bytes());
    // Version, sizes, number of copies, journal, place.
    for (i, v) in [1, 1, 4096, 256, 128, 4, 256, 0].into_iter().enumerate() { put(8 + 4 * i, v); }
    // The settings part, with the identity of an Xbox 360 controller.
    put(12, 7);
    put(0xb00, u32::from_le_bytes(*b"BCTL"));
    for (at, v) in [(0xb04, 256), (0xb0c, 1), (0xb40, 1), (0xb44, 3), (0xb48, 0x045e), (0xb4c, 0x028e), (0xb50, 0x0114)] { put(at, v); }
    f.write_all_at(&b, 0).unwrap();
    let start = Instant::now();
    let mut n = 0u32;
    while start.elapsed() < Duration::from_secs(a[2].parse().unwrap()) {
        n += 1;
        let at = 0x100 + (n as u64 % 4) * 128;
        let mut w = [0u32; 23];
        (w[0], w[1]) = (n, 1);
        match a.get(3).map(String::as_str) {
            None => (w[4], w[15]) = (n, 20000),
            Some("sticks") => (w[15], w[21]) = ((n % 4 * 8000) as u32, (n / 4) % 2),
            _ => {}
        }
        f.write_all_at(&(2 * n - 1).to_le_bytes(), at).unwrap();
        let bytes: Vec<u8> = w.iter().flat_map(|w| w.to_le_bytes()).collect();
        f.write_all_at(&bytes, at + 4).unwrap();
        f.write_all_at(&(2 * n).to_le_bytes(), at).unwrap();
        f.write_all_at(&n.to_le_bytes(), 0x44).unwrap();
        std::thread::sleep(Duration::from_millis(500));
    }
}
