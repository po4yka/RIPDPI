# Async cancel-safety review

`pr-reviewer` applies this checklist to a diff that adds or changes an `async fn`, a `tokio::select!`, or a `tokio::time::timeout` in `native/rust/`.

## Why this audit exists

Cancel-safety is the property that dropping a future between any two `.await` points leaves observable state consistent. It is not expressible in any signature, not checked by the borrow checker, and only partially checked by clippy (`await_holding_lock`, `await_holding_invalid_type`). Cancellation hazards are the largest single class of subtle async bugs in LLM-generated Rust.

## RIPDPI async hotspots

Known concentrations (verify current state before auditing):
- `ripdpi-tunnel-core/src/io_loop.rs` — single-task io_loop with a 6-phase `tokio::select!`. The select arms must all be cancel-safe individually because losing arms are dropped.
- `ripdpi-tunnel-session/src/session/lifecycle.rs` — tunnel session lifecycle behind the JNI entries; the `block_on(run_tunnel(...))` future is the cancel-boundary for the entire session.
- `ripdpi-android-proxy-adapter/src/lifecycle/start.rs` — proxy adapter lifecycle, similar pattern.
- `ripdpi-ws-tunnel/` — synchronous std-thread relay (not tokio); cancel-safety does not apply to the relay loop itself, but it does apply to the tokio-side connect / handshake path.
- `ripdpi-monitor-engine/src/engine/` and `ripdpi-diagnostics-runner/src/` — scan execution and strategy/connectivity probe cancellation paths.
- `ripdpi-dns-resolver` — has both async (resolve) and sync (`resolve_blocking`) paths.
- Strategy probes (`ripdpi-diagnostics-*`) — bounded async work inside `tokio::time::timeout`; cancel-safety of probe candidates is load-bearing.

## Audit workflow

1. **Inventory the diff.** Identify every `async fn`, every `tokio::select!`, every `tokio::time::timeout`, every `FuturesUnordered` / `JoinSet` site in the changed files.
2. **For each `async fn`:**
   - Confirm a `# Cancel safety:` rustdoc block exists.
   - The block must classify as one of: `cancel-safe: <reason>`, `cancel-safe except for fairness: <reason>`, `NOT cancel-safe: <reason>`, `conditionally cancel-safe: <reason>`.
   - The reason must reference concrete `.await` points and the state they would leave behind on cancellation. "cancel-safe because idempotent" is not an accepted reason: idempotence is a property of operations, not scheduling.
   - If the function `.await`s on `read_exact`, `write_all`, `sqlx::Transaction::commit`, or `Notify::notified` (bare), the cancel-safe claim is suspect.
3. **For each `tokio::select!`:**
   - Every arm's future must be cancel-safe, OR the arm must be using `tokio::pin!` + manual hold pattern.
   - `biased;` directive is required when ordering matters (e.g., cancel-token checked first).
   - Flag any arm calling a function whose `# Cancel safety:` block says "NOT cancel-safe" — the select is incorrect.
4. **For each `tokio::time::timeout`:**
   - The wrapped future must be cancel-safe.
   - If the wrapped future does CPU-heavy synchronous work without `.await`, timeout cannot fire — flag as bug.
5. **For each guard held across `.await`:**
   - `std::sync::Mutex`, `parking_lot::Mutex`, `tokio::sync::MutexGuard`, `sqlx::Transaction`, `mpsc::Permit`, file `OwnedFd` — flag every one. Use `cargo clippy --locked -- -W clippy::await_holding_lock -W clippy::await_holding_invalid_type` for the lints; cross-check manually for types not yet in the disallowed list.
6. **Run the clippy gates on each changed crate:**
   ```bash
   cd native/rust
   cargo clippy --locked -p <changed-crate> --all-targets --message-format=short -- \
     -W clippy::await_holding_lock \
     -W clippy::await_holding_refcell_ref \
     -W clippy::await_holding_invalid_type \
     -D warnings
   ```
7. **Verify `sqlx::Transaction` paths (if sqlx is in the diff):** every transaction must terminate in an explicit `.commit().await` or `.rollback().await` on every code path. `?`-propagation that drops the transaction implicitly triggers a blocking Drop rollback — flag this as a bug.

## Report

Give each audited `async fn` a status in the review report: `cancel-safe`, `NOT cancel-safe`, `conditionally cancel-safe`, or `MISSING`, with the `.await` point that decides it.

- `MISSING` (no rustdoc block) is a WARNING. Propose a draft block based on the body analysis; do not approve it silently.
- A guard held across `.await`, or a `select!` arm or `timeout` that wraps a future that is not cancel-safe, is CRITICAL.

Do not modify code, and do not build or run tests for this checklist: clippy is sufficient.
