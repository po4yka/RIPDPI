#![forbid(unsafe_code)]

//! SSH outbound engine for RIPDPI.
//!
//! SSH ([RFC 4254](https://www.rfc-editor.org/rfc/rfc4254) `direct-tcpip`
//! channels) can tunnel arbitrary TCP through an SSH server, which makes it a
//! useful censorship-evasion relay: the outer transport is an ordinary SSH
//! session that most DPI permits. This crate provides the configuration,
//! validation, secret redaction, host-key TOFU policy evaluation, and a real
//! [`russh`]-backed client engine.
//!
//! ## Outbound socket safety
//!
//! A real SSH engine opens a **non-loopback outbound TCP socket** to the SSH
//! server. `.claude/rules/vpnservice-protect-invariant.md` requires every such
//! socket to bypass the VPN's own TUN device, or the kernel routes the SSH
//! transport back into the tunnel — an infinite packet loop.
//!
//! The relay runtime carries an explicit socket-protection policy. SSH creates
//! and protects its TCP socket before passing it to `russh::client::connect_stream`;
//! VPN-required mode fails closed if protection is unavailable or rejected,
//! while the public `connect` entry point selects the inactive policy.
//!
//! ## Engine shape
//!
//! [`connect`] validates configuration and returns an owned pending [`SshClient`]
//! synchronously. [`SshClient::ready`] awaits host-key verification and password
//! or private-key authentication. The factory retains this owner before awaiting
//! readiness, including failed or cancelled construction. [`SshClient::tcp_connect`]
//! opens `direct-tcpip` channels; [`SshClient::close`] cancels transport I/O and joins
//! construction and session work. Drop signals cancellation only; it is not proof
//! of completed shutdown. The relay descriptor uses one session per flow.
//!
//! ## Crypto in the auth path
//!
//! `russh` 0.66.2 (vendored under `native/rust/network/vendor/russh`) uses stable
//! releases in the SSH authentication path: `rsa` 0.10.0, `ssh-key` 0.7.0,
//! and `pkcs1` 0.8.0. `rsa` 0.10.0 is the patched release for
//! RUSTSEC-2023-0071. The default `kex-mlkem` feature adds ML-KEM key
//! exchange to the algorithms the client offers in KEXINIT.
//!
//! The RUSTSEC-2023-0071 waiver in `native/rust/deny.toml` covers only the
//! `rsa` 0.9 copy that Arti pulls in; it does not apply to this crate.
//! Private keys pass `validate_secret_key_resources` before decoding, so an
//! OpenSSH key with an out-of-range bcrypt round count is rejected with
//! `KeyResourceLimit` before any key derivation runs. Vendored patches and
//! the upstream source revision are listed in the vendor `README.ripdpi.md`.

mod client;
mod config;
mod error;
mod probe;

pub use client::*;
pub use config::*;
pub use error::*;
pub use probe::*;
