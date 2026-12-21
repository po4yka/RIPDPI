#![forbid(unsafe_code)]

pub mod egress;
pub mod ingress;

const RAW_PACKETS: bool = cfg!(all(feature = "privileged-packets", not(target_os = "ios")));

#[cfg(all(feature = "privileged-packets", not(target_os = "ios")))]
use ripdpi_runtime_platform::raw_packet::experimental::send_raw_ip_packet;

#[cfg(not(all(feature = "privileged-packets", not(target_os = "ios"))))]
fn send_raw_ip_packet(_: std::net::SocketAddr, _: &[u8], _: Option<&str>) -> std::io::Result<()> {
    Err(std::io::Error::new(std::io::ErrorKind::Unsupported, "raw packet injection is unavailable"))
}
