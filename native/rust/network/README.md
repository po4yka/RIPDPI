# RIPDPI network

This Cargo workspace contains the network and protocol libraries used by [RIPDPI](https://github.com/po4yka/RIPDPI). Platform applications own JNI, platform services and application configuration.

Use the toolchain in `rust-toolchain.toml`. The workspace includes the tested dependency lock, local forks, contract fixtures and licenses.

```sh
cargo metadata --locked --format-version 1 > /dev/null
python3 test_workspace.py
cargo test --locked --workspace
```

On macOS with the iOS SDK, install the `aarch64-apple-ios` target and run `python3 check_ios_crates.py`. The script checks each supported crate separately and rejects Android dependencies.

## Integration

Use a fixed revision. Cargo consumers must apply the patches from this workspace at their own workspace root. A dependency cannot set patches for its caller. The RIPDPI application imports the source tree at `native/rust/network`.

The release version comes from `workspace.package.version` in `Cargo.toml`. Update the workspace lock with each version change. The Android libraries and application have independent versions.

The history was extracted from RIPDPI through commit `cbd0aef467b7c32b53ea3bc34c01acf7512c2975`. The `Upstream-Commit` trailer identifies the original commit, including changes before the workspace moved to its own directory.
