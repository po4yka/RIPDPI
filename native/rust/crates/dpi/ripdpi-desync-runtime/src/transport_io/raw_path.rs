use std::net::TcpStream;

use ripdpi_config::{DesyncGroup, RuntimeConfig};

use crate::platform;
use crate::types::OutboundSendError;

use super::send_step::SendStep;

#[derive(Debug, Clone, Copy)]
pub(crate) struct RawPath<'a> {
    pub(crate) default_ttl: u8,
    pub(crate) protect_path: Option<&'a str>,
    pub(crate) md5sig: bool,
    pub(crate) ip_id_mode: Option<ripdpi_packets::IpIdMode>,
}

impl<'a> RawPath<'a> {
    pub(crate) fn new(config: &'a RuntimeConfig, group: &DesyncGroup, md5sig: bool) -> Self {
        Self {
            default_ttl: config.network.default_ttl,
            protect_path: config.process.protect_path.as_deref(),
            md5sig,
            ip_id_mode: group.actions.ip_id_mode,
        }
    }

    pub(crate) fn write(
        self,
        step: SendStep,
        stream: &TcpStream,
        bytes: &[u8],
        flags: platform::TcpFlagOverrides,
    ) -> Result<usize, OutboundSendError> {
        if flags.is_empty() {
            return step.write(stream, bytes);
        }
        step.result(platform::send_flagged_tcp_payload(
            stream,
            bytes,
            self.default_ttl,
            self.protect_path,
            self.md5sig,
            flags,
            self.ip_id_mode,
        ))
        .map_err(OutboundSendError::with_possible_payload_commit)
        .map(|()| step.committed() + bytes.len())
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) fn send_fake_tcp(
        self,
        step: SendStep,
        stream: &TcpStream,
        original_prefix: &[u8],
        fake_prefix: &[u8],
        ttl: u8,
        options: platform::FakeTcpOptions<'_>,
        wait: platform::TcpStageWait,
    ) -> Result<usize, OutboundSendError> {
        step.result(platform::send_fake_tcp(
            stream,
            original_prefix,
            fake_prefix,
            ttl,
            self.md5sig,
            self.default_ttl,
            options,
            self.ip_id_mode,
            wait,
        ))
        .map_err(OutboundSendError::with_possible_payload_commit)
        .map(|()| step.committed() + original_prefix.len())
    }

    pub(crate) fn send_ordered_fake_segments(
        self,
        step: SendStep,
        stream: &TcpStream,
        segments: &[platform::OrderedTcpSegment<'_>],
        original_payload_len: usize,
        timestamp_delta_ticks: Option<i32>,
        wait: platform::TcpStageWait,
    ) -> Result<usize, OutboundSendError> {
        step.result(platform::send_ordered_tcp_segments(
            stream,
            segments,
            original_payload_len,
            self.default_ttl,
            self.protect_path,
            self.md5sig,
            timestamp_delta_ticks,
            self.ip_id_mode,
            wait,
        ))
        .map_err(OutboundSendError::with_possible_payload_commit)
        .map(|()| step.committed() + original_payload_len)
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) fn send_ip_fragmented(
        self,
        step: SendStep,
        stream: &TcpStream,
        payload: &[u8],
        split_offset: usize,
        disorder: bool,
        ipv6_ext: ripdpi_ipfrag::Ipv6ExtHeaders,
        flags: platform::TcpFlagOverrides,
    ) -> Result<usize, OutboundSendError> {
        step.result(
            platform::send_ip_fragmented_tcp(
                stream,
                payload,
                split_offset,
                self.default_ttl,
                self.protect_path,
                disorder,
                ipv6_ext,
                flags,
                self.ip_id_mode,
            )
            .map_err(platform::TcpFragmentSendError::classify),
        )
        .map(|()| step.committed() + payload.len())
    }
}
