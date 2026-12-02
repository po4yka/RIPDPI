mod connect;
mod failure;
mod policy;
mod retry;

pub(super) use connect::{connect_remote_domain, connect_socket, connect_target_candidates_with_policy};
pub(super) use failure::{
    advance_route_for_failure, classify_response_failure, emit_failure_classified, note_block_signal_for_failure,
};
pub(super) use policy::{
    note_route_success, note_route_success_for_transport, preferred_targets_for_transport, select_route,
    select_route_for_transport,
};
pub(super) use retry::{
    connect_provisional_target_with_route, connect_target, connect_target_with_route, reconnect_target,
    reconnect_target_without_tfo,
};
