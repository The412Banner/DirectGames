//! The game stores of DirectGames (`shop`), on Bannerlator's engine for Steam and for downloads.
//!
//! Derived from the `wn-steam-client` crate of the WinNative project
//! (GPL-3.0-or-later); see `../NOTICE.md` for provenance and the list of
//! modifications. What only Bannerlator's own app needed (its JNI, the bridge for Wine,
//! lobbies, profiles, workshop) is not here.

#![allow(clippy::missing_safety_doc, clippy::result_large_err)]

pub mod auth_session;
pub mod base64;
pub mod cdn_client;
pub mod cm_client;
pub mod cm_runtime;
pub mod cm_server;
pub mod cm_server_list;
pub mod cmsg_protobuf_header;
pub mod content_manifest;
pub mod crypto;
pub mod depot_chunk;
pub mod depot_writer;
pub mod emsg;
pub mod encrypted_channel;
pub mod fetch_core;
pub mod heartbeat;
pub mod job_manager;
pub mod md5_small;
pub mod pb;
pub mod proto_envelope;
pub mod proto_wire;
pub mod rsa_password;
pub mod seven;
pub mod shop;
pub mod steam_directory;
pub mod store_dl;
pub mod transport;
pub mod vdf;
pub mod wire_format;
pub mod ws_connection;
