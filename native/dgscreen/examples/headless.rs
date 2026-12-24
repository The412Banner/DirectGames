//! Stands in for the app without a display: takes windows and frames, prints what it sees.
//! headless SOCKET WIDTH HEIGHT SECONDS [click]. DG_CLICKS=second:x:y,... clicks there (twice with a fourth :2). DG_OPTIONS=vsync,graph,second sends the live choices then.

use dgscreen::engine::{self, Event};
use dglink::{kind, Message};
use std::time::Duration;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (w, h, seconds): (i32, i32, u32) = (a[2].parse().unwrap(), a[3].parse().unwrap(), a[4].parse().unwrap());
    let e = engine::start(&a[1], w, h, 120.0, std::env::var("DG_NITS").ok().and_then(|n| n.parse().ok()).map_or([0; 3], |n| [n, n, 3000])).expect("start");
    let (mut last, mut pasted) = (0, 0);
    for s in 0..seconds {
        std::thread::sleep(Duration::from_secs(1));
        let t = e.stats.lock().unwrap().clone();
        let o: Vec<i32> = std::env::var("DG_OPTIONS").map(|t| t.split(',').filter_map(|v| v.parse().ok()).collect()).unwrap_or_default();
        if o.len() == 3 && s as i32 == o[2] { e.post(Event::Options([o[0], o[1]])); }
        println!("{s:3} processes {} games {} frames +{} size {}x{} relative {} shaders {}/{} api {} hdr {} typing {} wanted {} copied {:?}", t.processes, t.games, t.frames - last, t.width, t.height, t.relative, t.building, t.built, t.api, t.hdr, t.typing, t.wanted, t.copied);
        last = t.frames;
        // DG_OFFER=second:text puts a text on the phone's side.
        if let Some((at, text)) = std::env::var("DG_OFFER").ok().as_ref().and_then(|o| o.split_once(':')) {
            if at.parse() == Ok(s) { e.post(Event::Offer); }
            if t.wanted > pasted { pasted = t.wanted; e.post(Event::Paste(text.into())); }
        }
        for c in std::env::var("DG_CLICKS").unwrap_or_default().split(',') {
            let c: Vec<i32> = c.split(':').filter_map(|v| v.parse().ok()).collect();
            if c.len() < 3 || c[0] != s as i32 { continue; }
            e.post(Event::Send(Message::new(kind::MOUSE, &[0x8001, c[1], c[2], 0])));
            // A finger has no way to be somewhere before it presses.
            if std::env::var_os("DG_FINGER").is_none() { std::thread::sleep(Duration::from_millis(60)); }
            if c.len() == 6 {
                // second:x:y:0:x2:y2 drags from one place to the other.
                e.post(Event::Send(Message::new(kind::MOUSE, &[2, 0, 0, 0])));
                for i in 1..=20 {
                    std::thread::sleep(Duration::from_millis(16));
                    e.post(Event::Send(Message::new(kind::MOUSE, &[0x8001, c[1] + (c[4] - c[1]) * i / 20, c[2] + (c[5] - c[2]) * i / 20, 0])));
                }
                e.post(Event::Send(Message::new(kind::MOUSE, &[4, 0, 0, 0])));
                continue;
            }
            for _ in 0..c.get(3).copied().unwrap_or(1) {
                for f in [2, 4] { e.post(Event::Send(Message::new(kind::MOUSE, &[f, 0, 0, 0]))); std::thread::sleep(Duration::from_millis(50)); }
            }
        }
        if a.get(5).is_some() && s % 3 == 2 {
            // Without a surface only messages can go out, so the click is sent as it is.
            for m in [Message::new(kind::MOUSE, &[0x8001, 400, 300, 0]), Message::new(kind::MOUSE, &[2, 0, 0, 0]), Message::new(kind::MOUSE, &[4, 0, 0, 0]),
                      Message::new(kind::KEY, &[0x1e, 0]), Message::new(kind::KEY, &[0x1e, 2])] { e.post(Event::Send(m)); }
        }
    }
}
