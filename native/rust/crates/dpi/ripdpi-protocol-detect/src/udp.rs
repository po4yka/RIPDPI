use ripdpi_strategy_trait::DtlsDissect;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum UdpProtocolHint {
    Stun,
    Dtls,
}

pub fn udp_protocol_hint(prefix: &[u8]) -> Option<UdpProtocolHint> {
    if dtls_signature(prefix) {
        Some(UdpProtocolHint::Dtls)
    } else if let [first, _, _, length_low, 0x21, 0x12, 0xa4, 0x42, ..] = prefix
        && first & 0xc0 == 0
        && length_low & 3 == 0
    {
        Some(UdpProtocolHint::Stun)
    } else {
        None
    }
}

fn dtls_signature(bytes: &[u8]) -> bool {
    matches!(bytes, [20..=23, 0xfe, 0xff | 0xfd, ..])
}

pub(super) fn stun_message(payload: &[u8]) -> bool {
    let Some((header, mut attributes)) = payload.split_first_chunk::<20>() else { return false };
    if usize::from(u16::from_be_bytes([header[2], header[3]])) != attributes.len() {
        return false;
    }
    while !attributes.is_empty() {
        let Some((attr, value)) = attributes.split_first_chunk::<4>() else { return false };
        let padded = usize::from(u16::from_be_bytes([attr[2], attr[3]])).next_multiple_of(4);
        let Some(rest) = value.get(padded..) else { return false };
        attributes = rest;
    }
    true
}

pub(super) fn dtls_records(mut records: &[u8]) -> Option<DtlsDissect> {
    let mut first = None;
    while !records.is_empty() {
        let (header, data) = records.split_first_chunk::<13>()?;
        if !dtls_signature(header) {
            return None;
        }
        let len = usize::from(u16::from_be_bytes([header[11], header[12]]));
        let plaintext = header[3..5] == [0, 0];
        let limit = if plaintext { 1 << 14 } else { (1 << 14) + 2048 };
        if len > limit || (len == 0 && header[0] != 23) {
            return None;
        }
        let (record, rest) = data.split_at_checked(len)?;
        let kind = if header[0] == 22 && plaintext { Some(handshake_fragments(record)?) } else { None };
        first.get_or_insert(DtlsDissect { is_client_hello: kind == Some(1), is_server_hello: kind == Some(2) });
        records = rest;
    }
    first
}

fn handshake_fragments(mut data: &[u8]) -> Option<u8> {
    let first_type = *data.first()?;
    while !data.is_empty() {
        let (header, body) = data.split_first_chunk::<12>()?;
        let u24 = |a, b, c| u32::from_be_bytes([0, a, b, c]);
        let total = u24(header[1], header[2], header[3]);
        let offset = u24(header[6], header[7], header[8]);
        let len = u24(header[9], header[10], header[11]);
        if offset + len > total {
            return None;
        }
        data = body.get(len as usize..)?;
    }
    Some(first_type)
}
