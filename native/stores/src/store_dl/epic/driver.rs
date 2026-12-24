//! Loads the chunks and writes the files, every byte once and each file from its beginning to its
//! end. Chunks come in any order; one that is early waits in memory (or, when too many wait, in a
//! small file). So a card is not written twice, a game needs no second copy's worth of space, and a
//! stopped installation goes on in the middle of a big file.
//!
//! A file grows as `<name>.dgnew` and takes its name when its SHA-1 is right.

use std::collections::{HashMap, HashSet, VecDeque};
use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Seek, SeekFrom, Write};
use std::ops::Range;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::Duration;

use sha1::{Digest, Sha1};

use super::manifest::Manifest;
use super::plan::{chunk_url, per_host_cap};
use crate::fetch_core::{run_fetch, FetchItem, FetchOptions, FetchSink, SinkError};

/// What a file is called until it is whole.
pub const GROWING: &str = ".dgnew";
/// Chunks that may wait in memory.
const WAITING: usize = 64;

/// A file to write.
pub struct Target {
    /// Its number in the list, and where it belongs.
    pub file: usize,
    pub path: PathBuf,
    /// A part of it that began to grow is from this very list and may go on.
    pub go_on: bool,
    /// Whole chunks the present file at `path` holds (GUID → place in it).
    pub have: HashMap<[u32; 4], u64>,
}

#[derive(Debug)]
pub enum Fault {
    Stopped,
    Disk(io::Error),
    /// The servers: a refusal's number, or None when they could not be reached.
    Net(Option<u16>),
    /// The list does not fit together, or is locked.
    List,
    Locked,
}

impl From<io::Error> for Fault {
    fn from(e: io::Error) -> Self { Fault::Disk(e) }
}

pub fn growing(path: &Path) -> PathBuf {
    let mut s = path.as_os_str().to_os_string();
    s.push(GROWING);
    s.into()
}

/// One piece of a file: a range of a chunk, or the place in the present file it is copied from.
struct Step { chunk: u32, from: u64, len: usize, here: Option<u64> }
/// `begun`: how far the file has grown already, up to step `first`; `sum` is over that much.
struct Out { target: usize, steps: Range<usize>, first: usize, begun: u64, sum: Sha1 }
struct Open { new: File, here: Option<File>, sum: Sha1 }

struct Writer<'a> {
    m: &'a Manifest,
    targets: &'a [Target],
    outs: Vec<Out>,
    steps: Vec<Step>,
    /// The steps that still want a chunk from the net, in order.
    wants: HashMap<u32, VecDeque<usize>>,
    waiting: HashMap<u32, Vec<u8>>,
    /// Chunks waiting in files below `aside`.
    set_aside: HashSet<u32>,
    aside: &'a Path,
    out: usize,
    step: usize,
    open: Option<Open>,
    wrong: Vec<usize>,
    fault: Option<Fault>,
    stop: &'a AtomicBool,
    written: &'a (dyn Fn(i64) + Sync),
}

impl Writer<'_> {
    fn aside(&self, chunk: u32) -> PathBuf { self.aside.join(self.m.unique_chunks[chunk as usize].guid_str()) }

    fn begin(&mut self) -> io::Result<()> {
        let o = &self.outs[self.out];
        let path = &self.targets[o.target].path;
        let new = growing(path);
        if let Some(d) = path.parent() { fs::create_dir_all(d)?; }
        let sum = o.sum.clone();
        let file = if o.begun > 0 {
            let mut f = OpenOptions::new().write(true).open(&new)?;
            f.set_len(o.begun)?;
            f.seek(SeekFrom::End(0))?;
            (self.written)(o.begun as i64);
            f
        } else {
            match fs::remove_file(&new) { Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e), _ => {} }
            OpenOptions::new().write(true).create_new(true).open(&new)?
        };
        let here = if self.steps[o.steps.clone()].iter().any(|s| s.here.is_some()) { File::open(path).ok() } else { None };
        self.step = o.first;
        self.open = Some(Open { new: file, here, sum });
        Ok(())
    }

    fn finish(&mut self) -> io::Result<()> {
        let Some(open) = self.open.take() else { return Ok(()) };
        drop(open.new);
        let target = &self.targets[self.outs[self.out].target];
        let info = &self.m.files[target.file];
        let sum: [u8; 20] = open.sum.finalize().into();
        if info.sha1.is_some_and(|w| w != [0; 20] && w != sum) {
            fs::remove_file(growing(&target.path))?;
            (self.written)(-(info.file_size() as i64));
            self.wrong.push(self.outs[self.out].target);
        } else {
            fs::rename(growing(&target.path), &target.path)?;
        }
        self.out += 1;
        Ok(())
    }

    /// Writes as far as the chunks at hand reach.
    fn go(&mut self) -> io::Result<()> {
        while self.out < self.outs.len() && !self.stop.load(Ordering::Relaxed) {
            if self.open.is_none() { self.begin()?; }
            if self.step == self.outs[self.out].steps.end { self.finish()?; continue; }
            let s = &self.steps[self.step];
            let (chunk, from, len) = (s.chunk, s.from as usize, s.len);
            let copied;
            let bytes: &[u8] = if let Some(at) = s.here {
                let mut b = vec![0; len];
                // Gone in the meantime: the SHA-1 will tell, and the file is loaded anew.
                if let Some(f) = self.open.as_mut().and_then(|o| o.here.as_mut()) { f.seek(SeekFrom::Start(at))?; let _ = f.read_exact(&mut b); }
                copied = b;
                &copied
            } else {
                if !self.waiting.contains_key(&chunk) {
                    if !self.set_aside.contains(&chunk) { return Ok(()); }
                    let b = fs::read(self.aside(chunk))?;
                    self.waiting.insert(chunk, b);
                }
                self.waiting[&chunk].get(from..from + len).ok_or_else(|| io::Error::from(io::ErrorKind::InvalidData))?
            };
            let Some(open) = self.open.as_mut() else { return Ok(()) };
            open.new.write_all(bytes)?;
            open.sum.update(bytes);
            if self.steps[self.step].here.is_none() {
                let more = self.wants.get_mut(&chunk).is_some_and(|w| { w.pop_front(); !w.is_empty() });
                if !more {
                    self.wants.remove(&chunk);
                    self.waiting.remove(&chunk);
                    if self.set_aside.remove(&chunk) { let _ = fs::remove_file(self.aside(chunk)); }
                }
            }
            self.step += 1;
            (self.written)(len as i64);
        }
        Ok(())
    }

    fn take(&mut self, chunk: u32, data: Vec<u8>) -> io::Result<()> {
        if self.wants.contains_key(&chunk) { self.waiting.insert(chunk, data); }
        self.go()?;
        // Too many wait: the one needed last goes into a file.
        while self.waiting.len() > WAITING {
            let Some(&last) = self.waiting.keys().max_by_key(|c| self.wants.get(c).and_then(|w| w.front())) else { break };
            let data = self.waiting.remove(&last).unwrap_or_default();
            if self.set_aside.insert(last) {
                fs::create_dir_all(self.aside)?;
                let (path, next) = (self.aside(last), growing(&self.aside(last)));
                fs::write(&next, data)?;
                fs::rename(next, path)?;
            }
        }
        Ok(())
    }
}

/// Reads what has grown of a file and answers how many of its steps are right, their bytes and the
/// sum over them. A phone that died may have left nonsense at the end.
fn grown(m: &Manifest, path: &Path, steps: &[Step], stop: &AtomicBool) -> (usize, u64, Sha1) {
    let (mut good, mut bytes, mut sum, mut buf) = (0, 0, Sha1::new(), Vec::new());
    let file = fs::symlink_metadata(path).ok().filter(|d| d.is_file()).and_then(|_| File::open(path).ok());
    let Some(mut file) = file else { return (0, 0, sum) };
    for s in steps {
        buf.resize(s.len, 0);
        if stop.load(Ordering::Relaxed) || file.read_exact(&mut buf).is_err() { break; }
        let c = &m.unique_chunks[s.chunk as usize];
        if s.from == 0 && s.len == c.window_size as usize && c.verifiable_sha1().is_some_and(|w| Sha1::digest(&buf).as_slice() != w) { break; }
        sum.update(&buf);
        good += 1;
        bytes += s.len as u64;
    }
    (good, bytes, sum)
}

struct Sink<'a> { writer: Mutex<Writer<'a>>, chunks: Vec<u32> }

impl FetchSink for Sink<'_> {
    fn process(&self, item: &FetchItem, body: Vec<u8>) -> Result<u64, SinkError> {
        let fatal = |s: &str| SinkError::Fatal(s.to_string());
        let chunk = *self.chunks.get(item.id as usize).ok_or_else(|| fatal("number"))?;
        let mut w = self.writer.lock().map_err(|_| fatal("writer"))?;
        let sha1 = w.m.unique_chunks[chunk as usize].verifiable_sha1().copied();
        drop(w);
        let data = super::chunk::open(&body, sha1.as_ref());
        w = self.writer.lock().map_err(|_| fatal("writer"))?;
        let done = match data {
            Err(e) if e == super::chunk::ENCRYPTED => Err(Fault::Locked),
            Err(e) => return Err(SinkError::Retry(e)),
            Ok(d) => w.take(chunk, d).map_err(|e| if e.kind() == io::ErrorKind::InvalidData { Fault::List } else { Fault::Disk(e) }),
        };
        done.map(|_| body.len() as u64).map_err(|f| { w.fault = Some(f); fatal("writer") })
    }
}

/// Brings `targets` onto the disk. `written` hears of every byte in place (and of those lost again).
/// Answers the targets whose contents came out wrong; they are not there.
pub fn run(m: &Manifest, hosts: &[String], targets: &[Target], aside: &Path, workers: usize, stop: &AtomicBool, written: &(dyn Fn(i64) + Sync)) -> Result<Vec<usize>, Fault> {
    let numbers: HashMap<[u32; 4], u32> = m.unique_chunks.iter().enumerate().map(|(i, c)| (c.guid, i as u32)).collect();
    let (mut steps, mut outs, mut wants, mut order) = (Vec::new(), Vec::new(), HashMap::<u32, VecDeque<usize>>::new(), Vec::new());
    for (i, t) in targets.iter().enumerate() {
        let begin = steps.len();
        for p in &m.files[t.file].parts {
            let chunk = *numbers.get(&p.guid).ok_or(Fault::List)?;
            let from = p.offset as u32 as u64;
            if from + p.size as u32 as u64 > 64 << 20 { return Err(Fault::List); }
            steps.push(Step { chunk, from, len: p.size as u32 as usize, here: t.have.get(&p.guid).map(|h| h + from) });
        }
        let (good, begun, sum) = if t.go_on { grown(m, &growing(&t.path), &steps[begin..], stop) } else { Default::default() };
        let first = begin + good;
        for (n, s) in steps.iter().enumerate().skip(first).filter(|(_, s)| s.here.is_none()) {
            let w = wants.entry(s.chunk).or_default();
            if w.is_empty() { order.push(s.chunk); }
            w.push_back(n);
        }
        outs.push(Out { target: i, steps: begin..steps.len(), first, begun, sum });
    }

    let mut w = Writer { m, targets, outs, steps, wants, waiting: HashMap::new(), set_aside: HashSet::new(), aside, out: 0, step: 0, open: None, wrong: Vec::new(), fault: None, stop, written };
    // What an earlier run set aside. It has to be a folder of ours, not a link to another.
    if fs::symlink_metadata(aside).is_ok_and(|d| !d.is_dir()) { fs::remove_file(aside)?; }
    let names: HashMap<String, u32> = if aside.is_dir() { w.wants.keys().map(|c| (m.unique_chunks[*c as usize].guid_str(), *c)).collect() } else { HashMap::new() };
    for e in fs::read_dir(aside).into_iter().flatten().flatten() {
        let name = e.file_name().to_string_lossy().into_owned();
        match names.get(&name) { Some(c) => { w.set_aside.insert(*c); } None => { let _ = fs::remove_file(e.path()); } }
    }
    let chunks: Vec<u32> = order.into_iter().filter(|c| !w.set_aside.contains(c)).collect();
    w.go().map_err(|e| if e.kind() == io::ErrorKind::InvalidData { Fault::List } else { Fault::Disk(e) })?;

    let mut answer = None;
    let mut sink = Sink { writer: Mutex::new(w), chunks };
    if !sink.chunks.is_empty() && !stop.load(Ordering::Relaxed) {
        let items = sink.chunks.iter().enumerate().map(|(id, c)| {
            let c = &m.unique_chunks[*c as usize];
            FetchItem { id: id as u64, urls: hosts.iter().map(|h| chunk_url(h, &m.chunk_dir, c)).collect(), reserve: c.file_size.max(0) as u64, range: None }
        }).collect();
        let cores = std::thread::available_parallelism().map_or(4, |n| n.get());
        let options = FetchOptions {
            max_workers: workers, per_host_cap: per_host_cap(workers, hosts.len()), timeout: Duration::from_secs(60),
            headers: vec![("User-Agent".into(), super::USER_AGENT.into())], process_workers: (cores / 2).clamp(2, 4), label: "epic".into(), ..Default::default()
        };
        answer = Some(run_fetch(items, hosts, &options, &sink, stop, &|_, _| {}, &|_| {}));
    }
    let w = sink.writer.get_mut().map_err(|_| Fault::List)?;
    if let Some(f) = w.fault.take() { return Err(f); }
    if stop.load(Ordering::Relaxed) { return Err(Fault::Stopped); }
    if let Some(e) = answer.and_then(|a| a.error) {
        let number = e.split_once("HTTP status (").and_then(|(_, r)| r.split(')').next()?.parse().ok());
        return Err(Fault::Net(number));
    }
    if w.out < w.outs.len() { return Err(Fault::List); }
    let _ = fs::remove_dir(aside);
    Ok(std::mem::take(&mut w.wrong))
}

#[cfg(test)]
mod tests {
    use super::super::chunk::test_support::{build_chunk_body, sha1_of};
    use super::super::manifest::{ChunkInfo, ChunkPart, FileInfo};
    use super::*;
    use std::sync::atomic::AtomicI64;

    /// The writer alone: chunks handed over in a bad order still give right files, each written once.
    #[test]
    fn early_chunks_wait_in_memory_and_in_files() {
        let dir = crate::shop::testing::folder("epic-writer");
        let data: Vec<Vec<u8>> = (0..200u32).map(|i| (0..500u32).map(|k| (i * 7 + k) as u8).collect()).collect();
        let guid = |i: usize| [i as u32 + 1, 0, 0, 0];
        // The first file holds all chunks in turn and the first once more at its end; the second pieces.
        let mut one = FileInfo { filename: "a/one".into(), ..Default::default() };
        let mut whole = Vec::new();
        for i in (0..200).chain([0]) { one.parts.push(ChunkPart { guid: guid(i), offset: 0, size: 500 }); whole.extend(&data[i]); }
        one.sha1 = Some(sha1_of(&whole));
        let mut two = FileInfo { filename: "two".into(), ..Default::default() };
        two.parts = vec![ChunkPart { guid: guid(199), offset: 100, size: 50 }, ChunkPart { guid: guid(3), offset: 0, size: 5 }];
        let mut half = data[199][100..150].to_vec();
        half.extend(&data[3][..5]);
        two.sha1 = Some(sha1_of(&half));
        let m = Manifest { files: vec![one, two], unique_chunks: (0..200).map(|i| ChunkInfo { guid: guid(i), hash: 0, sha1: Some(sha1_of(&data[i])), group_num: 0, window_size: 500, file_size: 1, secret: [0; 4] }).collect(), chunk_dir: "ChunksV4".into(), ..Default::default() };
        let targets: Vec<Target> = (0..2).map(|f| Target { file: f, path: dir.join(&m.files[f].filename), go_on: false, have: HashMap::new() }).collect();

        let (stop, sum) = (AtomicBool::new(false), AtomicI64::new(0));
        let written = |n: i64| { sum.fetch_add(n, Ordering::Relaxed); };
        let mut wants = HashMap::<u32, VecDeque<usize>>::new();
        let mut steps = Vec::new();
        let mut outs = Vec::new();
        for (t, f) in m.files.iter().enumerate() {
            let begin = steps.len();
            for p in &f.parts { wants.entry(p.guid[0] - 1).or_default().push_back(steps.len()); steps.push(Step { chunk: p.guid[0] - 1, from: p.offset as u64, len: p.size as usize, here: None }); }
            outs.push(Out { target: t, steps: begin..steps.len(), first: begin, begun: 0, sum: Sha1::new() });
        }
        let aside = dir.join(".chunks");
        let w = Writer { m: &m, targets: &targets, outs, steps, wants, waiting: HashMap::new(), set_aside: HashSet::new(), aside: &aside, out: 0, step: 0, open: None, wrong: vec![], fault: None, stop: &stop, written: &written };
        let sink = Sink { writer: Mutex::new(w), chunks: (0..200).rev().collect() };
        let mut most = 0;
        for id in 0..200u64 {
            let c = 199 - id as usize;
            sink.process(&FetchItem { id, urls: vec![], reserve: 0, range: None }, build_chunk_body(&data[c], true, 0, None)).unwrap();
            most = most.max(fs::read_dir(&aside).map_or(0, |d| d.count()));
        }
        assert!(most > 100, "some had to wait in files: {most}");
        let w = sink.writer.into_inner().unwrap();
        assert!(w.wrong.is_empty() && w.waiting.is_empty() && w.set_aside.is_empty() && w.out == 2);
        assert_eq!(fs::read(dir.join("a/one")).unwrap(), whole);
        assert_eq!(fs::read(dir.join("two")).unwrap(), half);
        assert_eq!(sum.load(Ordering::Relaxed) as usize, whole.len() + half.len());
        assert_eq!(fs::read_dir(&aside).unwrap().count(), 0);
    }
}
