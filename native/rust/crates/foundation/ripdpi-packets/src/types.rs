use std::ops::Range;

pub const IS_TCP: u32 = 1;
pub const IS_UDP: u32 = 2;
pub const IS_HTTP: u32 = 4;
pub const IS_HTTPS: u32 = 8;
pub const IS_IPV4: u32 = 16;

pub const MH_HMIX: u32 = 1;
pub const MH_SPACE: u32 = 2;
pub const MH_DMIX: u32 = 4;
pub const MH_UNIXEOL: u32 = 8;
pub const MH_METHODEOL: u32 = 16;
pub const MH_METHODSPACE: u32 = 32;
pub const MH_HOSTPAD: u32 = 64;
pub const MH_HOSTEXTRASPACE: u32 = 128;
pub const MH_HOSTTAB: u32 = 256;

pub const QUIC_V1_VERSION: u32 = 0x0000_0001;
pub const QUIC_V2_VERSION: u32 = 0x6b33_43cf;

// From byedpi `packets.c` `tls_data` (MIT, LICENSES/byedpi-MIT.txt).
pub const DEFAULT_FAKE_TLS: &[u8] = &[
    0x16, 0x03, 0x01, 0x02, 0x00, 0x01, 0x00, 0x01, 0xfc, 0x03, 0x03, 0x03, 0x5f, 0x6f, 0x2c, 0xed, 0x13, 0x22, 0xf8,
    0xdc, 0xb2, 0xf2, 0x60, 0x48, 0x2d, 0x72, 0x66, 0x6f, 0x57, 0xdd, 0x13, 0x9d, 0x1b, 0x37, 0xdc, 0xfa, 0x36, 0x2e,
    0xba, 0xf9, 0x92, 0x99, 0x3a, 0x20, 0xf9, 0xdf, 0x0c, 0x2e, 0x8a, 0x55, 0x89, 0x82, 0x31, 0x63, 0x1a, 0xef, 0xa8,
    0xbe, 0x08, 0x58, 0xa7, 0xa3, 0x5a, 0x18, 0xd3, 0x96, 0x5f, 0x04, 0x5c, 0xb4, 0x62, 0xaf, 0x89, 0xd7, 0x0f, 0x8b,
    0x00, 0x3e, 0x13, 0x02, 0x13, 0x03, 0x13, 0x01, 0xc0, 0x2c, 0xc0, 0x30, 0x00, 0x9f, 0xcc, 0xa9, 0xcc, 0xa8, 0xcc,
    0xaa, 0xc0, 0x2b, 0xc0, 0x2f, 0x00, 0x9e, 0xc0, 0x24, 0xc0, 0x28, 0x00, 0x6b, 0xc0, 0x23, 0xc0, 0x27, 0x00, 0x67,
    0xc0, 0x0a, 0xc0, 0x14, 0x00, 0x39, 0xc0, 0x09, 0xc0, 0x13, 0x00, 0x33, 0x00, 0x9d, 0x00, 0x9c, 0x00, 0x3d, 0x00,
    0x3c, 0x00, 0x35, 0x00, 0x2f, 0x00, 0xff, 0x01, 0x00, 0x01, 0x75, 0x00, 0x00, 0x00, 0x16, 0x00, 0x14, 0x00, 0x00,
    0x11, 0x77, 0x77, 0x77, 0x2e, 0x77, 0x69, 0x6b, 0x69, 0x70, 0x65, 0x64, 0x69, 0x61, 0x2e, 0x6f, 0x72, 0x67, 0x00,
    0x0b, 0x00, 0x04, 0x03, 0x00, 0x01, 0x02, 0x00, 0x0a, 0x00, 0x16, 0x00, 0x14, 0x00, 0x1d, 0x00, 0x17, 0x00, 0x1e,
    0x00, 0x19, 0x00, 0x18, 0x01, 0x00, 0x01, 0x01, 0x01, 0x02, 0x01, 0x03, 0x01, 0x04, 0x00, 0x10, 0x00, 0x0e, 0x00,
    0x0c, 0x02, 0x68, 0x32, 0x08, 0x68, 0x74, 0x74, 0x70, 0x2f, 0x31, 0x2e, 0x31, 0x00, 0x16, 0x00, 0x00, 0x00, 0x17,
    0x00, 0x00, 0x00, 0x31, 0x00, 0x00, 0x00, 0x0d, 0x00, 0x2a, 0x00, 0x28, 0x04, 0x03, 0x05, 0x03, 0x06, 0x03, 0x08,
    0x07, 0x08, 0x08, 0x08, 0x09, 0x08, 0x0a, 0x08, 0x0b, 0x08, 0x04, 0x08, 0x05, 0x08, 0x06, 0x04, 0x01, 0x05, 0x01,
    0x06, 0x01, 0x03, 0x03, 0x03, 0x01, 0x03, 0x02, 0x04, 0x02, 0x05, 0x02, 0x06, 0x02, 0x00, 0x2b, 0x00, 0x09, 0x08,
    0x03, 0x04, 0x03, 0x03, 0x03, 0x02, 0x03, 0x01, 0x00, 0x2d, 0x00, 0x02, 0x01, 0x01, 0x00, 0x33, 0x00, 0x26, 0x00,
    0x24, 0x00, 0x1d, 0x00, 0x20, 0x11, 0x8c, 0xb8, 0x8c, 0xe8, 0x8a, 0x08, 0x90, 0x1e, 0xee, 0x19, 0xd9, 0xdd, 0xe8,
    0xd4, 0x06, 0xb1, 0xd1, 0xe2, 0xab, 0xe0, 0x16, 0x63, 0xd6, 0xdc, 0xda, 0x84, 0xa4, 0xb8, 0x4b, 0xfb, 0x0e, 0x00,
    0x15, 0x00, 0xac, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
];

pub const DEFAULT_FAKE_HTTP: &[u8] = b"GET / HTTP/1.1\r\nHost: www.wikipedia.org\r\n\r\n";
pub const DEFAULT_FAKE_UDP: &[u8] = &[0; 64];
pub const DEFAULT_FAKE_QUIC_COMPAT_LEN: usize = 620;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct HttpHost<'a> {
    pub host: &'a [u8],
    pub port: u16,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct HttpMarkerInfo {
    pub method_start: usize,
    pub host_start: usize,
    pub host_end: usize,
    pub port: u16,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TlsMarkerInfo {
    pub ext_len_start: usize,
    pub ech_ext_start: Option<usize>,
    pub sni_ext_start: usize,
    pub host_start: usize,
    pub host_end: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TlsExtensionInfo {
    pub ext_type: u16,
    pub type_offset: usize,
    pub data_offset: usize,
    pub data_len: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TlsClientHelloLayout {
    pub markers: TlsMarkerInfo,
    pub record_payload_len: usize,
    pub handshake_payload_len: usize,
    pub extensions: Vec<TlsExtensionInfo>,
    /// Payload range of every record the ClientHello spans; empty for a bare handshake.
    pub record_payload_spans: Vec<Range<usize>>,
    /// Host name ranges, one per record the host crosses. `markers.host_start..host_end`
    /// is contiguous only when this holds one range.
    pub host_spans: Vec<Range<usize>>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuicInitialInfo {
    pub version: u32,
    pub client_hello: Vec<u8>,
    pub tls_info: TlsMarkerInfo,
    pub is_crypto_complete: bool,
}

impl QuicInitialInfo {
    pub fn host(&self) -> &[u8] {
        &self.client_hello[self.tls_info.host_start..self.tls_info.host_end]
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct QuicCryptoFrameInfo {
    pub crypto_offset: usize,
    pub data_offset: usize,
    pub data_len: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuicInitialLayout {
    pub info: QuicInitialInfo,
    pub ciphertext_payload_offset: usize,
    pub crypto_frames: Vec<QuicCryptoFrameInfo>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum QuicInitialBrowserProfile {
    ChromeAndroid,
    FirefoxAndroid,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuicInitialSeed {
    pub version: u32,
    pub dcid: Vec<u8>,
    pub scid: Vec<u8>,
    pub token: Vec<u8>,
    pub client_hello: Vec<u8>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QuicInitialPacketLayout {
    pub crypto_frame_offsets: Vec<usize>,
    pub min_datagram_len: usize,
    pub extra_tail_padding: usize,
    pub packet_number: u32,
}

impl QuicInitialPacketLayout {
    pub fn contiguous(min_datagram_len: usize) -> Self {
        Self { crypto_frame_offsets: Vec::new(), min_datagram_len, extra_tail_padding: 0, packet_number: 0 }
    }

    pub fn split_at(split_offset: usize, min_datagram_len: usize) -> Self {
        Self { crypto_frame_offsets: vec![split_offset], min_datagram_len, extra_tail_padding: 0, packet_number: 0 }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PacketMutation {
    pub rc: isize,
    pub bytes: Vec<u8>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct OracleRng {
    state: u32,
}

impl OracleRng {
    pub const fn seeded(seed: u32) -> Self {
        Self { state: seed }
    }

    pub fn next_raw(&mut self) -> u32 {
        self.state = self.state.wrapping_mul(1_103_515_245).wrapping_add(12_345);
        (self.state >> 16) & 0x7fff
    }

    pub fn next_u8(&mut self) -> u8 {
        (self.next_raw() & 0xff) as u8
    }

    pub fn next_mod(&mut self, modulus: usize) -> usize {
        if modulus == 0 {
            return 0;
        }
        (self.next_raw() as usize) % modulus
    }
}

#[non_exhaustive]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IpIdMode {
    Seq,
    SeqGroup,
    Rnd,
    Zero,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TcpSegmentHint {
    pub snd_mss: Option<i64>,
    pub advmss: Option<i64>,
    pub pmtu: Option<i64>,
    pub ip_header_overhead: i64,
}

impl TcpSegmentHint {
    pub fn adaptive_budget(self) -> i64 {
        if self.snd_mss.is_some_and(|value| value >= 64) {
            return self.snd_mss.unwrap_or(1448);
        }
        if self.advmss.is_some_and(|value| value >= 64) {
            return self.advmss.unwrap_or(1448);
        }
        if let Some(value) = self.pmtu {
            let adjusted = value.saturating_sub(self.ip_header_overhead);
            if adjusted > 0 {
                return adjusted;
            }
        }
        1448
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn oracle_rng_next_mod_zero_returns_zero() {
        let mut rng = OracleRng::seeded(42);
        assert_eq!(rng.next_mod(0), 0);
    }

    #[test]
    fn tcp_segment_hint_budget_uses_fallback_order() {
        assert_eq!(
            TcpSegmentHint { snd_mss: Some(96), advmss: Some(120), pmtu: Some(1500), ip_header_overhead: 40 }
                .adaptive_budget(),
            96,
        );
        assert_eq!(
            TcpSegmentHint { snd_mss: Some(63), advmss: Some(120), pmtu: Some(1500), ip_header_overhead: 40 }
                .adaptive_budget(),
            120,
        );
        assert_eq!(
            TcpSegmentHint { snd_mss: None, advmss: Some(63), pmtu: Some(1500), ip_header_overhead: 40 }
                .adaptive_budget(),
            1460,
        );
        assert_eq!(
            TcpSegmentHint { snd_mss: None, advmss: None, pmtu: None, ip_header_overhead: 40 }.adaptive_budget(),
            1448,
        );
    }
}
