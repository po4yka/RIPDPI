use ripdpi_protocol_detect::classify_l7;
use ripdpi_strategy_trait::{DiscordDissect, L7Protocol};

fn discovery_packet() -> [u8; 74] {
    let mut packet = [0; 74];
    packet[..8].copy_from_slice(&[0, 1, 0, 70, 0x48, 0xf1, 0x90, 0x32]);
    packet
}

#[test]
fn parses_ip_discovery_requests_and_responses_on_dynamic_udp_ports() {
    let request = discovery_packet();
    assert_eq!(classify_l7(&request, 52896, 49611, true), L7Protocol::Discord(DiscordDissect::Request));
    for text in ["203.0.113.7", "2001:db8::45", "::ffff:192.0.2.1"] {
        let mut response = request;
        response[1] = 2;
        response[8..8 + text.len()].copy_from_slice(text.as_bytes());
        response[72..].copy_from_slice(&50_021u16.to_be_bytes());
        assert_eq!(classify_l7(&response, 49611, 52896, true), L7Protocol::Discord(DiscordDissect::Response));
    }
}

#[test]
fn rejects_incomplete_or_unrelated_discovery_datagrams() {
    let request = discovery_packet();
    let unknown = |data: &[u8]| assert_eq!(classify_l7(data, 52896, 49611, true), L7Protocol::Unknown);
    for end in 0..request.len() {
        unknown(&request[..end]);
    }
    unknown(&[request.as_slice(), &[0]].concat());
    for (index, value) in [(0, 1), (1, 3), (3, 69), (8, 1), (71, 1), (73, 1)] {
        let mut invalid = request;
        invalid[index] = value;
        unknown(&invalid);
    }
    assert_eq!(classify_l7(&request, 52896, 49611, false), L7Protocol::Unknown);
    let mut response = request;
    response[1] = 2;
    response[8..17].copy_from_slice(b"bad.ip.v4");
    response[73] = 1;
    unknown(&response);
    response[8..72].fill(b'a');
    unknown(&response);
    response[8..72].fill(0);
    unknown(&response);
    response[8..17].copy_from_slice(b"127.0.0.1");
    response[73] = 0;
    unknown(&response);
}
