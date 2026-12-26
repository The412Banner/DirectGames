//! Opens the pipes a Ubisoft game looks for Ubisoft Connect on, and starts the game. What the game writes
//! there goes to the app, and the app's answers go back (native/stores/src/shop/ubisoft/live.rs).
//! When and how things have to happen here is from DroidDeck's launcher (GPL-3.0).
//!
//! dgubi.exe PORT KEY FOLDER COMMAND LINE...

#![cfg_attr(windows, windows_subsystem = "windows")]

#[cfg(windows)]
mod win;

#[cfg(not(windows))]
fn main() {}

#[cfg(windows)]
fn main() { std::process::exit(game::run()); }

#[cfg(windows)]
mod game {
    use crate::win::{self, Handle};
    use std::io::{Read, Write};
    use std::net::TcpStream;
    use std::sync::atomic::{AtomicU32, Ordering};
    use std::sync::{Arc, Mutex};
    use std::thread;
    use std::time::{Duration, Instant};

    const PROCESS: &str = "uplay_api_process_ipc_pipe_";
    const SERVICE: &str = "uplay_service_ipc_pipe_";
    /// Those whose messages have their length in front.
    const TALK: [&str; 5] = ["game_start_ipc_pipe_", PROCESS, "uplay_ipc_pipe_", "uplay_aux_ipc_pipe_", "orbit_ipc_pipe_"];
    /// A game may open these; nobody answers there.
    const QUIET: [&str; 5] = [SERVICE, "upc_api_process_ipc_pipe_standard", "uplay_protocol_ipc_pipe_", "uplay_overlay_ipc_pipe_", "uplay_crash_reporter_ipc_pipe_"];

    struct All { port: u16, key: String, /// Tells Ubisoft's starter that the game has come up, so that it lets go.
        up: Handle, game: AtomicU32, log: Mutex<Option<TcpStream>> }

    fn give(s: &mut TcpStream, b: &[u8]) -> Option<()> { let mut p = (b.len() as u32).to_le_bytes().to_vec(); p.extend_from_slice(b); s.write_all(&p).ok() }
    fn piece(s: &mut TcpStream) -> Option<Vec<u8>> {
        let mut n = [0u8; 4];
        s.read_exact(&mut n).ok()?;
        let mut b = vec![0u8; u32::from_le_bytes(n) as usize];
        s.read_exact(&mut b).ok()?;
        Some(b)
    }

    impl All {
        fn app(&self, what: &str, process: u32) -> Option<TcpStream> {
            let mut s = TcpStream::connect(("127.0.0.1", self.port)).ok()?;
            let _ = s.set_nodelay(true);
            s.write_all(format!("{} {what} {process}\n", self.key).as_bytes()).ok()?;
            Some(s)
        }
        fn say(&self, t: &str) {
            let mut l = self.log.lock().unwrap();
            if l.is_none() { *l = self.app("log", 0); }
            if let Some(s) = l.as_mut() { if give(s, t.as_bytes()).and_then(|_| piece(s)).is_none() { *l = None; } }
        }

        fn serve(self: &Arc<All>, session: u32, name: &'static str) {
            let all = self.clone();
            thread::spawn(move || {
                let full = format!(r"\\.\pipe\terminal_{session}_{name}");
                loop {
                    let Some(pipe) = win::accept(&full) else { all.say(&format!("{name} cannot be opened ({})", win::last_error())); return };
                    let all = all.clone();
                    thread::spawn(move || { let _ = all.talk(name, pipe); });
                }
            });
        }

        fn talk(&self, name: &str, pipe: Handle) -> Option<()> {
            let mut app = self.app(name, pipe.client_pid().unwrap_or(0))?;
            let answer = |b: &[u8]| { if b.is_empty() { return true; } let mut p = (b.len() as u32).to_be_bytes().to_vec(); p.extend_from_slice(b); pipe.write_all(&p) };
            if name == SERVICE { answer(&piece(&mut app)?); }
            let (mut had, mut chunk) = (vec![], vec![0u8; 65536]);
            while let Some(n) = pipe.read(&mut chunk) {
                if !TALK.contains(&name) { give(&mut app, &chunk[..n])?; piece(&mut app)?; continue; }
                had.extend_from_slice(&chunk[..n]);
                while had.len() >= 4 {
                    let n = u32::from_be_bytes([had[0], had[1], had[2], had[3]]) as usize;
                    if n > 16 << 20 { return None; }
                    if had.len() < 4 + n { break; }
                    give(&mut app, &had[4..4 + n])?;
                    had.drain(..4 + n);
                    let a = piece(&mut app)?;
                    if name == PROCESS && a.len() >= 4 {
                        self.game.store(u32::from_le_bytes([a[0], a[1], a[2], a[3]]), Ordering::SeqCst);
                        answer(&a[4..]);
                        self.up.set();
                    } else { answer(&a); }
                }
            }
            None
        }
    }

    pub fn run() -> i32 {
        let mut a = std::env::args().skip(1);
        let (Some(port), Some(key), Some(folder)) = (a.next().and_then(|p| p.parse().ok()), a.next(), a.next()) else { return 2 };
        let line = a.map(|w| if w.is_empty() || w.contains([' ', '\t']) { format!("\"{w}\"") } else { w }).collect::<Vec<_>>().join(" ");
        let all = Arc::new(All { port, key, up: win::inheritable_event(), game: AtomicU32::new(0), log: Default::default() });
        let session = win::session_id();
        for name in TALK.into_iter().chain(QUIET) { all.serve(session, name); }
        // The pipes have to be there before the game looks.
        thread::sleep(Duration::from_millis(300));

        let began = Instant::now();
        let (first, process) = match win::spawn(&line, &folder) { Ok(c) => c, Err(e) => { all.say(&format!("the game did not start ({e})")); return 1 } };
        all.say(&format!("started as process {process}"));
        while !first.wait(1000) {}
        let mut code = first.exit_code();
        all.say(&format!("process {process} ended with {code:#x}"));
        // It ends at once and has Ubisoft's starter start it anew; some games do so again later.
        let (mut since, mut limit) = (Instant::now(), Duration::from_secs(120));
        loop {
            let game = all.game.swap(0, Ordering::SeqCst);
            if game != 0 {
                if let Some(h) = win::open_process(game) { while !h.wait(500) {} code = h.exit_code(); }
                all.say(&format!("the game, process {game}, ended with {code:#x}"));
                since = Instant::now();
                // One that has been played is hardly started anew.
                limit = Duration::from_secs(if began.elapsed() > Duration::from_secs(60) { 2 } else { 15 });
                continue;
            }
            if since.elapsed() >= limit { break; }
            thread::sleep(Duration::from_millis(250));
        }
        all.say("done");
        code as i32
    }
}
