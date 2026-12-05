use std::net::TcpStream;

use ripdpi_desync::DISORDER_TTL;

use super::accounting::{ActionContext, FallbackAccounting};

use crate::strategy_family::{restore_ttl_action_name, set_ttl_action_name, write_action_name};
use crate::tcp_lowering::{
    TcpLoweringCapabilities, send_oob_with_android_ttl_fallback, write_payload_with_android_ttl_fallback,
};
use crate::transport_io::SendStep;
use crate::types::OutboundSendError;

pub(super) struct TtlOobActionExecutor;

impl TtlOobActionExecutor {
    pub(super) fn write_payload_with_ttl_fallback(
        writer: &mut TcpStream,
        bytes: &[u8],
        lowering_caps: &mut TcpLoweringCapabilities,
        ttl_modified: &mut bool,
        context: &ActionContext,
        accounting: &mut FallbackAccounting,
    ) -> Result<bool, OutboundSendError> {
        let Some(strategy_family) = context.strategy_family else {
            return Ok(false);
        };
        if !accounting.has_android_ttl_fallback() || !*ttl_modified {
            return Ok(false);
        }

        let mut should_restore_ttl = false;
        accounting.commit_named(|fallback, prior| {
            let (restore, committed) = write_payload_with_android_ttl_fallback(
                lowering_caps,
                writer,
                bytes,
                *ttl_modified,
                write_action_name(strategy_family),
                restore_ttl_action_name(strategy_family),
                strategy_family,
                fallback,
                prior,
            )?;
            should_restore_ttl = restore;
            Ok(committed)
        })?;
        if !should_restore_ttl {
            lowering_caps.mark_disorder_ttl_skipped();
        }
        *ttl_modified = should_restore_ttl;
        Ok(true)
    }

    pub(super) fn write_urgent(
        writer: &mut TcpStream,
        prefix: &[u8],
        urgent_byte: u8,
        lowering_caps: &mut TcpLoweringCapabilities,
        ttl_modified: &mut bool,
        context: &ActionContext,
        accounting: &mut FallbackAccounting,
    ) -> Result<(), OutboundSendError> {
        if let Some(strategy_family) = context.strategy_family {
            let action_name = oob_action_name(strategy_family);
            if accounting.has_android_ttl_fallback() && *ttl_modified {
                let mut should_restore_ttl = false;
                accounting.commit_named(|fallback, prior| {
                    let (restore, committed) = send_oob_with_android_ttl_fallback(
                        lowering_caps,
                        writer,
                        prefix,
                        urgent_byte,
                        *ttl_modified,
                        action_name,
                        restore_ttl_action_name(strategy_family),
                        strategy_family,
                        fallback,
                        prior,
                    )?;
                    should_restore_ttl = restore;
                    Ok(committed)
                })?;
                if !should_restore_ttl {
                    lowering_caps.mark_disorder_ttl_skipped();
                }
                *ttl_modified = should_restore_ttl;
            } else {
                accounting.commit_named(|fallback, prior| {
                    SendStep::strategy(action_name, strategy_family, fallback, prior).send_oob(
                        writer,
                        prefix,
                        urgent_byte,
                    )
                })?;
            }
        } else {
            accounting.add_transport_write(SendStep::TRANSPORT.send_oob(writer, prefix, urgent_byte))?;
        }
        Ok(())
    }

    pub(super) fn set_ttl(
        writer: &mut TcpStream,
        ttl: u8,
        lowering_caps: &mut TcpLoweringCapabilities,
        ttl_modified: &mut bool,
        context: &ActionContext,
        accounting: &FallbackAccounting,
    ) -> Result<(), OutboundSendError> {
        if lowering_caps.set_ttl_named(
            writer,
            ttl,
            context.strategy_family.map_or("set_ttl", set_ttl_action_name),
            context.strategy_family.unwrap_or("split"),
            accounting.fallback(),
            accounting.bytes_committed(),
        )? {
            *ttl_modified = true;
        } else if ttl == DISORDER_TTL {
            lowering_caps.mark_disorder_ttl_skipped();
        }
        Ok(())
    }

    pub(super) fn restore_default_ttl(
        writer: &mut TcpStream,
        cached_restore_ttl: Option<u8>,
        lowering_caps: &mut TcpLoweringCapabilities,
        ttl_modified: &mut bool,
        context: &ActionContext,
        accounting: &FallbackAccounting,
    ) -> Result<(), OutboundSendError> {
        if let Some(restore) = cached_restore_ttl
            && lowering_caps.restore_default_ttl_named(
                writer,
                restore,
                context.strategy_family.map_or("restore_default_ttl", restore_ttl_action_name),
                context.strategy_family.unwrap_or("split"),
                accounting.fallback(),
                accounting.bytes_committed(),
            )?
        {
            *ttl_modified = false;
        }
        Ok(())
    }
}

fn oob_action_name(strategy_family: &str) -> &'static str {
    match strategy_family {
        "disoob" => "send_oob_disoob",
        _ => "send_oob",
    }
}
