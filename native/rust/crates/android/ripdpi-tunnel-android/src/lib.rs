// Crate-local unsafe-hardening floor. `ripdpi-tunnel-android` is a JNI cdylib
// whose unsafe surface is the FFI boundary: the TUN identity ioctl, JNI object
// construction (`*::from_raw`), `JavaVM::from_raw`, and
// the manual `Send`/`Sync` impls on the flow-attribution notifier. Per the
// rust-unsafe skill lint floor, every `unsafe { }` block must carry an inline
// SAFETY comment and each unsafe op must be individually justified, so the FFI
// invariants stay auditable next to the operation. Matches the opt-in already
// landed in ripdpi-vless / ripdpi-privileged-ops /
// ripdpi-proxy-runtime while the rest of the workspace migrates.
#![warn(clippy::undocumented_unsafe_blocks)]
#![warn(clippy::multiple_unsafe_ops_per_block)]

mod bind_to_device_probe;
mod direct_dns_binding;
mod entry;
mod flow_attribution;
mod pcap;
mod session;
mod session_result;
mod tun_kernel_identity;

pub use entry::{
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniCreate,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniDestroy,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniGetIcmpIngressPackets,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniGetStats,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniGetTelemetry,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniRegisterDirectDnsSocketBinderNative,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniRegisterFlowAttribution,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniStart,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniStop,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniUnregisterDirectDnsSocketBinderNative,
    Java_com_poyka_ripdpi_core_Tun2SocksNativeBindings_jniUnregisterFlowAttribution,
    Java_com_poyka_ripdpi_core_TunDeviceQualificationNativeBindings_jniProbeUnprivilegedBindToDevice,
    Java_com_poyka_ripdpi_core_TunForwardingEvidenceNativeBindings_jniGetForwardingEvidence,
    Java_com_poyka_ripdpi_jni_PcapBridge_jniPcapListCaptures, Java_com_poyka_ripdpi_jni_PcapBridge_jniPcapRedactToFile,
    Java_com_poyka_ripdpi_jni_PcapBridge_jniPcapStart, Java_com_poyka_ripdpi_jni_PcapBridge_jniPcapStop,
    jni_read_tun_kernel_identity,
};

use jni::sys::jint;
use ripdpi_ffi_support::ffi_boundary;

#[unsafe(no_mangle)]
pub extern "system" fn JNI_OnLoad(_vm: *mut jni::sys::JavaVM, _reserved: *mut std::ffi::c_void) -> jint {
    ffi_boundary(jni::sys::JNI_ERR, || android_support::on_load("ripdpi-tunnel-native"))
}
