//! Whole files, streamed to disk: Amazon's, and those of GOG's first generation, which are
//! stretches of one big file. Out of Bannerlator's Amazon engine.
//!
//! Each file goes into `<name>.dgpart` with its hash taken on the way, and to its name only when
//! that is right. A stopped file goes on where it was: its beginning is hashed again, so nothing
//! wrong can stay in it.

use super::PART;
use crate::fetch_core::{run_fetch, FetchItem, FetchOptions, FetchSink, SinkError};
use crate::md5_small::Md5;
use sha2::{Digest, Sha256};
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::Duration;

const AT_ONCE: usize = 32;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Entry {
    /// Below the folder, with '/'.
    pub path: String,
    pub url: String,
    /// Where it begins in what lies at `url`; None: it is all of it.
    pub start: Option<u64>,
    pub size: u64,
    /// SHA-256 (32 bytes) or MD5 (16); empty = unknown.
    pub hash: Vec<u8>,
}

enum Hash { Sha(Box<Sha256>), Md5(Box<Md5>), None }
impl Hash {
    fn of(want: &[u8]) -> Hash { match want.len() { 32 => Hash::Sha(Default::default()), 16 => Hash::Md5(Default::default()), _ => Hash::None } }
    fn add(&mut self, b: &[u8]) { match self { Hash::Sha(h) => h.update(b), Hash::Md5(h) => h.update(b), Hash::None => {} } }
    fn is(self, want: &[u8]) -> bool { match self { Hash::Sha(h) => h.finalize().as_slice() == want, Hash::Md5(h) => h.finalize() == want, Hash::None => true } }
    /// The first `size` bytes of `f`.
    fn read(&mut self, f: &mut File, mut size: u64, stop: &AtomicBool) -> std::io::Result<()> {
        let mut b = vec![0u8; 128 * 1024];
        while size > 0 {
            if stop.load(Ordering::Relaxed) { return Err(std::io::ErrorKind::Interrupted.into()); }
            let n = b.len().min(size as usize);
            f.read_exact(&mut b[..n])?;
            self.add(&b[..n]);
            size -= n as u64;
        }
        Ok(())
    }
}

/// A checksum in letters; anything else is no checksum.
pub fn hex(s: &str) -> Vec<u8> {
    if s.len() % 2 != 0 || !s.is_ascii() { return Vec::new(); }
    (0..s.len()).step_by(2).map(|i| u8::from_str_radix(&s[i..i + 2], 16)).collect::<Result<_, _>>().unwrap_or_default()
}

fn part(p: &Path) -> PathBuf { let mut n = p.as_os_str().to_owned(); n.push(PART); n.into() }
fn size(p: &Path) -> Option<u64> { fs::symlink_metadata(p).ok().filter(|m| m.is_file()).map(|m| m.len()) }

/// Whether the file is there and right.
pub fn is_whole(dir: &Path, e: &Entry, stop: &AtomicBool) -> bool {
    let p = dir.join(&e.path);
    if size(&p) != Some(e.size) { return false; }
    let mut h = Hash::of(&e.hash);
    matches!(h, Hash::None) || File::open(&p).and_then(|mut f| h.read(&mut f, e.size, stop)).is_ok_and(|_| h.is(&e.hash))
}

struct Open { file: File, hash: Hash, written: u64 }
struct Sink<'a> { dir: &'a Path, entries: &'a [Entry], /// What a stopped run left of each file.
    begun: Vec<u64>, open: Vec<Mutex<Option<Open>>>, stop: &'a AtomicBool }

fn io(what: &str, e: std::io::Error) -> SinkError { SinkError::Fatal(format!("{what}: {e}")) }

impl Sink<'_> {
    fn start(&self, i: usize) -> Result<Open, SinkError> {
        let p = part(&self.dir.join(&self.entries[i].path));
        if let Some(d) = p.parent() { fs::create_dir_all(d).map_err(|e| io("folder", e))?; }
        let begun = self.begun[i];
        let mut file = OpenOptions::new().read(true).write(true).create(true).truncate(begun == 0).open(&p).map_err(|e| io("create", e))?;
        let mut hash = Hash::of(&self.entries[i].hash);
        if begun > 0 {
            hash.read(&mut file, begun, self.stop).map_err(|e| io("read", e))?;
            file.set_len(begun).and_then(|_| file.seek(SeekFrom::Start(begun))).map_err(|e| io("read", e))?;
        }
        Ok(Open { file, hash, written: 0 })
    }
}

impl FetchSink for Sink<'_> {
    fn process(&self, _: &FetchItem, _: Vec<u8>) -> Result<u64, SinkError> { Err(SinkError::Fatal("streams only".into())) }

    fn on_chunk(&self, item: &FetchItem, offset: u64, data: &[u8]) -> Result<(), SinkError> {
        let i = item.id as usize;
        let mut open = self.open[i].lock().map_err(|_| SinkError::Fatal("lock".into()))?;
        if offset == 0 { *open = Some(self.start(i)?); }
        let Some(o) = open.as_mut().filter(|o| o.written == offset) else { return Err(SinkError::Retry("a piece out of order".into())) };
        o.file.write_all(data).map_err(|e| io("write", e))?;
        o.hash.add(data);
        o.written += data.len() as u64;
        Ok(())
    }

    fn on_finish(&self, item: &FetchItem, total: u64) -> Result<u64, SinkError> {
        let (i, e) = (item.id as usize, &self.entries[item.id as usize]);
        let taken = self.open[i].lock().map_err(|_| SinkError::Fatal("lock".into()))?.take();
        let o = match taken { Some(o) => o, None => self.start(i)? };
        let (to, begun) = (self.dir.join(&e.path), self.begun[i]);
        let p = part(&to);
        if o.written != total || begun + o.written != e.size || !o.hash.is(&e.hash) {
            let _ = fs::remove_file(&p);
            // With a wrong beginning only the next run can do it right.
            return Err(if begun > 0 { SinkError::Fatal("begun wrong".into()) } else { SinkError::Retry(format!("wrong content ({} of {} bytes)", o.written, e.size)) });
        }
        drop(o.file);
        fs::rename(&p, &to).map_err(|e| io("rename", e))?;
        Ok(0)
    }
}

/// Those that are not here yet; `found` hears the size of each good one.
pub fn missing(entries: Vec<Entry>, dir: &Path, stop: &AtomicBool, found: &(dyn Fn(u64) + Sync)) -> Vec<Entry> {
    let next = std::sync::atomic::AtomicUsize::new(0);
    let left = Mutex::new(Vec::new());
    std::thread::scope(|s| for _ in 0..8.min(entries.len()) {
        s.spawn(|| while let Some((i, e)) = Some(next.fetch_add(1, Ordering::Relaxed)).and_then(|i| Some((i, entries.get(i)?))) {
            if is_whole(dir, e, stop) { found(e.size); } else if let Ok(mut l) = left.lock() { l.push(i); }
        });
    });
    let left: std::collections::HashSet<usize> = left.into_inner().unwrap_or_default().into_iter().collect();
    entries.into_iter().enumerate().filter(|(i, _)| left.contains(i)).map(|(_, e)| e).collect()
}

/// Loads all `entries`, whatever is there under their names. `at` hears the bytes on disk. The
/// error is the engine's own words; what is whole by then stays, and so do the begun files.
pub fn run(entries: &[Entry], dir: &Path, agent: &str, certificates: &str, stop: &AtomicBool, at: &(dyn Fn(u64) + Sync)) -> Result<(), String> {
    let mut sink = Sink { dir, entries, begun: Vec::new(), open: entries.iter().map(|_| Mutex::new(None)).collect(), stop };
    let (mut items, mut hosts, mut kept) = (Vec::new(), Vec::new(), 0);
    for (i, e) in entries.iter().enumerate() {
        let p = part(&dir.join(&e.path));
        let begun = size(&p).filter(|&n| n < e.size && !e.hash.is_empty()).unwrap_or(0);
        sink.begun.push(begun);
        kept += begun;
        if e.size == 0 {
            // Nothing to load for an empty file.
            let o = sink.start(i).map_err(|e| format!("{e:?}"))?;
            drop(o);
            fs::rename(&p, dir.join(&e.path)).map_err(|e| e.to_string())?;
            continue;
        }
        let host = super::gog::plan::host_key(&e.url);
        if !hosts.contains(&host) { hosts.push(host); }
        let first = e.start.unwrap_or(0);
        let range = (e.start.is_some() || begun > 0).then(|| (first + begun, first + e.size - 1));
        items.push(FetchItem { id: i as u64, urls: vec![e.url.clone()], reserve: e.size - begun, range });
    }
    if items.is_empty() { return Ok(()); }
    // Every file names its own address; the hosts only count for how many run at once.
    hosts.truncate(1);
    let options = FetchOptions {
        max_workers: AT_ONCE, per_host_cap: AT_ONCE, timeout: Duration::from_secs(60), headers: vec![("User-Agent".into(), agent.into())],
        ca_bundle_path: certificates.into(), process_workers: 12, label: "whole".into(), stream: true,
    };
    let all: u64 = entries.iter().map(|e| e.size).sum();
    at(kept);
    let done = run_fetch(items, &hosts, &options, &sink, stop, &|n, _| at((kept + n).min(all)), &|_| {});
    match done.error { _ if done.cancelled => Err("stopped".into()), Some(e) => Err(e), None => Ok(()) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::shop::{testing::folder, web::{serve, Answer}};

    fn entry(path: &str, url: String, start: Option<u64>, body: &[u8]) -> Entry { Entry { path: path.into(), url, start, size: body.len() as u64, hash: Sha256::digest(body).to_vec() } }

    #[test]
    fn files_and_stretches_arrive_and_go_on_where_they_were() {
        let body: Vec<u8> = (0..300_000u32).map(|i| (i * 7 % 251) as u8).collect();
        let b = body.clone();
        let asked = std::sync::Arc::new(Mutex::new(Vec::new()));
        let a = asked.clone();
        let at = serve(move |r| { a.lock().unwrap().push(r.header("range").unwrap_or_default().to_string()); Answer::file(&r, &b) });
        let d = folder("whole");
        let go = AtomicBool::new(false);
        let mut md5 = entry("b/stretch", format!("{at}main.bin"), Some(1000), &body[1000..51_000]);
        md5.hash = { let mut h = Md5::new(); h.update(&body[1000..51_000]); h.finalize().to_vec() };
        let all = [entry("a/all", format!("{at}all?sig=1"), None, &body), md5, entry("empty", format!("{at}none"), None, b"")];
        fs::create_dir_all(d.join("a")).unwrap();
        // Half of it from a stopped run.
        fs::write(d.join("a/all.dgpart"), &body[..150_000]).unwrap();
        let last = Mutex::new(0);
        run(&all, &d, "test", "", &go, &|n| *last.lock().unwrap() = n).unwrap();
        assert!(all.iter().all(|e| is_whole(&d, e, &go)));
        assert_eq!(*last.lock().unwrap(), 350_000);
        let mut seen = asked.lock().unwrap().clone();
        seen.sort();
        assert_eq!(seen, ["bytes=1000-50999", "bytes=150000-299999"]);
        assert!(!d.join("a/all.dgpart").exists());
        // The right size is not enough.
        fs::write(d.join("b/stretch"), vec![0; 50_000]).unwrap();
        assert!(!is_whole(&d, &all[1], &go));
    }

    #[test]
    fn a_wrong_beginning_is_thrown_away() {
        let body = vec![5u8; 10_000];
        let b = body.clone();
        let at = serve(move |r| Answer::file(&r, &b));
        let d = folder("wrong");
        let go = AtomicBool::new(false);
        let all = [entry("f", format!("{at}f"), None, &body)];
        fs::write(d.join("f.dgpart"), [1; 10]).unwrap();
        assert!(run(&all, &d, "test", "", &go, &|_| {}).is_err());
        run(&all, &d, "test", "", &go, &|_| {}).unwrap();
        assert!(is_whole(&d, &all[0], &go));
    }
}
