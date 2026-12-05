use ripdpi_config::TcpChainStep;

use super::TcpHostFakeExecContext;
use super::pacing::await_hostfake_writable;
use crate::tcp_plan::flags::step_original_tcp_flags;
use crate::transport_io::{RawPath, SendStep};
use crate::types::OutboundSendError;

const WRITE_HOSTFAKE_ACTION: &str = "write_hostfake";

pub(super) fn write_hostfake_payload(
    ctx: &mut TcpHostFakeExecContext<'_>,
    payload: &[u8],
    step_family: &'static str,
    step_fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<usize, OutboundSendError> {
    let bytes_committed = SendStep::strategy(WRITE_HOSTFAKE_ACTION, step_family, step_fallback, bytes_committed)
        .write(ctx.writer, payload)?;
    await_hostfake_writable(ctx, step_family, step_fallback, bytes_committed)?;
    Ok(bytes_committed)
}

pub(super) fn write_hostfake_payload_with_optional_flags(
    ctx: &mut TcpHostFakeExecContext<'_>,
    configured_step: &TcpChainStep,
    payload: &[u8],
    step_family: &'static str,
    step_fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<usize, OutboundSendError> {
    let bytes_committed = RawPath::new(ctx.config, ctx.group, ctx.md5sig).write(
        SendStep::strategy(WRITE_HOSTFAKE_ACTION, step_family, step_fallback, bytes_committed),
        ctx.writer,
        payload,
        step_original_tcp_flags(configured_step),
    )?;
    await_hostfake_writable(ctx, step_family, step_fallback, bytes_committed)?;
    Ok(bytes_committed)
}
