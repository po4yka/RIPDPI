use base64::{Engine as _, engine::general_purpose::STANDARD};

pub(crate) fn reserved_bytes_from_client_id(client_id: Option<&str>) -> [u8; 3] {
    let mut reserved = [0u8; 3];
    if let Some(client_id) = client_id
        && let Ok(decoded) = STANDARD.decode(client_id)
    {
        for (index, value) in decoded.iter().take(3).enumerate() {
            reserved[index] = *value;
        }
    }
    reserved
}

pub(crate) fn apply_reserved_bytes(packet: &mut [u8], reserved: [u8; 3]) {
    if packet.len() >= 4 {
        packet[1..4].copy_from_slice(&reserved);
    }
}
