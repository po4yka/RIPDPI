#[cfg(all(test, not(feature = "loom")))]
mod candidate_guard_tests;
mod error;
mod plan;
mod post_connect;
mod socket;
mod socks;

use std::io;

use crate::runtime::state::RuntimeState;

pub(in crate::runtime) use socks::connect_remote_domain;

pub(in crate::runtime) use plan::connect_target_candidates_with_policy;
pub(in crate::runtime::routing) use plan::{
    connect_domain_addresses, connect_target_candidates_via_group, missing_group_error,
};
pub(in crate::runtime) use socket::connect_socket;

pub(in crate::runtime::routing) fn refuse_after_shutdown(state: &RuntimeState) -> io::Result<()> {
    if state.control.shutdown_requested() {
        return Err(io::Error::new(io::ErrorKind::ConnectionAborted, "proxy runtime is shutting down"));
    }
    Ok(())
}
