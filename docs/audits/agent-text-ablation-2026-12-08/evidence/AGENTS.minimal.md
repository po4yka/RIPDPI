# AGENTS.md -- RIPDPI

RIPDPI is an offline-first Android network diagnostics toolkit: a Jetpack Compose app, Android VPN/proxy services, and Rust native modules under `native/rust/`.

## Build and test

```bash
./gradlew assembleDebug
./gradlew :app:testGithubDebugUnitTest
./gradlew testDebugUnitTest
cd native/rust && cargo test -p <crate> --locked
```

Pass `--locked` to Cargo. Commit finished work as a Conventional Commit.
