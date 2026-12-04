## Context

Lane W2-2b of epic `EPC-1796024149053262`. It starts after `RST-1796376194966566` puts `platform` above `dpi` in the edge table; before that, a port in `platform` cannot serve `dpi`. The gate comes from `CIC-1796376194545083`.

## Goals / Non-Goals

- Goal: no `libc` or `nix` in `[dependencies]` of the four engine groups, with the platform-port scope enforced.
- Non-goal: an iOS implementation of the port, and fail-closed socket protection. Both are in wave 3.
- Non-goal: a behavior change.

## Decisions

- The port is a set of functions and an error classifier in a `platform` crate, not a trait object. One build has one OS, so `cfg` selects the implementation.
- Errno comparisons become a classifier over `io::Error` with named outcomes. The callers do not see errno numbers.
- Migrate one crate per commit, smallest first: `ripdpi-diagnostics-probes`, `ripdpi-proxy-runtime-desync-adapter`, `ripdpi-tunnel-core`, `ripdpi-desync-runtime`, `ripdpi-proxy-runtime-adapter`, `ripdpi-diagnostics-transport`, `ripdpi-proxy-runtime`.
- Rejected: one wrapper function for each `libc` function. That moves the calls without giving the callers a port.

## Contracts and ownership

- The lane owns the port crate in `platform` and the `libc` and `nix` call sites in the seven crates. `Cargo.toml` and `Cargo.lock` are serialized through the integrator.
- `vpnservice-protect-invariant.md` applies: socket protection does not change.

## Risks / Trade-offs

- An `unsafe` block moves into the port. Review with `unsafe-code-auditor`.
- `ripdpi-proxy-runtime` also changes in `RST-1796376194777347`. The integrator merges those branches one at a time.

## Migration Plan

Each crate commit runs its crate tests and `cargo clippy` for the host and an `aarch64-linux-android` check. The last commit enforces the gate scope. Rollback is a revert of one crate commit. No data migration.
