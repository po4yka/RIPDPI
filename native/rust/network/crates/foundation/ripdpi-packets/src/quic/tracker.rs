use std::collections::VecDeque;
use std::fmt;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::{Duration, Instant};

use ring::digest::{SHA256, digest};

use super::QUIC_MAX_CRYPTO_LEN;
use super::datagram::{InitialPayload, decode_initial_payloads, first_initial};
use super::initial_packet::{QuicInitialHeader, client_hello_host};
use crate::util::read_u24;

const MAX_ATTEMPTS: usize = 32;
const MAX_PROCESS_ATTEMPTS: usize = 128;
const MAX_OTHER_KEYS: usize = 4;
const MAX_AGE: Duration = Duration::from_secs(5);

static PENDING: AtomicUsize = AtomicUsize::new(0);

struct PendingSlot;

impl PendingSlot {
    fn acquire() -> Option<Self> {
        PENDING
            .try_update(Ordering::Relaxed, Ordering::Relaxed, |used| (used < MAX_PROCESS_ATTEMPTS).then_some(used + 1))
            .ok()?;
        Some(Self)
    }
}

impl Drop for PendingSlot {
    fn drop(&mut self) {
        PENDING.fetch_sub(1, Ordering::Relaxed);
    }
}

fn token_fingerprint(token: &[u8]) -> Option<[u8; 32]> {
    if token.is_empty() {
        return None;
    }
    let mut fingerprint = [0; 32];
    fingerprint.copy_from_slice(digest(&SHA256, token).as_ref());
    Some(fingerprint)
}

#[derive(Clone)]
pub struct QuicClientHello {
    pub version: u32,
    host: Vec<u8>,
}

impl QuicClientHello {
    fn parse(version: u32, bytes: &[u8]) -> Option<Self> {
        let host = client_hello_host(bytes, true)?;
        Some(Self { version, host: host.to_vec() })
    }

    pub fn host(&self) -> &[u8] {
        &self.host
    }
}

pub struct QuicClientHelloTracker<K> {
    attempts: VecDeque<Attempt<K>>,
}

impl<K> Default for QuicClientHelloTracker<K> {
    fn default() -> Self {
        Self { attempts: VecDeque::new() }
    }
}

impl<K> fmt::Debug for QuicClientHelloTracker<K> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("QuicClientHelloTracker").field("pending", &self.attempts.len()).finish()
    }
}

struct Attempt<K> {
    key: K,
    version: u32,
    dcid: Vec<u8>,
    scid: Vec<u8>,
    token: Option<[u8; 32]>,
    started: Instant,
    largest_pn: u64,
    stream: CryptoStream,
    slot: PendingSlot,
}

impl<K: Eq> Attempt<K> {
    fn same_client(&self, key: &K, header: QuicInitialHeader<'_>, token: Option<[u8; 32]>) -> bool {
        self.key == *key && self.version == header.version && self.scid == header.scid && self.token == token
    }
}

impl<K: Eq> QuicClientHelloTracker<K> {
    pub fn retain_flows(&mut self, mut keep: impl FnMut(&K) -> bool) {
        self.attempts.retain(|attempt| keep(&attempt.key));
    }

    pub fn expire(&mut self, now: Instant) {
        while self.attempts.front().is_some_and(|attempt| now.saturating_duration_since(attempt.started) >= MAX_AGE) {
            self.attempts.pop_front();
        }
    }

    pub fn observe(&mut self, key: K, datagram: &[u8], now: Instant) -> Option<QuicClientHello> {
        self.expire(now);
        let (packet, header) = first_initial(datagram)?;
        let token = token_fingerprint(header.token);
        let matching = |attempt: &Attempt<K>| attempt.same_client(&key, header, token);
        let index = self.attempts.iter().position(|attempt| matching(attempt) && attempt.dcid == header.dcid);
        let previous_pn = index.map(|idx| self.attempts[idx].largest_pn);
        let direct = (!header.dcid.is_empty())
            .then(|| decode_initial_payloads(packet, header, header.dcid, previous_pn))
            .flatten();
        let (index, (packets, largest_pn)) = match direct {
            Some(payloads) => (index, payloads),
            None => self
                .attempts
                .iter()
                .enumerate()
                .rev()
                .filter(|(_, attempt)| matching(attempt) && attempt.dcid != header.dcid)
                .take(MAX_OTHER_KEYS)
                .find_map(|(idx, attempt)| {
                    decode_initial_payloads(packet, header, &attempt.dcid, Some(attempt.largest_pn))
                        .map(|payloads| (Some(idx), payloads))
                })?,
        };
        if let Some(index) = index {
            let attempt = &mut self.attempts[index];
            attempt.largest_pn = largest_pn;
            match attempt.stream.merge(&packets) {
                Some(false) => return None,
                Some(true) => return self.attempts.remove(index)?.stream.finish(header.version),
                None => {
                    self.attempts.remove(index);
                    return None;
                }
            }
        }
        if let [packet] = packets.as_slice()
            && let [frame] = packet.frames.as_slice()
            && frame.crypto_offset == 0
        {
            let bytes = &packet.payload[frame.data_offset..frame.data_offset + frame.data_len];
            if read_u24(bytes, 1).is_some_and(|length| length + 4 == bytes.len()) {
                return QuicClientHello::parse(header.version, bytes);
            }
        }
        let mut stream = CryptoStream::default();
        if stream.merge(&packets)? {
            return stream.finish(header.version);
        }
        if stream.count != 0 {
            let slot = if self.attempts.len() == MAX_ATTEMPTS {
                self.attempts.pop_front()?.slot
            } else {
                PendingSlot::acquire()?
            };
            self.attempts.push_back(Attempt {
                key,
                version: header.version,
                dcid: header.dcid.to_vec(),
                scid: header.scid.to_vec(),
                token,
                started: now,
                largest_pn,
                stream,
                slot,
            });
        }
        None
    }
}

#[derive(Default)]
struct CryptoStream {
    data: Vec<u8>,
    received: Vec<u64>,
    count: usize,
}

impl CryptoStream {
    fn merge(&mut self, packets: &[InitialPayload]) -> Option<bool> {
        for packet in packets {
            for frame in &packet.frames {
                if frame.data_len == 0 {
                    continue;
                }
                let end = frame.crypto_offset + frame.data_len;
                if end > self.data.len() {
                    let capacity = end.next_power_of_two();
                    self.data.reserve_exact(capacity - self.data.len());
                    self.received.reserve_exact(capacity.div_ceil(64) - self.received.len());
                    self.data.resize(end, 0);
                    self.received.resize(end.div_ceil(64), 0);
                }
                let bytes = &packet.payload[frame.data_offset..frame.data_offset + frame.data_len];
                for (offset, byte) in (frame.crypto_offset..end).zip(bytes) {
                    let bit = 1u64 << (offset % 64);
                    let word = &mut self.received[offset / 64];
                    if *word & bit == 0 {
                        self.data[offset] = *byte;
                        *word |= bit;
                        self.count += 1;
                    } else if self.data[offset] != *byte {
                        return None;
                    }
                }
            }
        }
        if self.received.first().is_none_or(|word| word & 0xf != 0xf) {
            return Some(false);
        }
        let length = 4 + read_u24(&self.data, 1)?;
        if self.data[0] != 1 || length > QUIC_MAX_CRYPTO_LEN || self.data.len() > length {
            return None;
        }
        Some(self.count == length)
    }

    fn finish(self, version: u32) -> Option<QuicClientHello> {
        QuicClientHello::parse(version, &self.data)
    }
}
