use ripdpi_protocol_detect::classify_l7;
use ripdpi_strategy_trait::L7Protocol;

const BINDING: [u8; 20] = [0, 1, 0, 0, 0x21, 0x12, 0xa4, 0x42, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];

fn is_stun(packet: &[u8]) -> bool {
    matches!(classify_l7(packet, 12000, 3478, true), L7Protocol::Stun(_))
}

#[test]
fn confirms_header_and_padded_attributes() {
    assert!(is_stun(&BINDING));
    let mut packet = BINDING.to_vec();
    packet[3] = 8;
    packet.extend_from_slice(&[0x80, 0x22, 0, 3, b'a', b'b', b'c', 0]);
    assert!(is_stun(&packet));
    packet[23] = 5;
    assert!(!is_stun(&packet));
}

#[test]
fn rejects_prefixes_bad_cookie_reserved_bits_and_inconsistent_lengths() {
    for end in 0..20 {
        assert!(!is_stun(&BINDING[..end]), "length {end}");
    }
    for (offset, value) in [(0, 0x40), (4, 0), (3, 4)] {
        let mut packet = BINDING;
        packet[offset] = value;
        assert!(!is_stun(&packet));
    }
    let mut trailing = BINDING.to_vec();
    trailing.push(0);
    assert!(!is_stun(&trailing));
    trailing[3] = 1;
    assert!(!is_stun(&trailing));
}

#[test]
fn short_signatures_are_hints_only() {
    use ripdpi_protocol_detect::{UdpProtocolHint, udp_protocol_hint};
    for (prefix, hint) in [(&BINDING[..8], UdpProtocolHint::Stun), (&[22, 0xfe, 0xfd][..], UdpProtocolHint::Dtls)] {
        assert_eq!(udp_protocol_hint(prefix), Some(hint));
        assert!(matches!(classify_l7(prefix, 12345, 3478, true), L7Protocol::Unknown));
        assert_eq!(udp_protocol_hint(&prefix[..prefix.len() - 1]), None);
    }
}

#[test]
fn recognizes_reference_binding_request_with_attributes() {
    assert!(is_stun(include_bytes!("../../../../../zapret2/upstream/files/fake/stun.bin")));
}
