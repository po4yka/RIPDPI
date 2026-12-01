use ripdpi_protocol_detect::classify_l7;
use ripdpi_strategy_trait::L7Protocol;

fn client_hello_fragment() -> Vec<u8> {
    vec![22, 0xfe, 0xfd, 0, 0, 0, 0, 0, 0, 0, 1, 0, 13, 1, 0, 0, 42, 0, 0, 0, 0, 0, 0, 0, 1, 0xfe]
}

fn dtls(packet: &[u8]) -> Option<bool> {
    match classify_l7(packet, 12000, 4444, true) {
        L7Protocol::Dtls(d) => Some(d.is_client_hello),
        _ => None,
    }
}

#[test]
fn recognizes_complete_records_and_fragments_in_both_classic_versions() {
    let mut packet = client_hello_fragment();
    for minor in [0xfd, 0xff] {
        packet[2] = minor;
        assert_eq!(dtls(&packet), Some(true));
    }
    packet[4] = 1;
    assert_eq!(dtls(&packet), Some(false));
}

#[test]
fn requires_complete_records_through_the_end_of_the_datagram() {
    let packet = client_hello_fragment();
    for end in 0..packet.len() {
        assert_eq!(dtls(&packet[..end]), None, "length {end}");
    }
    let mut packed = packet.clone();
    packed.extend_from_slice(&[23, 0xfe, 0xfd, 0, 1, 0, 0, 0, 0, 0, 2, 0, 3, 5, 6, 7]);
    assert_eq!(dtls(&packed), Some(true));
    packed.pop();
    assert_eq!(dtls(&packed), None);
    let mut trailing = packet;
    trailing.push(22);
    assert_eq!(dtls(&trailing), None);
}

#[test]
fn malformed_plaintext_fragment_is_not_a_hello() {
    let mut packet = client_hello_fragment();
    packet[24] = 2;
    assert_ne!(dtls(&packet), Some(true));
    packet[24] = 1;
    packet[21] = 42;
    assert_ne!(dtls(&packet), Some(true));
}

#[test]
fn recognizes_reference_client_and_server_flights() {
    for (flight, client) in [
        (include_bytes!("../../../../../zapret2/upstream/files/fake/dtls_clienthello_w3_org.bin").as_slice(), true),
        (include_bytes!("../../../../../zapret2/upstream/files/fake/dtls_serverhello.bin").as_slice(), false),
    ] {
        let L7Protocol::Dtls(details) = classify_l7(flight, 443, 12000, true) else { panic!("expected DTLS") };
        assert_eq!((details.is_client_hello, details.is_server_hello), (client, !client));
    }
}
