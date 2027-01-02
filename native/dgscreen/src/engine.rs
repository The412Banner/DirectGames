//! One thread that owns the whole screen: it takes frames and windows from the Wine processes,
//! hands them to the display and passes the input on.

use crate::desktop::{fit_part, inside, seen, Area, Desktop, Game, Pixels, Shape, Turn};
use crate::latch::Latch;
use crate::post::{self, Job, Look, Made, Picture, Post, Work};
use crate::ndk::{self, log, Buffer, Change, Layer, Rect, Report, Window};
use dglink::{kind, Message, RecvError};
use std::collections::{HashMap, VecDeque};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};
use std::sync::{mpsc, Arc, Mutex};
use std::time::{Duration, Instant};

const Z_GAME: i32 = 10;
const Z_WINDOWS: i32 = 1000;
const Z_CURSOR: i32 = 2000;

pub enum Event {
    Surface(Option<(Window, i32, i32)>),
    /// Windows mouse flags, position in display pixels or movement, wheel.
    Pointer { flags: i32, x: f32, y: f32, wheel: i32 },
    Send(Message),
    /// The user wants to see this program.
    Front(i32),
    /// Frames per second, 0 = no limit.
    Limit(f32),
    Shape(Shape),
    /// Whether a small game that is alone on the desktop fills the display.
    Enlarge(bool),
    /// The quarters by which Android turns what is shown.
    Turn(i32),
    /// The display's refresh rate, and the pictures a second that will be shown (0 = any number).
    Refresh { hz: f32, shown: f32 },
    /// Vsync (0 = as the game wants, 1 = on, 2 = off) and OpenGL's own frame graph (0/1).
    Options([i32; 2]),
    /// Effects, enlargement and frame generation, where LSFG's shaders are, and the driver file
    /// for all of it (None = the phone's own). The driver counts from the first use on.
    Look(Look, Option<String>, Option<String>),
    /// Frames that were worked on.
    Made(Made),
    /// The thread that does so has ended.
    PostGone,
    /// The phone has a text to paste; or here it is.
    Offer,
    Paste(String),
    /// `at`: when Android said so.
    Taken { chain: u64, epoch: u32, at: u64 },
    /// `number`: the game wants to know when this frame appeared (0 = no).
    Shown { chain: u64, epoch: u32, before: Option<Pic>, number: i32, aimed: u64, latched: u64, appeared: Option<OwnedFd>, previous: Option<OwnedFd> },
    WindowsDrawn(Box<Drawn>),
    WindowsTaken { epoch: u32 },
    WindowsShown { round: u32, before: Option<usize>, previous: Option<OwnedFd> },
    Stop,
}

#[derive(Clone, Default)]
pub struct Stats {
    pub processes: i32,
    pub games: i32,
    /// Frames per second the game draws, and how many of them the display showed.
    pub fps: f32,
    pub shown: f32,
    /// Averages of the slowest 1 %, 0.1 % and 0.01 % of the kept frames, in milliseconds.
    pub slow_ms: [f32; 3],
    pub frames: i64,
    pub width: i32,
    pub height: i32,
    /// The game hides the pointer or keeps it inside its window: movement matters, not position.
    pub relative: bool,
    /// Milliseconds from start to the first game picture, 0 = none yet.
    pub first_ms: i64,
    /// Ordinary windows are on screen.
    pub windows: bool,
    /// Shaders being built at the moment, and built since the start.
    pub building: i32,
    pub built: i32,
    /// What the shown game draws with, see dgvk's api.rs.
    pub api: i32,
    /// The game's picture is HDR.
    pub hdr: bool,
    /// Goes up each time a text box is taken; below 0 while typing is over.
    pub typing: i32,
    /// Goes up when Windows wants the phone's text, and when a text was copied in Windows.
    pub wanted: i32,
    pub copied: (i32, String),
    /// Pictures are made in between.
    pub made: bool,
    /// Pictures of games whose window is hidden, so nobody could see them.
    pub hidden: i64,
    /// Programs with a window the user can switch to.
    pub programs: Vec<i32>,
}

#[derive(Clone)]
pub struct Handle {
    send: mpsc::Sender<Event>,
    wake: Arc<OwnedFd>,
    pub stats: Arc<Mutex<Stats>>,
}

impl Handle {
    pub fn post(&self, e: Event) {
        if self.send.send(e).is_ok() {
            let one = 1u64;
            // SAFETY: eventfd takes 8 bytes.
            unsafe { libc::write(self.wake.as_raw_fd(), &one as *const u64 as *const _, 8) };
        }
    }
}

/// What a game's layer shows: one of the game's own buffers or one of ours.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Pic { Game(usize), Ours(usize) }

struct Frame { buffer: usize, ready: Option<OwnedFd>, every: bool, number: i32, at: u64 }

/// Where the time of a picture goes, for the log: on some phones one of these steps takes a quarter
/// of a second. All times are the monotonic clock's, in nanoseconds.
#[derive(Default)]
struct Way {
    came: u64,
    drawn: Option<OwnedFd>,
    handed: u64,
    taken: u64,
    /// When the game last got a buffer back, and the fence of that buffer.
    back: u64,
    free: Option<(u64, OwnedFd)>,
    /// Sums since the last line in the log: drawing, waiting here, taken up, shown, buffer free, the
    /// game itself; when Android really took it, and how long its word lay here.
    sums: [u64; 8],
    count: [u64; 8],
}

impl Way {
    fn add(&mut self, step: usize, from: u64, to: u64) { if from > 0 { self.sums[step] += to.saturating_sub(from); self.count[step] += 1; } }
    fn line(&mut self) -> String {
        let v: Vec<f64> = (0..8).map(|i| self.sums[i] as f64 / 1e6 / self.count[i].max(1) as f64).collect();
        (self.sums, self.count) = ([0; 8], [0; 8]);
        format!("a picture's way in ms: the chip draws {:.1}, waits here {:.1}, taken by Android {:.1} (really {:.1}, noticed after {:.1}), shown {:.1}, old buffer free {:.1}, back to the next picture {:.1}", v[0], v[1], v[2], v[6], v[7], v[3], v[4], v[5])
    }
}

/// The screen buffers of one game window.
struct Chain {
    window: i32,
    api: i32,
    size: (i32, i32),
    /// The picture is HDR10, and what the game says about it.
    hdr: bool,
    about: Option<[i32; 12]>,
    expected: usize,
    buffers: Vec<Buffer>,
    layer: Option<Layer>,
    epoch: u32,
    pending: VecDeque<Frame>,
    waiting: bool,
    /// The picture handed to the display last, and its size.
    last: Option<Pic>,
    source: (i32, i32),
    /// The number of the frame being worked on.
    number: i32,
    /// Frames being worked on, finished pictures waiting for the display, and ours it holds.
    working: usize,
    /// When the frame being worked on was handed over, and whether newer ones were shown meanwhile.
    sent: Instant,
    passed: bool,
    out: VecDeque<Picture>,
    ours: Vec<usize>,
    /// Buffers the display may still read.
    held: Vec<usize>,
    /// Buffers to hand back, not before the given time.
    back: VecDeque<(Instant, usize, Option<OwnedFd>)>,
    next_back: Instant,
    placed: Option<(Area, i32, (i32, i32))>,
    live: bool,
    /// When frames appeared on the display, and when the game finished them. Without vsync a game
    /// may draw more than the display can show.
    times: VecDeque<u64>,
    last_vsync: u64,
    /// The time between two pictures of the display, as measured (nanoseconds).
    beat: f64,
    made: VecDeque<u64>,
    began: Instant,
    /// Frames handed over whose time on screen is not known yet, oldest first.
    unread: VecDeque<OwnedFd>,
    frames: i64,
    way: Way,
    /// A game that makes more pictures than can be shown waits for the last moment; until then (0 = it does not wait).
    latch: Latch,
    due: u64,
}

struct Connection { fd: OwnedFd, role: i32, id: u64, pid: i32 }

struct Overlay {
    layer: Option<Layer>,
    buffers: Vec<Buffer>,
    /// For each buffer: free, and the fence that ends its last display.
    free: Vec<(bool, Option<OwnedFd>)>,
    last: Option<usize>,
    waiting: bool,
    shown: bool,
    dirty: bool,
    /// A program painted since the last picture, and when each such picture went out: the frames
    /// of games that draw without 3D.
    painted: bool,
    made: VecDeque<u64>,
    count: i64,
    /// The picture as it is made, and the one that is shown.
    next: Vec<u32>,
    now: Vec<u32>,
    place: Option<Area>,
    /// How the picture lies in the buffers, and how often there were new ones.
    turn: Turn,
    round: u32,
    /// Draws them; `drawing` while it does.
    painter: Option<mpsc::Sender<Drawing>>,
    drawing: bool,
}

/// A picture of the windows to be drawn. That takes a millisecond or two, in which nobody would hand a
/// game its buffers back; so it is not done where that happens.
struct Drawing {
    desktop: Desktop,
    /// The game windows that have a picture of their own.
    live: Vec<i32>,
    turn: Turn,
    number: usize,
    buffer: Buffer,
    /// Ends when the display is done with the buffer.
    ended: Option<OwnedFd>,
    /// Also when it looks like the one that is shown.
    always: bool,
    /// A program has painted since the last one.
    painted: bool,
    round: u32,
    /// Made in ordinary memory: a buffer of the display may be very slow to read. On a Mali-G720
    /// looking through an empty one took a fifth of a second, for every picture of the game.
    next: Vec<u32>,
    now: Vec<u32>,
}

enum Outcome { /** Only games are to be seen. */ Nothing, Same, Drawn }

pub struct Drawn { outcome: Outcome, number: usize, /** Not waited for: nothing was drawn. */ ended: Option<OwnedFd>, painted: bool, round: u32, next: Vec<u32>, now: Vec<u32> }

impl Drawing {
    fn draw(mut self) -> Drawn {
        let d = &self.desktop;
        let width = d.w.max(1) as usize;
        self.next.resize(width * d.h.max(0) as usize, 0);
        let outcome = if !d.draw(&mut self.next, width, |hwnd| self.live.contains(&hwnd)) { Outcome::Nothing }
            else if !self.always && self.now == self.next { Outcome::Same }
            else {
                if let Some(f) = self.ended.take() { dglink::wait_readable(f.as_raw_fd(), 100); }
                if self.buffer.paint(|out, stride| self.turn.put(&self.next, width, out, stride)) { std::mem::swap(&mut self.now, &mut self.next); Outcome::Drawn } else { Outcome::Same }
            };
        Drawn { outcome, number: self.number, ended: self.ended, painted: self.painted, round: self.round, next: self.next, now: self.now }
    }
}

fn painter(me: Handle) -> Option<mpsc::Sender<Drawing>> {
    let (to, from) = mpsc::channel::<Drawing>();
    std::thread::Builder::new().name("dgwindows".into()).spawn(move || {
        ndk::hurry();
        for d in from { me.post(Event::WindowsDrawn(Box::new(d.draw()))); }
    }).ok().map(|_| to)
}

impl Overlay {
    /// The buffers no longer fit: others are made for the next picture. What Android still reports
    /// about the old ones is not meant for those.
    fn renew(&mut self) {
        self.buffers.clear();
        self.free.clear();
        (self.last, self.dirty, self.round) = (None, true, self.round + 1);
    }
}

/// `resting`: out of sight in a game, because nobody has moved it for a while.
struct Cursor { layer: Option<Layer>, image: Option<(Buffer, Turn)>, hot: (i32, i32), x: i32, y: i32, shown: bool, resting: bool, moved: Instant }

/// How often a window that is being resized gets a new size. Windows paints only when nothing else is
/// waiting: with every small movement passed on it would never come to it.
const STEP: Duration = Duration::from_millis(40);

/// A window has a new size and its program has not finished painting it: since when, and its last sign.
struct Unfinished { since: Instant, painted: Option<Instant> }

impl Unfinished {
    fn wait(&self, now: Instant) -> bool {
        now - self.since < Duration::from_millis(60) && self.painted.map_or(true, |t| now - t < Duration::from_millis(6))
    }
}

struct Engine {
    /// Pictures of games whose window is hidden.
    hidden: i64,
    listener: OwnedFd,
    events: mpsc::Receiver<Event>,
    me: Handle,
    hz: f32,
    shown: f32,
    started: Instant,
    surface: Option<(Window, i32, i32)>,
    epoch: u32,
    connections: Vec<Connection>,
    next_id: u64,
    input: Option<u64>,
    /// Who keeps Windows' clipboard, and whether the phone has something for it.
    clipboard: Option<u64>,
    offered: bool,
    /// The display's brightness for HDR games: highest, highest average, lowest * 10000.
    nits: [i32; 3],
    /// How far the pointer was moved to take a window's edge; until the button goes up.
    taken: (i32, i32),
    /// The left button is down; the user is changing a window's size with it; when the last step of
    /// that went out, and whether the pointer has moved on since.
    left: bool,
    sizing: bool,
    stepped: Instant,
    owed: bool,
    unfinished: Option<Unfinished>,
    owner: HashMap<i32, u64>,
    desktop: Desktop,
    chains: HashMap<u64, Chain>,
    windows: Overlay,
    /// How our own pictures are best drawn for the way the phone is held.
    turn: Turn,
    cursor: Cursor,
    /// The last pointer of each process, None = hidden, and whose is shown.
    cursors: HashMap<u64, Option<(Buffer, Turn, (i32, i32))>>,
    pointing: u64,
    clip: bool,
    /// The part of the desktop the pointer is kept in.
    fence: Area,
    /// The longest the engine was busy at a stretch since the last line in the log.
    longest: Duration,
    /// The user's limit in frames per second (0 = none), and the one in force.
    asked: f32,
    limit: Option<Duration>,
    shape: Shape,
    /// The part of the desktop that fills the display: a small game that is alone on it (Desktop::lone). None = all of it.
    part: Option<Area>,
    /// What it would be now and since when, so that nothing jumps while windows open; and whether it is wanted.
    alone: (Option<Area>, Instant),
    enlarge: bool,
    options: [i32; 2],
    /// What to do with frames before they are shown; `post` exists from the first time on.
    look: Look,
    shaders: Option<String>,
    looking: bool,
    post: Option<Post>,
    failures: u32,
    /// Last ZeroFG availability problem reported to the user, if any.
    framegen_problem: Option<String>,
    stats_due: Instant,
    /// Every ten seconds the log tells how evenly the display was fed.
    told: Instant,
    late: u32,
    /// Games faster than the display send their newest picture at the last moment. For comparing it can be
    /// switched off before the start: `setprop debug.directgames.newest 0`.
    newest: bool,
    /// Set DG_TRACE to print every message (for the headless test).
    trace: bool,
    /// Set DG_SHOTS to a folder to save a picture of the game every two seconds (also for tests).
    /// Pictures for tests: the folder, when the next one of the windows is due, and of a game.
    shots: Option<(String, Instant, Instant)>,
}

/// Starts the engine. `name` is the socket the Wine processes connect to.
pub fn start(name: &str, width: i32, height: i32, hz: f32, nits: [i32; 3]) -> std::io::Result<Handle> {
    let listener = dglink::listen(name)?;
    // SAFETY: a new descriptor.
    let wake = unsafe { OwnedFd::from_raw_fd(libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK)) };
    let (send, events) = mpsc::channel();
    let me = Handle { send, wake: Arc::new(wake), stats: Default::default() };
    let handle = me.clone();
    let now = Instant::now();
    std::thread::Builder::new().name("dgscreen".into()).spawn(move || {
        // SAFETY: raises only this thread's priority; refused quietly where not allowed.
        unsafe { libc::setpriority(libc::PRIO_PROCESS, 0, -8) };
        Engine {
            listener, events, me, hz, shown: 0.0, started: now, surface: None, epoch: 0, connections: Vec::new(), next_id: 1, input: None, clipboard: None, offered: false, nits, taken: (0, 0), left: false, sizing: false, stepped: now, owed: false, unfinished: None,
            owner: HashMap::new(), desktop: Desktop { w: width, h: height, ..Default::default() }, chains: HashMap::new(),
            windows: Overlay { layer: None, buffers: Vec::new(), free: Vec::new(), last: None, waiting: false, shown: false, dirty: false, painted: false, made: VecDeque::new(), count: 0, next: Vec::new(), now: Vec::new(), place: None, turn: Turn::No, round: 0, painter: None, drawing: false },
            turn: Turn::No,
            cursor: Cursor { layer: None, image: None, hot: (0, 0), x: width / 2, y: height / 2, shown: false, resting: false, moved: now },
            cursors: HashMap::new(), pointing: 0, clip: false, fence: Area { x: 0, y: 0, w: width, h: height }, longest: Duration::ZERO, asked: 0.0, limit: None, shape: Shape::Whole, part: None, alone: (None, Instant::now()), enlarge: true, options: [0; 2], look: Look::default(), shaders: None, looking: false, post: None, failures: 0, framegen_problem: None, hidden: 0, stats_due: now, told: now, late: 0, newest: ndk::property(c"debug.directgames.newest").as_deref() != Some("0"), trace: std::env::var_os("DG_TRACE").is_some(),
            shots: std::env::var("DG_SHOTS").ok().map(|f| (f, now, now)),
        }.run()
    })?;
    Ok(handle)
}

impl Engine {
    fn run(mut self) {
        loop {
            let mut fds: Vec<libc::pollfd> = [self.me.wake.as_raw_fd(), self.listener.as_raw_fd()].into_iter()
                .chain(self.connections.iter().map(|c| c.fd.as_raw_fd()))
                .map(|fd| libc::pollfd { fd, events: libc::POLLIN, revents: 0 }).collect();
            let wait = self.wait_time();
            // SAFETY: a valid list of descriptors.
            unsafe { libc::ppoll(fds.as_mut_ptr(), fds.len() as _, &wait, std::ptr::null()) };
            let woken = Instant::now();
            if fds[0].revents != 0 {
                let mut n = 0u64;
                // SAFETY: eventfd gives 8 bytes.
                unsafe { libc::read(fds[0].fd, &mut n as *mut u64 as *mut _, 8) };
            }
            while let Ok(e) = self.events.try_recv() {
                if !self.event(e) { return; }
            }
            if fds[1].revents != 0 {
                match dglink::accept(&self.listener) {
                    Ok(fd) => { self.connections.push(Connection { fd, role: 0, id: self.next_id, pid: 0 }); self.next_id += 1; }
                    Err(e) => log(&format!("connection refused: {e}")),
                }
            }
            for p in fds[2..].iter().filter(|p| p.revents != 0) { self.read(p.fd); }
            self.give_back();
            let at = post::now();
            for id in self.chains.iter().filter(|(_, c)| c.due > 0 && c.due <= at).map(|(&id, _)| id).collect::<Vec<_>>() { self.pump(id); }
            let now = Instant::now();
            if self.owed && now - self.stepped >= STEP { self.step(); }
            if self.windows.dirty && !self.unfinished.as_ref().is_some_and(|u| u.wait(now)) { self.unfinished = None; self.draw_windows(); }
            self.write_stats();
            self.longest = self.longest.max(woken.elapsed());
        }
    }

    fn wait_time(&self) -> libc::timespec {
        let now = Instant::now();
        let next = self.chains.values().filter_map(|c| c.back.front().map(|b| b.0)).min();
        let moment = self.chains.values().filter(|c| c.due > 0).map(|c| Duration::from_nanos(c.due.saturating_sub(post::now()))).min();
        let most = Duration::from_millis(if self.owed || self.unfinished.is_some() { 4 } else { 250 });
        let d = next.map_or(most, |t| t.saturating_duration_since(now)).min(most).min(moment.unwrap_or(most));
        libc::timespec { tv_sec: d.as_secs() as _, tv_nsec: d.subsec_nanos() as _ }
    }

    // ---- what the app tells us

    fn event(&mut self, e: Event) -> bool {
        match e {
            Event::Stop => return false,
            Event::Surface(s) => self.set_surface(s),
            Event::Send(m) => self.to_input(&m),
            Event::Front(pid) => if let Some(w) = self.windows_of(pid).next() { self.to_input(&Message::new(kind::FRONT, &[w])); },
            Event::Limit(f) => { self.asked = f; self.set_limit(); }
            Event::Turn(n) => if Turn::from_quarters(n) != self.turn {
                self.turn = Turn::from_quarters(n);
                self.windows.renew();
            },
            Event::Shape(s) => {
                self.shape = s;
                self.windows.dirty = true;
                self.replace_all();
                self.move_cursor();
            }
            Event::Enlarge(on) => self.enlarge = on,
            Event::Options(o) => {
                self.options = o;
                for c in self.connections.iter().filter(|c| c.role == dglink::ROLE_FRAMES) { let _ = dglink::send(c.fd.as_raw_fd(), &Message::new(kind::OPTIONS, &o), None); }
            }
            Event::Refresh { hz, shown } => {
                if shown != self.shown { log(&format!("meant to show {shown:.0} a second (0 = any number)")); }
                self.shown = shown;
                if (hz - self.hz).abs() > 0.5 && hz > 1.0 {
                    log(&format!("the display now runs at {hz:.1} Hz"));
                    self.hz = hz;
                    // The frame generation plans with it.
                    if self.looking { self.look.apply(self.hz, self.shaders.as_deref()); }
                }
                for c in self.chains.values_mut() { (c.placed, c.beat) = (None, 1e9 / self.hz as f64); }
                self.set_limit();
            }
            Event::Look(look, shaders, driver) => {
                (self.look, self.shaders, self.failures) = (look, shaders, 0);
                log(&format!("chosen: {:?}", self.look));
                self.looking = self.look.apply(self.hz, self.shaders.as_deref());
                self.update_framegen_problem();
                if self.looking && self.post.is_none() { let me = self.me.clone(); self.post = Post::start(driver, move |m| me.post(m.map_or(Event::PostGone, Event::Made))); }
                self.set_limit();
                self.pump_all();
            }
            Event::Made(m) => { self.finished(m); self.update_framegen_problem(); },
            Event::PostGone => {
                log("effects and frame generation have stopped");
                (self.post, self.looking) = (None, false);
                self.set_limit();
                let limit = self.limit;
                for c in self.chains.values_mut() {
                    (c.working, c.passed, c.ours) = (0, false, Vec::new());
                    c.out.clear();
                    let shown = c.last;
                    for b in c.held.clone() { if shown != Some(Pic::Game(b)) { c.release(b, None, limit); } }
                }
                self.pump_all();
            }
            Event::Pointer { flags, x, y, wheel } => self.pointer(flags, x, y, wheel),
            Event::Offer => { self.offered = true; self.to_clipboard(&Message::new(kind::OFFER, &[]), None); }
            Event::Paste(text) => {
                let units: Vec<u8> = text.encode_utf16().chain([0]).flat_map(u16::to_ne_bytes).collect();
                if let Some(f) = memory_file(&units) { self.to_clipboard(&Message::new(kind::PASTE, &[units.len() as i32]), Some(f.as_raw_fd())); }
            }
            Event::Taken { chain, epoch, at } => {
                if let Some(c) = self.chains.get_mut(&chain).filter(|c| c.epoch == epoch) {
                    c.waiting = false;
                    let (now, handed) = (post::now(), c.way.handed);
                    c.way.add(2, handed, at);
                    c.way.add(7, at, now);
                    c.way.taken = now;
                }
                self.pump(chain);
            }
            Event::Shown { chain, epoch, before, number, aimed, latched, appeared, previous } => {
                let limit = self.limit;
                if number != 0 { self.tell_shown(chain, number, appeared.as_ref()); }
                if let Some(c) = self.chains.get_mut(&chain) {
                    c.count(appeared);
                    let (now, taken, came) = (post::now(), std::mem::take(&mut c.way.taken), c.way.came);
                    c.way.add(3, taken, now);
                    if latched > 0 {
                        c.way.add(6, c.way.handed, latched);
                        c.latch.taken(latched, aimed, c.beat as u64);
                    }
                    if let Some(t) = c.way.drawn.take().as_ref().and_then(ndk::fence_time) { c.way.add(0, came, t.max(came)); }
                    if let Some((at, t)) = c.way.free.take().and_then(|(at, f)| Some((at, ndk::fence_time(&f)?))) { c.way.add(4, at, t.max(at)); }
                    c.way.free = previous.as_ref().and_then(|f| f.try_clone().ok()).map(|f| (now, f));
                    if c.epoch == epoch {
                        match before {
                            Some(Pic::Game(b)) => c.release(b, previous, limit),
                            Some(Pic::Ours(n)) => {
                                c.ours.retain(|&o| o != n);
                                if let Some(p) = &self.post { p.work(Work::Back { buffer: n, fence: previous }); }
                            }
                            None => {}
                        }
                    }
                }
            }
            Event::WindowsDrawn(d) => self.windows_drawn(d),
            Event::WindowsTaken { epoch } => if epoch == self.epoch { self.windows.waiting = false },
            Event::WindowsShown { round, before, previous } => {
                if let Some(b) = before.filter(|_| round == self.windows.round) { self.windows.free[b] = (true, previous); }
            }
        }
        true
    }

    fn set_surface(&mut self, s: Option<(Window, i32, i32)>) {
        self.epoch += 1;
        let w = &mut self.windows;
        (w.layer, w.waiting, w.shown) = (None, false, false);
        w.renew();
        self.cursor.layer = None;
        self.cursor.shown = false;
        let epoch = self.epoch;
        for c in self.chains.values_mut() {
            // Everything the old layer held comes back; late reports about it are ignored.
            c.layer = None;
            c.epoch = epoch;
            c.waiting = false;
            c.placed = None;
            c.last = None;
            if let Some(p) = &self.post { c.drop_pictures(p); }
            // Frames still being worked on come back on their own.
            for b in std::mem::take(&mut c.held) { c.back.push_back((Instant::now(), b, None)); }
            for f in std::mem::take(&mut c.pending) { c.back.push_back((Instant::now(), f.buffer, f.ready)); }
        }
        self.surface = s;
        self.move_cursor();
    }

    /// The windows a program has shown, also those it has made small.
    fn windows_of(&self, pid: i32) -> impl Iterator<Item = i32> + '_ {
        let id = self.connections.iter().find(|c| c.pid == pid && c.role == dglink::ROLE_WINDOWS).map(|c| c.id);
        self.owner.iter().filter(move |(w, &o)| Some(o) == id && self.desktop.windows.get(w).is_some_and(|w| w.seen)).map(|(&w, _)| w)
    }

    fn to_input(&self, m: &Message) {
        if let Some(c) = self.connections.iter().find(|c| Some(c.id) == self.input) { let _ = dglink::send(c.fd.as_raw_fd(), m, None); }
    }

    fn to_clipboard(&self, m: &Message, file: Option<RawFd>) {
        if let Some(c) = self.connections.iter().find(|c| Some(c.id) == self.clipboard) { let _ = dglink::send(c.fd.as_raw_fd(), m, file); }
    }

    /// The game learns when its frame `number` appears.
    fn tell_shown(&self, chain: u64, number: i32, appeared: Option<&OwnedFd>) {
        if let Some(c) = self.connections.iter().find(|c| c.id == chain) { let _ = dglink::send(c.fd.as_raw_fd(), &Message::new(kind::SHOWN, &[number]), appeared.map(AsRawFd::as_raw_fd)); }
    }

    /// Windows does what the event says, and answers when its pointer is not where ours is.
    fn to_mouse(&self, flags: i32, x: i32, y: i32, wheel: i32) {
        self.to_input(&Message::new(kind::MOUSE, &[flags, x, y, wheel, self.cursor.x, self.cursor.y, (self.cursor.image.is_some() && !self.clip) as i32]));
    }

    /// Passes on where the pointer has got to.
    fn step(&mut self) {
        (self.owed, self.stepped) = (false, Instant::now());
        self.to_mouse(0x8001, self.cursor.x, self.cursor.y, 0);
    }

    fn pointer(&mut self, flags: i32, x: f32, y: f32, wheel: i32) {
        const MOVE: i32 = 1;
        const LEFT_DOWN: i32 = 2;
        const LEFT_UP: i32 = 4;
        const ABSOLUTE: i32 = 0x8000;
        (self.cursor.moved, self.cursor.resting) = (Instant::now(), false);
        let (w, h) = (self.desktop.w, self.desktop.h);
        let (mut mx, mut my) = (0, 0);
        if flags & ABSOLUTE != 0 {
            let Some((_, dw, dh)) = self.surface else { return };
            let a = fit_part((w, h), self.part, (dw, dh), self.shape);
            mx = ((x - a.x as f32) * w as f32 / a.w.max(1) as f32) as i32;
            my = ((y - a.y as f32) * h as f32 / a.h.max(1) as f32) as i32;
            (mx, my) = ((mx + self.taken.0).clamp(0, w - 1), (my + self.taken.1).clamp(0, h - 1));
            (self.cursor.x, self.cursor.y) = self.fence.nearest(mx, my);
        } else if flags & MOVE != 0 {
            (mx, my) = (x as i32, y as i32);
            (self.cursor.x, self.cursor.y) = self.fence.nearest(self.cursor.x + mx, self.cursor.y + my);
        }
        if flags & LEFT_DOWN != 0 && self.cursor.image.is_some() {
            if let Some((gx, gy)) = self.desktop.grip(self.cursor.x, self.cursor.y) {
                self.taken = (gx - self.cursor.x, gy - self.cursor.y);
                (self.cursor.x, self.cursor.y) = (gx, gy);
                self.to_mouse(MOVE | ABSOLUTE, gx, gy, 0);
            }
        }
        if self.sizing && flags & !ABSOLUTE == MOVE {
            self.owed = true;
            return self.move_cursor();
        }
        if self.owed { self.step(); }
        if flags & LEFT_DOWN != 0 { self.left = true; }
        self.to_mouse(flags, mx, my, wheel);
        if flags & LEFT_UP != 0 { (self.taken, self.left, self.sizing) = ((0, 0), false, false); }
        self.move_cursor();
    }

    // ---- what the Wine processes tell us

    fn read(&mut self, fd: RawFd) {
        // A burst is read in one go, but never so long that the display waits.
        for _ in 0..64 {
            match dglink::recv(fd, false) {
                Ok((m, extra)) => if !self.message(fd, m, extra) { return self.close(fd) },
                Err(RecvError::Empty) => return,
                Err(RecvError::Closed) => return self.close(fd),
                Err(e) => { log(&format!("bad packet: {e:?}")); return self.close(fd); }
            }
        }
    }

    fn close(&mut self, fd: RawFd) {
        let Some(i) = self.connections.iter().position(|c| c.fd.as_raw_fd() == fd) else { return };
        let c = self.connections.remove(i);
        if self.input == Some(c.id) { self.input = None; }
        if self.clipboard == Some(c.id) { self.clipboard = None; }
        self.cursors.remove(&c.id);
        if let Some(mut chain) = self.chains.remove(&c.id) {
            if let Some(p) = &self.post {
                chain.drop_pictures(p);
                p.work(Work::Forget(chain.buffers.iter().map(|b| b.raw() as usize).collect()));
            }
            log(&format!("game window {:#x} closed after {} frames", chain.window, chain.frames));
        }
        let gone: Vec<i32> = self.owner.iter().filter(|(_, &o)| o == c.id).map(|(&w, _)| w).collect();
        for w in gone {
            self.owner.remove(&w);
            self.desktop.windows.remove(&w);
            self.desktop.games.remove(&w);
        }
        self.windows.dirty = true;
    }

    fn message(&mut self, fd: RawFd, m: Message, extra: Option<OwnedFd>) -> bool {
        let Some(i) = self.connections.iter().position(|c| c.fd.as_raw_fd() == fd) else { return false };
        let (role, id, v) = (self.connections[i].role, self.connections[i].id, &m.v);
        if self.trace && m.kind != kind::PRESENT { println!("[{id}] kind {} {:?}", m.kind, &v[..8]); }
        match (role, m.kind) {
            (0, kind::HELLO) => {
                if v[0] != dglink::VERSION { log(&format!("link version {} is not ours", v[0])); return false; }
                (self.connections[i].role, self.connections[i].pid) = (v[1], v[2]);
                match v[1] {
                    dglink::ROLE_WINDOWS => {
                        let welcome = Message::new(kind::WELCOME, &[self.desktop.w, self.desktop.h, (self.hz * 1000.0) as i32, self.nits[0], self.nits[1], self.nits[2]]);
                        return dglink::send(fd, &welcome, None).is_ok();
                    }
                    dglink::ROLE_FRAMES => {
                        let now = Instant::now();
                        self.chains.insert(id, Chain {
                            window: v[3], api: v[4], size: (0, 0), hdr: false, about: None, expected: 0, buffers: Vec::new(), layer: None, epoch: self.epoch,
                            pending: VecDeque::new(), waiting: false, last: None, source: (0, 0), number: 0, working: 0, sent: now, passed: false, out: VecDeque::new(), ours: Vec::new(), held: Vec::new(), back: VecDeque::new(), next_back: now,
                            placed: None, live: false, times: VecDeque::new(), last_vsync: 0, beat: 1e9 / self.hz as f64, made: VecDeque::new(), began: now, unread: VecDeque::new(), frames: 0, way: Way::default(), latch: Latch::default(), due: 0,
                        });
                        if self.options != [0; 2] { return dglink::send(fd, &Message::new(kind::OPTIONS, &self.options), None).is_ok(); }
                    }
                    dglink::ROLE_SHADERS => {}
                    _ => return false,
                }
            }
            (dglink::ROLE_SHADERS, kind::SHADERS) => {
                let mut s = self.me.stats.lock().unwrap();
                (s.building, s.built) = (v[0], v[1]);
            }
            (dglink::ROLE_FRAMES, kind::SWAPCHAIN) => {
                let Some(c) = self.chains.get_mut(&id) else { return false };
                if !(1..=16).contains(&v[2]) || v[0] <= 0 || v[1] <= 0 { return false; }
                (c.size, c.expected, c.hdr) = ((v[0], v[1]), v[2] as usize, v[3] == 1);
                if c.hdr { log(&format!("window {:#x} shows HDR10", c.window)); }
            }
            (dglink::ROLE_FRAMES, kind::HDR) => {
                let Some(c) = self.chains.get_mut(&id) else { return false };
                let mut about = [0; 12];
                about.copy_from_slice(&v[..12]);
                if c.about != Some(about) { log(&format!("the game's HDR picture: up to {} nits, brightest point {}, average {}", v[8], v[10], v[11])); }
                (c.about, c.placed) = (Some(about), None);
            }
            (dglink::ROLE_FRAMES, kind::BUFFER) => {
                // The handle is the very next packet; the sender writes it at once.
                let Some(b) = Buffer::receive(fd) else { return false };
                let Some(c) = self.chains.get_mut(&id) else { return false };
                if v[0] as usize != c.buffers.len() || c.buffers.len() >= c.expected || b.size() != c.size { return false; }
                c.buffers.push(b);
            }
            (dglink::ROLE_FRAMES, kind::MAKE) => {
                let Some(c) = self.chains.get_mut(&id) else { return false };
                if v[0] as usize != c.buffers.len() || c.buffers.len() >= c.expected { return false; }
                let Some((b, file, row, packed)) = Buffer::for_game(c.size.0 as u32, c.size.1 as u32, v[1] as u32) else {
                    log(&format!("no {}x{} buffer of kind {} for the game", c.size.0, c.size.1, v[1]));
                    return dglink::send(fd, &Message::new(kind::MADE, &[-1]), None).is_ok();
                };
                c.buffers.push(b);
                return dglink::send(fd, &Message::new(kind::MADE, &[v[0], row as i32, packed as i32]), Some(file)).is_ok();
            }
            (dglink::ROLE_FRAMES, kind::PRESENT) => {
                let Some(c) = self.chains.get_mut(&id) else { return false };
                let b = v[0] as usize;
                if b >= c.buffers.len() || c.held.contains(&b) || c.pending.iter().any(|f| f.buffer == b) { return false; }
                c.frames += 1;
                c.drawn(Instant::now());
                let now = post::now();
                let back = std::mem::take(&mut c.way.back);
                c.way.add(5, back, now);
                if let Some((folder, _, due)) = self.shots.as_mut().filter(|s| s.2 <= Instant::now()) {
                    *due = Instant::now() + Duration::from_secs(2);
                    if let Some(f) = &extra { dglink::wait_readable(f.as_raw_fd(), 500); }
                    c.buffers[b].save(&format!("{folder}/shot-{:03}.raw", self.started.elapsed().as_secs()));
                }
                // Without vsync the frames it replaces go back at once, so the game never waits for
                // the display and runs as fast as it can.
                if v[1] == 0 { c.give_way(true, self.limit); }
                if v[1] == 0 { c.latch.came(); }
                c.pending.push_back(Frame { buffer: b, ready: extra, every: v[1] != 0, number: v[2], at: now });
                self.pump(id);
            }
            (dglink::ROLE_WINDOWS, kind::WINDOW) => {
                self.owner.insert(v[0], id);
                let w = self.desktop.windows.entry(v[0]).or_default();
                if w.visible && v[5] != 0 && (w.area.w, w.area.h) != (v[3], v[4]) {
                    self.sizing = self.left;
                    let since = self.unfinished.as_ref().map_or_else(Instant::now, |u| u.since);
                    self.unfinished = Some(Unfinished { since, painted: None });
                }
                (w.area, w.visible, w.pulls) = (Area::from(&v[1..5]), v[5] != 0, v[6] != 0);
                w.seen |= w.visible && w.area.w > 1 && w.area.h > 1;
                // Only as it opens; later the user puts it where he likes.
                if w.visible && v[7] != 0 && !std::mem::replace(&mut w.settled, true) {
                    if let Some((x, y)) = inside(w.area, self.desktop.w, self.desktop.h) { let _ = dglink::send(fd, &Message::new(kind::MOVE, &[v[0], x, y]), None); }
                }
                self.windows.dirty = true;
            }
            (dglink::ROLE_WINDOWS, kind::PIXELS) => {
                self.owner.insert(v[0], id);
                self.desktop.windows.entry(v[0]).or_default().pixels = extra.and_then(|f| Pixels::open(&f, v[1], v[2])).map(Arc::new);
                self.windows.dirty = true;
            }
            (dglink::ROLE_WINDOWS, kind::ALPHA) => {
                let w = self.desktop.windows.entry(v[0]).or_default();
                (w.alpha, w.blend) = (v[1].clamp(0, 255) as u32, v[2] != 0);
                self.windows.dirty = true;
            }
            (dglink::ROLE_WINDOWS, kind::DAMAGE) => {
                if self.covered(v[0]) { return true; }
                (self.windows.dirty, self.windows.painted) = (true, true);
                if let Some(u) = &mut self.unfinished { u.painted = Some(Instant::now()); }
            }
            (dglink::ROLE_WINDOWS, kind::GONE) => {
                self.owner.remove(&v[0]);
                self.desktop.windows.remove(&v[0]);
                self.desktop.games.remove(&v[0]);
                self.windows.dirty = true;
            }
            (dglink::ROLE_WINDOWS, kind::ORDER) => {
                let (total, first) = (v[0].clamp(0, 4096) as usize, v[1].max(0) as usize);
                if first == 0 { self.desktop.order.clear(); }
                if first == self.desktop.order.len() {
                    self.desktop.order.extend(&v[2..2 + (total.saturating_sub(first)).min(13)]);
                }
                self.windows.dirty = true;
            }
            (dglink::ROLE_WINDOWS, kind::CLIENT) => {
                self.owner.entry(v[0]).or_insert(id);
                let game = Game { area: Area::from(&v[1..5]), visible: v[5] != 0, top: v[6] };
                // Wine says it again with every picture of the game.
                if self.desktop.games.insert(v[0], game) == Some(game) { return true; }
                self.windows.dirty = true;
                self.replace_all();
            }
            (dglink::ROLE_WINDOWS, kind::MODE) => {
                if v[0] > 0 && v[1] > 0 && (v[0], v[1]) != (self.desktop.w, self.desktop.h) {
                    log(&format!("desktop is now {}x{}", v[0], v[1]));
                    (self.desktop.w, self.desktop.h) = (v[0], v[1]);
                    self.windows.renew();
                    self.replace_all();
                    self.fence = Area { x: 0, y: 0, w: v[0], h: v[1] };
                    self.agree();
                }
            }
            (dglink::ROLE_WINDOWS, kind::DESKTOP) => { self.input = Some(id); self.agree(); }
            (dglink::ROLE_WINDOWS, kind::TYPING) => {
                let mut s = self.me.stats.lock().unwrap();
                s.typing = if v[0] != 0 { s.typing.abs() + 1 } else { -s.typing.abs() };
            }
            (dglink::ROLE_WINDOWS, kind::CLIPBOARD) => {
                self.clipboard = Some(id);
                if self.offered { self.to_clipboard(&Message::new(kind::OFFER, &[]), None); }
            }
            (dglink::ROLE_WINDOWS, kind::WANTED) => self.me.stats.lock().unwrap().wanted += 1,
            (dglink::ROLE_WINDOWS, kind::COPIED) => {
                if let Some(text) = extra.and_then(|f| read_text(&f, v[0])) {
                    let mut s = self.me.stats.lock().unwrap();
                    s.copied = (s.copied.0 + 1, text);
                }
            }
            (dglink::ROLE_WINDOWS, kind::CURSOR) => {
                if v[0] < 0 && self.pointing == id { return true; }
                self.pointing = id;
                let image = extra.filter(|_| v[0] > 0).and_then(|f| Pixels::open(&f, v[0], v[1]));
                let new = image.and_then(|p| {
                    let mut picture = Vec::with_capacity((p.w * p.h) as usize);
                    for y in 0..p.h {
                        // The display wants colours already multiplied by alpha.
                        picture.extend(p.row(y).iter().map(|&s| {
                            let a = s >> 24;
                            let m = |c: u32| (c & 0xff) * a / 255;
                            a << 24 | m(s) << 16 | m(s >> 8) << 8 | m(s >> 16)
                        }));
                    }
                    let turn = self.turn;
                    let (w, h) = turn.size((p.w, p.h));
                    let b = Buffer::drawable(w as u32, h as u32)?;
                    b.paint(|out, stride| turn.put(&picture, p.w as usize, out, stride)).then_some((b, turn, (v[2], v[3])))
                });
                if v[0] >= 0 { self.cursors.insert(id, new); }
                let now = self.cursors.get(&id).cloned().flatten();
                self.cursor.hot = now.as_ref().map_or((0, 0), |c| c.2);
                self.cursor.image = now.map(|c| (c.0, c.1));
                self.cursor.layer = None;
                self.move_cursor();
            }
            (dglink::ROLE_WINDOWS, kind::WARP) => { (self.cursor.x, self.cursor.y) = (v[0], v[1]); self.move_cursor(); }
            (dglink::ROLE_WINDOWS, kind::CLIP) => {
                let all = Area { x: 0, y: 0, w: self.desktop.w, h: self.desktop.h };
                self.fence = Some(Area::from(&v[1..5])).filter(|a| v[0] != 0 && a.w > 0 && a.h > 0).unwrap_or(all);
                self.clip = v[0] != 0 && (v[3] < self.desktop.w || v[4] < self.desktop.h || self.cursor.image.is_none());
            }
            _ => { log(&format!("unexpected message {} (role {role})", m.kind)); return false; }
        }
        true
    }

    /// After a start or a change of the desktop's size both pointers go to the same place.
    fn agree(&mut self) {
        (self.cursor.x, self.cursor.y) = self.fence.nearest(self.cursor.x, self.cursor.y);
        if self.input.is_some() { self.to_mouse(0x8001, self.cursor.x, self.cursor.y, 0); }
        self.move_cursor();
    }

    // ---- games

    fn replace_all(&mut self) {
        for c in self.chains.values_mut() { c.placed = None; }
        let ids: Vec<u64> = self.chains.keys().copied().collect();
        for id in ids { self.place_now(id); }
    }

    /// The game's 3D picture hides all of its window; what is painted into that is never seen.
    fn covered(&self, window: i32) -> bool {
        let d = &self.desktop;
        d.windows.get(&window).is_some_and(|w| d.games.iter().any(|(h, g)| g.top == window && g.visible && g.area == w.area && self.chains.values().any(|c| c.live && c.window == *h)))
    }

    /// Where a game goes on the display, or None while its window is hidden.
    fn place_of(&self, c: &Chain) -> Option<(Area, i32)> {
        let (_, w, h) = self.surface.as_ref()?;
        let d = fit_part((self.desktop.w, self.desktop.h), self.part, (*w, *h), self.shape);
        let g = self.desktop.games.get(&c.window).copied().filter(|g| g.top != 0)
            .unwrap_or(Game { area: Area { x: 0, y: 0, w: self.desktop.w, h: self.desktop.h }, visible: true, top: 0 });
        if !g.visible || g.area.w <= 0 || g.area.h <= 0 { return None; }
        let sx = |v: i32| (v as i64 * d.w as i64 / self.desktop.w as i64) as i32;
        let sy = |v: i32| (v as i64 * d.h as i64 / self.desktop.h as i64) as i32;
        let (l, t, r, b) = (sx(g.area.x), sy(g.area.y), sx(g.area.x + g.area.w), sy(g.area.y + g.area.h));
        let rank = self.desktop.order.iter().position(|&o| o == g.top).map_or(0, |p| (self.desktop.order.len() - p) as i32);
        Some((Area { x: d.x + l, y: d.y + t, w: r - l, h: b - t }, Z_GAME + rank.min(900)))
    }

    /// Moves a layer whose picture stays the same.
    fn place_now(&mut self, id: u64) {
        let Some(c) = self.chains.get(&id) else { return };
        let place = self.place_of(c);
        let Some(c) = self.chains.get_mut(&id) else { return };
        let Some(layer) = c.layer.as_ref().filter(|_| c.last.is_some()) else { return };
        let on = self.surface.as_ref().map_or((0, 0), |s| (s.1, s.2));
        let mut t = Change::new();
        t.visible(layer, place.is_some());
        if let Some((a, z)) = place { put(&mut t, layer, on, c.source, Turn::No, a, z); }
        let source = c.source;
        c.placed = place.map(|(a, z)| (a, z, source));
        t.apply();
    }

    fn pump_all(&mut self) {
        let ids: Vec<u64> = self.chains.keys().copied().collect();
        for id in ids { self.pump(id); }
    }

    /// Track ZeroFG failures so the frame cap is removed and the reason is logged once per change.
    fn update_framegen_problem(&mut self) {
        let problem = if self.look.made == 4 && self.looking { post::problem() } else { None };
        if problem != self.framegen_problem {
            if let Some(reason) = problem.as_deref() {
                log(&format!("ZeroFG is unavailable; using the normal frame limit: {reason}"));
            }
            self.framegen_problem = problem;
            self.set_limit();
        }
    }

    /// Frame generation fills the display up, so the game draws only its share.
    fn set_limit(&mut self) {
        let hdr = self.chains.iter().max_by_key(|(&k, c)| (c.live, k)).is_some_and(|(_, c)| c.hdr);
        let share = if self.looking && self.look.made != 0 && self.framegen_problem.is_none() && !hdr { self.hz / self.look.times.clamp(2, 4) as f32 } else { 0.0 };
        let f = match (self.asked > 0.0, share > 0.0) { (true, true) => self.asked.min(share), (_, true) => share, _ => self.asked };
        let beat = self.chains.iter().max_by_key(|(&k, c)| (c.live, k)).map_or(1e9 / self.hz as f64, |(_, c)| c.beat);
        self.limit = (f > 0.0).then(|| Duration::from_nanos(on_the_beat(1e9 / f as f64, beat) as u64));
    }

    fn finished(&mut self, m: Made) {
        if m.failed { self.failures += 1; } else { self.failures = 0; }
        if self.failures == 5 {
            log("effects and frame generation are switched off: they do not work here");
            self.looking = false;
            self.set_limit();
        }
        let (limit, epoch) = (self.limit, self.epoch);
        // Its pictures in between have times of their own; for the game it is done.
        if let Some(n) = self.chains.get_mut(&m.chain).map(|c| std::mem::take(&mut c.number)).filter(|&n| n != 0) { self.tell_shown(m.chain, n, None); }
        match self.chains.get_mut(&m.chain) {
            Some(c) => {
                c.working = c.working.saturating_sub(1);
                // After a change of the surface everything held has been given back already.
                if c.held.contains(&m.index) && m.epoch == epoch { c.release(m.index, m.done, limit); }
                // Something newer is on the display already: these would step back in time.
                if std::mem::take(&mut c.passed) {
                    if let Some(p) = &self.post { for x in m.pictures { p.work(Work::Back { buffer: x.number, fence: x.ready }); } }
                } else { c.out.extend(m.pictures); }
            }
            None => if let Some(p) = &self.post {
                for x in m.pictures { p.work(Work::Back { buffer: x.number, fence: x.ready }); }
            },
        }
        self.pump(m.chain);
    }

    fn pump(&mut self, id: u64) {
        let on = self.surface.as_ref().map_or((0, 0), |s| (s.1, s.2));
        let Some(c) = self.chains.get(&id) else { return };
        let place = self.place_of(c);
        // Only the newest game picture is worked on; a launcher behind it stays as it is.
        let looking = self.looking && self.post.is_some() && !c.hdr && self.chains.iter().all(|(&k, c)| k <= id || !c.live);
        let (epoch, hz, shown, limit, newest) = (self.epoch, self.hz, self.shown, self.limit, self.newest);
        let Some(c) = self.chains.get_mut(&id) else { return };
        c.due = 0;
        let Some(place) = place else {
            // Nothing to show it on: keep the game running at an easy pace.
            let unseen = c.pending.iter().map(|f| f.number).max().unwrap_or(0);
            if self.surface.is_some() { self.hidden += c.pending.len() as i64; }
            for f in std::mem::take(&mut c.pending) { c.back.push_back((Instant::now() + Duration::from_millis(16), f.buffer, f.ready)); }
            if let Some(p) = &self.post { for x in std::mem::take(&mut c.out) { p.work(Work::Back { buffer: x.number, fence: x.ready }); } }
            if unseen != 0 { self.tell_shown(id, unseen, None); }
            return;
        };
        let period = c.beat as u64;
        c.give_way(false, limit);
        // One frame ahead of the display, so that the next picture is ready when it is wanted.
        if let Some(post) = self.post.as_ref().filter(|_| looking && c.working == 0 && c.out.len() <= (self.look.made != 0) as usize) {
            if let Some(f) = c.pending.pop_front() {
                c.held.push(f.buffer);
                (c.working, c.sent, c.number) = (c.working + 1, Instant::now(), f.number);
                post.work(Work::Frame(Job {
                    chain: id, epoch, index: f.buffer, buffer: c.buffers[f.buffer].clone(), ready: f.ready, shown: (place.0.w, place.0.h),
                    last_vsync: c.last_vsync, period,
                }));
            }
        }
        if c.waiting { return; }
        // Pictures that are overdue make room for newer ones.
        while c.out.len() > 1 && c.out[1].when > 0 && c.out[1].when + period / 2 < post::now() {
            self.late += 1;
            if let (Some(p), Some(x)) = (&self.post, c.out.pop_front()) { p.work(Work::Back { buffer: x.number, fence: x.ready }); }
        }
        // Getting ready the first time can take a second or two; until then the game is shown as it is.
        let slow = c.working > 0 && c.sent.elapsed() > Duration::from_millis(80);
        if c.out.is_empty() && (c.pending.is_empty() || (looking || c.working > 0) && !slow) { return; }
        // The game's own picture, of which more come than can be shown: the newest, when Android is about to take one.
        if newest && c.out.is_empty() && c.working == 0 && c.live && c.pending.front().is_some_and(|f| !f.every) {
            if let Some(at) = c.latch.wait(post::now(), period) { c.due = at; return; }
        }
        if c.layer.is_none() {
            c.layer = self.surface.as_ref().and_then(|(w, ..)| Layer::new(w, c"DirectGames game"));
            c.epoch = epoch;
        }
        let Some(layer) = &c.layer else { log("no display layer"); return };
        let mut t = Change::new();
        let mut aimed = 0;
        let (pic, source, number) = match c.out.pop_front() {
            Some(x) => {
                t.buffer(layer, &x.buffer, x.ready);
                if x.when > 0 { t.when(x.when - period / 2); }
                c.ours.push(x.number);
                // The way of a picture is told for the game's own only.
                (c.way.came, c.way.handed) = (0, 0);
                (Pic::Ours(x.number), x.size, 0)
            }
            None => {
                let Some(f) = c.pending.pop_front() else { return };
                let now = post::now();
                (c.way.came, c.way.handed, c.way.drawn) = (f.at, now, f.ready.as_ref().and_then(|r| r.try_clone().ok()));
                c.way.add(1, f.at, now);
                aimed = if newest { c.latch.handed(now, period) } else { 0 };
                t.buffer(layer, &c.buffers[f.buffer], f.ready);
                c.held.push(f.buffer);
                c.passed = c.working > 0;
                (Pic::Game(f.buffer), c.size, f.number)
            }
        };
        if c.placed != Some((place.0, place.1, source)) {
            t.opaque(layer, true);
            t.visible(layer, true);
            t.colours(layer, c.hdr, c.about.as_ref());
            t.rate(layer, if shown > 0.0 { shown } else { hz });
            put(&mut t, layer, on, source, Turn::No, place.0, place.1);
            c.placed = Some((place.0, place.1, source));
        }
        let (me, before) = (self.me.clone(), c.last);
        t.report(layer, move |r| me.post(match r {
            Report::Taken => Event::Taken { chain: id, epoch, at: post::now() },
            Report::Shown { latched, appeared, previous } => Event::Shown { chain: id, epoch, before, number, aimed, latched, appeared, previous },
        }));
        t.apply();
        (c.last, c.source) = (Some(pic), source);
        c.waiting = true;
        self.goes_live(id);
    }

    /// A game window has had a picture handed to Android.
    fn goes_live(&mut self, id: u64) {
        let Some(c) = self.chains.get_mut(&id).filter(|c| !c.live) else { return };
        c.live = true;
        log(&format!("first picture of window {:#x}, {}x{}", c.window, c.size.0, c.size.1));
        self.windows.dirty = true;
        let (window, ms) = (c.window, self.started.elapsed().as_millis() as i64);
        let mut s = self.me.stats.lock().unwrap();
        if s.first_ms == 0 { s.first_ms = ms.max(1); }
        drop(s);
        // A game that makes new screen buffers leaves the old ones behind.
        for (_, o) in self.chains.iter_mut().filter(|(&k, o)| k < id && o.window == window) {
            if let Some(l) = &o.layer { let mut t = Change::new(); t.visible(l, false); t.apply(); }
        }
    }

    fn give_back(&mut self) {
        let now = Instant::now();
        for (id, c) in &mut self.chains {
            let Some(fd) = self.connections.iter().find(|x| x.id == *id).map(|x| x.fd.as_raw_fd()) else { continue };
            while c.back.front().is_some_and(|b| b.0 <= now) {
                let Some((_, b, fence)) = c.back.pop_front() else { break };
                if c.way.back == 0 { c.way.back = post::now(); }
                let _ = dglink::send(fd, &Message::new(kind::RELEASED, &[b as i32]), fence.as_ref().map(AsRawFd::as_raw_fd));
            }
        }
    }

    // ---- ordinary windows and the pointer

    fn draw_windows(&mut self) {
        let Some((_, w, h)) = &self.surface else {
            // Tests have no display; they get a picture of the windows. What is drawn too early for the next one waits.
            self.windows.dirty = self.shots.as_ref().is_some_and(|s| s.1 > Instant::now());
            if let Some((folder, due, _)) = self.shots.as_mut().filter(|s| s.1 <= Instant::now()) {
                *due = Instant::now() + Duration::from_secs(1);
                let (d, chains) = (&self.desktop, &self.chains);
                if let Some(b) = Buffer::drawable(d.w as u32, d.h as u32) {
                    b.paint(|out, stride| { d.draw(out, stride, |hwnd| chains.values().any(|c| c.live && c.window == hwnd)); });
                    b.save(&format!("{folder}/windows-{:03}.raw", self.started.elapsed().as_secs()));
                }
            }
            return;
        };
        let d = &self.desktop;
        let o = &mut self.windows;
        if o.waiting || o.drawing { return; }
        if o.buffers.is_empty() {
            o.turn = self.turn;
            let (w, h) = o.turn.size((d.w, d.h));
            o.buffers = (0..3).filter_map(|_| Buffer::drawable(w as u32, h as u32)).collect();
            o.free = o.buffers.iter().map(|_| (true, None)).collect();
        }
        let Some(n) = o.free.iter().position(|f| f.0) else { return };
        let place = fit_part((d.w, d.h), self.part, (*w, *h), self.shape);
        let painted = std::mem::take(&mut o.painted);
        o.dirty = false;
        let job = Drawing {
            desktop: d.clone(), live: self.chains.values().filter(|c| c.live).map(|c| c.window).collect(), turn: o.turn, number: n, buffer: o.buffers[n].clone(), ended: o.free[n].1.take(),
            always: painted || !o.shown || o.last.is_none() || o.place != Some(place), painted, round: o.round, next: std::mem::take(&mut o.next), now: std::mem::take(&mut o.now),
        };
        if o.painter.is_none() { o.painter = painter(self.me.clone()); }
        // Where no thread can be had it is done here.
        match &o.painter {
            Some(p) => { o.drawing = p.send(job).is_ok(); }
            None => { let drawn = Box::new(job.draw()); self.windows_drawn(drawn); }
        }
    }

    fn windows_drawn(&mut self, drawn: Box<Drawn>) {
        let o = &mut self.windows;
        (o.drawing, o.next, o.now) = (false, drawn.next, drawn.now);
        if drawn.round != o.round { (o.dirty, o.painted) = (true, o.painted || drawn.painted); return; }
        let n = drawn.number;
        o.free[n].1 = drawn.ended;
        match drawn.outcome {
            Outcome::Nothing => {
                if let Some(l) = o.layer.as_ref().filter(|_| o.shown) { let mut t = Change::new(); t.visible(l, false); t.apply(); }
                o.shown = false;
                return;
            }
            Outcome::Same => return,
            Outcome::Drawn => {}
        }
        let Some((window, w, h)) = &self.surface else { return };
        let d = &self.desktop;
        let place = fit_part((d.w, d.h), self.part, (*w, *h), self.shape);
        o.place = Some(place);
        if o.layer.is_none() { o.layer = Layer::new(window, c"DirectGames windows"); }
        let Some(l) = &o.layer else { return };
        let mut t = Change::new();
        t.buffer(l, &o.buffers[n], None);
        t.opaque(l, false);
        t.visible(l, true);
        put(&mut t, l, (*w, *h), o.turn.size((d.w, d.h)), o.turn, place, Z_WINDOWS);
        let (me, epoch, round, before) = (self.me.clone(), self.epoch, o.round, o.last);
        t.report(l, move |r| me.post(match r {
            Report::Taken => Event::WindowsTaken { epoch },
            Report::Shown { previous, .. } => Event::WindowsShown { round, before, previous },
        }));
        t.apply();
        o.free[n].0 = false;
        (o.last, o.waiting, o.shown) = (Some(n), true, true);
        if drawn.painted {
            o.count += 1;
            o.made.push_back(1 + self.started.elapsed().as_nanos() as u64);
            if o.made.len() > 10_000 { o.made.pop_front(); }
        }
    }

    fn move_cursor(&mut self) {
        let Some((window, w, h)) = &self.surface else { return };
        let c = &mut self.cursor;
        let Some((image, turn)) = c.image.as_ref().map(|i| (&i.0, i.1)).filter(|_| !c.resting) else {
            if let Some(l) = c.layer.as_ref().filter(|_| c.shown) { let mut t = Change::new(); t.visible(l, false); t.apply(); }
            c.shown = false;
            return;
        };
        let mut t = Change::new();
        if c.layer.is_none() {
            c.layer = Layer::new(window, c"DirectGames pointer");
            let Some(l) = &c.layer else { return };
            t.buffer(l, image, None);
            t.opaque(l, false);
        }
        let Some(l) = &c.layer else { return };
        let d = fit_part((self.desktop.w, self.desktop.h), self.part, (*w, *h), self.shape);
        let (iw, ih) = turn.size(image.size());
        let (kx, ky) = (d.w as f32 / self.desktop.w.max(1) as f32, d.h as f32 / self.desktop.h.max(1) as f32);
        // The arrow itself keeps its proportions.
        let k = kx.min(ky);
        let at = Area { x: d.x + (c.x as f32 * kx - c.hot.0 as f32 * k) as i32, y: d.y + (c.y as f32 * ky - c.hot.1 as f32 * k) as i32,
            w: ((iw as f32 * k) as i32).max(1), h: ((ih as f32 * k) as i32).max(1) };
        t.visible(l, true);
        put(&mut t, l, (*w, *h), turn.size((iw, ih)), turn, at, Z_CURSOR);
        t.apply();
        c.shown = true;
    }

    /// A game much smaller than the desktop gets the whole display once that has been so for a second.
    fn look_for_lone(&mut self, now: Instant) {
        let part = if self.enlarge { self.desktop.lone(|h| self.chains.values().any(|c| c.live && c.window == h && c.last.is_some())) } else { None };
        if part != self.alone.0 { self.alone = (part, now); }
        // Back at once: another window wants to be seen.
        if part == self.part || part.is_some() && now - self.alone.1 < Duration::from_secs(1) { return; }
        self.part = part;
        match part { Some(a) => log(&format!("a game of {}x{} at {}, {} is alone on the desktop: it fills the display", a.w, a.h, a.x, a.y)), None => log("the whole desktop is shown again") }
        self.windows.dirty = true;
        self.replace_all();
        self.move_cursor();
    }

    fn tell(&mut self, now: Instant) {
        if now - self.told < Duration::from_secs(10) { return; }
        self.told = now;
        let late = std::mem::take(&mut self.late);
        let limit = self.limit;
        let Some(c) = self.chains.values_mut().filter(|c| c.live).max_by_key(|c| c.times.back().copied()) else { return };
        let Some(&end) = c.times.back() else { return };
        let recent: Vec<u64> = c.times.iter().rev().take_while(|&&t| end - t < 10_000_000_000).copied().collect();
        let mut stood = [0u32; 6];
        for w in recent.windows(2) { stood[(((w[0] - w[1]) as f64 / c.beat).round() as usize).clamp(1, 6) - 1] += 1; }
        log(&format!("last 10 s: game {:.1} a second, display {:.1} at {:.2} Hz; pictures that stood for 1, 2, 3, 4, 5, more refreshes: {stood:?}; {late} left out late; limit {:?}",
            pace(&c.made).0, pace(&c.times).0, 1e9 / c.beat, limit));
        if c.latch.held > 0 {
            log(&format!("more pictures than can be shown: {} of the newest sent {:.1} ms before Android takes one, {} too late for it", c.latch.held, c.latch.lead() as f64 / 1e6, c.latch.missed));
            (c.latch.held, c.latch.missed) = (0, 0);
        }
        log(&format!("{}; busy here for {:.1} at most", c.way.line(), std::mem::take(&mut self.longest).as_secs_f64() * 1e3));
        if post::now().saturating_sub(end) > 5_000_000_000 {
            log(&format!("no new picture for {} s; {} wait here, {} are with Android, waiting for its word: {}", (post::now() - end) / 1_000_000_000, c.pending.len(), c.held.len(), c.waiting));
        }
    }

    fn write_stats(&mut self) {
        let now = Instant::now();
        if now < self.stats_due { return; }
        self.stats_due = now + Duration::from_millis(250);
        for c in self.chains.values_mut() { c.read_times(); }
        // Someone who plays with a controller does not want an arrow in the middle of the picture.
        if !self.cursor.resting && self.cursor.shown && now - self.cursor.moved > Duration::from_secs(4) && self.chains.values().any(|c| c.live) { self.cursor.resting = true; self.move_cursor(); }
        self.set_limit();
        self.look_for_lone(now);
        self.tell(now);
        let programs: Vec<i32> = self.connections.iter().map(|c| c.pid).filter(|&p| p > 0 && self.windows_of(p).next().is_some()).collect();
        let mut s = self.me.stats.lock().unwrap();
        s.programs = programs;
        s.processes = self.connections.iter().filter(|c| c.role == dglink::ROLE_WINDOWS).count() as i32;
        s.games = self.chains.values().filter(|c| c.live).count() as i32;
        s.windows = self.windows.shown;
        s.hidden = self.hidden;
        s.relative = self.clip || (self.cursor.image.is_none() && s.games > 0);
        // A game inside a launcher or a test program draws beside it: the newest picture that moves counts.
        let moves = |c: &Chain| c.live && c.made.back().is_some_and(|&t| now.duration_since(c.began).as_nanos() as u64 <= t + 1_000_000_000);
        if let Some((_, c)) = self.chains.iter().max_by_key(|(&id, c)| if moves(c) { (2, id) } else { (c.live as u64, c.times.back().copied().unwrap_or(0)) }) {
            (s.fps, s.slow_ms) = pace(&c.made);
            s.shown = pace(&c.times).0;
            (s.frames, s.width, s.height) = (c.frames, c.size.0, c.size.1);
            s.api = c.api;
            s.hdr = c.live && c.hdr;
            s.made = self.looking && self.look.made != 0 && !c.hdr && post::making();
        }
        if s.games == 0 && (self.windows.shown || self.chains.is_empty()) {
            // No 3D picture: the game paints its window. Nothing painted for a second is 0.
            let o = &self.windows;
            let still = o.made.back().map_or(true, |&t| self.started.elapsed().as_nanos() as u64 > t + 1_000_000_000);
            (s.fps, s.slow_ms) = if still { (0.0, [0.0; 3]) } else { pace(&o.made) };
            s.shown = s.fps;
            (s.frames, s.width, s.height) = (o.count as _, self.desktop.w, self.desktop.h);
        }
    }
}

/// A file in memory holding `bytes`, to go beside a message.
fn memory_file(bytes: &[u8]) -> Option<OwnedFd> {
    use std::io::Write;
    // SAFETY: a new descriptor that nobody else owns.
    let fd = unsafe { libc::syscall(libc::SYS_memfd_create, c"text".as_ptr(), 1) } as i32;
    if fd < 0 { return None; }
    let mut f = unsafe { std::fs::File::from_raw_fd(fd) };
    f.write_all(bytes).ok()?;
    Some(f.into())
}

/// Text of `bytes` bytes in Windows' UTF-16, up to its end mark.
fn read_text(f: &OwnedFd, bytes: i32) -> Option<String> {
    use std::os::unix::fs::FileExt;
    if !(2..=4 << 20).contains(&bytes) { return None; }
    let mut b = vec![0u8; bytes as usize];
    std::fs::File::from(f.try_clone().ok()?).read_exact_at(&mut b, 0).ok()?;
    let units: Vec<u16> = b.chunks_exact(2).map(|c| u16::from_ne_bytes([c[0], c[1]])).take_while(|&u| u != 0).collect();
    Some(String::from_utf16_lossy(&units))
}

/// `size`: that of the buffer, in which the picture may lie turned.
/// `on`: that of the display.
fn put(t: &mut Change, l: &Layer, on: (i32, i32), size: (i32, i32), turn: Turn, a: Area, z: i32) {
    let Some((part, to)) = seen(size, turn, a, on) else { return t.visible(l, false) };
    let rect = |a: Area| Rect { left: a.x, top: a.y, right: a.x + a.w, bottom: a.y + a.h };
    t.place(l, rect(part), rect(to), turn.undo());
    t.order(l, z);
}

impl Chain {
    /// Hands a buffer back to the game, later if the frame rate is limited.
    fn release(&mut self, buffer: usize, fence: Option<OwnedFd>, limit: Option<Duration>) {
        self.held.retain(|&h| h != buffer);
        let now = Instant::now();
        // A stream comes as fast as it comes.
        let due = match limit.filter(|_| self.window != crate::video::WINDOW) {
            Some(p) => { let d = self.next_back.max(now); self.next_back = d + p; d }
            None => now,
        };
        self.back.push_back((due, buffer, fence));
    }

    /// Hands back the frames that newer ones replace, before the next one comes (`more`) or before
    /// one is shown.
    fn give_way(&mut self, more: bool, limit: Option<Duration>) {
        for f in replaced(&mut self.pending, more, |f| f.ready.as_ref().map_or(true, |r| dglink::wait_readable(r.as_raw_fd(), 0))) { self.release(f.buffer, f.ready, limit); }
    }

    /// Hands all pictures of ours back.
    fn drop_pictures(&mut self, post: &Post) {
        for n in std::mem::take(&mut self.ours) { post.work(Work::Back { buffer: n, fence: None }); }
        for p in std::mem::take(&mut self.out) { post.work(Work::Back { buffer: p.number, fence: p.ready }); }
    }

    fn drawn(&mut self, now: Instant) {
        self.made.push_back(1 + now.duration_since(self.began).as_nanos() as u64);
        if self.made.len() > 10_000 { self.made.pop_front(); }
    }

    fn count(&mut self, appeared: Option<OwnedFd>) {
        self.unread.extend(appeared);
        self.read_times();
    }

    /// Notes the times of all frames that have appeared by now. None is skipped: a fence that is
    /// still open stays in the queue.
    fn read_times(&mut self) {
        while let Some(f) = self.unread.front() {
            match ndk::fence_time(f) {
                Some(t) => {
                    self.beat = measured(self.beat, t.saturating_sub(self.last_vsync));
                    self.times.push_back(t);
                    self.last_vsync = t;
                }
                None if self.unread.len() < 16 => break,
                None => {}
            }
            self.unread.pop_front();
        }
        while self.times.len() > 10_000 { self.times.pop_front(); }
    }
}

/// Takes the frames out that need not be shown any more. Usually only the newest counts. A slow
/// graphics chip still works on it when the next one is handed over, though; showing always the
/// newest would mean to wait for it from the start each time, and many frames would never be seen.
/// Then the older one, which is done sooner, stays in front.
fn replaced(frames: &mut VecDeque<Frame>, more: bool, done: impl Fn(&Frame) -> bool) -> Vec<Frame> {
    let mut out = Vec::new();
    while frames.len() > 1 && !frames[0].every && done(&frames[1]) { out.extend(frames.pop_front()); }
    let free = frames.iter().rev().take_while(|f| !f.every).count();
    if more && free > 0 {
        let keep = if frames.back().is_some_and(&done) { 0 } else { 1 };
        while frames.iter().rev().take_while(|f| !f.every).count() > keep { out.extend(frames.pop_back()); }
    }
    out
}

/// The display's rhythm after two pictures `gap` apart. Only gaps of a few whole beats tell something.
fn measured(beat: f64, gap: u64) -> f64 {
    let n = (gap as f64 / beat).round();
    if !(1.0..=4.0).contains(&n) || (gap as f64 / n - beat).abs() > beat * 0.02 { return beat; }
    beat + (gap as f64 / n - beat) * 0.02
}

/// The time between two frames, in step with the display when it is meant to be: a limit of 60 on a
/// display that really runs at 59.9 would otherwise show a frame twice every few seconds.
fn on_the_beat(wanted: f64, beat: f64) -> f64 {
    let n = (wanted / beat).round().max(1.0);
    if (wanted - n * beat).abs() < wanted * 0.01 { n * beat } else { wanted }
}

/// Frames per second over the last second, and the averages of the slowest 1 %, 0.1 % and 0.01 % of
/// the kept frames in milliseconds.
fn pace(times: &VecDeque<u64>) -> (f32, [f32; 3]) {
    let Some(&end) = times.back() else { return (0.0, [0.0; 3]) };
    let from = end.saturating_sub(1_000_000_000);
    let recent = times.iter().rev().take_while(|&&t| t >= from).count();
    let first = times[times.len() - recent];
    let fps = if end > first { (recent - 1) as f32 * 1e9 / (end - first) as f32 } else { 0.0 };
    let mut gaps: Vec<u64> = times.iter().zip(times.iter().skip(1)).map(|(a, b)| b.saturating_sub(*a))
        // While the game was paused there were no frames.
        .filter(|&g| g < 2_000_000_000).collect();
    // Only the slowest hundredth has to be in order. Sorting all of up to 10,000 took so long that the
    // game had to wait for it, four times a second.
    let total = gaps.len();
    let n = (gaps.len() / 100).max(1).min(gaps.len());
    let at = gaps.len() - n;
    if at > 0 { gaps.select_nth_unstable(at); }
    let worst = &mut gaps[at..];
    worst.sort_unstable();
    let slow = |part: usize| {
        let n = (total / part).max(1).min(worst.len());
        let worst = &worst[worst.len() - n..];
        worst.iter().sum::<u64>() as f32 / worst.len().max(1) as f32 / 1e6
    };
    (fps, [slow(100), slow(1000), slow(10_000)])
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_window_is_shown_when_it_is_painted() {
        let t = Instant::now();
        let ms = |n| t + Duration::from_millis(n);
        let u = |painted| Unfinished { since: t, painted };
        assert!(u(None).wait(ms(30)) && !u(None).wait(ms(61)), "not for ever");
        assert!(u(Some(ms(20))).wait(ms(24)) && !u(Some(ms(20))).wait(ms(27)));
    }

    #[test]
    fn a_slow_graphics_chip_shows_what_is_done() {
        let list = |n: &[usize]| -> VecDeque<Frame> { n.iter().map(|&buffer| Frame { buffer, ready: None, every: false, number: 0, at: 0 }).collect() };
        let left = |mut f: VecDeque<Frame>, more, done: &[usize]| { replaced(&mut f, more, |x| done.contains(&x.buffer)); f.iter().map(|x| x.buffer).collect::<Vec<_>>() };
        // It keeps up: only the next one counts.
        assert_eq!(left(list(&[1]), true, &[1]), []);
        // It does not: the one that is done soonest stays, and there are never more than two.
        assert_eq!(left(list(&[1]), true, &[]), [1]);
        assert_eq!(left(list(&[1, 2]), true, &[]), [1]);
        assert_eq!(left(list(&[1, 2]), true, &[1]), [1]);
        // Of two finished ones the newer is shown.
        assert_eq!(left(list(&[1, 2]), false, &[1, 2]), [2]);
        assert_eq!(left(list(&[1, 2]), false, &[1]), [1, 2]);
        // With vsync every frame is shown.
        let mut every = list(&[1, 2]);
        every.iter_mut().for_each(|f| f.every = true);
        assert_eq!(left(every, true, &[1, 2]), [1, 2]);
    }

    #[test]
    fn text_goes_both_ways() {
        let units: Vec<u8> = "Käse 🧀".encode_utf16().chain([0, 65]).flat_map(u16::to_ne_bytes).collect();
        let f = memory_file(&units).unwrap();
        assert_eq!(read_text(&f, units.len() as i32).unwrap(), "Käse 🧀");
        assert!(read_text(&f, units.len() as i32 + 2).is_none() && read_text(&f, -1).is_none());
    }

    #[test]
    fn the_limit_follows_the_display() {
        let real = 1e9 / 119.6;
        let mut beat = 1e9 / 120.0;
        for _ in 0..500 { beat = measured(beat, (real * 2.0) as u64); }
        assert!((beat - real).abs() < 1000.0, "{beat}");
        assert_eq!(measured(beat, 0), beat);
        assert_eq!(measured(beat, (real * 1.5) as u64), beat);
        assert!((on_the_beat(1e9 / 60.0, beat) - 2.0 * beat).abs() < 1.0);
        assert_eq!(on_the_beat(1e9 / 50.0, beat), 1e9 / 50.0);
    }

    #[test]
    fn pace_of_even_and_uneven_frames() {
        let even: VecDeque<u64> = (0..120).map(|i| 1 + i * 16_666_667).collect();
        let (fps, slow) = pace(&even);
        assert!((fps - 60.0).abs() < 1.0 && (slow[0] - 16.67).abs() < 0.1, "{fps} {slow:?}");
        let mut hitch = even.clone();
        for t in hitch.iter_mut().skip(100) { *t += 100_000_000; }
        assert!(pace(&hitch).1[0] > 100.0);
        // The slowest of many, in any order: 1 % are 20 frames of 11..=30 ms, 0.1 % the last two of them.
        let mut t = 1;
        let many: VecDeque<u64> = (0..2001u64).map(|i| { let gap = if i % 100 == 7 { 11 + i / 100 } else { 1 + i % 5 }; t += gap * 1_000_000; t }).collect();
        let (_, slow) = pace(&many);
        assert!((slow[0] - 20.5).abs() < 0.01 && (slow[1] - 29.5).abs() < 0.01 && (slow[2] - 30.0).abs() < 0.01, "{slow:?}");
        assert_eq!(pace(&VecDeque::new()), (0.0, [0.0; 3]));
        assert_eq!(pace(&VecDeque::from([5])).0, 0.0);
    }
}
