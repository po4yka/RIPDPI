mod admission;
mod allocation;
mod delivery;
mod dispatch;
mod ensure;
mod leases;

pub(in crate::io_loop) use dispatch::forward_udp_payload;
#[cfg(test)]
pub(super) use leases::lease_udp_mapping;
pub(in crate::io_loop) use leases::retire_obsolete_udp_registration;
