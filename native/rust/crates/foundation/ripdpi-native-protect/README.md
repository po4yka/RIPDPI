# ripdpi-native-protect

`ripdpi-native-protect` defines the VPN socket-protection contract for network code: the `ProtectCallback` port and the `SocketProtectionPolicy` value that carries it.

## Boundaries

- This crate holds no protector and no process-global protect state. The registry that stores the Android `VpnService.protect` callback is `ripdpi-protect-registry` in the `platform` group.
- `protocols` and `relay` crates receive a `SocketProtectionPolicy` from their composition root. `VpnRequired` carries the `ProtectCallback`; a root with no protector passes `MissingProtector`, which fails closed with `NotConnected`.
- `ripdpi-relay-core` consumes `SocketProtectionPolicy` through the `ripdpi-relay-tls-transports` re-export. Relay transport crates declare direct dependencies for the policy type and for test fakes; new crates should follow the `relay-core` re-export pattern instead of adding direct edges.
- `SocketProtectionPolicy::resolve_host` caps concurrent protected lookups at four threads and times out after 10 s, because the platform lookup cannot be cancelled.

## Checks

Run focused checks with `cargo test -p ripdpi-native-protect --locked`.
