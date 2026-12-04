//! Public facade — socket-level option syscalls.
//!
//! Aggregates the `socket_options`, `bpf_timestamp`, and `original_destination`
//! OS-primitive adapter modules. Every entry point is a thin `#[cfg]`-split
//! wrapper over `ripdpi-privileged-ops` with a non-Linux fallback — no
//! root-helper dispatch.

mod bpf_timestamp;
mod name_lookup;
mod original_destination;
mod os_error;
mod readiness;
mod socket_options;
pub mod udp_error_queue;

pub use self::bpf_timestamp::attach_strip_timestamps;
pub use self::name_lookup::{AddressFamily, LookupError, interface_index, lookup_host};
pub use self::original_destination::original_dst;
pub use self::os_error::OsError;
pub use self::readiness::{Interest, PollFd, poll, set_nonblocking};
pub use self::socket_options::{
    attach_drop_sack, bind_udp_low_port, detach_drop_sack, enable_tcp_fastopen_connect, peek, set_rcvbuf,
    set_tcp_md5sig, set_tcp_window_clamp, tcp_fastopen_connect_active, wait_tcp_stage,
};
