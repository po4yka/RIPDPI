mod packet_fd;

use crate::stats::TunFault;
use smoltcp::phy::{Device, DeviceCapabilities, Medium, RxToken, TxToken};
use smoltcp::time::Instant;
use std::collections::VecDeque;
use std::sync::Arc;

use crate::Stats;

pub use packet_fd::PacketFd;

/// A smoltcp `Device` implementation backed by two in-memory packet queues.
///
/// - `rx_queue`: packets waiting to be consumed by smoltcp (injected externally).
/// - `tx_queue`: packets produced by smoltcp, pending write to the TUN fd.
///
/// The TUN fd is owned by `io_loop_task`, not by this device.  All TUN
/// reads/writes happen in `io_loop_task` code; this struct only mediates between
/// the raw byte streams and smoltcp's internal state machines.
/// Hard limit on queued packets per direction. Sized to absorb short bursts
/// (a few MB at MTU 1500) without allowing unbounded memory growth under flood.
const DEFAULT_MAX_QUEUE_DEPTH: usize = 4096;
const DEFAULT_MAX_TX_QUEUE_BYTES: usize = 8 * 1024 * 1024;

pub struct TunTxQueue {
    packets: VecDeque<Vec<u8>>,
    queued_bytes: usize,
    max_packets: usize,
    max_bytes: usize,
    dropped_packets: u64,
    drop_stats: Option<Arc<Stats>>,
}

impl TunTxQueue {
    fn new(max_packets: usize, max_bytes: usize) -> Self {
        Self { packets: VecDeque::new(), queued_bytes: 0, max_packets, max_bytes, dropped_packets: 0, drop_stats: None }
    }

    pub fn set_drop_stats(&mut self, stats: Arc<Stats>) {
        self.drop_stats = Some(stats);
    }

    pub fn push_back(&mut self, packet: Vec<u8>) -> bool {
        let exceeds_bytes = self.queued_bytes.checked_add(packet.len()).is_none_or(|bytes| bytes > self.max_bytes);
        if self.packets.len() >= self.max_packets || exceeds_bytes {
            self.dropped_packets = self.dropped_packets.saturating_add(1);
            if let Some(stats) = &self.drop_stats {
                stats.tun.record_fault(TunFault::QueueDrop);
            }
            return false;
        }
        self.queued_bytes += packet.len();
        self.packets.push_back(packet);
        true
    }

    pub fn pop_front(&mut self) -> Option<Vec<u8>> {
        let packet = self.packets.pop_front()?;
        self.queued_bytes = self.queued_bytes.saturating_sub(packet.len());
        Some(packet)
    }

    pub fn clear(&mut self) {
        self.packets.clear();
        self.queued_bytes = 0;
    }

    /// Whether a packet of `len` bytes fits in the queue now.
    pub fn has_room_for(&self, len: usize) -> bool {
        self.packets.len() < self.max_packets && self.queued_bytes.saturating_add(len) <= self.max_bytes
    }

    pub fn front(&self) -> Option<&Vec<u8>> {
        self.packets.front()
    }

    pub fn len(&self) -> usize {
        self.packets.len()
    }

    pub fn is_empty(&self) -> bool {
        self.packets.is_empty()
    }

    pub fn queued_bytes(&self) -> usize {
        self.queued_bytes
    }

    pub fn dropped_packets(&self) -> u64 {
        self.dropped_packets
    }
}

pub struct TunDevice {
    pub rx_queue: VecDeque<Vec<u8>>,
    pub tx_queue: TunTxQueue,
    pub mtu: usize,
    max_rx_depth: usize,
    /// Packets dropped because `rx_queue` was at capacity.
    pub rx_drops: u64,
}

impl TunDevice {
    pub fn new(mtu: usize) -> Self {
        Self {
            rx_queue: VecDeque::new(),
            tx_queue: TunTxQueue::new(DEFAULT_MAX_QUEUE_DEPTH, DEFAULT_MAX_TX_QUEUE_BYTES),
            mtu,
            max_rx_depth: DEFAULT_MAX_QUEUE_DEPTH,
            rx_drops: 0,
        }
    }

    pub fn set_tun_queue_drop_stats(&mut self, stats: Arc<Stats>) {
        self.tx_queue.set_drop_stats(stats);
    }

    pub(crate) fn queue_tx(&mut self, packet: Vec<u8>) -> bool {
        self.tx_queue.push_back(packet)
    }

    pub(crate) fn next_tx(&mut self) -> Option<Vec<u8>> {
        self.tx_queue.pop_front()
    }

    pub(crate) fn has_pending_tx(&self) -> bool {
        !self.tx_queue.is_empty()
    }

    /// Push a packet onto the RX queue. Returns `false` and increments
    /// `rx_drops` if the queue is at capacity (tail-drop).
    pub fn push_rx(&mut self, pkt: Vec<u8>) -> bool {
        if self.rx_queue.len() >= self.max_rx_depth {
            self.rx_drops += 1;
            return false;
        }
        self.rx_queue.push_back(pkt);
        true
    }
}

// ── smoltcp RxToken ───────────────────────────────────────────────────────────

/// Owned receive token: holds one packet from `rx_queue`.
pub struct OwnedRxToken(Vec<u8>);

impl RxToken for OwnedRxToken {
    fn consume<R, F>(self, f: F) -> R
    where
        F: FnOnce(&[u8]) -> R,
    {
        f(&self.0)
    }
}

// ── smoltcp TxToken ───────────────────────────────────────────────────────────

/// Transmit token: pushes the constructed packet into `tx_queue` on consume.
pub struct OwnedTxToken<'a>(&'a mut TunTxQueue);

impl<'a> TxToken for OwnedTxToken<'a> {
    fn consume<R, F>(self, len: usize, f: F) -> R
    where
        F: FnOnce(&mut [u8]) -> R,
    {
        let mut buf = vec![0u8; len];
        let result = f(&mut buf);
        self.0.push_back(buf);
        result
    }
}

// Compile-fail regressions for soundness issue #14: `OwnedRxToken` owns
// a heap-allocated `Vec<u8>` consumed exactly once via `RxToken::consume`,
// and `OwnedTxToken<'a>` carries an exclusive `&'a mut TunTxQueue`
// borrow that smoltcp relies on for its single-consumer protocol. A
// future `derive(Copy)` on either type would let safe code consume the
// same packet twice (Rx) or hand out two aliasing exclusive borrows of
// the same `VecDeque` (Tx). The contained types — `Vec<u8>` and `&mut
// TunTxQueue` — are already `!Copy`, so the compiler already rejects
// any future `derive(Copy)`; these blocks pin the soundness argument so
// the next reviewer can read it next to the type declaration.
const _: fn() = || {
    #[allow(dead_code)]
    struct Check<T>(core::marker::PhantomData<T>);
    #[allow(dead_code)]
    trait AmbiguousIfCopy<A> {
        fn check() {}
    }
    impl<T> AmbiguousIfCopy<()> for Check<T> {}
    impl<T: Copy> AmbiguousIfCopy<u8> for Check<T> {}
    <Check<OwnedRxToken> as AmbiguousIfCopy<_>>::check();
};

const _: fn() = || {
    #[allow(dead_code)]
    struct Check<T>(core::marker::PhantomData<T>);
    #[allow(dead_code)]
    trait AmbiguousIfCopy<A> {
        fn check() {}
    }
    impl<T> AmbiguousIfCopy<()> for Check<T> {}
    impl<T: Copy> AmbiguousIfCopy<u8> for Check<T> {}
    <Check<OwnedTxToken<'static>> as AmbiguousIfCopy<_>>::check();
};

// ── smoltcp Device impl ───────────────────────────────────────────────────────

impl Device for TunDevice {
    type RxToken<'a>
        = OwnedRxToken
    where
        Self: 'a;
    type TxToken<'a>
        = OwnedTxToken<'a>
    where
        Self: 'a;

    fn receive(&mut self, _timestamp: Instant) -> Option<(Self::RxToken<'_>, Self::TxToken<'_>)> {
        let pkt = self.rx_queue.pop_front()?;
        Some((OwnedRxToken(pkt), OwnedTxToken(&mut self.tx_queue)))
    }

    fn transmit(&mut self, _timestamp: Instant) -> Option<Self::TxToken<'_>> {
        // `None` makes smoltcp stop egress and send the segment at a later poll. A token that the
        // full queue then drops would lose a segment that smoltcp counts as sent, until an RTO.
        self.tx_queue.has_room_for(self.mtu).then_some(OwnedTxToken(&mut self.tx_queue))
    }

    fn capabilities(&self) -> DeviceCapabilities {
        let mut caps = DeviceCapabilities::default();
        caps.medium = Medium::Ip;
        caps.max_transmission_unit = self.mtu;
        caps
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use smoltcp::iface::{Config as IfaceConfig, Interface, SocketSet};
    use smoltcp::socket::tcp::{self, Socket as TcpSocket};
    use smoltcp::wire::{HardwareAddress, IpAddress, IpCidr};

    // ── Test helpers ─────────────────────────────────────────────────────────

    fn checksum_sum(bytes: &[u8]) -> u32 {
        let mut sum = 0u32;
        let (chunks, remainder) = bytes.as_chunks::<2>();
        for chunk in chunks {
            sum += u32::from(u16::from_be_bytes([chunk[0], chunk[1]]));
        }
        if let Some(last) = remainder.first() {
            sum += u32::from(*last) << 8;
        }
        sum
    }

    fn finalize_checksum(mut sum: u32) -> u16 {
        while sum >> 16 != 0 {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        !(sum as u16)
    }

    fn tcp_checksum_ipv4(src_ip: [u8; 4], dst_ip: [u8; 4], payload: &[u8]) -> u16 {
        let mut sum = checksum_sum(&src_ip);
        sum += checksum_sum(&dst_ip);
        sum += u32::from(6u16);
        sum += u32::from(payload.len() as u16);
        sum += checksum_sum(payload);
        finalize_checksum(sum)
    }

    /// Build a raw IPv4/TCP SYN packet (no payload, with valid checksums).
    fn build_tcp_syn(src_ip: [u8; 4], dst_ip: [u8; 4], src_port: u16, dst_port: u16) -> Vec<u8> {
        let mut pkt = vec![0u8; 40]; // 20-byte IPv4 header + 20-byte TCP header
        pkt[0] = 0x45; // version=4, IHL=5
        pkt[2] = 0;
        pkt[3] = 40; // total length = 40
        pkt[4] = 0x00;
        pkt[5] = 0x01; // ID
        pkt[6] = 0x40;
        pkt[7] = 0x00; // DF flag
        pkt[8] = 64; // TTL
        pkt[9] = 6; // Protocol: TCP
        pkt[12..16].copy_from_slice(&src_ip);
        pkt[16..20].copy_from_slice(&dst_ip);
        pkt[20..22].copy_from_slice(&src_port.to_be_bytes());
        pkt[22..24].copy_from_slice(&dst_port.to_be_bytes());
        pkt[32] = 0x50; // data offset = 5 (20 bytes)
        pkt[33] = 0x02; // SYN flag
        pkt[34] = 0xff;
        pkt[35] = 0xff; // window = 65535
        let ip_checksum = finalize_checksum(checksum_sum(&pkt[..20]));
        pkt[10..12].copy_from_slice(&ip_checksum.to_be_bytes());
        let tcp_checksum = tcp_checksum_ipv4(src_ip, dst_ip, &pkt[20..]);
        pkt[36..38].copy_from_slice(&tcp_checksum.to_be_bytes());
        pkt
    }

    /// Build an IPv4/TCP ACK packet given the SYN-ACK's seq number.
    fn build_tcp_ack(src_ip: [u8; 4], dst_ip: [u8; 4], src_port: u16, dst_port: u16, seq: u32, ack: u32) -> Vec<u8> {
        let mut pkt = vec![0u8; 40];
        pkt[0] = 0x45;
        pkt[2] = 0;
        pkt[3] = 40;
        pkt[8] = 64;
        pkt[9] = 6;
        pkt[12..16].copy_from_slice(&src_ip);
        pkt[16..20].copy_from_slice(&dst_ip);
        pkt[20..22].copy_from_slice(&src_port.to_be_bytes());
        pkt[22..24].copy_from_slice(&dst_port.to_be_bytes());
        pkt[24..28].copy_from_slice(&seq.to_be_bytes());
        pkt[28..32].copy_from_slice(&ack.to_be_bytes());
        pkt[32] = 0x50; // data offset
        pkt[33] = 0x10; // ACK flag
        pkt[34] = 0xff;
        pkt[35] = 0xff;
        let ip_checksum = finalize_checksum(checksum_sum(&pkt[..20]));
        pkt[10..12].copy_from_slice(&ip_checksum.to_be_bytes());
        let tcp_checksum = tcp_checksum_ipv4(src_ip, dst_ip, &pkt[20..]);
        pkt[36..38].copy_from_slice(&tcp_checksum.to_be_bytes());
        pkt
    }

    /// Extract seq and ack numbers from a raw IPv4/TCP packet.
    fn tcp_seq_ack(pkt: &[u8]) -> (u32, u32) {
        let ihl = ((pkt[0] & 0x0f) as usize) * 4;
        let seq = u32::from_be_bytes([pkt[ihl + 4], pkt[ihl + 5], pkt[ihl + 6], pkt[ihl + 7]]);
        let ack = u32::from_be_bytes([pkt[ihl + 8], pkt[ihl + 9], pkt[ihl + 10], pkt[ihl + 11]]);
        (seq, ack)
    }

    fn make_interface(device: &mut TunDevice) -> Interface {
        let config = IfaceConfig::new(HardwareAddress::Ip);
        let mut iface = Interface::new(config, device, Instant::now());
        iface.update_ip_addrs(|addrs| {
            addrs.push(IpCidr::new(IpAddress::v4(127, 0, 0, 1), 8)).unwrap();
        });
        iface.set_any_ip(true);
        iface
    }

    fn make_tcp_socket() -> TcpSocket<'static> {
        TcpSocket::new(tcp::SocketBuffer::new(vec![0u8; 65536]), tcp::SocketBuffer::new(vec![0u8; 65536]))
    }

    /// U-01: Inject a raw IPv4/TCP SYN packet into rx_queue, call iface.poll(),
    ///        verify that smoltcp produces a SYN-ACK in tx_queue.
    #[test]
    fn u01_rx_packet_causes_smoltcp_response() {
        let mut device = TunDevice::new(1500);
        let mut iface = make_interface(&mut device);
        let mut socket_set = SocketSet::new(vec![]);

        let mut sock = make_tcp_socket();
        sock.listen(80).unwrap();
        socket_set.add(sock);

        // Inject TCP SYN: src=10.0.0.1:12345, dst=127.0.0.1:80
        let syn = build_tcp_syn([10, 0, 0, 1], [127, 0, 0, 1], 12345, 80);
        device.rx_queue.push_back(syn);

        // Poll smoltcp
        iface.poll(Instant::now(), &mut device, &mut socket_set);

        // smoltcp must have produced a SYN-ACK response
        assert!(!device.tx_queue.is_empty(), "smoltcp must produce a SYN-ACK packet in tx_queue");
    }

    /// U-02: After completing 3WHS, smoltcp transmits data → appears in tx_queue.
    ///
    /// Establishes a connection via manual SYN→SYN-ACK→ACK sequence, then
    /// calls `send_slice` on the TcpSocket and verifies that smoltcp outputs
    /// a data packet into tx_queue.
    #[test]
    fn u02_smoltcp_transmit_data_appears_in_tx_queue() {
        let mut device = TunDevice::new(1500);
        let mut iface = make_interface(&mut device);
        let mut socket_set = SocketSet::new(vec![]);

        let mut sock = make_tcp_socket();
        sock.listen(80).unwrap();
        let handle = socket_set.add(sock);

        let src_ip = [10, 0, 0, 1];
        let dst_ip = [127, 0, 0, 1];
        let src_port = 12345u16;
        let dst_port = 80u16;

        // Step 1: SYN
        let syn = build_tcp_syn(src_ip, dst_ip, src_port, dst_port);
        device.rx_queue.push_back(syn);
        iface.poll(Instant::now(), &mut device, &mut socket_set);

        // Step 2: SYN-ACK from smoltcp
        let syn_ack = device.tx_queue.pop_front().expect("smoltcp must send SYN-ACK");
        let (server_seq, _client_ack) = tcp_seq_ack(&syn_ack);

        // Step 3: ACK from client (acks server_seq + 1)
        let ack = build_tcp_ack(src_ip, dst_ip, src_port, dst_port, 1, server_seq + 1);
        device.rx_queue.push_back(ack);
        iface.poll(Instant::now(), &mut device, &mut socket_set);
        device.tx_queue.clear(); // discard any smoltcp-generated ACKs

        // Step 4: Write data via smoltcp send_slice
        {
            let tcp = socket_set.get_mut::<TcpSocket>(handle);
            assert!(tcp.is_open(), "socket must be ESTABLISHED after 3WHS");
            tcp.send_slice(b"hello").expect("send_slice must succeed");
        }

        // Step 5: Poll to flush the data into tx_queue
        iface.poll(Instant::now(), &mut device, &mut socket_set);

        assert!(!device.tx_queue.is_empty(), "smoltcp must produce a data segment in tx_queue after send_slice");
    }
}
