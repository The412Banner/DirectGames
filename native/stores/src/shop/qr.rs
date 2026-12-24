//! QR codes (ISO 18004): bytes, medium error correction, versions 1 to 10. Enough for any address.

const BLOCKS: [(usize, usize, usize); 10] = [(16, 1, 10), (28, 1, 16), (44, 1, 26), (64, 2, 18), (86, 2, 24), (108, 4, 16), (124, 4, 18), (154, 4, 22), (182, 5, 22), (216, 5, 26)];
const ALIGN: [&[usize]; 10] = [&[], &[6, 18], &[6, 22], &[6, 26], &[6, 30], &[6, 34], &[6, 22, 38], &[6, 24, 42], &[6, 26, 46], &[6, 28, 50]];

fn times(a: u8, b: u8) -> u8 {
    let mut z = 0u16;
    for i in (0..8).rev() { z = (z << 1) ^ ((z >> 7) * 0x11d); z ^= ((b as u16 >> i) & 1) * a as u16; }
    z as u8
}

fn correction(data: &[u8], n: usize) -> Vec<u8> {
    let mut g = vec![0u8; n];
    g[n - 1] = 1;
    let mut root = 1;
    for _ in 0..n { for j in 0..n { g[j] = times(g[j], root); if j + 1 < n { g[j] ^= g[j + 1]; } } root = times(root, 2); }
    let mut r = vec![0u8; n];
    for &d in data { let f = d ^ r.remove(0); r.push(0); for j in 0..n { r[j] ^= times(g[j], f); } }
    r
}

/// Rows of points, true = dark. None when the text is too long.
pub fn code(text: &str) -> Option<Vec<Vec<bool>>> {
    let bytes = text.as_bytes();
    let v = (1..=10).find(|&v| bytes.len() + if v < 10 { 2 } else { 3 } <= BLOCKS[v - 1].0)?;
    let (room, blocks, ec) = BLOCKS[v - 1];
    // Kind, length, bytes, end, filling.
    let mut bits: Vec<bool> = Vec::new();
    let mut put = |value: usize, n: usize| for i in (0..n).rev() { bits.push(value >> i & 1 == 1) };
    put(4, 4);
    put(bytes.len(), if v < 10 { 8 } else { 16 });
    for &b in bytes { put(b as usize, 8); }
    put(0, 4.min(room * 8 - 4 - if v < 10 { 8 } else { 16 } - bytes.len() * 8));
    while bits.len() % 8 != 0 { bits.push(false); }
    let mut data: Vec<u8> = bits.chunks(8).map(|c| c.iter().fold(0, |a, &b| a << 1 | b as u8)).collect();
    for f in [0xec, 0x11].into_iter().cycle() { if data.len() >= room { break; } data.push(f); }
    // The blocks are woven into each other; the last ones are one longer.
    let (short, long) = (room / blocks, room % blocks);
    let mut parts = Vec::new();
    let mut at = 0;
    for b in 0..blocks { let n = short + (b >= blocks - long) as usize; parts.push(data[at..at + n].to_vec()); at += n; }
    let fixes: Vec<Vec<u8>> = parts.iter().map(|p| correction(p, ec)).collect();
    let mut all = Vec::new();
    for i in 0..=short { for p in &parts { if let Some(&b) = p.get(i) { all.push(b); } } }
    for i in 0..ec { for f in &fixes { all.push(f[i]); } }

    let n = v * 4 + 17;
    let mut dark = vec![vec![false; n]; n];
    let mut fixed = vec![vec![false; n]; n];
    let mut set = |x: usize, y: usize, on: bool| { dark[y][x] = on; fixed[y][x] = true; };
    for i in 0..n { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0); }
    for (cx, cy) in [(3i32, 3i32), (n as i32 - 4, 3), (3, n as i32 - 4)] {
        for dy in -4..=4i32 { for dx in -4..=4i32 { let (x, y) = (cx + dx, cy + dy); if x >= 0 && y >= 0 && x < n as i32 && y < n as i32 { let d = dx.abs().max(dy.abs()); set(x as usize, y as usize, d != 2 && d != 4); } } }
    }
    let a = ALIGN[v - 1];
    for (i, &x) in a.iter().enumerate() { for (j, &y) in a.iter().enumerate() {
        if (i == 0 && j == 0) || (i == 0 && j == a.len() - 1) || (i == a.len() - 1 && j == 0) { continue; }
        for dy in -2..=2i32 { for dx in -2..=2i32 { set((x as i32 + dx) as usize, (y as i32 + dy) as usize, dx.abs().max(dy.abs()) != 1); } }
    } }
    if v >= 7 {
        let mut r = v;
        for _ in 0..12 { r = r << 1 ^ (r >> 11) * 0x1f25; }
        let w = v << 12 | r;
        for i in 0..18 { let (a, b, on) = (n - 11 + i % 3, i / 3, w >> i & 1 == 1); set(a, b, on); set(b, a, on); }
    }
    // One of eight patterns laid over it, number 0; every reader takes any.
    let format = |set: &mut dyn FnMut(usize, usize, bool)| {
        let d = 0usize; // medium, pattern 0
        let mut r = d;
        for _ in 0..10 { r = r << 1 ^ (r >> 9) * 0x537; }
        let w = (d << 10 | r) ^ 0x5412;
        let bit = |i: usize| w >> i & 1 == 1;
        for i in 0..6 { set(8, i, bit(i)); }
        set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8));
        for i in 9..15 { set(14 - i, 8, bit(i)); }
        for i in 0..8 { set(n - 1 - i, 8, bit(i)); }
        for i in 8..15 { set(8, n - 15 + i, bit(i)); }
        set(8, n - 8, true);
    };
    format(&mut set);
    let mut i = 0;
    let mut right = n as i32 - 1;
    while right >= 1 {
        if right == 6 { right = 5; }
        for k in 0..n { for j in 0..2 {
            let x = (right - j) as usize;
            let up = (right + 1) & 2 == 0;
            let y = if up { n - 1 - k } else { k };
            if !fixed[y][x] { let on = i < all.len() * 8 && all[i / 8] >> (7 - i % 8) & 1 == 1; i += 1; dark[y][x] = on ^ ((x + y) % 2 == 0); }
        } }
        right -= 2;
    }
    Some(dark)
}

#[cfg(test)]
mod tests {
    #[test]
    fn sizes() {
        assert_eq!(super::code("https://s.team/q/1/12345678901234567890").unwrap().len(), 29);
        assert!(super::code(&"x".repeat(400)).is_none());
        if let Ok(f) = std::env::var("QR_OUT") {
            for (i, t) in ["hello", "https://s.team/q/1/12345678901234567890", &"abc123".repeat(20), &"z9".repeat(100)].iter().enumerate() {
                std::fs::write(format!("{f}/{i}.txt"), format!("{t}\n{}", super::code(t).unwrap().iter().map(|r| r.iter().map(|&b| if b { '1' } else { '0' }).collect::<String>()).collect::<Vec<_>>().join("\n"))).unwrap();
            }
        }
    }
}
