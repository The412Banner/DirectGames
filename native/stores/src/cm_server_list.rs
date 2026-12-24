use crate::cm_server::{CmServer, CmTransport};

pub fn hardcoded_fallback_servers() -> Vec<CmServer> {
    const FALLBACK: &[(&str, &str)] = &[
        ("ext1-sea1.steamserver.net", "sea1"),
        ("ext2-sea1.steamserver.net", "sea1"),
        ("ext1-iad1.steamserver.net", "iad1"),
        ("ext2-iad1.steamserver.net", "iad1"),
        ("ext1-fra1.steamserver.net", "fra1"),
        ("ext2-fra1.steamserver.net", "fra1"),
        ("ext1-lax1.steamserver.net", "lax1"),
        ("ext1-sgp1.steamserver.net", "sgp1"),
    ];
    FALLBACK
        .iter()
        .map(|(host, dc)| CmServer {
            endpoint: format!("{host}:443"),
            host: (*host).to_string(),
            port: 443,
            transport: CmTransport::WebSocket,
            realm: "steamglobal".to_string(),
            datacenter: (*dc).to_string(),
            load: 0,
            weighted_load: 0.0,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fallback_servers_are_websocket_urls() {
        let servers = hardcoded_fallback_servers();
        assert!(!servers.is_empty());
        assert!(servers
            .iter()
            .all(|s| s.websocket_url().starts_with("wss://")));
    }

}
