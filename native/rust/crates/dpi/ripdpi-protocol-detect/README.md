# ripdpi-protocol-detect

`ripdpi-protocol-detect` classifies the first payload of a client-to-server flow into an `L7Protocol` with `classify_l7`, without heap allocation.

## Dependencies

- **Upstream:** `ripdpi-strategy-trait`.
- **Downstream:** `ripdpi-proxy-runtime-desync-adapter` (`socket_lua`) and `ripdpi-tunnel-intercept` (`egress`). Both classify outbound packets only.

## Detected protocols

- TCP: TLS ClientHello, MTProto obfuscated2 init (AES-256-CTR validated, any port; MTProxy secret-keyed inits are not detected), DNS on port 53 or 5353, XMPP negotiation elements and the complete BitTorrent peer handshake.
- UDP: QUIC v1 and v2 client Initial (datagram of 1200 bytes or more, version reported), WireGuard, DTLS, STUN, DNS on port 53 or 5353, DHT (BEP-5 KRPC), Discord voice IP discovery and the BitTorrent peer handshake in a uTP v1 DATA packet.

For a partial UDP capture, `udp_protocol_hint` reports a tentative STUN or DTLS signature. For a full UDP datagram, `classify_l7` checks the STUN header and padded attribute lengths or the boundaries of all classic DTLS 1.0/1.2 records. Plaintext DTLS handshake fragments carry observable hello types. Encrypted record contents remain opaque.

Lua reports these payload names:

| Observation | Payload name |
| --- | --- |
| Discord UDP IP discovery request or response | `discord_ip_discovery` or `discord_ip_discovery_response` |
| XMPP stream opening or features start tag | `xmpp_stream` or `xmpp_features` |
| XMPP TLS negotiation element | `xmpp_starttls` or `xmpp_proceed` |
| BitTorrent peer handshake over TCP or uTP DATA | `bt_handshake` or `utp_bt_handshake` |

A stage describes evidence at the start of the observed bytes. TUN inspects one packet at a time. The socket path can join an initial handshake across writes and retain up to 4096 bytes of an unfinished XMPP opening tag. After a recognized XMPP stream it can identify subsequent negotiation elements. On the side that sent stream features, an advertised STARTTLS option does not count as a request. A prefix other than the conventional `stream:` needs a namespace declaration on the observed tag. Encrypted contents and ordinary application data have no stage. TLS SNI is parsed by the backends.

## Boundaries

- Detection primitives belong here.
- Runtime policy, diagnostics orchestration, and packet mutation belong in their dedicated crates.

## Checks

Run focused checks with `cargo test -p ripdpi-protocol-detect --locked`.
