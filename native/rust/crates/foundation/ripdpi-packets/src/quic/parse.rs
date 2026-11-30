use crate::tls::tls_client_hello_marker_info_in_handshake;
use crate::types::{QuicInitialInfo, QuicInitialLayout};

use super::datagram::decode_quic_initial_datagram;
use super::initial_packet::parse_quic_initial_header;

pub fn is_quic_initial(buffer: &[u8]) -> bool {
    parse_quic_initial_header(buffer).is_some()
}

/// Parse the ClientHello from one Initial datagram.
///
/// There is no reassembly across datagrams: an Initial whose CRYPTO data
/// starts past offset 0, or whose first datagram ends before the complete
/// ClientHello (for example a large post-quantum message), returns `None`.
pub fn parse_quic_initial(buffer: &[u8]) -> Option<QuicInitialInfo> {
    parse_quic_initial_layout(buffer).map(|layout| layout.info)
}

/// Like [`parse_quic_initial`], with CRYPTO frame positions; the same
/// single-datagram limit applies. Frame data offsets remain relative to
/// `ciphertext_payload_offset`, including frames in later Initial packets.
pub fn parse_quic_initial_layout(buffer: &[u8]) -> Option<QuicInitialLayout> {
    let decoded = decode_quic_initial_datagram(buffer)?;
    let tls_info = tls_client_hello_marker_info_in_handshake(&decoded.client_hello)?;
    let info = QuicInitialInfo {
        version: decoded.header.version,
        client_hello: decoded.client_hello,
        tls_info,
        is_crypto_complete: true,
    };
    Some(QuicInitialLayout {
        info,
        ciphertext_payload_offset: decoded.ciphertext_payload_offset,
        crypto_frames: decoded.crypto_frames,
    })
}
