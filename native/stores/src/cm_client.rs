use crate::cmsg_protobuf_header::{CMsgProtoBufHeader, INVALID_JOB_ID};
use crate::crypto::generate_session_key;
use crate::emsg::EMsg;
use crate::job_manager::JobResult;
use crate::pb::cmsg_client_change_status::CMsgClientChangeStatus;
use crate::pb::cmsg_client_friends_list::CMsgClientFriendsList;
use crate::pb::cmsg_client_license_list::{CMsgClientLicenseList, License};
use crate::pb::cmsg_client_persona::{CMsgClientPersonaState, PersonaStateFriend};
use crate::pb::cmsg_clientserver_login::{
    CMsgClientHeartBeat, CMsgClientHello, CMsgClientLogOff, CMsgClientLogon,
    CMsgClientLogonResponse,
};
use crate::proto_envelope::encode_proto_envelope;
use flate2::read::{GzDecoder, ZlibDecoder};
use std::collections::HashMap;
use std::io::Read;
use std::sync::atomic::{AtomicI32, AtomicU64, AtomicU8, Ordering};
use std::sync::Mutex;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
#[repr(u8)]
pub enum ClientState {
    Disconnected,
    Connecting,
    Connected,
    LoggedOn,
}

#[derive(Clone, Debug, Default, Eq, PartialEq)]
pub struct FriendPersonaSnapshot {
    pub sid: u64,
    pub player_name: String,
    pub persona_state: u32,
    pub game_played_app_id: u32,
    pub avatar_hash: Vec<u8>,
    pub rich_presence: Vec<(String, String)>,
    pub game_name: String,
    pub gameid: u64,
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub enum InboundAction {
    DeliverJob(JobResult),
    Multi,
    PicsProductInfo,
    LogonOk,
    LoggedOff,
    LicenseList(usize),
    FriendsList(usize),
    PersonaState(usize),
    ClientMessage,
    Ignored,
    ParseFailed(&'static str),
}

#[derive(Clone, Debug, Default, Eq, PartialEq)]
pub struct CMsgMultiBody {
    pub size_unzipped: u32,
    pub message_body: Vec<u8>,
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct OutboundProtoMessage {
    pub emsg: EMsg,
    pub routing_appid: u32,
    pub body: Vec<u8>,
    pub wire: Vec<u8>,
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct OutboundServiceCall {
    pub method_name: String,
    pub authed: bool,
    pub job_id: u64,
    pub request_body: Vec<u8>,
    pub wire: Vec<u8>,
}

pub struct CMClientCore {
    state: AtomicU8,
    steam_id: AtomicU64,
    session_id: AtomicI32,
    license_list: Mutex<Vec<License>>,
    friends: Mutex<HashMap<u64, u32>>,
    self_persona: Mutex<Option<PersonaStateFriend>>,
    friend_personas: Mutex<HashMap<u64, FriendPersonaSnapshot>>,
    incoming_messages: Mutex<Vec<IncomingFriendMessage>>,
    outbound_wires: Mutex<Vec<Vec<u8>>>,
}

#[derive(Clone, Debug, Default)]
pub struct IncomingFriendMessage {
    pub friend_id: u64,
    pub from_self: bool,
    pub message: String,
    pub timestamp: u32,
    pub ordinal: i32,
    /// `EChatEntryType`: 1 = text (`message` set), 2 = typing notification (`message` empty).
    pub chat_entry_type: i32,
}

impl Default for CMClientCore {
    fn default() -> Self {
        Self {
            state: AtomicU8::new(ClientState::Disconnected as u8),
            steam_id: AtomicU64::new(0),
            session_id: AtomicI32::new(0),
            license_list: Mutex::new(Vec::new()),
            friends: Mutex::new(HashMap::new()),
            self_persona: Mutex::new(None),
            friend_personas: Mutex::new(HashMap::new()),
            incoming_messages: Mutex::new(Vec::new()),
            outbound_wires: Mutex::new(Vec::new()),
        }
    }
}

impl CMClientCore {
    pub fn state(&self) -> ClientState {
        match self.state.load(Ordering::Relaxed) {
            1 => ClientState::Connecting,
            2 => ClientState::Connected,
            3 => ClientState::LoggedOn,
            _ => ClientState::Disconnected,
        }
    }

    pub fn set_state(&self, state: ClientState) {
        self.state.store(state as u8, Ordering::Relaxed);
    }

    pub fn reset_session_identity(&self) {
        self.steam_id.store(0, Ordering::Relaxed);
        self.session_id.store(0, Ordering::Relaxed);
        self.outbound_wires
            .lock()
            .expect("outbound queue poisoned")
            .clear();
    }

    pub fn steam_id(&self) -> u64 {
        self.steam_id.load(Ordering::Relaxed)
    }

    pub fn session_id(&self) -> i32 {
        self.session_id.load(Ordering::Relaxed)
    }

    pub fn enqueue_proto_message(&self, message: Option<OutboundProtoMessage>) -> bool {
        let Some(message) = message else {
            return false;
        };
        self.enqueue_wire(message.wire)
    }

    pub fn enqueue_service_call(&self, call: Option<OutboundServiceCall>) -> bool {
        let Some(call) = call else {
            return false;
        };
        self.enqueue_wire(call.wire)
    }

    pub fn enqueue_wire(&self, wire: Vec<u8>) -> bool {
        if wire.is_empty() {
            return false;
        }
        self.outbound_wires
            .lock()
            .expect("outbound queue poisoned")
            .push(wire);
        true
    }

    pub fn restore_outbound_wires_front(&self, mut wires: Vec<Vec<u8>>) {
        if wires.is_empty() {
            return;
        }
        let mut queue = self.outbound_wires.lock().expect("outbound queue poisoned");
        if queue.is_empty() {
            *queue = wires;
            return;
        }
        let mut restored = Vec::with_capacity(wires.len() + queue.len());
        restored.append(&mut wires);
        restored.append(&mut queue);
        *queue = restored;
    }

    pub fn take_outbound_wires(&self) -> Vec<Vec<u8>> {
        std::mem::take(&mut *self.outbound_wires.lock().expect("outbound queue poisoned"))
    }

    pub fn build_proto_message(&self, emsg: EMsg, body: &[u8], routing_appid: u32) -> Vec<u8> {
        let mut header = CMsgProtoBufHeader {
            steamid: self.steam_id(),
            client_sessionid: self.session_id(),
            routing_appid,
            ..Default::default()
        };
        if emsg == EMsg::CLIENT_LOGON && header.steamid == 0 {
            header.steamid = 0x0110_0001_0000_0000;
        }
        encode_proto_envelope(emsg, &header, body)
    }

    pub fn build_client_hello(&self) -> OutboundProtoMessage {
        let body = CMsgClientHello::default().serialize();
        let wire = self.build_proto_message(EMsg::CLIENT_HELLO, &body, 0);
        OutboundProtoMessage {
            emsg: EMsg::CLIENT_HELLO,
            routing_appid: 0,
            body,
            wire,
        }
    }

    pub fn build_heartbeat(&self) -> OutboundProtoMessage {
        let body = CMsgClientHeartBeat::default().serialize();
        let wire = self.build_proto_message(EMsg::CLIENT_HEART_BEAT, &body, 0);
        OutboundProtoMessage {
            emsg: EMsg::CLIENT_HEART_BEAT,
            routing_appid: 0,
            body,
            wire,
        }
    }

    pub fn build_logoff(&self) -> Option<OutboundProtoMessage> {
        if self.state() != ClientState::LoggedOn {
            return None;
        }
        self.build_outbound_proto_message(EMsg::CLIENT_LOG_OFF, CMsgClientLogOff.serialize(), 0)
    }

    pub fn build_logon_with_refresh_token(
        &self,
        refresh_token: impl Into<String>,
        account_name: impl Into<String>,
        client_supplied_steam_id: u64,
    ) -> Option<OutboundProtoMessage> {
        if self.state() != ClientState::Connected {
            return None;
        }
        let refresh_token = refresh_token.into();
        let account_name = account_name.into();
        if refresh_token.is_empty() {
            return None;
        }

        let mut msg = CMsgClientLogon {
            access_token: refresh_token,
            account_name,
            client_supplied_steam_id,
            machine_id: b"WN-Steam-Client".to_vec(),
            protocol_version: 65580,
            client_os_type: 16,
            supports_rate_limit_response: true,
            ..Default::default()
        };
        if let Some(key) = generate_session_key() {
            let mut client_instance_id = 0u64;
            for (idx, byte) in key.bytes.iter().take(8).enumerate() {
                client_instance_id |= (*byte as u64) << (idx * 8);
            }
            if client_instance_id == 0 {
                client_instance_id = 1;
            }
            msg.client_instance_id = client_instance_id;

            let mut login_id = 0u32;
            for (idx, byte) in key.bytes.iter().skip(8).take(4).enumerate() {
                login_id |= (*byte as u32) << (idx * 8);
            }
            if login_id == 0 {
                login_id = 0x574e_5301;
            }
            msg.obfuscated_private_ip = login_id;
        }

        let body = msg.serialize();
        let wire = self.build_proto_message(EMsg::CLIENT_LOGON, &body, 0);
        Some(OutboundProtoMessage {
            emsg: EMsg::CLIENT_LOGON,
            routing_appid: 0,
            body,
            wire,
        })
    }

    pub fn build_service_method_call(
        &self,
        method_name: &str,
        authed: bool,
        job_id: u64,
        request_body: &[u8],
    ) -> Vec<u8> {
        let header = CMsgProtoBufHeader {
            steamid: self.steam_id(),
            client_sessionid: self.session_id(),
            jobid_source: job_id,
            jobid_target: INVALID_JOB_ID,
            target_job_name: method_name.to_string(),
            ..Default::default()
        };
        let emsg = if authed {
            EMsg::SERVICE_METHOD_CALL_FROM_CLIENT
        } else {
            EMsg::SERVICE_METHOD_CALL_FROM_CLIENT_NON_AUTHED
        };
        encode_proto_envelope(emsg, &header, request_body)
    }

    pub fn build_outbound_proto_message(
        &self,
        emsg: EMsg,
        body: Vec<u8>,
        routing_appid: u32,
    ) -> Option<OutboundProtoMessage> {
        if self.state() != ClientState::LoggedOn {
            return None;
        }
        let wire = self.build_proto_message(emsg, &body, routing_appid);
        Some(OutboundProtoMessage {
            emsg,
            routing_appid,
            body,
            wire,
        })
    }

    pub fn build_job_proto_message(
        &self,
        emsg: EMsg,
        job_id: u64,
        body: Vec<u8>,
        routing_appid: u32,
    ) -> Option<OutboundProtoMessage> {
        if self.state() != ClientState::LoggedOn {
            return None;
        }
        let header = CMsgProtoBufHeader {
            steamid: self.steam_id(),
            client_sessionid: self.session_id(),
            routing_appid,
            jobid_source: job_id,
            jobid_target: INVALID_JOB_ID,
            ..Default::default()
        };
        let wire = encode_proto_envelope(emsg, &header, &body);
        Some(OutboundProtoMessage {
            emsg,
            routing_appid,
            body,
            wire,
        })
    }

    pub fn build_authed_service_call(
        &self,
        method_name: &str,
        job_id: u64,
        request_body: Vec<u8>,
    ) -> Option<OutboundServiceCall> {
        if self.state() != ClientState::LoggedOn {
            return None;
        }
        let wire = self.build_service_method_call(method_name, true, job_id, &request_body);
        Some(OutboundServiceCall {
            method_name: method_name.to_string(),
            authed: true,
            job_id,
            request_body,
            wire,
        })
    }

    pub fn build_request_friend_persona_states(
        &self,
        job_id: u64,
    ) -> Option<OutboundServiceCall> {
        self.build_authed_service_call("Chat.RequestFriendPersonaStates#1", job_id, Vec::new())
    }

    pub fn build_set_persona_state(&self, persona_state: u32) -> Option<OutboundProtoMessage> {
        self.build_outbound_proto_message(
            EMsg::CLIENT_CHANGE_STATUS,
            CMsgClientChangeStatus {
                persona_state,
                player_name: String::new(),
                persona_set_by_user: true,
                need_persona_response: true,
            }
            .serialize(),
            0,
        )
    }

    pub fn build_request_user_persona(&self) -> Option<OutboundProtoMessage> {
        let steam_id = self.steam_id();
        if steam_id == 0 {
            return None;
        }
        self.build_request_friend_personas(&[steam_id], 0xffff)
    }

    pub fn build_request_friend_personas(
        &self,
        sids: &[u64],
        persona_state_requested: u32,
    ) -> Option<OutboundProtoMessage> {
        if sids.is_empty() {
            return None;
        }
        self.build_outbound_proto_message(
            EMsg::CLIENT_REQUEST_FRIEND_DATA,
            crate::pb::cmsg_client_persona::CMsgClientRequestFriendData {
                persona_state_requested,
                friends: sids.iter().copied().filter(|sid| *sid != 0).collect(),
            }
            .serialize(),
            0,
        )
    }

    pub fn route_inbound(
        &self,
        emsg: EMsg,
        header: &CMsgProtoBufHeader,
        body: &[u8],
    ) -> InboundAction {
        match emsg {
            EMsg::SERVICE_METHOD_RESPONSE
            | EMsg::CLIENT_PICS_ACCESS_TOKEN_RESPONSE
            | EMsg::CLIENT_GET_APP_OWNERSHIP_TICKET_RESPONSE
            | EMsg::CLIENT_REQUEST_ENCRYPTED_APP_TICKET_RESPONSE
            | EMsg::CLIENT_GET_USER_STATS_RESPONSE
            | EMsg::CLIENT_STORE_USER_STATS_RESPONSE
            | EMsg::CLIENT_GET_DEPOT_DECRYPTION_KEY_RESPONSE
            // 5573 carries its own EResult in the *body*; the job only reports transport health,
            // so the caller must read the body eresult rather than trusting the header.
            | EMsg::CLIENT_REQUEST_FREE_LICENSE_RESPONSE => {
                if header.jobid_target == INVALID_JOB_ID {
                    InboundAction::Ignored
                } else {
                    let eresult = if header.eresult == -1 {
                        1
                    } else {
                        header.eresult
                    };
                    InboundAction::DeliverJob(JobResult {
                        eresult,
                        error_message: header.error_message.clone(),
                        body: body.to_vec(),
                        synthetic_failure: false,
                    })
                }
            }
            EMsg::CLIENT_PICS_PRODUCT_INFO_RESPONSE => InboundAction::PicsProductInfo,
            EMsg::MULTI => InboundAction::Multi,
            EMsg::CLIENT_LOGON_RESPONSE => {
                let Some(resp) = CMsgClientLogonResponse::deserialize(body) else {
                    return InboundAction::ParseFailed("ClientLogonResponse");
                };
                if resp.eresult == 1 {
                    self.state
                        .store(ClientState::LoggedOn as u8, Ordering::Relaxed);
                    // A logon reply without client_supplied_steamid (QR sign-in) names the
                    // account in its header.
                    let steam_id = if resp.client_supplied_steamid != 0 {
                        resp.client_supplied_steamid
                    } else {
                        header.steamid
                    };
                    self.steam_id.store(steam_id, Ordering::Relaxed);
                    self.session_id
                        .store(header.client_sessionid, Ordering::Relaxed);
                    InboundAction::LogonOk
                } else {
                    InboundAction::LoggedOff
                }
            }
            EMsg::CLIENT_LOGGED_OFF | EMsg::CLIENT_SERVER_UNAVAILABLE => {
                if self.state() == ClientState::LoggedOn {
                    self.state
                        .store(ClientState::Connected as u8, Ordering::Relaxed);
                }
                self.steam_id.store(0, Ordering::Relaxed);
                self.session_id.store(0, Ordering::Relaxed);
                InboundAction::LoggedOff
            }
            EMsg::CLIENT_LICENSE_LIST => {
                let Some(msg) = CMsgClientLicenseList::deserialize(body) else {
                    return InboundAction::ParseFailed("ClientLicenseList");
                };
                let count = msg.licenses.len();
                *self.license_list.lock().expect("license list poisoned") = msg.licenses.clone();
                InboundAction::LicenseList(count)
            }
            EMsg::CLIENT_FRIENDS_LIST => {
                let Some(msg) = CMsgClientFriendsList::deserialize(body) else {
                    return InboundAction::ParseFailed("ClientFriendsList");
                };
                let mut friends = self.friends.lock().expect("friends list poisoned");
                if !msg.bincremental {
                    friends.clear();
                }
                for friend in &msg.friends {
                    if friend.efriendrelationship == 0 {
                        friends.remove(&friend.ulfriendid);
                    } else {
                        friends.insert(friend.ulfriendid, friend.efriendrelationship);
                    }
                }
                InboundAction::FriendsList(friends.len())
            }
            EMsg::CLIENT_PERSONA_STATE => {
                let Some(msg) = CMsgClientPersonaState::deserialize(body) else {
                    return InboundAction::ParseFailed("ClientPersonaState");
                };
                let count = msg.friends.len();
                let self_id = self.steam_id();
                let mut self_persona = self.self_persona.lock().expect("self persona poisoned");
                let mut friend_personas = self
                    .friend_personas
                    .lock()
                    .expect("friend personas poisoned");
                for friend in msg.friends {
                    if friend.friendid == self_id {
                        match self_persona.as_mut() {
                            Some(existing) => {
                                if !friend.player_name.is_empty() {
                                    existing.player_name = friend.player_name;
                                }
                                if friend.has_persona_state {
                                    existing.persona_state = friend.persona_state;
                                }
                                if friend.has_game {
                                    existing.game_played_app_id = friend.game_played_app_id;
                                }
                                if !friend.game_name.is_empty() {
                                    existing.game_name = friend.game_name;
                                }
                                if friend.gameid != 0 {
                                    existing.gameid = friend.gameid;
                                }
                                if !friend.avatar_hash.is_empty() {
                                    existing.avatar_hash = friend.avatar_hash;
                                }
                                if !friend.rich_presence.is_empty() {
                                    existing.rich_presence = friend.rich_presence;
                                }
                            }
                            None => *self_persona = Some(friend),
                        }
                    } else {
                        let slot = friend_personas.entry(friend.friendid).or_default();
                        slot.sid = friend.friendid;
                        if !friend.player_name.is_empty() {
                            slot.player_name = friend.player_name;
                        }
                        if friend.has_persona_state {
                            slot.persona_state = friend.persona_state;
                        }
                        if friend.has_game {
                            slot.game_played_app_id = friend.game_played_app_id;
                        }
                        if !friend.game_name.is_empty() {
                            slot.game_name = friend.game_name;
                        }
                        if friend.gameid != 0 {
                            slot.gameid = friend.gameid;
                        }
                        if !friend.avatar_hash.is_empty() {
                            slot.avatar_hash = friend.avatar_hash;
                        }
                        if !friend.rich_presence.is_empty() {
                            slot.rich_presence = friend.rich_presence;
                        }
                    }
                }
                InboundAction::PersonaState(count)
            }
            EMsg::SERVICE_METHOD | EMsg::SERVICE_METHOD_SEND_TO_CLIENT => {
                if header
                    .target_job_name
                    .starts_with("FriendMessagesClient.IncomingMessage")
                {
                    if let Some(note) =
                        crate::pb::cfriendmessages::CFriendMessagesIncomingMessageNotification::deserialize(body)
                    {
                        let is_text = note.chat_entry_type
                            == crate::pb::cfriendmessages::CHAT_ENTRY_TYPE_TEXT
                            && !note.message.is_empty();
                        let is_typing = note.chat_entry_type
                            == crate::pb::cfriendmessages::CHAT_ENTRY_TYPE_TYPING
                            && !note.local_echo;
                        if is_text || is_typing {
                            self.push_incoming_message(IncomingFriendMessage {
                                friend_id: note.steamid_friend,
                                from_self: note.local_echo,
                                message: note.message,
                                timestamp: note.rtime32_server_timestamp,
                                ordinal: note.ordinal,
                                chat_entry_type: note.chat_entry_type,
                            });
                        }
                    }
                }
                InboundAction::ClientMessage
            }
            _ => InboundAction::ClientMessage,
        }
    }

    pub fn license_list(&self) -> Vec<License> {
        self.license_list
            .lock()
            .expect("license list poisoned")
            .clone()
    }

    pub fn friends_list(&self) -> Vec<u64> {
        self.friends
            .lock()
            .expect("friends list poisoned")
            .iter()
            .filter_map(|(sid, relationship)| (*relationship == 3).then_some(*sid))
            .collect()
    }

    pub fn self_persona(&self) -> Option<PersonaStateFriend> {
        self.self_persona
            .lock()
            .expect("self persona poisoned")
            .clone()
    }

    pub fn friend_personas(&self) -> Vec<FriendPersonaSnapshot> {
        self.friend_personas
            .lock()
            .expect("friend personas poisoned")
            .values()
            .filter(|snapshot| !snapshot.player_name.is_empty())
            .cloned()
            .collect()
    }

    pub fn push_incoming_message(&self, message: IncomingFriendMessage) {
        self.incoming_messages
            .lock()
            .expect("incoming messages poisoned")
            .push(message);
    }

    pub fn drain_incoming_messages(&self) -> Vec<IncomingFriendMessage> {
        std::mem::take(
            &mut *self
                .incoming_messages
                .lock()
                .expect("incoming messages poisoned"),
        )
    }
}

pub fn parse_cmsg_multi(body: &[u8]) -> Option<CMsgMultiBody> {
    let mut reader = crate::proto_wire::Reader::new(body);
    let mut multi = CMsgMultiBody::default();
    while !reader.eof() {
        let Some(tag) = reader.next_tag() else {
            return reader.ok().then_some(multi);
        };
        match tag.field_number {
            1 => multi.size_unzipped = reader.u32()?,
            2 => multi.message_body = reader.bytes()?.to_vec(),
            _ => {
                if !reader.skip(tag.wire_type) {
                    return None;
                }
            }
        }
    }
    Some(multi)
}

pub fn decode_multi_records(body: &[u8]) -> Option<Vec<Vec<u8>>> {
    let multi = parse_cmsg_multi(body)?;
    let records = if multi.size_unzipped > 0 {
        gunzip_or_zlib(&multi.message_body, multi.size_unzipped as usize)?
    } else {
        multi.message_body
    };

    let mut out = Vec::new();
    let mut offset = 0usize;
    while offset + 4 <= records.len() {
        let inner_len = crate::wire_format::read_u32_le(&records[offset..]) as usize;
        offset += 4;
        if inner_len == 0 || offset + inner_len > records.len() {
            return None;
        }
        out.push(records[offset..offset + inner_len].to_vec());
        offset += inner_len;
    }
    (offset == records.len()).then_some(out)
}

fn gunzip_or_zlib(compressed: &[u8], expected_size: usize) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(expected_size);
    if GzDecoder::new(compressed).read_to_end(&mut out).is_ok() && !out.is_empty() {
        return Some(out);
    }
    out.clear();
    if ZlibDecoder::new(compressed).read_to_end(&mut out).is_ok() && !out.is_empty() {
        return Some(out);
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::proto_wire::{WireType, Writer};
    use flate2::write::GzEncoder;
    use flate2::Compression;
    use std::io::Write;

    #[test]
    fn service_method_call_sets_authed_and_non_authed_emsgs() {
        let core = CMClientCore::default();
        core.steam_id.store(123, Ordering::Relaxed);
        core.session_id.store(7, Ordering::Relaxed);
        let authed = crate::proto_envelope::decode_proto_envelope(&core.build_service_method_call(
            "Player.GetOwnedGames#1",
            true,
            55,
            b"req",
        ))
        .unwrap();
        assert_eq!(authed.emsg, EMsg::SERVICE_METHOD_CALL_FROM_CLIENT);
        assert_eq!(authed.header.steamid, 123);
        assert_eq!(authed.header.client_sessionid, 7);
        assert_eq!(authed.header.jobid_source, 55);
        assert_eq!(authed.body, b"req");

        let non = crate::proto_envelope::decode_proto_envelope(&core.build_service_method_call(
            "Authentication.Begin#1",
            false,
            56,
            b"req",
        ))
        .unwrap();
        assert_eq!(non.emsg, EMsg::SERVICE_METHOD_CALL_FROM_CLIENT_NON_AUTHED);
        // Matches C++: header carries current steamid/session even on non-authed
        // calls (post-logon pre-existing identity is harmless; pre-logon both are 0).
        assert_eq!(non.header.steamid, 123);
        assert_eq!(non.header.client_sessionid, 7);
    }

    #[test]
    fn cmsg_multi_decodes_plain_and_gzip_records() {
        let first = encode_proto_envelope(EMsg::CLIENT_HELLO, &CMsgProtoBufHeader::default(), b"a");
        let second = encode_proto_envelope(
            EMsg::CLIENT_FRIENDS_LIST,
            &CMsgProtoBufHeader::default(),
            b"b",
        );
        let mut records = Vec::new();
        records.extend_from_slice(&(first.len() as u32).to_le_bytes());
        records.extend_from_slice(&first);
        records.extend_from_slice(&(second.len() as u32).to_le_bytes());
        records.extend_from_slice(&second);

        let mut body = Vec::new();
        {
            let mut writer = Writer::new(&mut body);
            writer.bytes_field(2, &records);
        }
        assert_eq!(
            decode_multi_records(&body).unwrap(),
            vec![first.clone(), second.clone()]
        );

        let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
        encoder.write_all(&records).unwrap();
        let zipped = encoder.finish().unwrap();
        let mut zipped_body = Vec::new();
        {
            let mut writer = Writer::new(&mut zipped_body);
            writer.uint32_field(1, records.len() as u32);
            writer.bytes_field(2, &zipped);
        }
        assert_eq!(
            decode_multi_records(&zipped_body).unwrap(),
            vec![first, second]
        );
    }

    #[test]
    fn lifecycle_builders_match_cpp_session_flow() {
        let core = CMClientCore::default();
        let hello = core.build_client_hello();
        assert_eq!(hello.emsg, EMsg::CLIENT_HELLO);

        assert!(core
            .build_logon_with_refresh_token("refresh", "ada", 0)
            .is_none());
        core.set_state(ClientState::Connected);
        let logon = core
            .build_logon_with_refresh_token("refresh", "ada", 123)
            .unwrap();
        assert_eq!(logon.emsg, EMsg::CLIENT_LOGON);
        let decoded = crate::proto_envelope::decode_proto_envelope(&logon.wire).unwrap();
        assert_eq!(decoded.header.steamid, 0x0110_0001_0000_0000);
        assert!(logon
            .body
            .windows("refresh".len())
            .any(|window| window == b"refresh"));
        assert!(core
            .build_logon_with_refresh_token("refresh", "", 123)
            .is_some());

        assert!(core.build_logoff().is_none());
        core.set_state(ClientState::LoggedOn);
        assert_eq!(core.build_logoff().unwrap().emsg, EMsg::CLIENT_LOG_OFF);
    }

    #[test]
    fn logon_response_without_supplied_steamid_uses_header_steamid() {
        let core = CMClientCore::default();
        let mut body = Vec::new();
        Writer::new(&mut body).int32_field(1, 1);
        let header = CMsgProtoBufHeader {
            steamid: 76561198000000001,
            client_sessionid: 42,
            ..Default::default()
        };
        assert_eq!(
            core.route_inbound(EMsg::CLIENT_LOGON_RESPONSE, &header, &body),
            InboundAction::LogonOk
        );
        assert_eq!(core.steam_id(), 76561198000000001);
        assert_eq!(core.session_id(), 42);
    }

    #[test]
    fn logon_response_updates_session_identity() {
        let core = CMClientCore::default();
        let mut body = Vec::new();
        {
            let mut w = Writer::new(&mut body);
            w.int32_field(1, 1);
            w.tag(20, WireType::Fixed64);
            w.raw_bytes(&765u64.to_le_bytes());
            w.fixed32_field(5, 1_700_000_000);
            w.uint64_field(31, 99);
        }
        let header = CMsgProtoBufHeader {
            steamid: 999,
            client_sessionid: 42,
            ..Default::default()
        };
        assert_eq!(
            core.route_inbound(EMsg::CLIENT_LOGON_RESPONSE, &header, &body),
            InboundAction::LogonOk
        );
        assert_eq!(core.state(), ClientState::LoggedOn);
        assert_eq!(core.steam_id(), 765);
        assert_eq!(core.session_id(), 42);

        assert_eq!(
            core.route_inbound(EMsg::CLIENT_LOGGED_OFF, &CMsgProtoBufHeader::default(), &[]),
            InboundAction::LoggedOff
        );
        assert_eq!(core.state(), ClientState::Connected);
        assert_eq!(core.steam_id(), 0);
        assert_eq!(core.session_id(), 0);
    }

    #[test]
    fn routes_license_friends_and_playing_state_pushes() {
        let core = CMClientCore::default();
        let mut lic = Vec::new();
        Writer::new(&mut lic).uint32_field(1, 100);
        let mut license_body = Vec::new();
        Writer::new(&mut license_body).submessage_field(2, &lic);
        assert_eq!(
            core.route_inbound(
                EMsg::CLIENT_LICENSE_LIST,
                &CMsgProtoBufHeader::default(),
                &license_body
            ),
            InboundAction::LicenseList(1)
        );
        assert_eq!(core.license_list()[0].package_id, 100);

        let mut friend = Vec::new();
        {
            let mut w = Writer::new(&mut friend);
            w.fixed64_field(1, 555);
            w.uint32_field(2, 3);
        }
        let mut blocked_friend = Vec::new();
        {
            let mut w = Writer::new(&mut blocked_friend);
            w.fixed64_field(1, 999);
            w.uint32_field(2, 1);
        }
        let mut friends_body = Vec::new();
        {
            let mut w = Writer::new(&mut friends_body);
            w.bool_field(1, false);
            w.submessage_field(2, &friend);
            w.submessage_field(2, &blocked_friend);
        }
        assert_eq!(
            core.route_inbound(
                EMsg::CLIENT_FRIENDS_LIST,
                &CMsgProtoBufHeader::default(),
                &friends_body
            ),
            InboundAction::FriendsList(2)
        );
        assert_eq!(core.friends_list(), [555]);
    }

    #[test]
    fn friend_persona_snapshots_exclude_empty_names_like_cpp() {
        let core = logged_on_core();
        let mut named = Vec::new();
        {
            let mut w = Writer::new(&mut named);
            w.fixed64_field(1, 111);
            w.string_field(15, "Ada");
        }
        let mut unnamed = Vec::new();
        Writer::new(&mut unnamed).fixed64_field(1, 222);
        let mut body = Vec::new();
        {
            let mut w = Writer::new(&mut body);
            w.submessage_field(2, &named);
            w.submessage_field(2, &unnamed);
        }
        assert_eq!(
            core.route_inbound(
                EMsg::CLIENT_PERSONA_STATE,
                &CMsgProtoBufHeader::default(),
                &body
            ),
            InboundAction::PersonaState(2)
        );
        let personas = core.friend_personas();
        assert_eq!(personas.len(), 1);
        assert_eq!(personas[0].sid, 111);
    }

    #[test]
    fn incremental_friend_removal_and_persona_partial_updates_match_cpp() {
        let core = logged_on_core();
        let mut add = Vec::new();
        {
            let mut friend = Vec::new();
            let mut w = Writer::new(&mut friend);
            w.fixed64_field(1, 333);
            w.uint32_field(2, 3);
            Writer::new(&mut add).submessage_field(2, &friend);
        }
        assert_eq!(
            core.route_inbound(
                EMsg::CLIENT_FRIENDS_LIST,
                &CMsgProtoBufHeader::default(),
                &add
            ),
            InboundAction::FriendsList(1)
        );
        assert_eq!(core.friends_list(), [333]);

        let mut remove = Vec::new();
        {
            let mut friend = Vec::new();
            let mut w = Writer::new(&mut friend);
            w.fixed64_field(1, 333);
            w.uint32_field(2, 0);
            let mut w = Writer::new(&mut remove);
            w.bool_field(1, true);
            w.submessage_field(2, &friend);
        }
        assert_eq!(
            core.route_inbound(
                EMsg::CLIENT_FRIENDS_LIST,
                &CMsgProtoBufHeader::default(),
                &remove
            ),
            InboundAction::FriendsList(0)
        );
        assert!(core.friends_list().is_empty());

        let mut first_friend = Vec::new();
        {
            let mut w = Writer::new(&mut first_friend);
            w.fixed64_field(1, 444);
            w.string_field(15, "Grace");
            w.bytes_field(31, &[9, 9]);
        }
        let mut first_body = Vec::new();
        Writer::new(&mut first_body).submessage_field(2, &first_friend);
        core.route_inbound(
            EMsg::CLIENT_PERSONA_STATE,
            &CMsgProtoBufHeader::default(),
            &first_body,
        );

        let mut partial_friend = Vec::new();
        {
            let mut w = Writer::new(&mut partial_friend);
            w.fixed64_field(1, 444);
            w.uint32_field(2, 2);
        }
        let mut partial_body = Vec::new();
        Writer::new(&mut partial_body).submessage_field(2, &partial_friend);
        core.route_inbound(
            EMsg::CLIENT_PERSONA_STATE,
            &CMsgProtoBufHeader::default(),
            &partial_body,
        );
        let persona = core.friend_personas().pop().unwrap();
        assert_eq!(persona.player_name, "Grace");
        assert_eq!(persona.avatar_hash, [9, 9]);
        assert_eq!(persona.persona_state, 2);
    }

    #[test]
    fn outbound_persona_and_friend_requests_match_cpp_emsgs() {
        let core = logged_on_core();
        let persona = core.build_set_persona_state(1).unwrap();
        assert_eq!(persona.emsg, EMsg::CLIENT_CHANGE_STATUS);
        assert_eq!(
            persona.body,
            CMsgClientChangeStatus {
                persona_state: 1,
                player_name: String::new(),
                persona_set_by_user: true,
                need_persona_response: true,
            }
            .serialize()
        );

        let request = core
            .build_request_friend_personas(&[0, 123, 456], 0x47)
            .unwrap();
        assert_eq!(request.emsg, EMsg::CLIENT_REQUEST_FRIEND_DATA);
        assert!(request.body.windows(2).any(|w| w == [0x08, 0x47]));

        let self_request = core.build_request_user_persona().unwrap();
        assert_eq!(self_request.emsg, EMsg::CLIENT_REQUEST_FRIEND_DATA);
    }

    #[test]
    fn free_license_response_is_delivered_to_its_job() {
        let core = logged_on_core();
        let header = CMsgProtoBufHeader {
            jobid_target: 50,
            ..Default::default()
        };
        assert!(matches!(
            core.route_inbound(EMsg::CLIENT_REQUEST_FREE_LICENSE_RESPONSE, &header, &[]),
            InboundAction::DeliverJob(_)
        ));
    }

    fn logged_on_core() -> CMClientCore {
        let core = CMClientCore::default();
        core.state
            .store(ClientState::LoggedOn as u8, Ordering::Relaxed);
        core.steam_id.store(7656119, Ordering::Relaxed);
        core.session_id.store(42, Ordering::Relaxed);
        core
    }
}
