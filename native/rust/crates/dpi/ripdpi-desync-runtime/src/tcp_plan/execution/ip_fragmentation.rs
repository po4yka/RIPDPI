use super::{TcpPlanStepExecContext, TcpPlanStepInput};
use crate::strategy_family::{log_ipfrag2_flow_fallback, should_fallback_ipfrag2_tcp_error};
use crate::tcp_plan::decision::TcpStepControl;
use crate::tcp_plan::flags::step_original_tcp_flags;
use crate::transport_io::{RawPath, SendStep};
use crate::types::OutboundSendError;

pub(super) fn execute(
    ctx: &mut TcpPlanStepExecContext<'_>,
    input: &TcpPlanStepInput<'_>,
) -> Result<(usize, TcpStepControl), OutboundSendError> {
    let payload = input.configured_step.ip_frag_payload();
    let extensions = payload.map_or_else(Default::default, |payload| payload.ipv6_extensions);
    let (bytes_committed, control) = match RawPath::new(ctx.config, ctx.group, false).send_ip_fragmented(
        SendStep::strategy("write_ipfrag2", input.step_family, input.step_fallback, input.bytes_committed),
        ctx.writer,
        &ctx.plan.tampered,
        input.end,
        payload.is_some_and(|payload| payload.disorder),
        ripdpi_ipfrag::Ipv6ExtHeaders {
            hop_by_hop: extensions.hop_by_hop,
            dest_opt: extensions.dest_opt,
            dest_opt_fragmentable: extensions.dest_opt2,
            routing: extensions.routing,
            second_frag_next_override: extensions.second_frag_next_override,
        },
        step_original_tcp_flags(input.configured_step),
    ) {
        Ok(committed) => (committed, TcpStepControl::BreakPlan),
        Err(err) if should_fallback_ipfrag2_tcp_error(err.source_error()) => {
            log_ipfrag2_flow_fallback(&err);
            let committed = RawPath::new(ctx.config, ctx.group, false).write(
                SendStep::strategy("write_ipfrag2", input.step_family, input.step_fallback, input.bytes_committed),
                ctx.writer,
                &ctx.plan.tampered,
                step_original_tcp_flags(input.configured_step),
            )?;
            (committed, TcpStepControl::BreakPlanWithFallback(Some("split")))
        }
        Err(err) => return Err(err),
    };
    Ok((bytes_committed, control))
}
