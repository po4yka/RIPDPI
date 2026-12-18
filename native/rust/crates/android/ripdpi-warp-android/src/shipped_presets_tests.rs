//! Parity between the WARP obfuscation presets that the application ships and the native runtime.

use std::io;
use std::sync::Arc;
use std::time::Duration;

use base64::{Engine as _, engine::general_purpose::STANDARD};
use boringtun::noise::{Tunn, TunnResult};
use boringtun::x25519::{PublicKey, StaticSecret};
use ripdpi_warp_core::{ResolvedWarpRuntimeConfig, WarpAmneziaConfig, WarpRuntime};
use serde_json::json;
use tokio::net::UdpSocket;
use tokio::time::timeout;

const SHIPPED_PRESETS: &str = include_str!(concat!(
    env!("CARGO_MANIFEST_DIR"),
    "/../../../../../core/data/settings/src/main/assets/integrations/amnezia-payloadgen-presets.json"
));

fn ensure(holds: bool, id: &serde_json::Value, what: &str) -> io::Result<()> {
    if holds { Ok(()) } else { Err(io::Error::other(format!("{id}: {what}"))) }
}

/// # Cancel safety:
/// NOT cancel-safe: dropping this test during peer I/O or readiness sleep can detach its runtime task.
/// Each bounded exchange is followed by stop and join.
#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn shipped_warp_presets_authenticate_with_plain_wireguard_and_reserved_bytes() {
    let catalog: serde_json::Value = serde_json::from_str(SHIPPED_PRESETS).expect("shipped preset catalog");
    let client_private = StaticSecret::from([7; 32]);
    let peer_private = StaticSecret::from([9; 32]);
    for definition in catalog["presets"].as_array().expect("preset list") {
        let mut fields = definition.as_object().expect("preset").clone();
        let id = fields.remove("id").expect("preset id");
        fields.remove("label");
        fields.insert("enabled".into(), json!(id != "random"));
        fields.insert("wireProfile".into(), json!("awg-3.1-ranges-v1"));
        let amnezia: WarpAmneziaConfig = serde_json::from_value(fields.into()).expect("complete shipped preset");
        let socket = UdpSocket::bind("127.0.0.1:0").await.expect("peer");
        let port = socket.local_addr().expect("peer address").port();
        let config: ResolvedWarpRuntimeConfig = serde_json::from_value(json!({
            "enabled": true,
            "profileId": "test",
            "accountKind": "free",
            "deviceId": "device",
            "accessToken": "token",
            "clientId": STANDARD.encode([1, 2, 3]),
            "privateKey": STANDARD.encode(client_private.to_bytes()),
            "publicKey": STANDARD.encode(PublicKey::from(&client_private).as_bytes()),
            "peerPublicKey": STANDARD.encode(PublicKey::from(&peer_private).as_bytes()),
            "interfaceAddressV4": "172.16.0.2/32",
            "interfaceAddressV6": null,
            "endpoint": { "host": "127.0.0.1", "ipv4": "127.0.0.1", "ipv6": null, "port": port, "source": "manual" },
            "routeMode": "all",
            "routeHosts": "",
            "builtInRulesEnabled": false,
            "endpointSelectionMode": "manual",
            "manualEndpoint": { "host": "127.0.0.1", "ipv4": "127.0.0.1", "ipv6": "", "port": port },
            "scannerEnabled": false,
            "scannerParallelism": 0,
            "scannerMaxRttMs": 0,
            "amnezia": amnezia,
            "localSocksHost": "127.0.0.1",
            "localSocksPort": 0,
            "mtu": 1280,
        }))
        .expect("runtime config");
        let runtime = WarpRuntime::new(config);
        let mut worker = tokio::spawn(Arc::clone(&runtime).run());
        let result = timeout(Duration::from_secs(3), async {
            let mut peer = Tunn::new(peer_private.clone(), PublicKey::from(&client_private), None, None, 1, None);
            let mut packet = [0; 2048];
            let mut output = [0; 2048];
            let count = if amnezia.enabled { amnezia.jc } else { 0 };
            for _ in 0..count {
                let (size, _) = socket.recv_from(&mut packet).await?;
                ensure((amnezia.jmin..=amnezia.jmax).contains(&(size as i32)), &id, "junk size")?;
            }
            let (size, client) = socket.recv_from(&mut packet).await?;
            ensure(size == 148, &id, "WireGuard initiation must have 148 bytes")?;
            ensure(packet[..4] == [1, 1, 2, 3], &id, "WARP reserved bytes")?;
            packet[1..4].fill(0);
            let TunnResult::WriteToNetwork(response) = peer.decapsulate(None, &packet[..size], &mut output) else {
                return Err(io::Error::other(format!("{id}: plain peer rejected the initiation MAC")));
            };
            ensure(response.len() == 92, &id, "standard WireGuard response")?;
            response[1..4].copy_from_slice(&[1, 2, 3]);
            socket.send_to(response, client).await?;
            let (size, source) = socket.recv_from(&mut packet).await?;
            ensure(source == client && packet[..4] == [4, 1, 2, 3], &id, "key confirmation")?;
            packet[1..4].fill(0);
            ensure(matches!(peer.decapsulate(None, &packet[..size], &mut output), TunnResult::Done), &id, "transport")?;
            while runtime.telemetry().state != "running" {
                tokio::time::sleep(Duration::from_millis(10)).await;
            }
            Ok::<(), io::Error>(())
        })
        .await;
        runtime.stop();
        let stopped = timeout(Duration::from_secs(2), &mut worker).await;
        if stopped.is_err() {
            worker.abort();
        }
        stopped.expect("runtime stops in time").expect("runtime joins").expect("runtime cleanup");
        result.expect("bounded peer exchange").expect("preset must authenticate with a plain peer");
        assert!(runtime.telemetry().listener_address.is_none());
    }
}
