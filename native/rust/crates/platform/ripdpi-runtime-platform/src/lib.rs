//! `ripdpi-runtime-platform` — the **L5 platform layer**.
//!
//! This crate is the runtime's single window onto OS-level networking. It does
//! not implement privileged syscalls itself — those live in
//! `ripdpi-privileged-ops`, `ripdpi-native-protect`, and the
//! `ripdpi-root-helper-*` crates. What this crate adds is *adaptation*: a
//! stable, organized public surface, non-root / non-Linux fallbacks, and the
//! root-helper-vs-local dispatch every privileged operation needs.
//!
//! # Module taxonomy
//!
//! Each public module is one platform capability. It owns its private
//! adapter modules and hides their Linux/Android and fallback variants
//! behind one interface:
//!
//! - [`capability`] — runtime capability detection + process/thread helpers.
//! - [`name_lookup`] — host-name and interface-index lookup.
//! - [`protect`] — re-export of the `ripdpi-native-protect` VPN-protect
//!   callback registry.
//! - [`raw_packet`] — raw packet emission (fake-send, IP frag, tier-3 raw IP).
//! - [`socket`] — socket-option syscalls and poll readiness.
//! - [`tcp`] — TCP introspection, receive TTL, retransmit-capability detection.
//! - [`udp_error_queue`] — bounded UDP ICMP feedback from the socket error queue.
//! - [`vpn`] — the `protect_socket` entry point.
//!
//! `root_helper` (the process-wide helper registry) and `root_helper_client`
//! (the IPC client) sit below the modules that choose between the
//! privileged root helper and a local path at call time.
//!
//! # Invariants
//!
//! - **Non-root fallback.** Every privileged path probes `with_root_helper()`
//!   (or `has_protect_callback()`) first and falls back to a local
//!   non-privileged path, also when the registered helper is unreachable; on non-Linux targets it degrades to a static stub.
//!   Never regress this — see the non-root baseline in `RUNTIME_MODES.md`.
//! - **JNI-free.** This crate defines the platform *port*; the Android adapters
//!   implement the JNI side. No `jni` dependency may be added here.
//! - **No policy.** Strategy / adaptive *decision* logic is L3, not here.

// Lint floor for unsafe-bearing crates (see the `rust-unsafe` skill): every
// `unsafe { ... }` block needs a preceding `// SAFETY:` note, and a block may
// not bundle multiple unsafe operations under one comment. Matches the floor
// already opted into by `ripdpi-privileged-ops` /
// `ripdpi-proxy-runtime`.
#![warn(clippy::undocumented_unsafe_blocks)]
#![warn(clippy::multiple_unsafe_ops_per_block)]

pub mod capability;
pub mod name_lookup;
pub mod protect;
pub mod raw_packet;
pub mod socket;
pub mod tcp;
pub mod udp_error_queue;
pub mod vpn;

#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub mod root_helper;
#[cfg(all(feature = "privileged-packets", any(target_os = "linux", target_os = "android")))]
pub mod root_helper_client;

// Privileged-ops value types reused across this crate's modules. Re-exported
// at `pub(crate)` only — the public surface exposes them through the
// modules (`raw_packet`, `tcp`) that actually use them.
pub(crate) use ripdpi_privileged_ops::{
    FakeTcpOptions, IpFragmentationCapabilities, OrderedTcpSegment, TcpFlagOverrides, TcpPayloadSegment, TcpStageWait,
};
