//! Public facade — the VPN-protect callback registry.
//!
//! A flat re-export of the `ripdpi-native-protect` port and of
//! `ripdpi-protect-registry`: the process-global `VpnService.protect` slot and its accessors
//! (`register_protect_callback`, `has_protect_callback`,
//! `protect_socket_via_callback`, ...). Internally `vpn_protect` consults this
//! slot before falling back to a syscall.
//!
//! Direct importers fall into three groups:
//! the Android adapters that own the paired `jniRegisterVpnProtect` /
//! `jniUnregisterVpnProtect` JNI entries (`ripdpi-android-vpn-protect-adapter`,
//! `ripdpi-warp-android`, `ripdpi-relay-android`, `ripdpi-amneziawg-android`)
//! install callbacks through `ripdpi-protect-registry`; the relay transport crates (`ripdpi-tuic`,
//! `ripdpi-hysteria2`, `ripdpi-masque`, `ripdpi-anytls`, ...) declare direct
//! dependencies to consume `SocketProtectionPolicy`, which carries its
//! protector, and never call the registry; and `ripdpi-relay-core` joins the
//! config's `socket_protection` with the protector its composition root passes
//! to `RelayRuntime::with_socket_protector`. Runtime/platform consumers outside
//! those groups should prefer this facade, and new transport crates should
//! follow `relay-core`'s re-export pattern rather than adding fresh direct
//! edges.

pub use ripdpi_native_protect::*;
pub use ripdpi_protect_registry::*;
