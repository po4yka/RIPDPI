# zapret2 verification examples

The packet vectors use fixed variants of `test_dissect` and `test_csum` from
zapret2 `ca950d838a0ee7dc32bb6ae5e65e54488c1bfe3b`. The upstream C helpers
produce the expected bytes. Rust tests compare complete output packets,
including IPv4 and TCP options, IPv6 Hop-by-Hop headers, odd payload lengths,
checksums and TCP sequence wrap.

The examples cover Lua split and payload replacement plus fake TTL output.
IPv4 UDP output keeps the existing zero-checksum policy; its explicit vector
uses upstream `keepsum=true`. IPv6 UDP retains its computed checksum.
Unsupported IPv6 AH packets pass through without injection. Existing golden
fixtures and production assets do not change.

## Regenerate the vectors

Run these commands from the application root with the pinned nfqws2
executable and its matching `zapret-lib.lua`. Set `RIPDPI_NETWORK_CHECKOUT`
to a separate working copy of `ripdpi-network` for the generated vectors.

```sh
export RIPDPI_NETWORK_CHECKOUT=/path/to/ripdpi-network
nfqws2 --intercept=0 --lua-init=@path/to/zapret-lib.lua \
  --lua-init=@native/zapret2/tests/packet_vectors.lua > /tmp/packet-vectors.log
python3 - <<'PY'
from os import environ
from pathlib import Path
network = Path(environ['RIPDPI_NETWORK_CHECKOUT'])
lines = Path('/tmp/packet-vectors.log').read_text().splitlines()
constants = [line for line in lines if line.startswith('pub(super) const')]
assert len(constants) == 20
headers = [line for line in lines if line.startswith('//')]
(network / 'crates/tunnel/ripdpi-tunnel-intercept/src/egress/packet_vectors.rs').write_text(
    '\n'.join(headers + constants) + '\n')
PY
```

The upstream CLI bootstrap can require capabilities even with interception
disabled. The oracle calls only reconstruction and checksum helpers. It does
not call rawsend or change firewall rules. The maintained Rust tests need no
root, upstream executable, external service or live network target.

## Complete diagnostic audit

`full_matrix_v1` without `max_candidates` runs every applicable candidate.
Confirmed QUIC and failed pilot targets do not remove the TCP matrix. Existing
capability checks, failure-based ordering, scan and stage deadlines, and
cancellation remain active. Quick scans and explicitly capped scans keep their
current selection policy. No new request or wire fields are needed.

An unfinished uncapped full audit reports `PartialResults`, including when
it uses DNS fallback. A complete run retains its normal recommendation.
The existing Android incomplete-state rendering uses this report field.

## Checks

Run these commands from the `ripdpi-network` checkout that contains the vectors.

```sh
cargo test --locked -p ripdpi-tunnel-intercept -p ripdpi-monitor-engine
cargo clippy --locked --no-deps --all-targets \
  -p ripdpi-tunnel-intercept -p ripdpi-monitor-engine -- -D warnings
cargo fmt --check
```

Build the same complete native library tests with the Android NDK and run
them on Android. The monitor reads `tests/golden` from its compile-time
`CARGO_MANIFEST_DIR`. Map that path to a writable directory on the device
at build time. Copy the files from
`native/rust/network/crates/diagnostics/ripdpi-monitor-engine/tests/golden`
and verify their hashes against the network release. This checks native computation
and bounded local diagnostic execution. It does not prove DPI evasion, raw
packet delivery, APK root activation or privileged VPN socket transfer.
