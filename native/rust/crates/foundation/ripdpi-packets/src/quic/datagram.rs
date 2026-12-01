use crate::types::{QUIC_V2_VERSION, QuicCryptoFrameInfo};
use crate::util::read_u32;

use super::QUIC_MAX_CID_LEN;
use super::crypto::quic_derive_client_initial_secret;
use super::frames::{collect_quic_crypto_frames, defrag_quic_crypto_frames, read_quic_varint};
use super::initial_packet::{
    QuicInitialHeader, client_hello_host, open_initial, parse_quic_initial_header, parse_quic_initial_response_header,
};

pub(super) struct DecodedQuicInitial<'a> {
    pub(super) header: QuicInitialHeader<'a>,
    pub(super) client_hello: Vec<u8>,
    pub(super) ciphertext_payload_offset: usize,
    pub(super) crypto_frames: Vec<QuicCryptoFrameInfo>,
}

pub(super) fn decode_quic_initial_datagram(buffer: &[u8]) -> Option<DecodedQuicInitial<'_>> {
    let header = parse_quic_initial_header(buffer)?;
    let (packets, _) = decode_initial_payloads(buffer, header, header.dcid, None)?;
    let base = packets.first()?.wire_offset;
    let mut plaintext = Vec::new();
    let mut crypto_frames = Vec::new();
    for packet in packets {
        for mut frame in packet.frames {
            frame.data_offset += packet.wire_offset - base;
            crypto_frames.push(frame);
        }
        plaintext.extend_from_slice(&packet.payload);
    }
    let (client_hello, complete) = defrag_quic_crypto_frames(&plaintext)?;
    if !complete {
        return None;
    }
    client_hello_host(&client_hello, false)?;
    Some(DecodedQuicInitial { header, client_hello, ciphertext_payload_offset: base, crypto_frames })
}

pub(super) struct InitialPayload {
    pub(super) payload: Vec<u8>,
    pub(super) frames: Vec<QuicCryptoFrameInfo>,
    wire_offset: usize,
}

pub(super) fn decode_initial_payloads(
    buffer: &[u8],
    header: QuicInitialHeader<'_>,
    original_dcid: &[u8],
    mut largest_pn: Option<u64>,
) -> Option<(Vec<InitialPayload>, u64)> {
    if buffer.len() > u16::MAX as usize {
        return None;
    }
    let initial_type = if header.version == QUIC_V2_VERSION { 0x10 } else { 0x00 };
    let retry_type = if header.version == QUIC_V2_VERSION { 0x00 } else { 0x30 };
    let secret = quic_derive_client_initial_secret(original_dcid, header.version)?;
    let mut cursor = 0usize;
    let mut packets = Vec::new();
    while cursor < buffer.len() {
        let packet = buffer.get(cursor..)?;
        let first = *packet.first()?;
        if first & 0x80 == 0 {
            break; // A short-header packet consumes the rest of the datagram.
        }
        if first & 0xc0 != 0xc0 || read_u32(packet, 1)? != header.version {
            return None;
        }
        let packet_type = first & 0x30;
        if packet_type == retry_type {
            break; // Retry has no Length field, so it cannot expose a later packet.
        }
        if packet_type != initial_type {
            cursor = cursor.checked_add(protected_long_packet_len(packet)?)?;
            continue;
        }
        let next = parse_quic_initial_response_header(packet)?;
        if next.dcid != header.dcid || next.scid != header.scid || next.token != header.token {
            return None;
        }
        let (payload, offset, pn) = open_initial(packet, next, &secret, largest_pn)?;
        largest_pn = Some(largest_pn.map_or(pn, |largest| largest.max(pn)));
        let frames = collect_quic_crypto_frames(&payload)?;
        packets.push(InitialPayload { payload, frames, wire_offset: cursor.checked_add(offset)? });
        cursor = cursor.checked_add(next.pn_offset.checked_add(next.payload_len)?)?;
    }
    Some((packets, largest_pn?))
}

pub(super) fn first_initial(mut packet: &[u8]) -> Option<(&[u8], QuicInitialHeader<'_>)> {
    if *packet.first()? & 0xc0 != 0xc0 || packet.len() > u16::MAX as usize {
        return None;
    }
    let version = read_u32(packet, 1)?;
    let (initial, retry) = match version {
        crate::types::QUIC_V1_VERSION => (0x00, 0x30),
        QUIC_V2_VERSION => (0x10, 0x00),
        _ => return None,
    };
    let dcid_len = usize::from(*packet.get(5)?);
    if dcid_len > QUIC_MAX_CID_LEN {
        return None;
    }
    let dcid_field = packet.get(5..6 + dcid_len)?;
    loop {
        let first = *packet.first()?;
        if first & 0xc0 != 0xc0 || read_u32(packet, 1)? != version || packet.get(5..6 + dcid_len)? != dcid_field {
            return None;
        }
        match first & 0x30 {
            ty if ty == initial => return Some((packet, parse_quic_initial_response_header(packet)?)),
            ty if ty == retry => return None,
            _ => packet = packet.get(protected_long_packet_len(packet)?..)?,
        }
    }
}

pub(super) fn protected_long_packet_len(buffer: &[u8]) -> Option<usize> {
    let dcid_len = usize::from(*buffer.get(5)?);
    if dcid_len > QUIC_MAX_CID_LEN {
        return None;
    }
    let scid_offset = 6 + dcid_len;
    let scid_len = usize::from(*buffer.get(scid_offset)?);
    if scid_len > QUIC_MAX_CID_LEN {
        return None;
    }
    let length_offset = scid_offset + 1 + scid_len;
    let (length, width) = read_quic_varint(buffer, length_offset)?;
    if length < 20 {
        return None;
    }
    let end = length_offset.checked_add(width)?.checked_add(length.try_into().ok()?)?;
    buffer.get(..end)?;
    Some(end)
}
