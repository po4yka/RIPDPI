use ripdpi_protocol_detect::classify_l7;
use ripdpi_strategy_trait::{BitTorrentDissect, L7Protocol, UtpBitTorrentDissect};

fn handshake() -> Vec<u8> {
    let mut bytes = b"\x13BitTorrent protocol".to_vec();
    bytes.extend_from_slice(&[0, 0, 0, 0, 0, 16, 0, 5]);
    bytes.extend(0..20);
    bytes.extend_from_slice(b"-UT2210-123456789012");
    bytes
}

fn packet(packet_type: u8, first_extension: u8, extensions: &[u8]) -> Vec<u8> {
    let mut data = vec![0; 20];
    data[0] = packet_type;
    data[1] = first_extension;
    data.extend_from_slice(extensions);
    data.extend(handshake());
    data
}

#[test]
fn identifies_only_the_complete_peer_handshake_at_the_tcp_stream_head() {
    let mut bytes = handshake();
    assert_eq!(bytes.len(), 68);
    let expected = L7Protocol::BitTorrent(BitTorrentDissect);
    assert_eq!(classify_l7(&bytes, 30111, 40567, false), expected);
    assert_eq!(classify_l7(&bytes, 30111, 40567, true), L7Protocol::Unknown);
    for end in 0..68 {
        assert_eq!(classify_l7(&bytes[..end], 30111, 40567, false), L7Protocol::Unknown);
    }
    bytes.extend_from_slice(&[0, 0, 0, 1, 2]);
    assert_eq!(classify_l7(&bytes, 30111, 40567, false), expected);
    bytes[0] = 18;
    assert_eq!(classify_l7(&bytes, 30111, 40567, false), L7Protocol::Unknown);
    bytes[0] = 19;
    bytes[19] = b'X';
    assert_eq!(classify_l7(&bytes, 30111, 40567, false), L7Protocol::Unknown);
}

#[test]
fn follows_utp_data_extensions_to_a_complete_handshake() {
    let expected = L7Protocol::UtpBitTorrent(UtpBitTorrentDissect);
    for (kind, extensions) in [(0, &[][..]), (1, &[0, 4, 1, 0, 0, 0]), (42, &[1, 1, 0xfa, 0, 4, 2, 0, 0, 0])] {
        let bytes = packet(1, kind, extensions);
        assert_eq!(classify_l7(&bytes, 30111, 40567, true), expected);
        assert_eq!(classify_l7(&bytes, 30111, 40567, false), L7Protocol::Unknown);
        for end in 0..bytes.len() {
            assert_eq!(classify_l7(&bytes[..end], 30111, 40567, true), L7Protocol::Unknown);
        }
    }
    let mut data = packet(1, 0, &[]);
    data.resize(148, 0);
    assert_eq!(classify_l7(&data, 30111, 40567, true), expected);
}

#[test]
fn rejects_control_packets_invalid_extensions_and_non_handshake_data() {
    for header in [0, 2, 0x11, 0x21, 0x31, 0x41] {
        assert_eq!(classify_l7(&packet(header, 0, &[]), 30111, 40567, true), L7Protocol::Unknown);
    }
    for (kind, extensions) in [(1, &[0, 0][..]), (1, &[0, 3, 1, 2, 3]), (42, &[0, 255])] {
        assert_eq!(classify_l7(&packet(1, kind, extensions), 30111, 40567, true), L7Protocol::Unknown);
    }
    let mut near_miss = packet(1, 0, &[]);
    near_miss.insert(20, 0);
    assert_eq!(classify_l7(&near_miss, 30111, 40567, true), L7Protocol::Unknown);
}
