use crate::base64;
use crate::pb::cauthentication::{
    AllowedConfirmation, BeginAuthSessionViaCredentialsRequest, BeginAuthSessionViaQrRequest, EAuthSessionGuardType, EAuthTokenPlatformType,
    ESessionPersistence, GetPasswordRsaPublicKeyRequest, GetPasswordRsaPublicKeyResponse,
    PollAuthSessionStatusRequest,
    UpdateAuthSessionWithSteamGuardCodeRequest,
};
use crate::rsa_password::rsa_pkcs1v15_encrypt_password_with_hex_key;

pub const AUTH_WEBSITE_ID: &str = "Client";
pub const DEFAULT_WINDOWS_OS_TYPE: i32 = 16;
#[derive(Clone, Debug, Eq, PartialEq)]
pub struct AuthSessionResult {
    pub success: bool,
    pub eresult: i32,
    pub error_message: String,
    pub account_name: String,
    pub refresh_token: String,
    pub access_token: String,
    pub new_guard_data: String,
    pub steamid: u64,
    pub had_remote_interaction: bool,
    pub agreement_session_url: String,
}

impl Default for AuthSessionResult {
    fn default() -> Self {
        Self {
            success: false,
            eresult: 2,
            error_message: String::new(),
            account_name: String::new(),
            refresh_token: String::new(),
            access_token: String::new(),
            new_guard_data: String::new(),
            steamid: 0,
            had_remote_interaction: false,
            agreement_session_url: String::new(),
        }
    }
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct CredentialsAuthConfig {
    pub username: String,
    pub password: String,
    pub device_friendly_name: String,
    pub guard_data: String,
    pub persistent_session: bool,
}

impl Default for CredentialsAuthConfig {
    fn default() -> Self {
        Self {
            username: String::new(),
            password: String::new(),
            device_friendly_name: "WN-Steam-Client".to_string(),
            guard_data: String::new(),
            persistent_session: true,
        }
    }
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct QrAuthConfig {
    pub device_friendly_name: String,
}

impl Default for QrAuthConfig {
    fn default() -> Self {
        Self {
            device_friendly_name: "WN-Steam-Client".to_string(),
        }
    }
}

pub fn secure_clear_string(s: &mut String) {
    if !s.is_empty() {
        // Zero bytes are valid UTF-8, so the String remains well-formed until
        // `clear` drops its logical contents.
        let bytes = unsafe { s.as_bytes_mut() };
        for byte in bytes {
            *byte = 0;
        }
    }
    s.clear();
}

pub fn build_password_rsa_request(
    config: &CredentialsAuthConfig,
) -> GetPasswordRsaPublicKeyRequest {
    GetPasswordRsaPublicKeyRequest {
        account_name: config.username.clone(),
    }
}

pub fn build_credentials_begin_request(
    config: &mut CredentialsAuthConfig,
    key: &GetPasswordRsaPublicKeyResponse,
) -> Result<BeginAuthSessionViaCredentialsRequest, AuthSessionResult> {
    let encrypted = rsa_pkcs1v15_encrypt_password_with_hex_key(
        &config.password,
        &key.publickey_mod,
        &key.publickey_exp,
    );
    secure_clear_string(&mut config.password);
    let Some(encrypted) = encrypted else {
        return Err(AuthSessionResult {
            error_message: "password RSA encryption failed".to_string(),
            ..Default::default()
        });
    };

    let guard_data = std::mem::take(&mut config.guard_data);
    let mut req = BeginAuthSessionViaCredentialsRequest {
        account_name: config.username.clone(),
        encrypted_password: base64::encode(&encrypted),
        encryption_timestamp: key.timestamp,
        website_id: AUTH_WEBSITE_ID.to_string(),
        persistence: if config.persistent_session {
            ESessionPersistence::Persistent
        } else {
            ESessionPersistence::Ephemeral
        },
        guard_data,
        ..Default::default()
    };
    req.device_details.device_friendly_name = config.device_friendly_name.clone();
    req.device_details.platform_type = EAuthTokenPlatformType::SteamClient;
    req.device_details.os_type = DEFAULT_WINDOWS_OS_TYPE;
    Ok(req)
}

pub fn choose_guard_confirmation(confirmations: &[AllowedConfirmation]) -> EAuthSessionGuardType {
    confirmations
        .iter()
        .find(|confirmation| {
            confirmation.confirmation_type == EAuthSessionGuardType::DeviceConfirmation
        })
        .or_else(|| {
            confirmations.iter().find(|confirmation| {
                matches!(
                    confirmation.confirmation_type,
                    EAuthSessionGuardType::DeviceCode | EAuthSessionGuardType::EmailCode
                )
            })
        })
        .or_else(|| {
            confirmations
                .iter()
                .find(|confirmation| confirmation.confirmation_type == EAuthSessionGuardType::None)
        })
        .map(|confirmation| confirmation.confirmation_type)
        .unwrap_or(EAuthSessionGuardType::None)
}

pub fn build_guard_code_request(
    client_id: u64,
    steamid: u64,
    code_type: EAuthSessionGuardType,
    code: String,
) -> UpdateAuthSessionWithSteamGuardCodeRequest {
    UpdateAuthSessionWithSteamGuardCodeRequest {
        client_id,
        steamid,
        code,
        code_type,
    }
}

pub fn build_poll_request(client_id: u64, request_id: Vec<u8>) -> PollAuthSessionStatusRequest {
    PollAuthSessionStatusRequest {
        client_id,
        request_id,
        token_to_revoke: 0,
    }
}

pub fn build_qr_begin_request(config: &QrAuthConfig) -> BeginAuthSessionViaQrRequest {
    let mut req = BeginAuthSessionViaQrRequest {
        device_friendly_name: config.device_friendly_name.clone(),
        platform_type: EAuthTokenPlatformType::SteamClient,
        website_id: AUTH_WEBSITE_ID.to_string(),
        ..Default::default()
    };
    req.device_details.device_friendly_name = config.device_friendly_name.clone();
    req.device_details.platform_type = EAuthTokenPlatformType::SteamClient;
    req.device_details.os_type = DEFAULT_WINDOWS_OS_TYPE;
    req
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::proto_wire::Writer;
    use rand::rngs::OsRng;
    use rsa::traits::PublicKeyParts;

    #[test]
    fn default_auth_configs_match_cpp_defaults() {
        assert_eq!(
            CredentialsAuthConfig::default().device_friendly_name,
            "WN-Steam-Client"
        );
        assert!(CredentialsAuthConfig::default().persistent_session);
        assert_eq!(
            QrAuthConfig::default().device_friendly_name,
            "WN-Steam-Client"
        );
    }

    #[test]
    fn credentials_begin_request_matches_desktop_client_shape() {
        let private = rsa::RsaPrivateKey::new(&mut OsRng, 1024).unwrap();
        let public = private.to_public_key();
        let key = GetPasswordRsaPublicKeyResponse {
            publickey_mod: hex_encode(&public.n().to_bytes_be()),
            publickey_exp: hex_encode(&public.e().to_bytes_be()),
            timestamp: 123,
        };
        let mut config = CredentialsAuthConfig {
            username: "ada".into(),
            password: "correct horse".into(),
            device_friendly_name: "WN".into(),
            guard_data: "guard".into(),
            persistent_session: false,
        };

        let req = build_credentials_begin_request(&mut config, &key).unwrap();

        assert_eq!(req.account_name, "ada");
        assert_eq!(req.encryption_timestamp, 123);
        assert!(!req.encrypted_password.is_empty());
        assert_eq!(req.website_id, "Client");
        assert_eq!(req.persistence, ESessionPersistence::Ephemeral);
        assert_eq!(
            req.device_details.platform_type,
            EAuthTokenPlatformType::SteamClient
        );
        assert_eq!(req.device_details.os_type, DEFAULT_WINDOWS_OS_TYPE);
        assert_eq!(req.guard_data, "guard");
        assert!(config.password.is_empty());
        assert!(config.guard_data.is_empty());
    }

    #[test]
    fn guard_confirmation_preference_matches_cpp() {
        let confirmations = [
            AllowedConfirmation {
                confirmation_type: EAuthSessionGuardType::EmailCode,
                associated_message: String::new(),
            },
            AllowedConfirmation {
                confirmation_type: EAuthSessionGuardType::DeviceConfirmation,
                associated_message: String::new(),
            },
        ];
        assert_eq!(
            choose_guard_confirmation(&confirmations),
            EAuthSessionGuardType::DeviceConfirmation
        );

        let confirmations = [AllowedConfirmation {
            confirmation_type: EAuthSessionGuardType::DeviceCode,
            associated_message: String::new(),
        }];
        assert_eq!(
            choose_guard_confirmation(&confirmations),
            EAuthSessionGuardType::DeviceCode
        );
        assert_eq!(choose_guard_confirmation(&[]), EAuthSessionGuardType::None);
    }

    #[test]
    fn qr_begin_request_uses_steam_client_audience() {
        let req = build_qr_begin_request(&QrAuthConfig {
            device_friendly_name: "Deck".into(),
        });
        assert_eq!(req.device_friendly_name, "Deck");
        assert_eq!(req.platform_type, EAuthTokenPlatformType::SteamClient);
        assert_eq!(req.website_id, "Client");
        assert_eq!(
            req.device_details.platform_type,
            EAuthTokenPlatformType::SteamClient
        );
        assert_eq!(req.device_details.os_type, DEFAULT_WINDOWS_OS_TYPE);
    }

    #[test]
    fn request_builders_serialize_expected_identity_fields() {
        let rsa_req = build_password_rsa_request(&CredentialsAuthConfig {
            username: "user".into(),
            ..Default::default()
        });
        assert_eq!(rsa_req.serialize(), {
            let mut out = Vec::new();
            Writer::new(&mut out).string_field(1, "user");
            out
        });

        let poll = build_poll_request(42, vec![1, 2, 3]);
        assert_eq!(poll.client_id, 42);
        assert_eq!(poll.request_id, [1, 2, 3]);

        let guard = build_guard_code_request(
            7,
            765,
            EAuthSessionGuardType::EmailCode,
            "12345".to_string(),
        );
        assert_eq!(guard.client_id, 7);
        assert_eq!(guard.steamid, 765);
        assert_eq!(guard.code_type, EAuthSessionGuardType::EmailCode);
    }

    fn hex_encode(bytes: &[u8]) -> String {
        const HEX: &[u8; 16] = b"0123456789abcdef";
        let mut out = String::with_capacity(bytes.len() * 2);
        for b in bytes {
            out.push(HEX[(b >> 4) as usize] as char);
            out.push(HEX[(b & 0x0f) as usize] as char);
        }
        out
    }
}
