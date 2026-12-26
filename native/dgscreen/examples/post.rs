//! Runs frames through the effects and the frame generation without a display and saves them.
//! post OUTFOLDER WIDTH HEIGHT SHOWNW SHOWNH FRAMES "scaling,sharpness,cas,deband,hdr,fxaa,toon,crt,ntsc,made,times,model" [LSFG shaders] [input.raw]
//! input.raw: width, height as u32, then RGBA points; it is moved 8 points per frame.

use dgscreen::ndk::Buffer;
use dgscreen::post::{self, Job, Look, Post, Work};
use std::sync::mpsc;
use std::time::{Duration, Instant};

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let n = |i: usize| a[i].parse::<i32>().unwrap();
    let (w, h, shown, frames) = (n(2), n(3), (n(4), n(5)), n(6));
    let o: Vec<i32> = a[7].split(',').map(|v| v.parse().unwrap()).collect();
    let look = Look { scaling: o[0], sharpness: o[1], cas: o[2], deband: o[3], hdr: o[4] > 0, fxaa: o[5] > 0, toon: o[6] > 0, crt: o[7] > 0, ntsc: o[8] > 0,
        brightness: 0.0, contrast: 0.0, gamma: 1.0, saturation: 100.0, made: o[9], times: o[10], flow: 0.8, model: o[11] };
    println!("something to do: {}", look.apply(120.0, a.get(8).map(String::as_str).filter(|s| !s.is_empty())));
    let input = a.get(9).map(|f| std::fs::read(f).unwrap());
    let picture = |x: i32, y: i32, f: i32| -> u32 {
        if let Some(d) = &input {
            let (iw, ih) = (u32::from_le_bytes(d[0..4].try_into().unwrap()) as i32, u32::from_le_bytes(d[4..8].try_into().unwrap()) as i32);
            let (x, y) = (((x + f * 8) * iw / w).rem_euclid(iw), (y * ih / h).min(ih - 1));
            let at = 8 + (y * iw + x) as usize * 4;
            return u32::from_le_bytes(d[at..at + 4].try_into().unwrap()) | 0xff00_0000;
        }
        let ball = (x - 100 - f * 16).pow(2) + (y - h / 2).pow(2) < 60 * 60;
        if ball { 0xff20_40ff } else if (x / 32 + y / 32) % 2 == 0 { 0xff50_5050 } else { 0xffa0_a0a0 }
    };
    let buffers: Vec<Buffer> = (0..4).map(|_| Buffer::drawable(w as u32, h as u32).unwrap()).collect();
    let (send, results) = mpsc::channel();
    let p = Post::start(std::env::var("DG_POST_DRIVER").ok(), move |m| { let _ = send.send(m); }).unwrap();
    let period = 8_333_333;
    let mut count = 0;
    for f in 0..frames {
        let b = &buffers[f as usize % 4];
        b.paint(|out, stride| for y in 0..h { for x in 0..w { out[y as usize * stride + x as usize] = picture(x, y, f); } });
        let t = Instant::now();
        p.work(Work::Frame(Job { chain: 1, epoch: 0, index: f as usize % 4, buffer: b.clone(), ready: None, shown, last_vsync: post::now(), period }));
        let Ok(Some(m)) = results.recv_timeout(Duration::from_secs(20)) else { println!("no answer"); return };
        let recorded = t.elapsed();
        if let Some(d) = &m.done { use std::os::fd::AsRawFd; dglink::wait_readable(d.as_raw_fd(), 2000); }
        println!("frame {f}: {} pictures{}, handed in after {:.1} ms, done after {:.1} ms, sizes {:?}, times {:?}", m.pictures.len(), if m.failed { " FAILED" } else { "" },
            recorded.as_secs_f32() * 1e3, t.elapsed().as_secs_f32() * 1e3, m.pictures.first().map(|x| x.size), m.pictures.iter().map(|x| (x.when as i64 - post::now() as i64) / 1000).collect::<Vec<_>>());
        for x in m.pictures {
            if f >= frames - 2 { x.buffer.save(&format!("{}/post-{count:03}.raw", a[1])); }
            count += 1;
            p.work(Work::Back { buffer: x.number, fence: x.ready });
        }
        std::thread::sleep(Duration::from_millis(16).saturating_sub(t.elapsed()));
    }
    if let Some(e) = post::problem() { println!("problem: {e}"); }
    // The end frees the device; DG_AGAIN = number of further starts to see that nothing piles up.
    drop(p);
    let mapped = || std::fs::read_to_string("/proc/self/statm").unwrap().split(' ').nth(1).unwrap().parse::<i64>().unwrap() * 4 / 1024;
    std::thread::sleep(Duration::from_millis(700));
    println!("after the end: {} MB", mapped());
    for _ in 0..std::env::var("DG_AGAIN").ok().and_then(|v| v.parse().ok()).unwrap_or(0) {
        let (send, results) = mpsc::channel();
        let p = Post::start(std::env::var("DG_POST_DRIVER").ok(), move |m| { let _ = send.send(m); }).unwrap();
        for f in 0..3usize {
            p.work(Work::Frame(Job { chain: 1, epoch: 0, index: f, buffer: buffers[f].clone(), ready: None, shown, last_vsync: post::now(), period }));
            let Ok(Some(m)) = results.recv_timeout(Duration::from_secs(20)) else { println!("no answer"); return };
            if m.failed { println!("FAILED"); }
        }
        drop(p);
        while results.recv().is_ok_and(|m| m.is_some()) {}
        std::thread::sleep(Duration::from_millis(100));
        println!("again: {} MB", mapped());
    }
}
