#![forbid(unsafe_code)]

mod bittorrent;
mod discord;
mod udp;
mod xmpp;

pub use udp::{UdpProtocolHint, udp_protocol_hint};
pub use xmpp::{XMPP_PREFIX_LIMIT, XmppPrefix, after_xmpp_features, classify_xmpp_prefix, xmpp_stream_tail};

use aes::Aes256;
use cipher::{KeyIvInit, StreamCipher};
use ripdpi_strategy_trait::{
    BitTorrentDissect, DhtDissect, DnsDissect, L7Protocol, MtprotoDissect, QuicDissect, StunDissect, TlsDissect,
    UtpBitTorrentDissect, WireGuardDissect,
};

/// Classifies a TCP stream prefix or a complete UDP datagram without heap allocation.
/// For a partial UDP capture, use [`udp_protocol_hint`] to inspect STUN and DTLS signatures.
///
/// Dissect fields filled: `Quic.version`, `WireGuard.message_type`, `Dtls.is_client_hello`,
/// `Dns.is_query`, and `Tls.is_client_hello` (always true). `Tls.sni` stays `None`: the
/// backends parse SNI themselves. Discord and XMPP carry the observed stage.
pub fn classify_l7(payload: &[u8], src_port: u16, dst_port: u16, is_udp: bool) -> L7Protocol {
    if payload.len() < 2 {
        return L7Protocol::Unknown;
    }

    if is_udp {
        if let Some(stage) = discord::discovery(payload) {
            return L7Protocol::Discord(stage);
        }
        if bittorrent::utp_handshake(payload) {
            return L7Protocol::UtpBitTorrent(UtpBitTorrentDissect);
        }
        if let Some(version) = quic_initial_version(payload) {
            return L7Protocol::Quic(QuicDissect { version: Some(version) });
        }
        if is_wireguard(payload) {
            return L7Protocol::WireGuard(WireGuardDissect { message_type: Some(u32::from(payload[0])) });
        }
        match udp_protocol_hint(payload) {
            Some(UdpProtocolHint::Dtls) => {
                if let Some(dissect) = udp::dtls_records(payload) {
                    return L7Protocol::Dtls(dissect);
                }
            }
            Some(UdpProtocolHint::Stun) if udp::stun_message(payload) => return L7Protocol::Stun(StunDissect),
            _ => {}
        }
    } else if bittorrent::handshake(payload) {
        return L7Protocol::BitTorrent(BitTorrentDissect);
    } else if let XmppPrefix::Stage(stage) = classify_xmpp_prefix(payload) {
        return L7Protocol::Xmpp(stage);
    } else if is_tls_client_hello(payload) {
        return L7Protocol::Tls(TlsDissect { sni: None, is_client_hello: true });
    }

    if is_dns(payload, src_port, dst_port, is_udp) {
        return L7Protocol::Dns(DnsDissect { is_query: dns_is_query(payload, is_udp) });
    }

    // DHT runs after DNS: a DNS name can contain the bytes `1:y`.
    if is_udp && is_dht(payload) {
        return L7Protocol::Dht(DhtDissect);
    }

    // Obfuscated2 is carried over TCP only; the init is validated cryptographically.
    if !is_udp && is_obfuscated2_init(payload) {
        return L7Protocol::Mtproto(MtprotoDissect);
    }

    L7Protocol::Unknown
}

/// Whether another write can complete an as-yet unclassified TCP stream prefix.
pub fn tcp_prefix_pending(payload: &[u8]) -> bool {
    payload.len() < 64
        || (payload.len() < bittorrent::HANDSHAKE_LEN && payload.starts_with(bittorrent::SIGNATURE))
        || classify_xmpp_prefix(payload) == XmppPrefix::Incomplete
}

fn is_tls_client_hello(payload: &[u8]) -> bool {
    payload.len() >= 6
        && payload[0] == 0x16
        && payload[1] == 0x03
        && (0x01..=0x04).contains(&payload[2])
        && payload[5] == 0x01
}

/// Minimum size of a datagram that carries a client QUIC Initial (RFC 9000 section 14.1).
const QUIC_MIN_INITIAL_DATAGRAM: usize = 1200;

/// Returns the version of a QUIC v1 or v2 client Initial. Callers classify client packets only,
/// so the datagram must be padded to 1200 bytes.
fn quic_initial_version(payload: &[u8]) -> Option<u32> {
    if payload.len() < QUIC_MIN_INITIAL_DATAGRAM || payload[0] & 0xC0 != 0xC0 {
        return None;
    }
    match &payload[1..5] {
        [0, 0, 0, 1] if payload[0] & 0x30 == 0 => Some(1),
        [0x6b, 0x33, 0x43, 0xcf] if payload[0] & 0x30 == 0x10 => Some(0x6b33_43cf),
        _ => None,
    }
}

fn is_wireguard(payload: &[u8]) -> bool {
    let Some(prefix) = payload.get(..4) else {
        return false;
    };
    match prefix {
        [0x01, 0, 0, 0] => payload.len() == 148,
        [0x02, 0, 0, 0] => payload.len() == 92,
        [0x03, 0, 0, 0] => payload.len() == 64,
        [0x04, 0, 0, 0] => payload.len() >= 32,
        _ => false,
    }
}

/// BEP-5 KRPC: a bencoded dictionary with sorted keys that holds the key `y` whose value is the
/// one-character type `q`, `r` or `e`. The first key is a one-letter key (`d1:`) or the
/// BEP-42 `ip` key that responses carry before `r` (`d2:ip`).
fn is_dht(payload: &[u8]) -> bool {
    (payload.starts_with(b"d1:") || payload.starts_with(b"d2:ip"))
        && payload.windows(6).any(|w| w.starts_with(b"1:y1:") && matches!(w[5], b'q' | b'r' | b'e'))
}

/// DNS on port 53, or port 5353 (mDNS uses the same wire format as unicast DNS).
///
/// The 12-byte header must be plausible: opcode in the assigned set (RFC 6895: 0, 1, 2, 4, 5, 6)
/// and at least one question in a query, except a DSO request (opcode 6), which has none
/// (RFC 8490 §5.4). Cookie-only queries without a question (RFC 7873 §5.4) are not detected.
/// TCP messages carry a 2-byte length (RFC 7766) that
/// must cover a header; it may be shorter than the payload (pipelining) or longer (the message
/// continues in a later segment).
fn is_dns(payload: &[u8], src_port: u16, dst_port: u16, is_udp: bool) -> bool {
    if ![src_port, dst_port].iter().any(|port| matches!(port, 53 | 5353)) {
        return false;
    }
    let message = if is_udp {
        payload
    } else {
        if payload.len() < 14 || u16::from_be_bytes([payload[0], payload[1]]) < 12 {
            return false;
        }
        &payload[2..]
    };
    let Some(header) = message.first_chunk::<12>() else {
        return false;
    };
    let opcode = (header[2] >> 3) & 0x0F;
    let is_response = header[2] & 0x80 != 0;
    let question_count = u16::from_be_bytes([header[4], header[5]]);
    match opcode {
        0..=2 | 4 | 5 => is_response || question_count >= 1,
        6 => is_response || question_count == 0,
        _ => false,
    }
}

fn dns_is_query(payload: &[u8], is_udp: bool) -> bool {
    let flags_offset = if is_udp { 2 } else { 4 };
    payload.get(flags_offset).is_some_and(|flags| flags & 0x80 == 0)
}

/// Obfuscated2 init prefixes that Telegram clients regenerate (tdlib `TcpTransport.cpp`):
/// `HEAD`, `POST`, `GET `, `OPTI`, a TLS record start, and the plain `dd`/`ee` transport tags.
const OBFUSCATED2_REJECTED_PREFIXES: [u32; 7] =
    [0x4441_4548, 0x5453_4f50, 0x2054_4547, 0x4954_504f, 0x0201_0316, 0xdddd_dddd, 0xeeee_eeee];

/// Transport tags valid at `[56..60]` of the decrypted init: abridged, intermediate, padded intermediate.
const OBFUSCATED2_TAGS: [[u8; 4]; 3] = [[0xef; 4], [0xee; 4], [0xdd; 4]];

type Aes256Ctr = ctr::Ctr128BE<Aes256>;

/// Validates a Telegram obfuscated2 init (core.telegram.org "Transport obfuscation").
///
/// Port-independent and TCP-only. The 64-byte init is checked against the generator's
/// rejection rules, then decrypted with AES-256-CTR (key `[8..40]`, IV `[40..56]`), and the
/// transport tag at `[56..60]` must be a valid one. A false positive on random data has
/// probability about 3 * 2^-32. MTProxy inits are keyed with the proxy secret, so they
/// cannot be verified without it and are intentionally not detected.
fn is_obfuscated2_init(payload: &[u8]) -> bool {
    let Some(init) = payload.first_chunk::<64>() else {
        return false;
    };
    let first = u32::from_le_bytes([init[0], init[1], init[2], init[3]]);
    if init[0] == 0xef || OBFUSCATED2_REJECTED_PREFIXES.contains(&first) || init[4..8] == [0; 4] {
        return false;
    }
    let mut decrypted: [u8; 64] = *init;
    let Ok(mut cipher) = Aes256Ctr::new_from_slices(&init[8..40], &init[40..56]) else {
        return false;
    };
    cipher.apply_keystream(&mut decrypted);
    OBFUSCATED2_TAGS.iter().any(|tag| decrypted[56..60] == tag[..])
}
