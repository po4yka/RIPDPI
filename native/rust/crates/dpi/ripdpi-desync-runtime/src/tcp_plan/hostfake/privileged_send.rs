use super::TcpHostFakeExecContext;
use super::pacing::hostfake_pacing;
use crate::platform;
use crate::transport_io::{RawPath, SendStep};
use crate::types::OutboundSendError;

const SEND_FAKE_HOSTFAKE_ACTION: &str = "send_fake_hostfake";

pub(super) fn send_hostfake_ordered_segments(
    ctx: &mut TcpHostFakeExecContext<'_>,
    ordered_segments: &[platform::OrderedTcpSegment<'_>],
    original_len: usize,
    step_family: &'static str,
    step_fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<usize, OutboundSendError> {
    let timestamp_delta_ticks =
        ctx.group.actions.fake_tcp_timestamp_enabled.then_some(ctx.group.actions.fake_tcp_timestamp_delta_ticks);
    ctx.lowering.note_ordered_fake_ttl_attempt(ordered_segments);
    RawPath::new(ctx.config, ctx.group, ctx.md5sig).send_ordered_fake_segments(
        SendStep::strategy(SEND_FAKE_HOSTFAKE_ACTION, step_family, step_fallback, bytes_committed),
        ctx.writer,
        ordered_segments,
        original_len,
        timestamp_delta_ticks,
        hostfake_pacing(ctx),
    )
}
