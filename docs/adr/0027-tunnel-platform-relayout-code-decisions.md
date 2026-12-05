# ADR 0027: tunnel and platform re-layout code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407413965236`) cleared the semantic-gate findings in the `tunnel` and `platform` groups. In `ripdpi-tunnel-core`, the UDP association registry moved from `association_state/collection.rs` to `udp_assoc/registry.rs` and took over the code of `eviction.rs`, and the ICMPv6 parameter-problem builder moved from `packet/ipv6_options.rs` to `reply/ipv6_option_error.rs`. The comments on those items have no rename source for the comment ratchet, so they cannot stay in the code. These decisions moved out of those comments. The code keeps the behavior. Paths are under `native/rust/crates/tunnel/ripdpi-tunnel-core/src/io_loop/`.

## Decisions

### udp_assoc/registry.rs#UdpAssociations

`UdpAssociations` holds the owner-scoped UDP transports with bounded indexes by source, by worker (association ID), and by destination. At most `DEFAULT_MAX_UDP_ASSOCIATIONS` (512) associations are live at once.

### udp_assoc/registry.rs#UdpEvictionEntry

The eviction heap orders entries by `last_activity_epoch` first, because it is the first field of the derived `Ord`. The heap holds `Reverse` entries, so the oldest activity pops first and is evicted first. `evict_if_over_capacity` evicts the least-recently-active live association only when the registry is full, and it skips a heap entry whose association ID or activity generation is no longer current.

### reply/ipv6_option_error.rs#build_ipv6_option_error

The builder sends no ICMPv6 parameter-problem message for a corrupt upper-layer packet (a UDP or TCP checksum that does not verify) or for another ICMPv6 error message (type below 128). Only valid UDP, TCP, and ICMPv6 informational packets can make an error.

### udp_assoc/association_state/activity.rs#ActivityClock

`ActivityClock::now` returns monotonic milliseconds since a process-wide origin fixed on first use, not Unix-epoch time.
