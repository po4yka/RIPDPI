pub(super) const HANDSHAKE_LEN: usize = 68;
pub(super) const SIGNATURE: &[u8] = b"\x13BitTorrent protocol";

pub(crate) fn handshake(payload: &[u8]) -> bool {
    payload.len() >= HANDSHAKE_LEN && payload.starts_with(SIGNATURE)
}

pub(crate) fn utp_handshake(payload: &[u8]) -> bool {
    let Some((header, mut body)) = payload.split_at_checked(20) else { return false };
    if header[0] != 0x01 {
        return false;
    }
    let mut extension = header[1];
    while extension != 0 {
        let [next, len, rest @ ..] = body else { return false };
        if extension == 1 && (*len < 4 || !len.is_multiple_of(4)) {
            return false;
        }
        let Some(tail) = rest.get(usize::from(*len)..) else { return false };
        body = tail;
        extension = *next;
    }
    handshake(body)
}
