use std::num::NonZeroUsize;

mod activity;
mod association;
mod datagram;
mod destination;

pub(super) use activity::ActivityClock;
pub(in crate::io_loop) use association::UdpAssociation;
pub(super) use datagram::{OutboundDatagram, RemoteErrorContext};
pub(in crate::io_loop) use destination::UdpDestination;

pub(super) const UDP_OUTBOUND_QUEUE_CAPACITY: usize = 16;
pub(super) const UDP_DESTINATION_CAPACITY: usize = 256;

// At most 512 associations retain 32,768 tuple leases in total. Removing a lease
// only forces a fresh UID lookup; it never grants admission to an unknown flow.
pub(crate) const UDP_ATTRIBUTION_ID_CAPACITY: NonZeroUsize = match NonZeroUsize::new(64) {
    Some(capacity) => capacity,
    // Infallible: the literal capacity 64 is non-zero.
    None => panic!("UDP attribution capacity must be non-zero"),
};
