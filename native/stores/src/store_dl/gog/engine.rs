//! The GOG gen2 fetch loop on top of the shared fetch core. One call = one Java pool run
//! (`runGen2` base loop, `doInstallDlc` loop, or one `assembleDependencyInstaller`).
//!
//! What this mirrors, and where (see `docs/RUST_GOG_PARITY.md`):
//! - resume/skip: [`look`] checks a file chunk by chunk (most files carry only the MD5 of their
//!   chunks). Good chunks of a stopped download or of the file's old version are kept; only the
//!   others are loaded;
//! - per chunk: compressed size → compressed MD5 → inflate (stored fallback) → decompressed size →
//!   decompressed MD5 (`fetchChunkVerified`); a mismatch is a retryable failure (Java: hard fail
//!   ≤3 with backoff; the core: ≤5 attempts with backoff);
//! - per file: write into `<file>.dgpart` (positioned, so chunks may land out of order), then
//!   whole-file size + MD5, delete any existing final, rename (`assembleDepotFile`);
//! - failure of any file aborts the run (`anyFailed`), cancel aborts the run; the unfinished
//!   `.dgpart` stay for the next run.

use std::collections::HashSet;
use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::os::unix::fs::FileExt;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use crate::fetch_core::{run_fetch, FetchItem, FetchOptions, FetchSink, SinkError};

use super::plan::{build_cdn_path, build_chunk_url, host_key, PlannedFile};
use super::{inflate_zlib, md5_hex, md5_hex_file};

/// Per-request timeout on chunk fetches (Java: `TIMEOUT = 30_000` connect + read).
pub const CHUNK_TIMEOUT: Duration = Duration::from_secs(30);
/// Java sends this on every content-system / CDN request (`fetchBytesEx`).
pub const USER_AGENT: &str = "GOG Galaxy";
pub use crate::store_dl::PART as TMP_SUFFIX;
/// Floor for the per-host cap (the core's default); a single-host store gets the whole ceiling.
pub const PER_HOST_CAP_FLOOR: usize = 6;

/// `max(6, ceil(max_workers / distinct_hosts))` — GOG's one CDN host gets the whole ceiling.
pub fn per_host_cap_for(max_workers: usize, distinct_hosts: usize) -> usize {
    let hosts = distinct_hosts.max(1);
    let workers = max_workers.max(1);
    PER_HOST_CAP_FLOOR.max(workers.div_ceil(hosts))
}

/// Inputs — exactly what the Java manager has in hand after manifest + secure-link resolution.
#[derive(Clone, Debug, Default)]
pub struct GogRequest {
    pub files: Vec<PlannedFile>,
    /// Where the chunks are: a secure link of the product (its query is kept), or the open store of the dependencies.
    pub cdn_base: String,
    pub install_dir: String,
    /// Files already completed by an earlier run of this same download (secure-link refresh
    /// re-run): counted as done WITHOUT re-hashing and WITHOUT a progress event.
    pub skip_paths: Vec<String>,
    pub ca_bundle_path: String,
    /// Java pool size: `resolveDownloadThreads` (base), 8 (DLC), 1 (dependency).
    pub max_workers: usize,
    /// Inflate/hash/write threads; Java did that on the same pool threads, so pass the same count.
    pub process_workers: usize,
    /// Log prefix, e.g. `gog base=1207658930`.
    pub label: String,
}

/// Callbacks out of the engine (JNI listener or a test recorder). Must be callable from the
/// process-pool threads.
pub trait GogEvents: Sync {
    /// One file reached its final state. `verified` = resume-skip (no bytes credited); otherwise a
    /// freshly assembled + verified file (`file_bytes` credited). `files_done` counts both.
    #[allow(clippy::too_many_arguments)]
    fn on_file_done(
        &self,
        rel_path: &str,
        file_bytes: u64,
        verified: bool,
        files_done: u32,
        files_total: u32,
        bytes_done: u64,
        bytes_total: u64,
    );
    /// Whole-download byte progress, at most once per [`BYTES_EVENT_INTERVAL_MS`] (plus once when
    /// the plan is known). `done` = decompressed bytes of files already complete before the fetch
    /// (verified / skip-listed) + verified chunks written so far; `total` = every planned file;
    /// `fetched` = bytes this run pulled over the network (for the speed).
    fn on_bytes(&self, done: u64, total: u64, fetched: u64) {
        let _ = (done, total, fetched);
    }
    fn on_log(&self, line: &str);
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct GogRunResult {
    pub success: bool,
    pub cancelled: bool,
    /// The run died on an HTTP code Java treats as an expired secure link (401/403/404/500) —
    /// the Java caller refreshes the link (cap 5) and re-runs with `skip_paths` filled in.
    pub link_expiry: bool,
    pub error: String,
    /// Decompressed bytes of files assembled by THIS run (Java `totalBytes`).
    pub bytes_written: u64,
    /// Files done = verified-skipped + assembled (Java `doneCount`), excluding `skip_paths`.
    pub files_done: u32,
    pub files_verified: u32,
    pub files_total: u32,
}

/// What is on disk of a file already.
#[derive(Debug, PartialEq)]
pub enum Found {
    Whole,
    /// Which chunks are good in the `.dgpart`.
    Chunks(Vec<bool>),
    Nothing,
}

/// Checks a file by its chunks. When the finished file is not the wanted one, its good chunks move
/// into the `.dgpart` beside it, together with those a stopped run left there.
pub fn look(out: &Path, part: &Path, want: &PlannedFile, cancel: &AtomicBool) -> Found {
    let regular = |p: &Path| fs::symlink_metadata(p).ok().filter(|m| m.is_file()).map(|m| m.len());
    let (have, begun) = (regular(out), regular(part));
    if have.is_none() && begun.is_none() {
        return Found::Nothing;
    }
    let right_size = have == Some(want.total_size) && want.total_size > 0;
    let known = want.chunks.iter().all(|c| !c.md5.is_empty() && c.size > 0 && c.size <= 256 << 20);
    if !known {
        let good = right_size && (want.md5.is_empty() || md5_hex_file(out).is_some_and(|m| m.eq_ignore_ascii_case(&want.md5)));
        return if good { Found::Whole } else { Found::Nothing };
    }
    let old = have.and_then(|_| File::open(out).ok());
    let read = |f: &File, at: u64, size: u64| {
        let mut b = vec![0u8; size as usize];
        f.read_exact_at(&mut b, at).ok().map(|_| b)
    };
    let good = |b: &Vec<u8>, i: usize| md5_hex(b).eq_ignore_ascii_case(&want.chunks[i].md5);
    // First only the finished file: usually all of it is right.
    let mut chunks = vec![false; want.chunks.len()];
    if let Some(old) = &old {
        for (i, c) in want.chunks.iter().enumerate() {
            if cancel.load(Ordering::Relaxed) {
                return Found::Nothing;
            }
            chunks[i] = c.offset + c.size <= have.unwrap_or(0) && read(old, c.offset, c.size).is_some_and(|b| good(&b, i));
        }
        if right_size && chunks.iter().all(|&g| g) {
            return Found::Whole;
        }
    }
    if begun.is_none() && !chunks.contains(&true) {
        return Found::Nothing;
    }
    let Ok(new) = OpenOptions::new().read(true).write(true).create(true).truncate(false).open(part) else {
        return Found::Nothing;
    };
    for (i, c) in want.chunks.iter().enumerate() {
        if cancel.load(Ordering::Relaxed) {
            break;
        }
        if read(&new, c.offset, c.size).is_some_and(|b| good(&b, i)) {
            chunks[i] = true;
        } else if chunks[i] {
            chunks[i] = old.as_ref().and_then(|f| read(f, c.offset, c.size)).is_some_and(|b| new.write_all_at(&b, c.offset).is_ok());
        }
    }
    let _ = new.set_len(want.total_size);
    // The last step (check, rename) hangs on a chunk that arrives.
    if chunks.iter().all(|&g| g) {
        chunks[0] = false;
    }
    if chunks.contains(&true) { Found::Chunks(chunks) } else { Found::Nothing }
}

/// Finds an HTTP status in a fetch-core error string (`non-200 HTTP status (403)`, `status 403`,
/// `HTTP 403`, `http=403`, `code=403`). The link-expiry set is Java's `fetchChunkVerified` list.
pub fn http_status_in(message: &str) -> Option<u16> {
    let lower = message.to_ascii_lowercase();
    for marker in ["status (", "status ", "http ", "http=", "code=", "code "] {
        let mut from = 0;
        while let Some(pos) = lower[from..].find(marker) {
            let start = from + pos + marker.len();
            let digits: String = lower[start..].chars().take_while(|c| c.is_ascii_digit()).collect();
            if digits.len() == 3 {
                if let Ok(code) = digits.parse::<u16>() {
                    if (100..600).contains(&code) {
                        return Some(code);
                    }
                }
            }
            from = start;
        }
    }
    None
}

/// Java: `code == 401 || code == 403 || code == 404 || code == 500` → refresh the secure link.
pub fn is_link_expiry_status(code: u16) -> bool {
    matches!(code, 401 | 403 | 404 | 500)
}

struct FileState {
    handle: Option<Arc<File>>,
    chunks_done: usize,
    /// The `.dgpart` holds good chunks already.
    begun: bool,
    finalized: bool,
    failed: bool,
    tmp_path: PathBuf,
    out_path: PathBuf,
}

/// Upper bound on how often [`GogEvents::on_bytes`] fires during a fetch.
pub const BYTES_EVENT_INTERVAL_MS: u64 = 500;

/// Lets one `on_bytes` through per [`BYTES_EVENT_INTERVAL_MS`]; called from the process-pool
/// threads, so the slot is claimed with a compare-exchange.
struct BytesGate {
    started: Instant,
    last_ms: AtomicU64,
}

impl BytesGate {
    fn new() -> Self {
        Self {
            started: Instant::now(),
            last_ms: AtomicU64::new(0),
        }
    }

    fn due(&self) -> bool {
        let now = self.started.elapsed().as_millis() as u64;
        let last = self.last_ms.load(Ordering::Relaxed);
        now >= last.saturating_add(BYTES_EVENT_INTERVAL_MS)
            && self
                .last_ms
                .compare_exchange(last, now, Ordering::Relaxed, Ordering::Relaxed)
                .is_ok()
    }
}

struct SpeedSampler {
    started: Instant,
    bucket_secs: u64,
    bucket_bytes: u64,
    peak_bps: f64,
    wire_bytes: u64,
}

impl SpeedSampler {
    fn new() -> Self {
        Self {
            started: Instant::now(),
            bucket_secs: 0,
            bucket_bytes: 0,
            peak_bps: 0.0,
            wire_bytes: 0,
        }
    }

    fn record(&mut self, wire_len: u64) {
        self.wire_bytes = self.wire_bytes.saturating_add(wire_len);
        let now_secs = self.started.elapsed().as_secs();
        if now_secs != self.bucket_secs {
            let bps = self.bucket_bytes as f64;
            if bps > self.peak_bps {
                self.peak_bps = bps;
            }
            self.bucket_secs = now_secs;
            self.bucket_bytes = 0;
        }
        self.bucket_bytes = self.bucket_bytes.saturating_add(wire_len);
    }

    fn finish(&mut self) -> (u64, f64, f64, f64) {
        let bps = self.bucket_bytes as f64;
        if bps > self.peak_bps {
            self.peak_bps = bps;
        }
        let elapsed = self.started.elapsed().as_secs_f64().max(0.001);
        let avg_mbps = self.wire_bytes as f64 * 8.0 / 1_000_000.0 / elapsed;
        let peak_mbps = self.peak_bps * 8.0 / 1_000_000.0;
        (self.wire_bytes, elapsed, avg_mbps, peak_mbps)
    }
}

/// Positioned writer for ONE chunk's decompressed byte range inside the file's `.dgpart`: hashes
/// everything it is given (the decompressed MD5) and counts it, but only writes bytes inside the
/// chunk's expected range when the size is known — an inflate overshoot then fails the size
/// check instead of clobbering the neighbouring chunk. An I/O error is remembered so the sink can
/// tell "disk failed" (fatal) from "stream failed" (retry).
struct RangeWriter {
    file: Arc<File>,
    base: u64,
    expected: u64,
    written: u64,
    md5: crate::md5_small::Md5,
    io_error: Option<String>,
}

impl RangeWriter {
    fn new(file: Arc<File>, base: u64, expected: u64) -> Self {
        Self {
            file,
            base,
            expected,
            written: 0,
            md5: crate::md5_small::Md5::new(),
            io_error: None,
        }
    }
}

impl Write for RangeWriter {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        self.md5.update(buf);
        let start = self.written;
        let end = start.saturating_add(buf.len() as u64);
        let cap = if self.expected > 0 { self.expected } else { u64::MAX };
        if start < cap {
            let n = (end.min(cap) - start) as usize;
            if let Err(err) = self.file.write_all_at(&buf[..n], self.base.saturating_add(start)) {
                self.io_error = Some(err.to_string());
                return Err(err);
            }
        }
        self.written = end;
        Ok(buf.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

enum ChunkMode {
    Zlib(flate2::write::ZlibDecoder<RangeWriter>),
    Stored(RangeWriter),
}

/// Per-item streaming state for one attempt (reset whenever a piece arrives at `offset == 0`).
struct ChunkStream {
    comp_md5: crate::md5_small::Md5,
    comp_len: u64,
    /// Decided on the first non-empty piece (`0x78` → zlib, else stored — Java's `inflateZlib`).
    mode: Option<ChunkMode>,
    /// The writer until the mode is decided (an empty body never decides).
    writer: Option<RangeWriter>,
}

impl ChunkStream {
    fn new(file: Arc<File>, base: u64, expected: u64) -> Self {
        Self {
            comp_md5: crate::md5_small::Md5::new(),
            comp_len: 0,
            mode: None,
            writer: Some(RangeWriter::new(file, base, expected)),
        }
    }
}

/// The `FetchSink`. Stream mode (what `run_gen2` uses): pieces of a chunk are inflated as they
/// arrive straight into the chunk's byte range of the file, the compressed MD5 and the
/// decompressed size/MD5 accumulate on the fly, and `on_finish` runs the checks in Java's order
/// (compressed size → compressed MD5 → inflate → size → MD5). Body mode (`process`) is the same
/// pipeline on a whole buffer and stays available for tests / a body-mode fallback.
struct GogSink<'a> {
    files: &'a [PlannedFile],
    /// item id → (file index, chunk index)
    table: Vec<(usize, usize)>,
    states: Vec<Mutex<FileState>>,
    /// item id → in-flight stream attempt (stream mode only)
    streams: Vec<Mutex<Option<ChunkStream>>>,
    files_total: u32,
    bytes_total: u64,
    files_done: &'a AtomicU32,
    bytes_done: &'a AtomicU64,
    /// Decompressed bytes of every verified chunk this run wrote (byte progress inside big files).
    chunk_bytes: AtomicU64,
    events: &'a dyn GogEvents,
    speed: Mutex<SpeedSampler>,
}

impl<'a> GogSink<'a> {
    fn log(&self, line: &str) {
        self.events.on_log(line);
    }

    /// `assembleDepotFile` head: `parent.mkdirs(); tmpFile.delete(); new FileOutputStream(tmp)` —
    /// once per file, on its first chunk. Returns a shared handle for positioned writes.
    fn file_handle(&self, file_idx: usize) -> Result<Arc<File>, SinkError> {
        let file = &self.files[file_idx];
        let mut st = self
            .states
            .get(file_idx)
            .and_then(|m| m.lock().ok())
            .ok_or_else(|| SinkError::Fatal("file state poisoned".to_string()))?;
        if st.failed || st.finalized {
            return Err(SinkError::Fatal(format!(
                "chunk for a closed file: {}",
                file.relative_path
            )));
        }
        if let Some(h) = st.handle.as_ref() {
            return Ok(Arc::clone(h));
        }
        if let Some(parent) = st.tmp_path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if !st.begun {
            let _ = fs::remove_file(&st.tmp_path);
        }
        let opened = OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(!st.begun)
            .open(&st.tmp_path);
        match opened {
            Ok(h) => {
                let h = Arc::new(h);
                st.handle = Some(Arc::clone(&h));
                Ok(h)
            }
            Err(err) => {
                st.failed = true;
                let msg = format!("open tmp failed file={} err={err}", file.relative_path);
                self.log(&msg);
                Err(SinkError::Fatal(msg))
            }
        }
    }

    /// One verified chunk landed: count it; on the file's last chunk run the whole-file verify +
    /// rename and fire the per-file progress event (Java: doneCount++, totalBytes += df.totalSize,
    /// "Downloading: <name>  <speed>").
    fn chunk_done(&self, file_idx: usize, chunk_idx: usize) -> Result<(), SinkError> {
        let file = &self.files[file_idx];
        let mut st = self
            .states
            .get(file_idx)
            .and_then(|m| m.lock().ok())
            .ok_or_else(|| SinkError::Fatal("file state poisoned".to_string()))?;
        if st.failed || st.finalized {
            return Err(SinkError::Fatal(format!(
                "chunk for a closed file: {}",
                file.relative_path
            )));
        }
        st.chunks_done += 1;
        if let Some(chunk) = file.chunks.get(chunk_idx) {
            self.chunk_bytes.fetch_add(chunk.size, Ordering::Relaxed);
        }
        if st.chunks_done < file.chunks.len() {
            return Ok(());
        }
        if let Err(err) = self.finalize_file(file_idx, &mut st) {
            st.failed = true;
            return Err(SinkError::Fatal(err));
        }
        drop(st);
        let done = self.files_done.fetch_add(1, Ordering::Relaxed) + 1;
        let bytes = self
            .bytes_done
            .fetch_add(file.total_size, Ordering::Relaxed)
            + file.total_size;
        self.events.on_file_done(
            &file.relative_path,
            file.total_size,
            false,
            done,
            self.files_total,
            bytes,
            self.bytes_total,
        );
        Ok(())
    }

    /// `assembleDepotFile` tail: whole-file size + MD5 on the tmp, delete existing final, rename.
    fn finalize_file(&self, file_idx: usize, st: &mut FileState) -> Result<(), String> {
        let file = &self.files[file_idx];
        if let Some(handle) = st.handle.take() {
            drop(handle);
        }
        let actual = fs::metadata(&st.tmp_path).map(|m| m.len()).unwrap_or(0);
        if file.total_size > 0 && actual != file.total_size {
            self.log(&format!(
                "FILE size mismatch file={} exp={} got={}",
                file.relative_path, file.total_size, actual
            ));
            let _ = fs::remove_file(&st.tmp_path);
            return Err(format!("file size mismatch: {}", file.relative_path));
        }
        if !file.md5.is_empty() {
            let ok = match md5_hex_file(&st.tmp_path) {
                Some(h) => h.eq_ignore_ascii_case(&file.md5),
                None => false,
            };
            if !ok {
                self.log(&format!("FILE md5 mismatch file={}", file.relative_path));
                let _ = fs::remove_file(&st.tmp_path);
                return Err(format!("file md5 mismatch: {}", file.relative_path));
            }
        }
        if st.out_path.exists() {
            let _ = fs::remove_file(&st.out_path);
        }
        if let Err(err) = fs::rename(&st.tmp_path, &st.out_path) {
            self.log(&format!("FILE rename failed file={} err={err}", file.relative_path));
            let _ = fs::remove_file(&st.tmp_path);
            return Err(format!("file rename failed: {}", file.relative_path));
        }
        st.finalized = true;
        Ok(())
    }

    fn unfinalized_pending(&self) -> usize {
        self.states
            .iter()
            .filter(|st| st.lock().map(|s| !s.finalized).unwrap_or(true))
            .count()
    }
}

impl<'a> FetchSink for GogSink<'a> {
    /// Body mode: `fetchChunkVerified` on a whole buffer, then a positioned write of the inflated
    /// bytes (used by tests and available as a non-stream fallback).
    fn process(&self, item: &FetchItem, body: Vec<u8>) -> Result<u64, SinkError> {
        let Some(&(file_idx, chunk_idx)) = self.table.get(item.id as usize) else {
            return Err(SinkError::Fatal(format!("unknown item id {}", item.id)));
        };
        let file = &self.files[file_idx];
        let chunk = &file.chunks[chunk_idx];
        if let Ok(mut speed) = self.speed.lock() {
            speed.record(body.len() as u64);
        }

        // fetchChunkVerified, in order: compressed size → compressed MD5 → inflate → size → MD5.
        if chunk.compressed_size > 0 && body.len() as u64 != chunk.compressed_size {
            let msg = format!(
                "chunk compressed-size mismatch chunk={} exp={} got={}",
                chunk.hash,
                chunk.compressed_size,
                body.len()
            );
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        if !chunk.compressed_md5.is_empty()
            && !md5_hex(&body).eq_ignore_ascii_case(&chunk.compressed_md5)
        {
            let msg = format!("chunk compressed-md5 mismatch chunk={}", chunk.hash);
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        let inflated = match inflate_zlib(&body) {
            Some(out) => out,
            None => body, // stored (non-zlib) chunk
        };
        if chunk.size > 0 && inflated.len() as u64 != chunk.size {
            let msg = format!(
                "chunk decompressed-size mismatch chunk={} exp={} got={}",
                chunk.hash,
                chunk.size,
                inflated.len()
            );
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        if !chunk.md5.is_empty() && !md5_hex(&inflated).eq_ignore_ascii_case(&chunk.md5) {
            let msg = format!("chunk decompressed-md5 mismatch chunk={}", chunk.hash);
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }

        let handle = self.file_handle(file_idx)?;
        if let Err(err) = handle.write_all_at(&inflated, chunk.offset) {
            if let Some(mut st) = self.states.get(file_idx).and_then(|m| m.lock().ok()) {
                st.failed = true;
                let _ = st.handle.take();
                let _ = fs::remove_file(&st.tmp_path);
            }
            let msg = format!("write failed file={} err={err}", file.relative_path);
            self.log(&msg);
            return Err(SinkError::Fatal(msg));
        }
        drop(handle);
        let credited = inflated.len() as u64;
        self.chunk_done(file_idx, chunk_idx)?;
        Ok(credited)
    }

    /// Stream mode: hash the compressed piece, inflate it straight into the chunk's byte range
    /// (or pass it through for a stored chunk), hashing + counting the decompressed output.
    fn on_chunk(&self, item: &FetchItem, offset: u64, data: &[u8]) -> Result<(), SinkError> {
        let id = item.id as usize;
        let Some(&(file_idx, chunk_idx)) = self.table.get(id) else {
            return Err(SinkError::Fatal(format!("unknown item id {}", item.id)));
        };
        let file = &self.files[file_idx];
        let chunk = &file.chunks[chunk_idx];
        if let Ok(mut speed) = self.speed.lock() {
            speed.record(data.len() as u64);
        }
        let mut slot = self
            .streams
            .get(id)
            .and_then(|m| m.lock().ok())
            .ok_or_else(|| SinkError::Fatal("chunk stream poisoned".to_string()))?;
        if offset == 0 || slot.is_none() {
            // (Re)start of an attempt: fresh hashers + inflater; positioned writes re-cover the range.
            let handle = self.file_handle(file_idx)?;
            *slot = Some(ChunkStream::new(handle, chunk.offset, chunk.size));
        }
        let Some(stream) = slot.as_mut() else {
            return Err(SinkError::Fatal("chunk stream missing".to_string()));
        };
        stream.comp_md5.update(data);
        stream.comp_len = stream.comp_len.saturating_add(data.len() as u64);
        if data.is_empty() {
            return Ok(());
        }
        if stream.mode.is_none() {
            let writer = stream
                .writer
                .take()
                .ok_or_else(|| SinkError::Fatal("chunk writer missing".to_string()))?;
            stream.mode = Some(if data[0] == 0x78 {
                ChunkMode::Zlib(flate2::write::ZlibDecoder::new(writer))
            } else {
                ChunkMode::Stored(writer) // stored (non-zlib) chunk — Java's `inflated = raw`
            });
        }
        let result = match stream.mode.as_mut() {
            Some(ChunkMode::Zlib(dec)) => dec
                .write_all(data)
                .map_err(|err| (err.to_string(), dec.get_ref().io_error.clone())),
            Some(ChunkMode::Stored(w)) => w
                .write_all(data)
                .map_err(|err| (err.to_string(), w.io_error.clone())),
            None => Ok(()),
        };
        match result {
            Ok(()) => Ok(()),
            Err((_, Some(io))) => {
                // Disk, not stream: Java's `fos.write` exception → file fails → run aborts.
                if let Some(mut st) = self.states.get(file_idx).and_then(|m| m.lock().ok()) {
                    st.failed = true;
                    let _ = st.handle.take();
                    let _ = fs::remove_file(&st.tmp_path);
                }
                let msg = format!("write failed file={} err={io}", file.relative_path);
                self.log(&msg);
                Err(SinkError::Fatal(msg))
            }
            Err((err, None)) => {
                // Corrupt zlib body. Java: inflate → null → raw → decompressed-size mismatch → retry.
                let msg = format!("chunk inflate failed chunk={} err={err}", chunk.hash);
                self.log(&msg);
                *slot = None;
                Err(SinkError::Retry(msg))
            }
        }
    }

    /// Stream mode: the body ended — run Java's checks in order and count the chunk.
    fn on_finish(&self, item: &FetchItem, _total_len: u64) -> Result<u64, SinkError> {
        let id = item.id as usize;
        let Some(&(file_idx, chunk_idx)) = self.table.get(id) else {
            return Err(SinkError::Fatal(format!("unknown item id {}", item.id)));
        };
        let file = &self.files[file_idx];
        let chunk = &file.chunks[chunk_idx];
        let taken = self
            .streams
            .get(id)
            .and_then(|m| m.lock().ok())
            .ok_or_else(|| SinkError::Fatal("chunk stream poisoned".to_string()))?
            .take();
        let stream = match taken {
            Some(s) => s,
            // Empty body with no pieces: same checks on zero bytes.
            None => ChunkStream::new(self.file_handle(file_idx)?, chunk.offset, chunk.size),
        };

        if chunk.compressed_size > 0 && stream.comp_len != chunk.compressed_size {
            let msg = format!(
                "chunk compressed-size mismatch chunk={} exp={} got={}",
                chunk.hash, chunk.compressed_size, stream.comp_len
            );
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        if !chunk.compressed_md5.is_empty()
            && !super::to_hex(&stream.comp_md5.finalize()).eq_ignore_ascii_case(&chunk.compressed_md5)
        {
            let msg = format!("chunk compressed-md5 mismatch chunk={}", chunk.hash);
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        let writer = match stream.mode {
            Some(ChunkMode::Zlib(dec)) => match dec.finish() {
                Ok(w) => w,
                Err(err) => {
                    let msg = format!("chunk inflate failed chunk={} err={err}", chunk.hash);
                    self.log(&msg);
                    return Err(SinkError::Retry(msg));
                }
            },
            Some(ChunkMode::Stored(w)) => w,
            None => match stream.writer {
                Some(w) => w,
                None => return Err(SinkError::Fatal("chunk writer missing".to_string())),
            },
        };
        if let Some(io) = writer.io_error {
            if let Some(mut st) = self.states.get(file_idx).and_then(|m| m.lock().ok()) {
                st.failed = true;
                let _ = st.handle.take();
                let _ = fs::remove_file(&st.tmp_path);
            }
            let msg = format!("write failed file={} err={io}", file.relative_path);
            self.log(&msg);
            return Err(SinkError::Fatal(msg));
        }
        if chunk.size > 0 && writer.written != chunk.size {
            let msg = format!(
                "chunk decompressed-size mismatch chunk={} exp={} got={}",
                chunk.hash, chunk.size, writer.written
            );
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        if !chunk.md5.is_empty()
            && !super::to_hex(&writer.md5.finalize()).eq_ignore_ascii_case(&chunk.md5)
        {
            let msg = format!("chunk decompressed-md5 mismatch chunk={}", chunk.hash);
            self.log(&msg);
            return Err(SinkError::Retry(msg));
        }
        drop(writer.file);
        self.chunk_done(file_idx, chunk_idx)?;
        Ok(0)
    }
}

/// Runs one download loop. Blocking; returns when every pending file is finalized, on the first
/// fatal file failure, or on cancel. Safe to call again with `skip_paths` extended by the files
/// this run reported done (that is how the Java side re-runs after a secure-link refresh).
pub fn run(req: &GogRequest, cancel: &AtomicBool, events: &dyn GogEvents) -> GogRunResult {
    let files = &req.files;
    let files_total = files.len() as u32;
    let install_dir = PathBuf::from(&req.install_dir);
    let skip: HashSet<&str> = req.skip_paths.iter().map(String::as_str).collect();
    let planned_bytes: u64 = files.iter().map(|f| f.total_size).sum();
    let chunk_count: usize = files.iter().map(|f| f.chunks.len()).sum();
    let max_workers = req.max_workers.max(1);
    let process_workers = req.process_workers.max(1);
    let host = host_key(&req.cdn_base);
    let per_host_cap = per_host_cap_for(max_workers, 1);

    events.on_log(&format!(
        "engine=rust kind=gen2 mode=stream label={} files={} chunks={} planned_bytes={} skip_paths={} workers={} per_host_cap={} process_workers={} host={}",
        req.label,
        files_total,
        chunk_count,
        planned_bytes,
        skip.len(),
        max_workers,
        per_host_cap,
        process_workers,
        host
    ));

    let files_done = AtomicU32::new(0);
    let bytes_done = AtomicU64::new(0);
    let files_verified = AtomicU32::new(0);

    if files.is_empty() {
        // Java: the caller already returned "no depot files collected" before the loop; reaching
        // here means the two parsers disagree — surface it loudly rather than pretend success.
        return GogRunResult {
            success: false,
            error: "no files in plan (manifest parse mismatch)".to_string(),
            files_total,
            ..Default::default()
        };
    }

    // Resume / repair pass — Java does this per task on the pool threads; here it runs up front
    // on `process_workers` threads so the fetch item list can exclude verified files.
    let pending: Vec<AtomicBool> = files.iter().map(|_| AtomicBool::new(false)).collect();
    let begun: Vec<Mutex<Vec<bool>>> = files.iter().map(|_| Mutex::new(Vec::new())).collect();
    let next = AtomicUsize::new(0);
    let verify_threads = process_workers.min(files.len().max(1));
    std::thread::scope(|scope| {
        for _ in 0..verify_threads {
            scope.spawn(|| loop {
                if cancel.load(Ordering::Relaxed) {
                    break;
                }
                let idx = next.fetch_add(1, Ordering::Relaxed);
                if idx >= files.len() {
                    break;
                }
                let file = &files[idx];
                if skip.contains(file.relative_path.as_str()) {
                    continue;
                }
                let out_path = install_dir.join(&file.relative_path);
                let part = PathBuf::from(format!("{}{}", out_path.display(), TMP_SUFFIX));
                let found = look(&out_path, &part, file, cancel);
                if let (Found::Chunks(good), Ok(mut b)) = (&found, begun[idx].lock()) {
                    b.clone_from(good);
                }
                if found == Found::Whole {
                    files_verified.fetch_add(1, Ordering::Relaxed);
                    let done = files_done.fetch_add(1, Ordering::Relaxed) + 1;
                    events.on_file_done(
                        &file.relative_path,
                        file.total_size,
                        true,
                        done,
                        files_total,
                        bytes_done.load(Ordering::Relaxed),
                        planned_bytes,
                    );
                } else {
                    pending[idx].store(true, Ordering::Relaxed);
                }
            });
        }
    });
    if cancel.load(Ordering::Relaxed) {
        return GogRunResult {
            cancelled: true,
            error: "cancelled".to_string(),
            files_done: files_done.load(Ordering::Relaxed),
            files_verified: files_verified.load(Ordering::Relaxed),
            files_total,
            ..Default::default()
        };
    }

    // Fetch items: one per chunk of every pending file, in plan order (chunks in manifest order).
    let mut table: Vec<(usize, usize)> = Vec::new();
    let mut items: Vec<FetchItem> = Vec::new();
    let mut states: Vec<Mutex<FileState>> = Vec::new();
    let mut pending_files = 0u32;
    let mut pending_bytes = 0u64;
    let mut kept_bytes = 0u64;
    for (file_idx, file) in files.iter().enumerate() {
        let out_path = install_dir.join(&file.relative_path);
        let tmp_path = PathBuf::from(format!("{}{}", out_path.display(), TMP_SUFFIX));
        let is_pending = pending[file_idx].load(Ordering::Relaxed);
        let good = begun[file_idx].lock().map(|g| g.clone()).unwrap_or_default();
        states.push(Mutex::new(FileState {
            handle: None,
            chunks_done: good.iter().filter(|&&g| g).count(),
            begun: !good.is_empty(),
            // Files not pending (verified or skip-listed) are already final for this run.
            finalized: !is_pending,
            failed: false,
            tmp_path,
            out_path,
        }));
        if !is_pending {
            continue;
        }
        pending_files += 1;
        pending_bytes = pending_bytes.saturating_add(file.total_size);
        for (chunk_idx, chunk) in file.chunks.iter().enumerate() {
            if good.get(chunk_idx) == Some(&true) {
                kept_bytes += chunk.size;
                continue;
            }
            let url = build_chunk_url(&req.cdn_base, &build_cdn_path(&chunk.hash));
            items.push(FetchItem {
                id: table.len() as u64,
                urls: vec![url],
                reserve: chunk.compressed_size,
                range: None,
            });
            table.push((file_idx, chunk_idx));
        }
    }
    events.on_log(&format!(
        "plan verified={} pending_files={} pending_chunks={} pending_bytes={}",
        files_verified.load(Ordering::Relaxed),
        pending_files,
        items.len(),
        pending_bytes
    ));
    let base_done = planned_bytes.saturating_sub(pending_bytes) + kept_bytes;
    events.on_bytes(base_done, planned_bytes, 0);

    if items.is_empty() {
        events.on_log("summary bytes=0 elapsed=0.000 avg_mbps=0.00 peak_mbps=0.00 (nothing to fetch)");
        return GogRunResult {
            success: true,
            bytes_written: 0,
            files_done: files_done.load(Ordering::Relaxed),
            files_verified: files_verified.load(Ordering::Relaxed),
            files_total,
            ..Default::default()
        };
    }

    let streams: Vec<Mutex<Option<ChunkStream>>> = (0..table.len()).map(|_| Mutex::new(None)).collect();
    let sink = GogSink {
        files,
        table,
        states,
        streams,
        files_total,
        bytes_total: planned_bytes,
        files_done: &files_done,
        bytes_done: &bytes_done,
        chunk_bytes: AtomicU64::new(0),
        events,
        speed: Mutex::new(SpeedSampler::new()),
    };
    let hosts = vec![host];
    let opts = FetchOptions {
        max_workers,
        // One CDN host gets the whole ceiling (Java has no per-host cap either).
        per_host_cap,
        timeout: CHUNK_TIMEOUT,
        headers: vec![("User-Agent".to_string(), USER_AGENT.to_string())],
        ca_bundle_path: req.ca_bundle_path.clone(),
        process_workers,
        label: req.label.clone(),
        // Stream mode: pieces inflate straight to disk; no whole-body byte budget (the 24 MiB
        // body budget + largest-first big chunks left 1-3 requests in flight at window 16).
        stream: true,
    };
    let log = |line: &str| events.on_log(line);
    let gate = BytesGate::new();
    let progress = |fetched: u64, _items_ok: u64| {
        if gate.due() {
            let done = base_done.saturating_add(sink.chunk_bytes.load(Ordering::Relaxed));
            events.on_bytes(done.min(planned_bytes), planned_bytes, fetched);
        }
    };
    let outcome = run_fetch(items, &hosts, &opts, &sink, cancel, &progress, &log);

    let cancelled = outcome.cancelled || cancel.load(Ordering::Relaxed);
    let mut error = outcome.error.clone().unwrap_or_default();
    let mut success = !cancelled && error.is_empty();
    if success && sink.unfinalized_pending() > 0 {
        success = false;
        error = format!(
            "engine finished with {} unfinalized file(s)",
            sink.unfinalized_pending()
        );
    }
    let link_expiry = !cancelled
        && !success
        && http_status_in(&error).map(is_link_expiry_status).unwrap_or(false);

    let (wire_bytes, elapsed, avg_mbps, peak_mbps) = sink
        .speed
        .lock()
        .map(|mut s| s.finish())
        .unwrap_or((0, 0.0, 0.0, 0.0));
    events.on_log(&format!(
        "summary bytes={} written={} elapsed={:.3} avg_mbps={:.2} peak_mbps={:.2} items_ok={} files_done={} verified={} success={} cancelled={} link_expiry={}{}",
        wire_bytes,
        bytes_done.load(Ordering::Relaxed),
        elapsed,
        avg_mbps,
        peak_mbps,
        outcome.items_ok,
        files_done.load(Ordering::Relaxed),
        files_verified.load(Ordering::Relaxed),
        success,
        cancelled,
        link_expiry,
        if error.is_empty() { String::new() } else { format!(" error={error}") }
    ));

    GogRunResult {
        success,
        cancelled,
        link_expiry,
        error: if cancelled && error.is_empty() { "cancelled".to_string() } else { error },
        bytes_written: bytes_done.load(Ordering::Relaxed),
        files_done: files_done.load(Ordering::Relaxed),
        files_verified: files_verified.load(Ordering::Relaxed),
        files_total,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use std::sync::Mutex as StdMutex;

    struct Recorder {
        events: StdMutex<Vec<String>>,
    }

    impl GogEvents for Recorder {
        fn on_file_done(
            &self,
            rel_path: &str,
            file_bytes: u64,
            verified: bool,
            files_done: u32,
            files_total: u32,
            bytes_done: u64,
            _bytes_total: u64,
        ) {
            self.events.lock().unwrap().push(format!(
                "done {rel_path} bytes={file_bytes} verified={verified} {files_done}/{files_total} total={bytes_done}"
            ));
        }
        fn on_log(&self, line: &str) {
            self.events.lock().unwrap().push(format!("log {line}"));
        }
    }

    fn plan(manifest: &str) -> Vec<PlannedFile> {
        let mut files = Vec::new();
        super::super::plan::parse_depot_manifest(&serde_json::from_str(manifest).unwrap(), &mut files, &mut Vec::new());
        files
    }

    fn temp_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "bl_gog_engine_{tag}_{}_{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn look_keeps_good_chunks_of_old_and_begun_files() {
        let dir = temp_dir("look");
        let (out, part) = (dir.join("f"), dir.join("f.dgpart"));
        let go = AtomicBool::new(false);
        let chunk = |b: &[u8], offset| super::super::plan::ChunkRef { hash: "x".into(), compressed_md5: String::new(), md5: md5_hex(b), compressed_size: 0, size: b.len() as u64, offset };
        let want = PlannedFile { relative_path: "f".into(), md5: String::new(), total_size: 9, chunks: vec![chunk(b"aaa", 0), chunk(b"bbb", 3), chunk(b"ccc", 6)], support: false };
        assert_eq!(look(&out, &part, &want, &go), Found::Nothing);
        fs::write(&out, b"aaabbbccc").unwrap();
        assert_eq!(look(&out, &part, &want, &go), Found::Whole);
        // Right size, wrong inside; the good chunk is taken over, and so is the one of a stopped run.
        fs::write(&out, b"aaaXXXXXX").unwrap();
        fs::write(&part, b"XXXXXXccc").unwrap();
        assert_eq!(look(&out, &part, &want, &go), Found::Chunks(vec![true, false, true]));
        assert_eq!(&fs::read(&part).unwrap()[..3], b"aaa");
        assert_eq!(fs::read(&out).unwrap(), b"aaaXXXXXX", "the old file stays until the new one is whole");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn http_status_detection() {
        assert_eq!(http_status_in("non-200 HTTP status (403)"), Some(403));
        assert_eq!(http_status_in("item 12 failed after 5 attempts: http get: status 500 x"), Some(500));
        assert_eq!(http_status_in("HTTP 404 not found"), Some(404));
        assert_eq!(http_status_in("chunk=abc403def timed out"), None, "hash digits are not a status");
        assert_eq!(http_status_in("timeout"), None);
        assert!(is_link_expiry_status(401));
        assert!(is_link_expiry_status(403));
        assert!(is_link_expiry_status(404));
        assert!(is_link_expiry_status(500));
        assert!(!is_link_expiry_status(429));
        assert!(!is_link_expiry_status(502));
    }

    #[test]
    fn bytes_gate_lets_one_event_through_per_interval() {
        let gate = BytesGate::new();
        assert!(!gate.due(), "nothing before the first interval");
        gate.last_ms.store(0, Ordering::Relaxed);
        std::thread::sleep(Duration::from_millis(BYTES_EVENT_INTERVAL_MS + 20));
        assert!(gate.due());
        assert!(!gate.due(), "second call in the same interval is held back");
    }

    #[test]
    fn speed_sampler_reports_totals() {
        let mut s = SpeedSampler::new();
        s.record(1_000_000);
        s.record(1_000_000);
        let (bytes, elapsed, avg, peak) = s.finish();
        assert_eq!(bytes, 2_000_000);
        assert!(elapsed > 0.0);
        assert!(avg > 0.0);
        assert!(peak >= 8.0, "2 MB across at most two buckets → ≥8 Mbps peak, got {peak}");
    }

    /// Whole-file finalize through the sink with a synthetic body (no network): verifies the
    /// chunk → positioned write → whole-file MD5 → rename path and the progress event shape.
    #[test]
    fn sink_assembles_verifies_and_renames() {
        use flate2::write::ZlibEncoder;
        use flate2::Compression;

        let dir = temp_dir("sink");
        let part_a = b"AAAAAAAAAA".to_vec();
        let part_b = b"bbbbb".to_vec();
        let whole = [part_a.clone(), part_b.clone()].concat();
        let z = |raw: &[u8]| {
            let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
            enc.write_all(raw).unwrap();
            enc.finish().unwrap()
        };
        let ca = z(&part_a);
        let cb = z(&part_b);
        let manifest = format!(
            r#"{{"depot":{{"items":[{{"path":"sub\\out.bin","md5":"{}","chunks":[
                {{"compressedMd5":"{}","md5":"{}","compressedSize":{},"size":{}}},
                {{"compressedMd5":"{}","md5":"{}","compressedSize":{},"size":{}}}]}}]}}}}"#,
            md5_hex(&whole),
            md5_hex(&ca), md5_hex(&part_a), ca.len(), part_a.len(),
            md5_hex(&cb), md5_hex(&part_b), cb.len(), part_b.len(),
        );
        let files = plan(&manifest);
        assert_eq!(files.len(), 1);
        let out_path = dir.join("sub/out.bin");
        let tmp_path = PathBuf::from(format!("{}{}", out_path.display(), TMP_SUFFIX));
        let files_done = AtomicU32::new(0);
        let bytes_done = AtomicU64::new(0);
        let rec = Recorder { events: StdMutex::new(Vec::new()) };
        let sink = GogSink {
            files: &files,
            table: vec![(0, 0), (0, 1)],
            states: vec![Mutex::new(FileState {
                handle: None,
                chunks_done: 0,
                begun: false,
                finalized: false,
                failed: false,
                tmp_path: tmp_path.clone(),
                out_path: out_path.clone(),
            })],
            streams: vec![Mutex::new(None), Mutex::new(None)],
            files_total: 1,
            bytes_total: whole.len() as u64,
            files_done: &files_done,
            bytes_done: &bytes_done,
            chunk_bytes: AtomicU64::new(0),
            events: &rec,
            speed: Mutex::new(SpeedSampler::new()),
        };
        let item = |id: u64| FetchItem { id, urls: vec!["x".into()], reserve: 0, range: None };

        // Second chunk first: positioned write must still produce the right bytes.
        assert_eq!(sink.process(&item(1), cb.clone()).unwrap(), part_b.len() as u64);
        assert!(tmp_path.exists() && !out_path.exists(), "still staging after 1 of 2 chunks");
        // Byte progress moves per verified chunk, before the file is complete.
        assert_eq!(sink.chunk_bytes.load(Ordering::Relaxed), part_b.len() as u64);
        // A corrupt body is a retryable failure, not fatal.
        match sink.process(&item(0), b"\x78garbage".to_vec()) {
            Err(SinkError::Retry(msg)) => assert!(msg.contains("mismatch"), "{msg}"),
            Err(SinkError::Fatal(msg)) => panic!("expected Retry, got Fatal({msg})"),
            Ok(_) => panic!("expected Retry, got Ok"),
        }
        assert_eq!(sink.chunk_bytes.load(Ordering::Relaxed), part_b.len() as u64, "failed chunk not counted");
        assert_eq!(sink.process(&item(0), ca.clone()).unwrap(), part_a.len() as u64);
        assert_eq!(sink.chunk_bytes.load(Ordering::Relaxed), whole.len() as u64);
        assert!(out_path.exists() && !tmp_path.exists(), "renamed after the last chunk");
        assert_eq!(fs::read(&out_path).unwrap(), whole);
        assert_eq!(files_done.load(Ordering::Relaxed), 1);
        assert_eq!(bytes_done.load(Ordering::Relaxed), whole.len() as u64);
        let events = rec.events.lock().unwrap();
        assert!(events.iter().any(|e| e == "done sub/out.bin bytes=15 verified=false 1/1 total=15"), "{events:?}");
        assert_eq!(sink.unfinalized_pending(), 0);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn sink_whole_file_md5_mismatch_is_fatal_and_deletes_tmp() {
        let dir = temp_dir("sinkbad");
        let raw = b"stored chunk (not zlib)".to_vec();
        let manifest = format!(
            r#"{{"depot":{{"items":[{{"path":"f.bin","md5":"00000000000000000000000000000000","chunks":[
                {{"compressedMd5":"{}","md5":"{}","compressedSize":{},"size":{}}}]}}]}}}}"#,
            md5_hex(&raw), md5_hex(&raw), raw.len(), raw.len(),
        );
        let files = plan(&manifest);
        let out_path = dir.join("f.bin");
        let tmp_path = PathBuf::from(format!("{}{}", out_path.display(), TMP_SUFFIX));
        let files_done = AtomicU32::new(0);
        let bytes_done = AtomicU64::new(0);
        let rec = Recorder { events: StdMutex::new(Vec::new()) };
        let sink = GogSink {
            files: &files,
            table: vec![(0, 0)],
            states: vec![Mutex::new(FileState {
                handle: None,
                chunks_done: 0,
                begun: false,
                finalized: false,
                failed: false,
                tmp_path: tmp_path.clone(),
                out_path: out_path.clone(),
            })],
            streams: vec![Mutex::new(None)],
            files_total: 1,
            bytes_total: raw.len() as u64,
            files_done: &files_done,
            bytes_done: &bytes_done,
            chunk_bytes: AtomicU64::new(0),
            events: &rec,
            speed: Mutex::new(SpeedSampler::new()),
        };
        let item = FetchItem { id: 0, urls: vec!["x".into()], reserve: 0, range: None };
        match sink.process(&item, raw) {
            Err(SinkError::Fatal(msg)) => assert!(msg.contains("md5 mismatch"), "{msg}"),
            Err(SinkError::Retry(msg)) => panic!("expected Fatal, got Retry({msg})"),
            Ok(_) => panic!("expected Fatal, got Ok"),
        }
        assert!(!tmp_path.exists() && !out_path.exists());
        assert_eq!(files_done.load(Ordering::Relaxed), 0);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn run_with_everything_verified_fetches_nothing() {
        let dir = temp_dir("runverified");
        let raw = b"already here".to_vec();
        fs::write(dir.join("a.bin"), &raw).unwrap();
        let manifest = format!(
            r#"{{"depot":{{"items":[
                {{"path":"a.bin","md5":"{}","chunks":[{{"compressedMd5":"{}","size":{}}}]}},
                {{"path":"skipped.bin","chunks":[{{"compressedMd5":"deadbeef","size":4}}]}}]}}}}"#,
            md5_hex(&raw), md5_hex(&raw), raw.len(),
        );
        let req = GogRequest {
            files: plan(&manifest),
            cdn_base: "https://example.invalid/store?tok=1".to_string(),
            install_dir: dir.to_string_lossy().into_owned(),
            skip_paths: vec!["skipped.bin".to_string()],
            max_workers: 4,
            process_workers: 2,
            label: "test".to_string(),
            ..Default::default()
        };
        let rec = Recorder { events: StdMutex::new(Vec::new()) };
        let cancel = AtomicBool::new(false);
        let res = run(&req, &cancel, &rec);
        assert!(res.success, "{res:?}");
        assert_eq!(res.files_done, 1, "skip-listed file is neither hashed nor reported");
        assert_eq!(res.files_verified, 1);
        assert_eq!(res.bytes_written, 0, "verified files credit no bytes (Java totalBytes)");
        let events = rec.events.lock().unwrap();
        assert!(events[0].starts_with("log engine=rust kind=gen2 mode=stream label=test files=2 chunks=2"), "{:?}", events[0]);
        assert!(events.iter().any(|e| e == "done a.bin bytes=12 verified=true 1/2 total=0"), "{events:?}");
        assert!(!events.iter().any(|e| e.contains("skipped.bin")), "{events:?}");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn per_host_cap_gives_single_host_the_whole_ceiling() {
        assert_eq!(per_host_cap_for(32, 1), 32);
        assert_eq!(per_host_cap_for(32, 3), 11);
        assert_eq!(per_host_cap_for(8, 1), 8);
        assert_eq!(per_host_cap_for(4, 1), 6, "floor is the core default");
        assert_eq!(per_host_cap_for(0, 0), 6);
    }

    /// Stream mode: zlib chunk split into pieces (with a poisoned first attempt restarting at
    /// offset 0), a stored chunk, corrupt data → Retry, then the whole-file finalize.
    #[test]
    fn stream_sink_inflates_pieces_verifies_and_finalizes() {
        use flate2::write::ZlibEncoder;
        use flate2::Compression;

        let dir = temp_dir("stream");
        let part_a = b"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA".repeat(50); // 2000 bytes, compresses well
        let part_b = b"\x01\x02stored bytes".to_vec(); // first byte != 0x78 → stored
        let whole = [part_a.clone(), part_b.clone()].concat();
        let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
        enc.write_all(&part_a).unwrap();
        let ca = enc.finish().unwrap();
        assert_eq!(ca[0], 0x78);
        let manifest = format!(
            r#"{{"depot":{{"items":[{{"path":"out.bin","md5":"{}","chunks":[
                {{"compressedMd5":"{}","md5":"{}","compressedSize":{},"size":{}}},
                {{"compressedMd5":"{}","md5":"{}","compressedSize":{},"size":{}}}]}}]}}}}"#,
            md5_hex(&whole),
            md5_hex(&ca), md5_hex(&part_a), ca.len(), part_a.len(),
            md5_hex(&part_b), md5_hex(&part_b), part_b.len(), part_b.len(),
        );
        let files = plan(&manifest);
        let out_path = dir.join("out.bin");
        let tmp_path = PathBuf::from(format!("{}{}", out_path.display(), TMP_SUFFIX));
        let files_done = AtomicU32::new(0);
        let bytes_done = AtomicU64::new(0);
        let rec = Recorder { events: StdMutex::new(Vec::new()) };
        let sink = GogSink {
            files: &files,
            table: vec![(0, 0), (0, 1)],
            states: vec![Mutex::new(FileState {
                handle: None,
                chunks_done: 0,
                begun: false,
                finalized: false,
                failed: false,
                tmp_path: tmp_path.clone(),
                out_path: out_path.clone(),
            })],
            streams: vec![Mutex::new(None), Mutex::new(None)],
            files_total: 1,
            bytes_total: whole.len() as u64,
            files_done: &files_done,
            bytes_done: &bytes_done,
            chunk_bytes: AtomicU64::new(0),
            events: &rec,
            speed: Mutex::new(SpeedSampler::new()),
        };
        let item = |id: u64| FetchItem { id, urls: vec!["x".into()], reserve: 0, range: None };

        // Attempt 1 of the zlib chunk: corrupt tail → Retry from on_chunk.
        let mut corrupt = ca.clone();
        for b in corrupt.iter_mut().skip(2) {
            *b = !*b;
        }
        let first_bad = sink.on_chunk(&item(0), 0, &corrupt);
        match first_bad {
            Err(SinkError::Retry(m)) => assert!(m.contains("inflate failed"), "{m}"),
            Err(SinkError::Fatal(m)) => panic!("expected Retry, got Fatal({m})"),
            Ok(()) => {
                // Some corruptions only surface at finish: that must also be a Retry.
                match sink.on_finish(&item(0), corrupt.len() as u64) {
                    Err(SinkError::Retry(_)) => {}
                    other => panic!("expected Retry at finish, got {}", match other {
                        Ok(_) => "Ok".to_string(),
                        Err(SinkError::Fatal(m)) => format!("Fatal({m})"),
                        Err(SinkError::Retry(m)) => format!("Retry({m})"),
                    }),
                }
            }
        }
        // Attempt 2: restart at offset 0 in three pieces.
        let cut1 = ca.len() / 3;
        let cut2 = 2 * ca.len() / 3;
        sink.on_chunk(&item(0), 0, &ca[..cut1]).unwrap();
        sink.on_chunk(&item(0), cut1 as u64, &ca[cut1..cut2]).unwrap();
        sink.on_chunk(&item(0), cut2 as u64, &ca[cut2..]).unwrap();
        assert_eq!(sink.on_finish(&item(0), ca.len() as u64).unwrap(), 0);
        assert!(tmp_path.exists() && !out_path.exists());
        // Stored chunk, one piece; wrong length first (→ Retry), then the real one.
        sink.on_chunk(&item(1), 0, &part_b[..3]).unwrap();
        match sink.on_finish(&item(1), 3) {
            Err(SinkError::Retry(m)) => assert!(m.contains("compressed-size mismatch"), "{m}"),
            _ => panic!("expected Retry on short stored chunk"),
        }
        sink.on_chunk(&item(1), 0, &part_b).unwrap();
        assert_eq!(sink.on_finish(&item(1), part_b.len() as u64).unwrap(), 0);
        assert!(out_path.exists() && !tmp_path.exists(), "renamed after the last chunk");
        assert_eq!(fs::read(&out_path).unwrap(), whole);
        assert_eq!(files_done.load(Ordering::Relaxed), 1);
        assert_eq!(bytes_done.load(Ordering::Relaxed), whole.len() as u64);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn run_cancelled_before_fetch_reports_cancelled() {
        let dir = temp_dir("runcancel");
        let manifest = r#"{"depot":{"items":[{"path":"a.bin","chunks":[{"compressedMd5":"ab","size":4}]}]}}"#;
        let req = GogRequest {
            files: plan(manifest),
            cdn_base: "https://example.invalid/store".to_string(),
            install_dir: dir.to_string_lossy().into_owned(),
            max_workers: 1,
            process_workers: 1,
            ..Default::default()
        };
        let rec = Recorder { events: StdMutex::new(Vec::new()) };
        let cancel = AtomicBool::new(true);
        let res = run(&req, &cancel, &rec);
        assert!(res.cancelled && !res.success);
        assert_eq!(res.error, "cancelled");
        let _ = fs::remove_dir_all(&dir);
    }
}
