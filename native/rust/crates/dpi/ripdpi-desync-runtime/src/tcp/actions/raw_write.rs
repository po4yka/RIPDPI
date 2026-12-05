use std::net::TcpStream;

use super::accounting::{ActionContext, FallbackAccounting};

use crate::strategy_family::write_action_name;
use crate::transport_io::SendStep;
use crate::types::OutboundSendError;

pub(super) struct RawWriteActionExecutor;

impl RawWriteActionExecutor {
    pub(super) fn write_payload(
        writer: &mut TcpStream,
        bytes: &[u8],
        context: &ActionContext,
        accounting: &mut FallbackAccounting,
    ) -> Result<(), OutboundSendError> {
        if let Some(strategy_family) = context.strategy_family {
            accounting.commit_named(|fallback, prior| {
                SendStep::strategy(write_action_name(strategy_family), strategy_family, fallback, prior)
                    .write(writer, bytes)
            })?;
        } else {
            accounting.add_transport_write(SendStep::TRANSPORT.write(writer, bytes))?;
        }
        Ok(())
    }
}
