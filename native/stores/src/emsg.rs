#[derive(Clone, Copy, Debug, Default, Eq, Hash, PartialEq)]
#[repr(transparent)]
pub struct EMsg(pub u32);

impl EMsg {
    pub const INVALID: Self = Self(0);
    pub const MULTI: Self = Self(1);
    pub const CHANNEL_ENCRYPT_REQUEST: Self = Self(1303);
    pub const CHANNEL_ENCRYPT_RESPONSE: Self = Self(1304);
    pub const CHANNEL_ENCRYPT_RESULT: Self = Self(1305);
    pub const CLIENT_HELLO: Self = Self(9805);
    pub const CLIENT_LOGON: Self = Self(5514);
    pub const CLIENT_LOGON_RESPONSE: Self = Self(751);
    pub const CLIENT_LOG_OFF: Self = Self(706);
    pub const CLIENT_LOGGED_OFF: Self = Self(757);
    pub const CLIENT_HEART_BEAT: Self = Self(703);
    pub const CLIENT_CHANGE_STATUS: Self = Self(716);
    pub const CLIENT_REQUEST_FRIEND_DATA: Self = Self(815);
    pub const CLIENT_SERVER_UNAVAILABLE: Self = Self(5500);
    pub const CLIENT_PERSONA_STATE: Self = Self(766);
    pub const CLIENT_FRIENDS_LIST: Self = Self(767);
    /// Steam level lookup for any set of account ids (verified against JavaSteam `EMsg.java`).
    pub const CLIENT_ACCOUNT_INFO: Self = Self(768);
    pub const CLIENT_LICENSE_LIST: Self = Self(780);
    /// Free/F2P/demo license grant (verified against JavaSteam `EMsg.java`).
    pub const CLIENT_REQUEST_FREE_LICENSE: Self = Self(5572);
    pub const CLIENT_REQUEST_FREE_LICENSE_RESPONSE: Self = Self(5573);
    pub const CLIENT_PICS_PRODUCT_INFO_REQUEST: Self = Self(8903);
    pub const CLIENT_PICS_PRODUCT_INFO_RESPONSE: Self = Self(8904);
    pub const CLIENT_PICS_ACCESS_TOKEN_REQUEST: Self = Self(8905);
    pub const CLIENT_PICS_ACCESS_TOKEN_RESPONSE: Self = Self(8906);
    pub const CLIENT_GET_APP_OWNERSHIP_TICKET: Self = Self(857);
    pub const CLIENT_GET_APP_OWNERSHIP_TICKET_RESPONSE: Self = Self(858);
    pub const CLIENT_REQUEST_ENCRYPTED_APP_TICKET: Self = Self(5526);
    pub const CLIENT_REQUEST_ENCRYPTED_APP_TICKET_RESPONSE: Self = Self(5527);
    pub const CLIENT_GET_DEPOT_DECRYPTION_KEY: Self = Self(5438);
    pub const CLIENT_GET_DEPOT_DECRYPTION_KEY_RESPONSE: Self = Self(5439);
    pub const CLIENT_GET_USER_STATS: Self = Self(818);
    pub const CLIENT_GET_USER_STATS_RESPONSE: Self = Self(819);
    pub const CLIENT_STORE_USER_STATS_2: Self = Self(5466);
    pub const CLIENT_STORE_USER_STATS_RESPONSE: Self = Self(5467);
    pub const SERVICE_METHOD: Self = Self(146);
    pub const SERVICE_METHOD_CALL_FROM_CLIENT: Self = Self(151);
    pub const SERVICE_METHOD_RESPONSE: Self = Self(147);
    pub const SERVICE_METHOD_SEND_TO_CLIENT: Self = Self(152);
    pub const SERVICE_METHOD_CALL_FROM_CLIENT_NON_AUTHED: Self = Self(9804);
}

pub const EMSG_PROTO_FLAG: u32 = 0x8000_0000;
pub const EMSG_MASK: u32 = 0x7fff_ffff;

pub const fn has_proto_flag(raw: u32) -> bool {
    (raw & EMSG_PROTO_FLAG) != 0
}

pub const fn strip_proto_flag(raw: u32) -> EMsg {
    EMsg(raw & EMSG_MASK)
}

pub const fn with_proto_flag(msg: EMsg) -> u32 {
    msg.0 | EMSG_PROTO_FLAG
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn free_license_emsgs_match_steamkit() {
        // JavaSteam EMsg.java: ClientRequestFreeLicense(5572) / ...Response(5573).
        assert_eq!(EMsg::CLIENT_REQUEST_FREE_LICENSE.0, 5572);
        assert_eq!(EMsg::CLIENT_REQUEST_FREE_LICENSE_RESPONSE.0, 5573);
    }
}
