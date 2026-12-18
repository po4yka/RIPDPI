# sysinfo vendor notes

This is published sysinfo 0.38.4 from https://static.crates.io/crates/sysinfo/sysinfo-0.38.4.crate. Archive SHA-256: 92ab6a2f8bfe508deb3c6406578252e491d299cbbf3bc0529ecc3313aee4a52f. Source revision: 97c194d6f0b0e09eee7db22e2128cd303e58a11d. The license is MIT; the upstream `LICENSE` file is kept.

The one change is a backport of https://github.com/GuillaumeGomez/sysinfo/pull/1679 ("Remove usage of proc_pidinfo on iOS", released in sysinfo 0.40.0). It touches three files:

- `src/unix/apple/process.rs`: `ProcessInner::open_files` is removed from the code that macOS and iOS share.
- `src/unix/apple/macos/process.rs`: the same function is added, unchanged, for macOS only.
- `src/unix/apple/app_store/process.rs`: `ProcessInner::open_files` returns `None` (iOS and the `apple-sandbox` feature).

All other files are byte-identical to the archive, and this file is the only addition. The Linux and Android code does not change. Cargo's `.cargo-ok` marker is not part of the archive and is not here.

Reason: Arti 0.49.0 (`tor-memquota`) needs `sysinfo ^0.38.4`, and no 0.38.x release compiles for `aarch64-apple-ios`, because `libc` does not define `proc_pidinfo` for iOS. See `docs/adr/0039-vendored-sysinfo-for-ios.md`.

Remove this directory and the `[patch.crates-io] sysinfo` entry when the Arti release in `Cargo.toml` accepts sysinfo 0.40 or later.
