const RECORD_HEADER_LEN: usize = 5;
const FULL_RECORD_LEN: usize = 1 << 14;

#[derive(Debug, Clone, Default)]
pub struct TlsRecordCursor {
    header: [u8; RECORD_HEADER_LEN],
    header_len: usize,
    body_left: usize,
    last_record_len: usize,
    records: u64,
    not_tls: bool,
}

impl TlsRecordCursor {
    pub fn observe(&mut self, mut bytes: &[u8]) {
        while !self.not_tls && !bytes.is_empty() {
            if self.body_left > 0 {
                let take = self.body_left.min(bytes.len());
                self.body_left -= take;
                bytes = &bytes[take..];
                if self.body_left == 0 {
                    self.records += 1;
                }
                continue;
            }
            self.header[self.header_len] = bytes[0];
            self.header_len += 1;
            bytes = &bytes[1..];
            self.not_tls = match self.header_len {
                1 => !(0x14..=0x17).contains(&self.header[0]),
                2 => self.header[1] != 0x03,
                _ => false,
            };
            if self.not_tls {
                self.header_len = 0;
            } else if self.header_len == RECORD_HEADER_LEN {
                self.header_len = 0;
                self.body_left = usize::from(u16::from_be_bytes([self.header[3], self.header[4]]));
                self.last_record_len = self.body_left;
                if self.body_left == 0 {
                    self.records += 1;
                }
            }
        }
    }

    pub fn expects_more(&self) -> bool {
        !self.not_tls && (self.header_len > 0 || self.body_left > 0 || self.last_record_len >= FULL_RECORD_LEN)
    }

    pub fn tls_records(&self) -> Option<u64> {
        (!self.not_tls).then_some(self.records)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const FULL_DATA_HEADER: [u8; 5] = [0x17, 0x03, 0x03, 0x40, 0x00];

    #[test]
    fn a_stream_rests_with_data_in_flight_inside_a_record_or_after_a_full_one() {
        let mut cursor = TlsRecordCursor::default();
        assert!(!cursor.expects_more(), "nothing seen yet");

        cursor.observe(&[0x16, 0x03, 0x03, 0x00, 0x02, 0xaa, 0xbb]);
        assert!(!cursor.expects_more(), "a small complete record is a resting point");
        assert_eq!(cursor.tls_records(), Some(1));

        cursor.observe(&FULL_DATA_HEADER[..3]);
        assert!(cursor.expects_more(), "a split header");
        cursor.observe(&FULL_DATA_HEADER[3..]);
        cursor.observe(&[0; 100]);
        assert!(cursor.expects_more(), "inside a record");
        cursor.observe(&vec![0; (1 << 14) - 100]);
        assert!(cursor.expects_more(), "right after a full-size record");
        assert_eq!(cursor.tls_records(), Some(2));

        cursor.observe(&[0x17, 0x03, 0x03, 0x00, 0x00]);
        assert!(!cursor.expects_more(), "an empty record after it is a resting point");
        assert_eq!(cursor.tls_records(), Some(3));
    }

    #[test]
    fn a_non_tls_stream_is_never_in_flight() {
        let mut cursor = TlsRecordCursor::default();
        cursor.observe(b"pu");
        assert!(!cursor.expects_more(), "the first byte already rules out a record header");
        cursor.observe(b"sh HTTP/1.1 200 OK\r\n");
        assert!(!cursor.expects_more());
        assert_eq!(cursor.tls_records(), None);
        cursor.observe(&FULL_DATA_HEADER);
        assert!(!cursor.expects_more(), "a stream that proved not to be TLS stays untracked");
    }
}
