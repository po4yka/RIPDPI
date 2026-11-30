#[cfg(test)]
use std::net::SocketAddr;
use std::sync::Arc;

use ripdpi_flow_app_attribution::FlowRegistrationId;

use super::UdpDestination;
use crate::io_loop::packet::UdpErrorQuote;
#[cfg(test)]
use crate::session::TargetAddr;
use crate::session::udp::UdpMemoryBudget;

pub(in crate::io_loop::udp_assoc) struct OutboundDatagram {
    pub(in crate::io_loop::udp_assoc) destination: Arc<UdpDestination>,
    pub(in crate::io_loop::udp_assoc) payload: Vec<u8>,
    pub(in crate::io_loop::udp_assoc) error_context: Option<RemoteErrorContext>,
    _queued_bytes: tokio::sync::OwnedSemaphorePermit,
}

impl OutboundDatagram {
    #[cfg(test)]
    pub(in crate::io_loop::udp_assoc) fn try_new(
        dest: TargetAddr,
        resolved_dest: SocketAddr,
        response_source: SocketAddr,
        payload: &[u8],
        memory_budget: &UdpMemoryBudget,
    ) -> Option<Self> {
        Self::try_new_for_destination(
            Arc::new(UdpDestination::new(dest, resolved_dest, response_source, None)),
            payload,
            memory_budget,
        )
    }

    pub(in crate::io_loop::udp_assoc) fn try_new_for_destination(
        destination: Arc<UdpDestination>,
        payload: &[u8],
        memory_budget: &UdpMemoryBudget,
    ) -> Option<Self> {
        let queued_bytes = memory_budget.try_reserve_queued_bytes(payload.len())?;
        Some(Self { destination, payload: payload.to_vec(), error_context: None, _queued_bytes: queued_bytes })
    }
}

pub(in crate::io_loop::udp_assoc) struct RemoteErrorContext {
    pub(in crate::io_loop::udp_assoc) registration_id: FlowRegistrationId,
    pub(in crate::io_loop::udp_assoc) destination: Arc<UdpDestination>,
    pub(in crate::io_loop::udp_assoc) quote: UdpErrorQuote,
    _bytes: tokio::sync::OwnedSemaphorePermit,
}

impl RemoteErrorContext {
    pub(in crate::io_loop::udp_assoc) fn capture(
        packet: &[u8],
        registration_id: FlowRegistrationId,
        destination: Arc<UdpDestination>,
        budget: &UdpMemoryBudget,
    ) -> Option<Self> {
        let quote = UdpErrorQuote::capture(packet)?;
        let bytes = budget.try_reserve_queued_bytes(quote.len())?;
        Some(Self { registration_id, destination, quote, _bytes: bytes })
    }
}
