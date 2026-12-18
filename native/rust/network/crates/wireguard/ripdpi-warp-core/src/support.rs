use std::io;

pub(crate) const MAX_PACKET: usize = 65_536;

pub(crate) fn to_io_error(error: anyhow::Error) -> io::Error {
    io::Error::other(error.to_string())
}

pub(crate) fn fill_random(buf: &mut [u8]) {
    getrandom::fill(buf).expect("getrandom failed");
}

pub(crate) fn rand_u32() -> u32 {
    let mut buf = [0u8; 4];
    fill_random(&mut buf);
    u32::from_le_bytes(buf)
}
