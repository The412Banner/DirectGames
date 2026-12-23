//! Stands in for the app without a display: takes windows and frames, prints what it sees.
//! headless SOCKET WIDTH HEIGHT SECONDS [click]. DG_OPTIONS=vsync,graph sends the live choices halfway.

use dgscreen::engine::{self, Event};
use dglink::{kind, Message};
use std::time::Duration;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (w, h, seconds): (i32, i32, u32) = (a[2].parse().unwrap(), a[3].parse().unwrap(), a[4].parse().unwrap());
    let e = engine::start(&a[1], w, h, 120.0).expect("start");
    let mut last = 0;
    for s in 0..seconds {
        std::thread::sleep(Duration::from_secs(1));
        let t = e.stats.lock().unwrap().clone();
        if s == seconds / 2 {
            if let Some(o) = std::env::var("DG_OPTIONS").ok().and_then(|t| t.split_once(',').and_then(|(a, b)| Some([a.parse().ok()?, b.parse().ok()?]))) { e.post(Event::Options(o)); }
        }
        println!("{s:3} processes {} games {} frames +{} size {}x{} relative {} shaders {}/{} api {}", t.processes, t.games, t.frames - last, t.width, t.height, t.relative, t.building, t.built, t.api);
        last = t.frames;
        if a.get(5).is_some() && s % 3 == 2 {
            // Without a surface only messages can go out, so the click is sent as it is.
            for m in [Message::new(kind::MOUSE, &[0x8001, 400, 300, 0]), Message::new(kind::MOUSE, &[2, 0, 0, 0]), Message::new(kind::MOUSE, &[4, 0, 0, 0]),
                      Message::new(kind::KEY, &[0x1e, 0]), Message::new(kind::KEY, &[0x1e, 2])] { e.post(Event::Send(m)); }
        }
    }
}
