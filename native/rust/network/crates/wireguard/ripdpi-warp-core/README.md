# ripdpi-warp-core

**Responsibility:** the native WARP runtime — WireGuard plus the AmneziaWG
handshake-obfuscation codec, a userspace virtual interface, endpoint probing,
the WireGuard-over-WebSocket carrier, and the SOCKS front. The same runtime is
adapted for the separate AmneziaWG Android surface.

WARP is its own feature, gated by the `warp_*` settings (`warp_enabled`,
`warp_amnezia_*`, endpoint selection), **not** by `relay_kind`. AmneziaWG is
WireGuard with handshake obfuscation for high-censorship networks.

## Stable identifiers / contracts

The `warp_*` settings family; the WireGuard / AmneziaWG wire format (a fixed
protocol contract); the `warp_amnezia_preset` values
(`off` / `balanced` / `aggressive` / `custom`).

## Dependency direction

**Upstream:** `ripdpi-wireguard-ws` plus `smoltcp` and `tokio`. **Downstream:**
`ripdpi-warp-android` → `libripdpi-warp.so`, and `ripdpi-amneziawg-android`.

## Design notes

The AmneziaWG obfuscation layer is `src/amneziawg/`. Its parent module holds the
validated parameters (`AwgParams`) and the wire codec; its private children are,
bottom to top, `profile` (header ranges, signature programs, message layout
constants), `error` (`AwgParamsError`), and `v3` (the 3.x envelope).

- `WG_MESSAGE_TYPE_COUNT` (4) is the number of WireGuard message types that
  AmneziaWG obfuscates: initiation (`0x01`), response (`0x02`), cookie reply or
  underload (`0x03`), and transport (`0x04`).
- `HEADER_NONCE_SIZE` is `HeaderCipherNonceSize`: the first 12 bytes of every
  datagram are the header-protection nonce.
- `support::fill_random` and `support::rand_u32` read from the OS CSPRNG.
- `AwgParamsError` is the error of validating a `WarpAmneziaConfig` into
  `AwgParams`:
  - `JunkRangeInverted`: `jmin` exceeds `jmax`, so the junk-packet size range
    is empty.
  - `HeaderOutOfRange`: a magic header value does not fit in the 4-byte
    WireGuard type field.
  - `HeaderCollision`: two message types have the same magic header, which
    makes the receive-side classifier ambiguous.
  - `PaddingTooLarge`: a size-padding value is larger than one UDP datagram
    can carry.
  - `InvalidSignature`: an `I1..I5` signature program is malformed or exceeds
    the profile limits.
  - `InvalidHeaderProtectionKey`: `HeaderProtectionKey` is not a base64 32-byte
    key. The error never echoes the value.
  - `HeaderProtectionPaddingTooSmall`: header protection takes its nonce from
    the first 12 `S` prefix bytes of every message type.
  - `InvalidRange`: a 3.x range key is not `lo` or `lo-hi` with
    `lo <= hi <= 65535`.

## Non-root fallback

No privileged operations — the userspace `smoltcp` virtual interface runs fully
on non-rooted devices. See
[`ROOT_HELPER_CONTRACT.md`](../../../../../docs/architecture/ROOT_HELPER_CONTRACT.md).

## Extension checklist

1. Add WARP runtime / endpoint-probing features behind the existing config.
2. Never change the WireGuard / AmneziaWG wire format — it is an interop contract.

---
See [`NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md),
[`ROOT_HELPER_CONTRACT.md`](../../../../../docs/architecture/ROOT_HELPER_CONTRACT.md),
and [`FEATURE_EXTENSION_GUIDE.md`](../../../../../docs/architecture/FEATURE_EXTENSION_GUIDE.md).
