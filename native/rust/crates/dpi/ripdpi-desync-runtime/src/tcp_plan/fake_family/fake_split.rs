use crate::activation::pad_fake_payload;
use ripdpi_config::TcpChainStep;
use ripdpi_desync::build_fake_region_bytes;

use crate::tcp_plan::emissions::{build_ordered_fake_split_emissions, ordered_segments_from_emissions};
use crate::transport_io::{RawPath, SendStep};
use crate::types::OutboundSendError;

use super::TcpFakeFamilyExecContext;
use super::options::FakeStepOptions;
use crate::tcp_plan::decision::TcpStepControl;

#[allow(clippy::too_many_arguments)]
pub(crate) fn execute(
    ctx: &mut TcpFakeFamilyExecContext<'_>,
    configured_step: &TcpChainStep,
    chunk: &[u8],
    start: usize,
    end: usize,
    step_family: &'static str,
    step_fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<(usize, TcpStepControl), OutboundSendError> {
    let second = &ctx.plan.tampered[end..];
    let opts = FakeStepOptions::new(ctx, configured_step);
    if second.is_empty() {
        let bytes_committed = RawPath::new(ctx.config, ctx.group, ctx.md5sig).write(
            SendStep::strategy("write_fakesplit", step_family, step_fallback, bytes_committed),
            ctx.writer,
            chunk,
            opts.original_flags,
        )?;
        SendStep::strategy("await_writable_fakesplit", step_family, step_fallback, bytes_committed).await_writable(
            ctx.writer,
            opts.wait.0,
            opts.wait.1,
        )?;
        return Ok((bytes_committed, TcpStepControl::ContinueAt(end)));
    }

    let first_fake =
        pad_fake_payload(ctx.group, build_fake_region_bytes(&ctx.fake_packets.primary, start, chunk.len()));
    let second_fake =
        pad_fake_payload(ctx.group, build_fake_region_bytes(&ctx.fake_packets.primary, end, second.len()));
    let first_secondary_fake = ctx
        .fake_packets
        .secondary
        .as_ref()
        .map(|secondary| pad_fake_payload(ctx.group, build_fake_region_bytes(secondary, start, chunk.len())));
    let second_secondary_fake = ctx
        .fake_packets
        .secondary
        .as_ref()
        .map(|secondary| pad_fake_payload(ctx.group, build_fake_region_bytes(secondary, end, second.len())));

    if (first_fake.len() > chunk.len()
        || second_fake.len() > second.len()
        || first_secondary_fake.as_ref().is_some_and(|fake| fake.len() > chunk.len())
        || second_secondary_fake.as_ref().is_some_and(|fake| fake.len() > second.len()))
        && !crate::platform::seqovl_supported()
    {
        let committed =
            super::write_entropy_fallback(ctx, configured_step, chunk, second, step_family, bytes_committed)?;
        return Ok((committed, TcpStepControl::BreakPlanWithFallback(Some("split"))));
    }
    let bytes_committed = if opts.custom_order {
        let ordering = configured_step.fake_ordering();
        let first_fakes: Vec<&[u8]> =
            std::iter::once(first_fake.as_slice()).chain(first_secondary_fake.as_deref()).collect();
        let second_fakes: Vec<&[u8]> =
            std::iter::once(second_fake.as_slice()).chain(second_secondary_fake.as_deref()).collect();
        let emissions = build_ordered_fake_split_emissions(
            ordering.order,
            chunk,
            &first_fakes,
            second,
            &second_fakes,
            ctx.lowering.restore_ttl,
            opts.fake_ttl,
            opts.fake_flags,
            opts.original_flags,
        );
        let ordered_segments = ordered_segments_from_emissions(&emissions, ordering.seq_mode);
        ctx.lowering.note_ordered_fake_ttl_attempt(&ordered_segments);
        RawPath::new(ctx.config, ctx.group, ctx.md5sig).send_ordered_fake_segments(
            SendStep::strategy("send_fake_fakesplit", step_family, step_fallback, bytes_committed),
            ctx.writer,
            &ordered_segments,
            chunk.len() + second.len(),
            opts.timestamp_delta_ticks,
            opts.wait,
        )?
    } else {
        if !chunk.is_empty() && !first_fake.is_empty() {
            ctx.lowering.note_fake_ttl_attempt(opts.fake_ttl);
        }
        let bytes_committed = RawPath::new(ctx.config, ctx.group, ctx.md5sig).send_fake_tcp(
            SendStep::strategy("send_fake_fakesplit", step_family, step_fallback, bytes_committed),
            ctx.writer,
            chunk,
            &first_fake,
            opts.fake_ttl,
            opts.tcp_options(ctx.config.process.protect_path.as_deref(), first_secondary_fake.as_deref()),
            opts.wait,
        )?;
        if !second.is_empty() && !second_fake.is_empty() {
            ctx.lowering.note_fake_ttl_attempt(opts.fake_ttl);
        }
        RawPath::new(ctx.config, ctx.group, ctx.md5sig).send_fake_tcp(
            SendStep::strategy("send_fake_fakesplit", step_family, step_fallback, bytes_committed),
            ctx.writer,
            second,
            &second_fake,
            opts.fake_ttl,
            opts.tcp_options(ctx.config.process.protect_path.as_deref(), second_secondary_fake.as_deref()),
            opts.wait,
        )?
    };
    Ok((bytes_committed, TcpStepControl::BreakPlan))
}
