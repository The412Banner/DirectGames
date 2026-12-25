//! The whole store against a made-up Steam: a server that speaks the real messages, and a small
//! web server for the files.

use super::info::tests::vdf;
use super::stats::tests::{answer, binary};
use super::*;
use crate::cmsg_protobuf_header::CMsgProtoBufHeader;
use crate::crypto::{aes256_cbc_encrypt, aes256_ecb_encrypt_block, crc32};
use crate::pb::cmsg_client_pics as pics;
use crate::proto_envelope::{decode_proto_envelope, encode_proto_envelope};
use crate::proto_wire::{Reader, WireType, Writer};
use crate::shop::testing::{folder, Box as Kept, Quiet};
use crate::shop::{call, Wrong};
use crate::transport::*;
use sha1::{Digest, Sha1};
use std::collections::{BTreeMap, HashMap};
use std::io::{Read, Write};
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{mpsc, Mutex};

const ME: u64 = 76561197960265728 + 42;
const PAL: u64 = 76561197960265728 + 77;
const KEY: [u8; 32] = [7; 32];

fn pb(f: impl FnOnce(&mut Writer)) -> Vec<u8> { let mut o = vec![]; f(&mut Writer::new(&mut o)); o }
/// Field number to its content, for looking at questions.
fn fields(b: &[u8]) -> HashMap<i32, Vec<u8>> {
    let mut r = Reader::new(b);
    let mut o = HashMap::new();
    while let Some(t) = r.next_tag() { let v = match t.wire_type { WireType::LengthDelimited => r.bytes().unwrap().to_vec(), WireType::Varint => r.varint().unwrap().to_le_bytes().to_vec(), WireType::Fixed64 => r.fixed64().unwrap().to_le_bytes().to_vec(), _ => r.fixed32().unwrap().to_le_bytes().to_vec() }; o.insert(t.field_number, v); }
    o
}
fn num(f: &HashMap<i32, Vec<u8>>, n: i32) -> u64 { f.get(&n).map_or(0, |b| { let mut x = [0; 8]; x[..b.len().min(8)].copy_from_slice(&b[..b.len().min(8)]); u64::from_le_bytes(x) }) }
fn word(f: &HashMap<i32, Vec<u8>>, n: i32) -> String { f.get(&n).map(|b| String::from_utf8_lossy(b).into()).unwrap_or_default() }

/// What the made-up Steam knows.
struct World {
    web: String,
    files: Mutex<HashMap<String, Vec<u8>>>,
    loads: AtomicU32,
    apps: Mutex<HashMap<u32, String>>,
    cloud: Mutex<BTreeMap<String, (Vec<u8>, u64)>>,
    batches: Mutex<Vec<String>>,
    stored: Mutex<Vec<(u32, u32)>>,
    code_given: Mutex<bool>,
    code_wrong: AtomicU32,
    polls: AtomicU32,
    begun: AtomicU32,
    logons: AtomicU32,
    refuse: AtomicU32,
    status: Mutex<Vec<u64>>,
    key: rsa::RsaPrivateKey,
    push: Mutex<Option<mpsc::Sender<Cmd>>>,
}

type Reply = (EMsg, i32, Vec<u8>);

impl World {
    fn new() -> Arc<World> {
        let l = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let w = Arc::new(World { web: l.local_addr().unwrap().to_string(), files: Default::default(), loads: Default::default(), apps: Default::default(), cloud: Default::default(), batches: Default::default(), stored: Default::default(), code_given: Default::default(), code_wrong: Default::default(), polls: Default::default(), begun: Default::default(), logons: Default::default(), refuse: Default::default(), status: Default::default(), key: rsa::RsaPrivateKey::new(&mut rand::thread_rng(), 1024).unwrap(), push: Default::default() });
        let me = w.clone();
        std::thread::spawn(move || for c in l.incoming().flatten() { let me = me.clone(); std::thread::spawn(move || me.serve(c)); });
        w
    }

    fn serve(&self, mut c: std::net::TcpStream) -> Option<()> {
        let mut b = vec![];
        loop {
            let end = loop { if let Some(i) = b.windows(4).position(|w| w == b"\r\n\r\n") { break i + 4; } let mut x = [0; 4096]; let n = c.read(&mut x).ok().filter(|n| *n > 0)?; b.extend(&x[..n]); };
            let head = String::from_utf8_lossy(&b[..end]).to_string();
            let long: usize = head.lines().find_map(|l| l.to_lowercase().strip_prefix("content-length:").map(|n| n.trim().parse().unwrap())).unwrap_or(0);
            while b.len() < end + long { let mut x = [0; 4096]; let n = c.read(&mut x).ok().filter(|n| *n > 0)?; b.extend(&x[..n]); }
            let body = b[end..end + long].to_vec();
            b.drain(..end + long);
            let (kind, path) = (head.split(' ').next()?, head.split(' ').nth(1)?.to_string());
            let out = if kind == "PUT" { assert!(head.to_lowercase().contains("x-made-up: yes")); self.files.lock().unwrap().insert(path, body); Some(vec![]) } else { if path.contains("/chunk/") { self.loads.fetch_add(1, Ordering::Relaxed); } self.files.lock().unwrap().get(&path).cloned() };
            let (code, out) = out.map_or((404, vec![]), |o| (200, o));
            c.write_all(format!("HTTP/1.1 {code} X\r\nContent-Length: {}\r\n\r\n", out.len()).as_bytes()).ok()?;
            c.write_all(&out).ok()?;
        }
    }

    fn answer(&self, kind: EMsg, head: &CMsgProtoBufHeader, body: &[u8]) -> Vec<Reply> {
        let f = fields(body);
        match kind {
            EMsg::CLIENT_LOGON => {
                self.logons.fetch_add(1, Ordering::Relaxed);
                let no = self.refuse.load(Ordering::Relaxed);
                if no > 0 { return vec![(EMsg::CLIENT_LOGON_RESPONSE, 1, pb(|w| w.int32_field(1, no as i32)))]; }
                let license = |p: u32, flags: u32, owner: u64| pb(|w| { w.uint32_field(1, p); w.uint32_field(7, flags); w.uint32_field(12, owner as u32); });
                vec![
                    (EMsg::CLIENT_LOGON_RESPONSE, 1, pb(|w| { w.int32_field(1, 1); w.int32_field(3, 9); w.uint32_field(7, 33); w.fixed64_field(20, ME); })),
                    (EMsg::CLIENT_ACCOUNT_INFO, 1, pb(|w| w.string_field(1, "Shown Name"))),
                    (EMsg::CLIENT_LICENSE_LIST, 1, pb(|w| { w.int32_field(1, 1); for l in [license(10, 0, ME), license(11, 0, PAL), license(12, 8, ME)] { w.submessage_field(2, &l); } })),
                    (EMsg::CLIENT_FRIENDS_LIST, 1, pb(|w| w.submessage_field(2, &pb(|w| { w.fixed64_field(1, PAL); w.uint32_field(2, 3); })))),
                ]
            }
            EMsg::CLIENT_REQUEST_FRIEND_DATA => vec![(EMsg::CLIENT_PERSONA_STATE, 1, pb(|w| w.submessage_field(2, &pb(|w| { w.fixed64_field(1, PAL); w.uint32_field(2, 1); w.uint32_field(3, 480); w.string_field(15, "Pal"); }))))],
            EMsg::CLIENT_CHANGE_STATUS => { self.status.lock().unwrap().push(num(&f, 1)); vec![] }
            EMsg::CLIENT_PICS_ACCESS_TOKEN_REQUEST => vec![(EMsg::CLIENT_PICS_ACCESS_TOKEN_RESPONSE, 1, pb(|w| w.submessage_field(3, &pb(|w| { w.uint32_field(1, 480); w.uint64_field(2, 5); }))))],
            EMsg::CLIENT_PICS_PRODUCT_INFO_REQUEST => {
                let mut r = Reader::new(body);
                let mut out = pics::CMsgClientPICSProductInfoResponse::default();
                while let Some(t) = r.next_tag() {
                    if t.wire_type != WireType::LengthDelimited { r.skip(t.wire_type); continue; }
                    let id = num(&fields(r.bytes().unwrap()), 1) as u32;
                    if t.field_number == 1 {
                        let apps = match id { 10 => "\"0\" \"480\" \"1\" \"5001\" \"2\" \"5002\" \"3\" \"481\"", 11 => "\"0\" \"480\" \"1\" \"600\"", _ => "\"0\" \"999\"" };
                        out.packages.push(pics::PicsPackageInfoResp { packageid: id, buffer: [id.to_le_bytes().to_vec(), binary(&vdf(&format!("\"{id}\" {{ \"appids\" {{ {apps} }} }}")))].concat(), ..Default::default() });
                    } else if let Some(i) = self.apps.lock().unwrap().get(&id) { out.apps.push(pics::PicsAppInfoResp { appid: id, buffer: i.clone().into_bytes(), ..Default::default() }); }
                }
                vec![(EMsg::CLIENT_PICS_PRODUCT_INFO_RESPONSE, 1, out.serialize())]
            }
            EMsg::CLIENT_GET_DEPOT_DECRYPTION_KEY => vec![(EMsg::CLIENT_GET_DEPOT_DECRYPTION_KEY_RESPONSE, 1, pb(|w| if num(&f, 1) == 1009 { w.uint32_field(1, 15) } else { w.uint32_field(1, 1); w.bytes_field(3, &KEY); }))],
            EMsg::CLIENT_GET_USER_STATS => vec![(EMsg::CLIENT_GET_USER_STATS_RESPONSE, 1, answer())],
            EMsg::CLIENT_STORE_USER_STATS_2 => {
                let mut r = Reader::new(body);
                while let Some(t) = r.next_tag() { if t.field_number == 5 || t.wire_type == WireType::LengthDelimited { let s = fields(r.bytes().unwrap()); self.stored.lock().unwrap().push((num(&s, 1) as u32, num(&s, 2) as u32)); } else { r.skip(t.wire_type); } }
                vec![(EMsg::CLIENT_STORE_USER_STATS_RESPONSE, 1, pb(|w| w.int32_field(2, 1)))]
            }
            EMsg::CLIENT_GET_APP_OWNERSHIP_TICKET => vec![(EMsg::CLIENT_GET_APP_OWNERSHIP_TICKET_RESPONSE, 1, pb(|w| { w.uint32_field(1, 1); w.uint32_field(2, 480); w.bytes_field(3, b"ticket"); }))],
            EMsg::CLIENT_REQUEST_ENCRYPTED_APP_TICKET => vec![(EMsg::CLIENT_REQUEST_ENCRYPTED_APP_TICKET_RESPONSE, 1, vec![])],
            EMsg::SERVICE_METHOD_CALL_FROM_CLIENT | EMsg::SERVICE_METHOD_CALL_FROM_CLIENT_NON_AUTHED => { let (r, b) = self.service(&head.target_job_name, &f, body); vec![(EMsg::SERVICE_METHOD_RESPONSE, r, b)] }
            _ => vec![],
        }
    }

    fn service(&self, name: &str, f: &HashMap<i32, Vec<u8>>, body: &[u8]) -> (i32, Vec<u8>) {
        use rsa::traits::PublicKeyParts;
        let server = || pb(|w| { w.string_field(1, "CDN"); w.string_field(8, &self.web); w.string_field(12, "none"); });
        let header = pb(|w| { w.string_field(1, "X-Made-Up"); w.string_field(2, "yes"); });
        let good = |b| (1, b);
        match name.trim_end_matches("#1") {
            "Authentication.GetPasswordRSAPublicKey" => good(pb(|w| { w.string_field(1, &self.key.n().to_str_radix(16)); w.string_field(2, "010001"); w.uint64_field(3, 1234); })),
            "Authentication.BeginAuthSessionViaCredentials" => {
                let text = f.values().filter_map(|v| crate::base64::decode(std::str::from_utf8(v).ok()?)).find_map(|v| self.key.decrypt(rsa::Pkcs1v15Encrypt, &v).ok()).unwrap_or_default();
                if text != b"right" { return (5, vec![]); }
                self.begun.fetch_add(1, Ordering::Relaxed);
                good(pb(|w| { w.uint64_field(1, 55); w.bytes_field(2, b"rq"); w.tag(3, WireType::Fixed32); w.raw_bytes(&0.2f32.to_le_bytes()); w.submessage_field(4, &pb(|w| { w.int32_field(1, 2); w.string_field(2, "a.b"); })); w.uint64_field(5, ME); }))
            }
            "Authentication.UpdateAuthSessionWithSteamGuardCode" => if word(f, 3) == "GOOD1" { *self.code_given.lock().unwrap() = true; good(vec![]) } else { self.code_wrong.fetch_add(1, Ordering::Relaxed); (65, vec![]) },
            "Authentication.BeginAuthSessionViaQR" => good(pb(|w| { w.uint64_field(1, 56); w.string_field(2, "https://s.team/q/1"); w.bytes_field(3, b"rq"); w.tag(4, WireType::Fixed32); w.raw_bytes(&0.2f32.to_le_bytes()); })),
            "Authentication.PollAuthSessionStatus" => {
                let n = self.polls.fetch_add(1, Ordering::Relaxed);
                if num(f, 1) == 55 && !*self.code_given.lock().unwrap() { return good(vec![]); }
                if num(f, 1) == 56 { return good(pb(|w| { w.uint64_field(1, 57); w.string_field(2, "https://s.team/q/2"); })); }
                if n < 2 { return good(vec![]); }
                good(pb(|w| { w.string_field(3, &token()); w.string_field(6, "login"); w.string_field(7, "guard"); }))
            }
            "ContentServerDirectory.GetServersForSteamPipe" => good(pb(|w| w.submessage_field(1, &server()))),
            "ContentServerDirectory.GetManifestRequestCode" => good(pb(|w| w.uint64_field(1, 9))),
            "Cloud.GetAppFileChangelist" => good(pb(|w| {
                for (n, (b, t)) in self.cloud.lock().unwrap().iter() { let i = n.find("My Games/").map_or(1, |_| 0); w.submessage_field(2, &pb(|w| { w.string_field(1, if i == 0 { n.rsplit('/').next().unwrap() } else { n }); w.bytes_field(2, &Sha1::digest(b)); w.uint64_field(3, *t); w.uint32_field(4, b.len() as u32); w.uint32_field(7, i); })); }
                w.submessage_field(2, &pb(|w| { w.string_field(1, "gone.sav"); w.uint32_field(5, 2); w.uint32_field(7, 1); }));
                w.string_field(4, "%WinMyDocuments%My Games/MadeUp/42/");
            })),
            "Cloud.ClientFileDownload" => { let n = word(f, 2); let c = self.cloud.lock().unwrap(); let Some((b, t)) = c.get(&n) else { return (9, vec![]) }; self.files.lock().unwrap().insert("/save".into(), b.clone()); good(pb(|w| { w.uint32_field(2, b.len() as u32); w.uint32_field(3, b.len() as u32); w.bytes_field(4, &Sha1::digest(b)); w.uint64_field(5, *t); w.string_field(7, &self.web); w.string_field(8, "/save"); })) }
            "Cloud.BeginAppUploadBatch" => { assert!(!f.contains_key(&4), "nothing is deleted"); self.batches.lock().unwrap().push(format!("begin {}", word(f, 3))); good(pb(|w| w.uint64_field(1, 71))) }
            "Cloud.ClientBeginFileUpload" => {
                self.batches.lock().unwrap().push("file".into());
                let size = num(f, 2) as u32;
                *self.push_name() = (name_in(body), size);
                good(pb(|w| w.submessage_field(2, &pb(|w| { w.string_field(1, &self.web); w.string_field(2, "/up"); w.int32_field(4, 4); w.submessage_field(5, &header); w.uint32_field(7, size); }))))
            }
            "Cloud.ClientCommitFileUpload" => { let b = self.files.lock().unwrap()["/up"].clone(); self.cloud.lock().unwrap().insert(self.push_name().0.clone(), (b, 1_700_000_500)); self.batches.lock().unwrap().push("commit".into()); good(pb(|w| w.bool_field(1, true))) }
            "Cloud.CompleteAppUploadBatchBlocking" => { self.batches.lock().unwrap().push(format!("done {}", num(f, 3))); good(vec![]) }
            "FriendMessages.GetRecentMessages" => good(pb(|w| for (who, t, m) in [(42, 20, "second"), (77, 10, "[b]first[/b]")] { w.submessage_field(1, &pb(|w| { w.uint32_field(1, who); w.uint32_field(2, t); w.string_field(3, m); })) })),
            "FriendMessages.SendMessage" => good(pb(|w| w.uint32_field(2, 30))),
            _ => (2, vec![]),
        }
    }
    fn push_name(&self) -> std::sync::MutexGuard<'_, (String, u32)> { static N: Mutex<(String, u32)> = Mutex::new((String::new(), 0)); N.lock().unwrap() }

    /// Puts a part with these files on the web server; the content is kept in pieces of 8 bytes.
    fn part(&self, depot: u32, manifest: u64, files: &[(&str, &str)]) {
        let mut web = self.files.lock().unwrap();
        let list = pb(|w| for (name, text) in files {
            let b = text.as_bytes();
            w.submessage_field(1, &pb(|w| {
                w.string_field(1, name);
                w.uint64_field(2, b.len() as u64);
                w.bytes_field(5, &Sha1::digest(b));
                for (i, piece) in b.chunks(8).enumerate() {
                    let sha = Sha1::digest(piece);
                    let iv = [3u8; 16];
                    let sealed = [aes256_ecb_encrypt_block(&KEY, &iv).unwrap().to_vec(), aes256_cbc_encrypt(&KEY, &iv, &zip(piece)).unwrap()].concat();
                    web.insert(format!("/depot/{depot}/chunk/{}", crate::cdn_client::hex_encode(&sha)), sealed);
                    w.submessage_field(6, &pb(|w| { w.bytes_field(1, &sha); w.tag(2, WireType::Fixed32); w.raw_bytes(&crate::depot_writer::depot_adler_hash(piece).to_le_bytes()); w.uint64_field(3, i as u64 * 8); w.uint32_field(4, piece.len() as u32); w.uint32_field(5, 1); }));
                }
            }));
        });
        let about = pb(|w| { w.uint32_field(1, depot); w.uint64_field(2, manifest); });
        let mut raw = vec![];
        for (magic, b) in [(0x71f6_17d0u32, &list), (0x1f48_12be, &about)] { raw.extend(magic.to_le_bytes()); raw.extend((b.len() as u32).to_le_bytes()); raw.extend(b); }
        raw.extend(0x32c4_15abu32.to_le_bytes());
        web.insert(format!("/depot/{depot}/manifest/{manifest}/5/9"), zip(&raw));
    }
}

/// The file's name in an upload question, wherever it stands.
fn name_in(b: &[u8]) -> String { fields(b).into_values().filter_map(|v| String::from_utf8(v).ok()).find(|t| t.contains("sav") || t.contains("dat")).unwrap() }
fn zip(b: &[u8]) -> Vec<u8> { let mut o = vec![]; for x in [0x0403_4b50u32.to_le_bytes().to_vec(), vec![20, 0, 0, 0, 0, 0, 0, 0, 0, 0], crc32(b).to_le_bytes().to_vec(), (b.len() as u32).to_le_bytes().to_vec(), (b.len() as u32).to_le_bytes().to_vec(), vec![1, 0, 0, 0], b"z".to_vec(), b.to_vec()] { o.extend(x); } o }
fn token() -> String { format!("x.{}.y", crate::base64::encode(format!("{{\"sub\":\"{ME}\",\"exp\":99999999999}}").as_bytes())) }

enum Cmd { Up, In(Vec<u8>), Out(EMsg, Vec<u8>), Down }
/// The line to the made-up Steam. Like the real one it answers from a thread of its own.
struct Wire { world: Arc<World>, state: Arc<Mutex<TransportState>>, tx: Option<mpsc::Sender<Cmd>>, msg: Option<MessageCallback>, up: Option<ConnectedCallback>, down: Option<DisconnectedCallback> }
impl Transport for Wire {
    fn connect(&mut self, _: &str) -> bool {
        let (tx, rx) = mpsc::channel();
        *self.world.push.lock().unwrap() = Some(tx.clone());
        tx.send(Cmd::Up).unwrap();
        self.tx = Some(tx);
        let (world, state, msg, up, down) = (self.world.clone(), self.state.clone(), self.msg.take().unwrap(), self.up.take().unwrap(), self.down.take().unwrap());
        std::thread::spawn(move || for c in rx { match c {
            Cmd::Up => { *state.lock().unwrap() = TransportState::Connected; up(); }
            Cmd::In(b) => { let e = decode_proto_envelope(&b).unwrap(); for (k, r, body) in world.answer(e.emsg, &e.header, &e.body) { msg(&encode_proto_envelope(k, &CMsgProtoBufHeader { jobid_target: e.header.jobid_source, eresult: r, client_sessionid: 5, ..Default::default() }, &body)); } }
            Cmd::Out(k, body) => msg(&encode_proto_envelope(k, &CMsgProtoBufHeader { target_job_name: "FriendMessagesClient.IncomingMessage#1".into(), ..Default::default() }, &body)),
            Cmd::Down => { *state.lock().unwrap() = TransportState::Disconnected; down(TransportDisconnectReason::RemoteClose, ""); return; }
        } });
        true
    }
    fn send(&mut self, b: &[u8]) -> bool { self.tx.as_ref().is_some_and(|t| t.send(Cmd::In(b.to_vec())).is_ok()) }
    fn disconnect(&mut self) { if let Some(t) = &self.tx { let _ = t.send(Cmd::Down); } }
    fn state(&self) -> TransportState { *self.state.lock().unwrap() }
    fn set_on_message(&mut self, c: MessageCallback) { self.msg = Some(c); }
    fn set_on_connected(&mut self, c: ConnectedCallback) { self.up = Some(c); }
    fn set_on_disconnected(&mut self, c: DisconnectedCallback) { self.down = Some(c); }
}

fn steam(w: &Arc<World>, signed: bool) -> (Steam, Arc<Kept>) {
    let vault = Arc::new(Kept::default());
    if signed { *vault.0.lock().unwrap() = json!({ "name": "login", "id": ME.to_string(), "token": token() }); }
    let world = w.clone();
    let s = session::Session::with(vault.clone(), Box::new(|_| vec!["wss://made.up/".into()]), Box::new(move || Box::new(Wire { world: world.clone(), state: Arc::new(Mutex::new(TransportState::Disconnected)), tx: None, msg: None, up: None, down: None })));
    (Steam::on(s), vault)
}

/// The game in version `build`, with these contents.
fn describe(w: &World, build: u32, main: u64) {
    let mut a = w.apps.lock().unwrap();
    a.insert(480, format!(r#""appinfo" {{ "appid" "480" "common" {{ "name" "Made Up" "type" "Game" "oslist" "windows" "supported_languages" {{ "english" {{ "supported" "true" }} "german" {{ "supported" "true" }} }} "library_assets_full" {{ "library_capsule" {{ "image2x" {{ "english" "ab/two.jpg" }} }} }} }}
        "extended" {{ "listofdlc" "5001,5002,5003" }}
        "config" {{ "installdir" "MadeUp" "launch" {{ "0" {{ "executable" "bin\\GAME.exe" "arguments" "-x" }} "1" {{ "executable" "none.exe" }} }} }}
        "ufs" {{ "quota" "9" "savefiles" {{ "0" {{ "root" "WinMyDocuments" "path" "My Games/MadeUp/{{Steam3AccountID}}" "pattern" "*.sav" }} }} }}
        "depots" {{ "1001" {{ "manifests" {{ "public" {{ "gid" "{main}" "size" "40" "download" "20" }} }} }}
            "1004" {{ "config" {{ "language" "german" }} "manifests" {{ "public" {{ "gid" "14" "size" "4" "download" "4" }} }} }}
            "1005" {{ "config" {{ "language" "english" }} "manifests" {{ "public" {{ "gid" "15" "size" "7" "download" "7" }} }} }}
            "1009" {{ "manifests" {{ "public" {{ "gid" "19" "size" "7" "download" "7" }} }} }}
            "70" {{ "depotfromapp" "4000" }}
            "5001" {{ "manifests" {{ "public" {{ "gid" "16" "size" "5" "download" "5" }} }} }}
            "5003" {{ "manifests" {{ "public" {{ "gid" "18" "size" "5" "download" "5" }} }} }}
            "228990" {{ "depotfromapp" "228980" "sharedinstall" "1" }}
            "branches" {{ "public" {{ "buildid" "{build}" }} }} }} }}"#));
    a.insert(481, r#""appinfo" { "common" { "name" "Made Up Demo" "type" "Demo" "parent" "480" } }"#.into());
    a.insert(600, r#""appinfo" { "common" { "name" "A Lent One" "type" "game" } }"#.into());
    a.insert(4000, r#""appinfo" { "common" { "name" "Older" } "depots" { "branches" { "public" { "buildid" "8" } } "70" { "manifests" { "public" { "gid" "17" "size" "6" "download" "6" } } } } }"#.into());
    a.insert(5001, r#""appinfo" { "common" { "name" "More" "type" "DLC" } }"#.into());
    a.insert(5002, r#""appinfo" { "common" { "name" "Sound" "type" "Music" } "depots" { "5002" { "manifests" { "public" { "gid" "20" "size" "3" "download" "3" } } } } }"#.into());
}

#[test]
fn signing_in_with_a_code_from_the_mail() {
    let w = World::new();
    describe(&w, 1, 11);
    let (s, vault) = steam(&w, false);
    let t = Quiet::default();
    assert_eq!(s.account(), None);
    assert_eq!(s.owned().err(), Some(Wrong::SignedOut));
    assert_eq!(call(&s, "login", &json!({ "name": "login", "password": "wrong" }), &t).err(), Some(says("The name or the password is wrong")));
    let done = std::thread::scope(|x| {
        x.spawn(|| for (n, c) in ["bad", "good1"].into_iter().enumerate() { while w.begun.load(Ordering::Relaxed) == 0 || w.code_wrong.load(Ordering::Relaxed) < n as u32 { std::thread::sleep(std::time::Duration::from_millis(20)); } call(&s, "guard", &json!({ "code": c }), &t).unwrap(); });
        call(&s, "login", &json!({ "name": "login", "password": "right" }), &t)
    });
    assert_eq!(done.unwrap()["account"], "login");
    assert_eq!(w.code_wrong.load(Ordering::Relaxed), 1);
    let v = vault.0.lock().unwrap().clone();
    assert_eq!((&v["name"], &v["id"], &v["guard"], &v["token"], &v["cell"]), (&json!("login"), &json!(ME.to_string()), &json!("guard"), &json!(token()), &json!(33)));
    assert_eq!(s.account().as_deref(), Some("Shown Name"));
    // The same connection goes on; the library is the account's.
    assert_eq!(s.owned().unwrap().len(), 2);
    assert_eq!(w.logons.load(Ordering::Relaxed), 1);
    s.sign_out();
    assert_eq!((s.account(), vault.0.lock().unwrap().is_null()), (None, true));
}

#[test]
fn signing_in_by_phone_and_stopping() {
    let w = World::new();
    w.polls.store(1, Ordering::Relaxed);
    let (s, vault) = steam(&w, false);
    // The first poll brings a new number, the next ones the account.
    assert_eq!(call(&s, "qr", &json!({}), &Quiet::default()).unwrap()["account"], "login");
    assert_eq!(vault.0.lock().unwrap()["id"], json!(ME.to_string()));
    let t = Quiet::default();
    let r = std::thread::scope(|x| { x.spawn(|| { std::thread::sleep(std::time::Duration::from_millis(400)); t.0.store(true, Ordering::Relaxed); }); call(&s, "login", &json!({ "name": "login", "password": "right" }), &t) });
    assert_eq!(r.err(), Some(Wrong::Stopped));
}

#[test]
fn a_dead_sign_in_is_noticed_and_a_pause_is_not_one() {
    let w = World::new();
    let (s, vault) = steam(&w, true);
    w.refuse.store(84, Ordering::Relaxed);
    assert!(matches!(s.owned().err(), Some(Wrong::Says(m)) if m.contains("pause")));
    assert!(s.account().is_some());
    w.refuse.store(5, Ordering::Relaxed);
    assert_eq!(s.owned().err(), Some(Wrong::SignedOut));
    assert_eq!((s.account(), &vault.0.lock().unwrap()["token"]), (None, &json!("")));
}

#[test]
fn the_library_shows_games_only() {
    let w = World::new();
    describe(&w, 1, 11);
    let (s, _) = steam(&w, true);
    let o = s.owned().unwrap();
    assert_eq!(o.iter().map(|g| g.title.as_str()).collect::<Vec<_>>(), ["A Lent One", "Made Up"]);
    assert_eq!((o[0].data["lent"].as_bool(), o[1].data["lent"].as_bool(), o[1].steam), (Some(true), None, Some(480)));
    assert_eq!(o[1].cover.as_deref(), Some("https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/480/ab/two.jpg"));
    assert_eq!(o[1].wide.as_deref(), Some("https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/480/library_hero.jpg"));
    let f = s.offer(&o[1], Some("de-DE")).unwrap();
    assert_eq!((f.version.as_str(), f.bytes, f.download), ("1", 40 + 4 + 7 + 6, 20 + 4 + 7 + 6));
    assert_eq!(f.languages.iter().map(|l| (l.id.as_str(), l.bytes, l.on)).collect::<Vec<_>>(), [("english", 7, false), ("german", 4, true)]);
    // 5003 is not the account's; music is offered, but not chosen.
    assert_eq!(f.extras.iter().map(|e| (e.id.as_str(), e.name.as_str(), e.bytes, e.on)).collect::<Vec<_>>(), [("5001", "More", 5, true), ("5002", "Sound", 3, false)]);
    assert_eq!(s.newest(&o[1]).unwrap().as_deref(), Some("1"));
}

#[test]
fn installing_updating_repairing_and_changing() {
    let w = World::new();
    describe(&w, 1, 11);
    w.part(1001, 11, &[("bin\\game.exe", "the game itself, version 1"), ("data/same.txt", "stays the same"), ("data/old.txt", "goes")]);
    w.part(1004, 14, &[("lang.txt", "deut")]);
    w.part(1005, 15, &[("LANG.txt", "english")]);
    w.part(70, 17, &[("shared.txt", "shared")]);
    w.part(5001, 16, &[("dlc/more.txt", "extra")]);
    let d = folder("steam-install");
    let (s, _) = steam(&w, true);
    let game = Owned { app: "480".into(), ..Default::default() };
    let go = |lang: &str, extras: &[&str]| { let t = Quiet::default(); let r = s.install(&game, &Wish { folder: d.clone(), language: Some(lang.into()), extras: extras.iter().map(|e| e.to_string()).collect() }, &t); let p = *t.1.lock().unwrap(); r.map(|r| (r, p)) };
    let has = |n: &str| std::fs::read_to_string(d.join(n)).ok();

    let (i, p) = go("en-US", &["5001"]).unwrap();
    assert_eq!((i.version.as_str(), i.exe.as_deref(), i.arguments.as_str(), &i.options["language"]), ("1", Some("bin/game.exe"), "-x", &json!("english")));
    let programs: Value = serde_json::from_str(i.options["programs"].as_str().unwrap()).unwrap();
    assert_eq!((programs.as_array().unwrap().len(), &programs[0]["exe"]), (1, &json!("bin/game.exe")));
    assert!(p.0 == p.1 && p.1 > 50);
    assert_eq!((has("bin/game.exe").as_deref(), has("LANG.txt").as_deref(), has("shared.txt").as_deref(), has("dlc/more.txt").as_deref()), (Some("the game itself, version 1"), Some("english"), Some("shared"), Some("extra")));
    let r = install::record(&d);
    assert_eq!((&r["done"], &r["app"], &r["dir"], &r["refused"], &r["redist"]), (&json!(true), &json!("480"), &json!("MadeUp"), &json!([1009]), &json!([228990])));
    assert_eq!(r["depots"].as_array().unwrap().iter().map(|d| (d["id"].as_u64().unwrap(), d["app"].as_u64().unwrap(), d["dlc"].as_u64().unwrap())).collect::<Vec<_>>(), [(70, 4000, 0), (1001, 480, 0), (1005, 480, 0), (5001, 480, 5001)]);

    let f = s.facts(&d);
    assert_eq!((f.app, f.title.as_str(), f.dir.as_str(), f.vac, f.language.as_str(), f.client_language.as_str()), (480, "Made Up", "MadeUp", false, "english", "english"));
    assert_eq!((f.depots.as_str(), &f.sources, &f.dlc), ("70:17:6,1001:11:40,1005:15:7,5001:16:5", &vec![(4000, "Older".into(), "8".into())], &vec![(5001, "More".into())]));
    assert_eq!(f.achievements[0]["name"], "FIRST");
    let none = s.facts(&folder("steam-nothing"));
    assert_eq!((none.app, none.achievements), (0, json!([])));

    // One file alone, for programs whose library is wanted elsewhere.
    let one = |app: u32, name: &str| call(&s, "file", &json!({ "app": app, "name": name, "to": d.join("elsewhere/lib.bin") }), &Quiet::default());
    assert_eq!(one(480, "GAME.EXE"), Ok(Value::Null));
    assert_eq!(has("elsewhere/lib.bin").as_deref(), Some("the game itself, version 1"));
    assert_eq!((one(777, "x").err(), one(480, "nope.dll").err()), (Some(says("You do not own this")), Some(says("Steam does not have this file"))));

    // An update loads only what is new, clears what is gone and leaves other files alone.
    std::fs::write(d.join("mine.txt"), "a mod").unwrap();
    std::fs::write(d.join("data/same.txt"), "changed by me!").unwrap();
    describe(&w, 2, 21);
    w.part(1001, 21, &[("bin/game.exe", "the game itself, version 2"), ("data/same.txt", "stays the same"), ("data/new.txt", "new")]);
    w.loads.store(0, Ordering::Relaxed);
    assert_eq!(go("en-US", &["5001"]).unwrap().0.version, "2");
    assert_eq!(w.loads.load(Ordering::Relaxed), 2);
    assert_eq!((has("bin/game.exe").as_deref(), has("data/old.txt"), has("data/new.txt").as_deref(), has("mine.txt").as_deref(), has("data/same.txt").as_deref()), (Some("the game itself, version 2"), None, Some("new"), Some("a mod"), Some("changed by me!")));

    // Asked for once more, everything is checked and put right.
    std::fs::write(d.join("dlc/more.txt"), "xxxxx").unwrap();
    go("en-US", &["5001"]).unwrap();
    assert_eq!((has("data/same.txt").as_deref(), has("dlc/more.txt").as_deref(), has("mine.txt").as_deref()), (Some("stays the same"), Some("extra"), Some("a mod")));

    // Another language, one extra less.
    go("german", &[]).unwrap();
    assert_eq!((has("LANG.txt").as_deref(), has("lang.txt"), d.join("dlc").exists(), has("shared.txt").as_deref()), (Some("deut"), None, false, Some("shared")));
    assert_eq!(install::record(&d)["language"], "german");
}

#[test]
fn a_stopped_installation_goes_on() {
    let w = World::new();
    describe(&w, 1, 11);
    let long = "0123456789".repeat(400);
    w.part(1001, 11, &[("a.bin", &long), ("bin/game.exe", "exe")]);
    w.part(1005, 15, &[("LANG.txt", "english")]);
    w.part(70, 17, &[("shared.txt", "shared")]);
    let d = folder("steam-stop");
    let (s, _) = steam(&w, true);
    let game = Owned { app: "480".into(), ..Default::default() };
    let wish = Wish { folder: d.clone(), ..Default::default() };
    struct Early(std::sync::atomic::AtomicBool);
    impl Task for Early { fn stop(&self) -> &std::sync::atomic::AtomicBool { &self.0 } fn at(&self, done: u64, _: u64) { if done > 6 { self.0.store(true, Ordering::Relaxed); } } }
    assert_eq!(s.install(&game, &wish, &Early(false.into())).err(), Some(Wrong::Stopped));
    let r = install::record(&d);
    assert_eq!((&r["done"], &r["have"]["70"]), (&json!(false), &json!("17")));
    s.install(&game, &wish, &Quiet::default()).unwrap();
    assert_eq!((std::fs::read_to_string(d.join("a.bin")).unwrap(), &install::record(&d)["done"]), (long, &json!(true)));
}

#[test]
fn saves_go_to_steam_and_back() {
    let w = World::new();
    describe(&w, 1, 11);
    w.cloud.lock().unwrap().insert("%WinMyDocuments%My Games/MadeUp/42/one.sav".into(), (b"from the cloud".to_vec(), 1_700_000_000));
    w.cloud.lock().unwrap().insert("own.dat".into(), (b"steam's own".to_vec(), 1_700_000_000));
    w.cloud.lock().unwrap().insert("%MacHome%x.sav".into(), (b"mac".to_vec(), 1));
    let d = folder("steam-cloud");
    let me = d.join("prefix/drive_c/users/me");
    std::fs::create_dir_all(me.join("AppData")).unwrap();
    std::fs::create_dir_all(d.join("game")).unwrap();
    let (s, _) = steam(&w, true);
    let go = |what: &str, seen: &Value| call(&s, what, &json!({ "app": "480", "folder": d.join("game"), "prefix": d.join("prefix"), "seen": seen }), &Quiet::default()).unwrap();
    let look = go("cloud_look", &Value::Null);
    assert_eq!((&look["verdict"], &look["files"]), (&json!("down"), &json!(2)));
    let seen = go("cloud_down", &Value::Null)["seen"].clone();
    let save = me.join("Documents/My Games/MadeUp/42/one.sav");
    assert_eq!(std::fs::read(&save).unwrap(), b"from the cloud");
    assert_eq!(std::fs::read(me.join("AppData/Roaming/GSE Saves/480/remote/own.dat")).unwrap(), b"steam's own");
    assert_eq!(go("cloud_look", &seen)["verdict"], "same");
    std::fs::write(&save, "played on").unwrap();
    assert_eq!(go("cloud_look", &seen)["verdict"], "up");
    let seen = go("cloud_up", &seen)["seen"].clone();
    assert_eq!(w.cloud.lock().unwrap()["%WinMyDocuments%My Games/MadeUp/42/one.sav"].0, b"played on");
    assert_eq!(*w.batches.lock().unwrap(), ["begin %WinMyDocuments%My Games/MadeUp/42/one.sav", "file", "commit", "done 1"]);
    assert_eq!(w.cloud.lock().unwrap().len(), 3);
    assert_eq!(go("cloud_look", &seen)["verdict"], "same");
}

#[test]
fn achievements_friends_and_stepping_aside() {
    let w = World::new();
    describe(&w, 1, 11);
    let (s, vault) = steam(&w, true);
    let go = |what: &str, a: Value| call(&s, what, &a, &Quiet::default());
    assert_eq!(go("unlock", json!({ "app": 480, "ids": ["SECRET", "X"] })).unwrap(), json!({ "stored": ["SECRET"], "unknown": ["X"] }));
    assert_eq!(*w.stored.lock().unwrap(), [(1, 0b1001)]);
    assert_eq!(go("schema", json!({ "app": 480 })).unwrap()["achievements"].as_array().unwrap().len(), 2);
    assert_eq!(go("ticket", json!({ "app": 480 })).unwrap(), json!({ "ownership": "dGlja2V0", "encrypted": null }));

    let pal = json!(PAL.to_string());
    assert!(w.status.lock().unwrap().is_empty(), "nobody sees us before we want it");
    go("social", json!({ "on": true })).unwrap();
    let f = go("friends", json!({})).unwrap();
    assert_eq!((&f[0]["id"], &f[0]["name"], &f[0]["state"], &f[0]["game"], &f[0]["unread"]), (&pal, &json!("Pal"), &json!("game"), &json!("Made Up"), &json!(0)));
    w.push.lock().unwrap().as_ref().unwrap().send(Cmd::Out(EMsg::SERVICE_METHOD, pb(|w| { w.fixed64_field(1, PAL); w.int32_field(2, 1); w.string_field(4, "hi"); w.fixed32_field(5, 9); }))).ok().unwrap();
    std::thread::sleep(std::time::Duration::from_millis(200));
    assert_eq!(go("friends", json!({})).unwrap()[0]["unread"], 1);
    assert_eq!(go("chat", json!({ "id": pal })).unwrap(), json!([{ "mine": false, "text": "first", "time": 10000 }, { "mine": true, "text": "second", "time": 20000 }]));
    assert_eq!(go("friends", json!({})).unwrap()[0]["unread"], 0);
    assert_eq!(go("say", json!({ "id": pal, "text": "hello" })).unwrap(), Value::Null);
    go("social", json!({ "on": false })).unwrap();
    std::thread::sleep(std::time::Duration::from_millis(100));
    assert_eq!(*w.status.lock().unwrap(), [1, 0]);

    assert_eq!(s.s.near(), ["made.up:443"]);
    // While Steam's own client plays, ours keeps away; then it is back by itself.
    go("pause", json!({})).unwrap();
    assert!(!s.s.online());
    assert!(matches!(s.owned(), Err(Wrong::Says(m)) if m.contains("running game")));
    // The list stays, and the client that plays brings the news.
    s.social().set_friend(social::Friend { id: PAL, state: "away", ..Default::default() });
    s.social().message(PAL, social::Said { mine: false, text: "from the game".into(), time: 40000 });
    s.social().set_relay(Some(Box::new(|id, t| id == PAL && t == "back")));
    let f = go("friends", json!({})).unwrap();
    assert_eq!((&f[0]["name"], &f[0]["state"], &f[0]["unread"]), (&json!("Pal"), &json!("away"), &json!(1)));
    go("say", json!({ "id": pal, "text": "back" })).unwrap();
    assert!(go("say", json!({ "id": pal, "text": "other" })).is_err());
    let c = go("chat", json!({ "id": pal })).unwrap();
    assert_eq!(c.as_array().unwrap().iter().map(|m| m["text"].as_str().unwrap()).collect::<Vec<_>>(), ["from the game", "back"], "switching off cleared the rest");
    s.social().set_relay(None);
    let l = go("launch", json!({})).unwrap();
    assert_eq!((&l["name"], &l["id"], &l["token"]), (&json!("login"), &json!(ME.to_string()), &vault.0.lock().unwrap()["token"]));
    let before = w.logons.load(Ordering::Relaxed);
    go("resume", json!({})).unwrap();
    go("friends", json!({})).unwrap();
    // A connection that broke is made anew with the next question.
    w.push.lock().unwrap().as_ref().unwrap().send(Cmd::Down).ok().unwrap();
    std::thread::sleep(std::time::Duration::from_millis(100));
    go("friends", json!({})).unwrap();
    assert_eq!(w.logons.load(Ordering::Relaxed), before + 2);
}
