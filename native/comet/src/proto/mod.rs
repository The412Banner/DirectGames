// @generated

pub mod galaxy_common_protocols_connection;
pub mod galaxy_common_protocols_peer_common;
pub mod galaxy_common_protocols_peer_to_peer;
pub mod galaxy_common_protocols_peer_to_server;
pub mod galaxy_protocols_communication_service;
pub mod galaxy_protocols_overlay_for_client;
pub mod galaxy_protocols_overlay_for_peer;
pub mod galaxy_protocols_overlay_for_service;
pub mod galaxy_protocols_webbroker_service;
pub mod gog_protocols_pb;

pub mod common_utils {
    pub struct ProtoPayload {
        pub header: super::gog_protocols_pb::Header,
        pub payload: Vec<u8>,
    }
}
