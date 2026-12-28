use std::ffi::{CStr, c_char};
use std::io::{self, ErrorKind};
use std::net::{IpAddr, Ipv4Addr};
use std::sync::{Arc, LazyLock, Mutex, mpsc};
use std::thread::{self, JoinHandle};

use nix::sys::resource::{Resource, getrlimit, rlim_t, setrlimit};
use ripdpi_ffi_support::{HandleRegistry, ffi_boundary};
use ripdpi_native_protect::SocketProtectionPolicy;
use ripdpi_packet_io::{PacketIo, PacketPipe};
use ripdpi_trojan::TrojanClientConfig;
use ripdpi_tunnel_config::{Config, MiscConfig, Socks5Config, TunnelConfig};
use ripdpi_tunnel_core::{Stats, UdpFailure, run_packet_tunnel, run_packet_tunnel_with_relay};
use tokio::runtime::{Builder, Handle};
use tokio_util::sync::CancellationToken;

use ripdpi_packet_dns as dns;

#[cfg(test)]
mod tests;

const MTU: usize = dns::MTU;
const OPEN_FILES: rlim_t = 2048;
static TUNNELS: LazyLock<HandleRegistry<Tunnel>> = LazyLock::new(HandleRegistry::new);

struct Tunnel {
    pipe: PacketPipe,
    dns_pipe: Option<PacketPipe>,
    stats: Arc<Stats>,
    udp_failure: Arc<Mutex<RipdpiUdpFailure>>,
    runtime: Handle,
    cancel: CancellationToken,
    worker: Mutex<Option<JoinHandle<io::Result<()>>>>,
}

fn raise_open_file_limit() {
    if let Ok((soft, hard)) = getrlimit(Resource::RLIMIT_NOFILE) {
        let target = OPEN_FILES.min(hard);
        if soft < target {
            let _ = setrlimit(Resource::RLIMIT_NOFILE, target, hard);
        }
    }
}

fn start(server: IpAddr, port: u16, trojan: Option<TrojanClientConfig>, dns: Option<dns::Dns>) -> io::Result<Tunnel> {
    if port == 0 || !valid_server(server) {
        return Err(ErrorKind::InvalidInput.into());
    }
    raise_open_file_limit();
    let config = Config {
        tunnel: TunnelConfig {
            mtu: MTU as u32,
            ipv4: Some("10.77.0.1/24".into()),
            ipv6: Some("fd77::1/64".into()),
            ..TunnelConfig::default()
        },
        socks5: Socks5Config {
            port,
            address: server.to_string(),
            udp: Some("udp".into()),
            unix_path: None,
            udp_address: None,
            pipeline: None,
            username: None,
            password: None,
            mark: None,
        },
        mapdns: None,
        split_dns_policy: None,
        misc: MiscConfig { tcp_buffer_size: 32768, max_session_count: 128, ..MiscConfig::default() },
    };
    let (pipe, peer) = PacketPipe::pair(MTU, 64)?;
    let stats = dns.as_ref().map_or_default(|d| Arc::clone(&d.stats));
    let (dns_pipe, gateway) = if let Some(dns) = dns {
        let (output, input) = PacketPipe::pair(MTU, 32)?;
        (Some(output), Some((input, dns::Relay(Arc::new(dns)))))
    } else {
        (None, None)
    };
    let cancel = CancellationToken::new();
    let token = cancel.clone();
    let (ready, started) = mpsc::channel();
    let udp_failure = Arc::new(Mutex::new(RipdpiUdpFailure::default()));
    let latest = Arc::clone(&udp_failure);
    stats.callbacks.set_udp_failure_observer(Arc::new(move |failure| {
        latest.lock().unwrap_or_else(std::sync::PoisonError::into_inner).record(failure);
    }));
    let worker_stats = Arc::clone(&stats);
    let worker = thread::Builder::new().name("ripdpi-tunnel".into()).spawn(move || {
        let runtime = Builder::new_current_thread().enable_all().build()?;
        let config = Arc::new(config);
        let dns_ready = ready.clone();
        let data_token = token.clone();
        let data_config = Arc::clone(&config);
        let data_stats = Arc::clone(&worker_stats);
        let data = async move {
            let on_ready = move || {
                let _ = ready.send(Handle::current());
            };
            let result = match trojan {
                Some(client) => {
                    run_packet_tunnel_with_relay(data_config, peer, data_token.clone(), data_stats, client, on_ready)
                        .await
                }
                None => run_packet_tunnel(data_config, peer, data_token.clone(), data_stats, on_ready).await,
            };
            data_token.cancel();
            result
        };
        let Some((input, relay)) = gateway else { return runtime.block_on(data) };
        let mut settings = (*config).clone();
        settings.socks5.address = dns::GATEWAY.to_string();
        settings.socks5.port = 53;
        settings.misc.max_session_count = 32;
        let dns = async move {
            let result = run_packet_tunnel_with_relay(
                Arc::new(settings),
                input,
                token.clone(),
                worker_stats,
                relay,
                move || {
                    let _ = dns_ready.send(Handle::current());
                },
            )
            .await;
            token.cancel();
            result
        };
        runtime.block_on(async {
            let (normal, encrypted) = tokio::join!(data, dns);
            normal.and(encrypted)
        })
    })?;
    let runtime = started.recv().and_then(|handle| if dns_pipe.is_some() { started.recv() } else { Ok(handle) });
    let Ok(runtime) = runtime else {
        cancel.cancel();
        let _ = worker.join();
        return Err(ErrorKind::NotConnected.into());
    };
    Ok(Tunnel { pipe, dns_pipe, stats, udp_failure, runtime, cancel, worker: Mutex::new(Some(worker)) })
}

/// # Safety
/// The caller must keep a non-null server string readable and NUL-terminated until return.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_start(server: *const c_char, port: u16) -> u64 {
    ffi_boundary(0, || {
        if server.is_null() {
            return 0;
        }
        // SAFETY: The caller supplies a live NUL-terminated string and we checked for null.
        let server = unsafe { CStr::from_ptr(server) };
        server
            .to_str()
            .ok()
            .and_then(|ip| ip.parse().ok())
            .and_then(|ip| start(ip, port, None, None).ok())
            .map_or(0, |tunnel| TUNNELS.insert(tunnel))
    })
}

/// # Safety
/// All non-null pointers must refer to readable NUL-terminated strings for this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_start_trojan(
    server: *const c_char,
    port: u16,
    server_name: *const c_char,
    password: *const c_char,
    root_pem: *const c_char,
) -> u64 {
    ffi_boundary(0, || {
        if server_name.is_null() || password.is_null() {
            return 0;
        }
        // SAFETY: The strings are live for the entire call.
        unsafe { start_profile(server, port, None, server_name, password, root_pem) }
    })
}

/// # Safety
/// Each non-null pointer must be a readable NUL-terminated string until return.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_start_secure(
    server: *const c_char,
    port: u16,
    dns: *const c_char,
    server_name: *const c_char,
    password: *const c_char,
    root_pem: *const c_char,
) -> u64 {
    ffi_boundary(0, || {
        // SAFETY: The strings are live for the entire call. A null DNS string fails validation.
        unsafe { start_profile(server, port, Some(dns), server_name, password, root_pem) }
    })
}

unsafe fn start_profile(
    server: *const c_char,
    port: u16,
    dns: Option<*const c_char>,
    server_name: *const c_char,
    password: *const c_char,
    root_pem: *const c_char,
) -> u64 {
    let owned = |ptr: *const c_char, limit| {
        if ptr.is_null() {
            return None;
        }
        // SAFETY: Each pointer comes from this call and is non-null, readable and NUL-terminated.
        let bytes = unsafe { CStr::from_ptr(ptr) };
        let text = bytes.to_str().ok()?;
        (!text.is_empty() && text.len() <= limit).then(|| text.to_owned())
    };
    let Some(ip) = owned(server, 45).and_then(|text| text.parse::<IpAddr>().ok()) else { return 0 };
    let trojan = !server_name.is_null() || !password.is_null() || !root_pem.is_null();
    let resolver = if let Some(ptr) = dns {
        let Some(value) = owned(ptr, 420) else { return 0 };
        let Some(parsed) = dns::Dns::parse(&value, (ip, port).into(), trojan) else { return 0 };
        Some(parsed)
    } else {
        None
    };
    if !trojan {
        return start(ip, port, None, resolver).map_or(0, |tunnel| TUNNELS.insert(tunnel));
    }
    let (Some(name), Some(password)) = (owned(server_name, 253), owned(password, 4096)) else { return 0 };
    let root = owned(root_pem, 65536);
    if !root_pem.is_null() && root.is_none() {
        return 0;
    }
    let client = TrojanClientConfig {
        server_host: ip.to_string(),
        server_port: port,
        server_name: name,
        password,
        tls_fingerprint_profile: "chrome_stable".to_owned(),
        root_certificate_pem: root,
        socket_protection: SocketProtectionPolicy::Inactive,
        outbound_bind_ip: None,
    };
    start(ip, port, Some(client), resolver).map_or(0, |tunnel| TUNNELS.insert(tunnel))
}

/// # Safety
/// The caller must grant exclusive access to capacity initialized bytes for this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_read(handle: u64, output: *mut u8, capacity: usize) -> i32 {
    ffi_boundary(-1, || {
        let Some(tunnel) = TUNNELS.get(handle) else { return -1 };
        if output.is_null() || capacity < MTU {
            return -1;
        }
        // SAFETY: The caller grants exclusive access to at least MTU initialized bytes, aligned for u8.
        let packet = unsafe { std::slice::from_raw_parts_mut(output, MTU) };
        if let Some(dns) = &tunnel.dns_pipe {
            return tunnel.runtime.block_on(async {
                loop {
                    let (pipe, available) = tokio::select! {
                        result = dns.readable() => (dns, result),
                        result = tunnel.pipe.readable() => (&tunnel.pipe, result),
                    };
                    if available.is_err() {
                        return -1;
                    }
                    match pipe.try_recv(packet) {
                        Err(error) if error.kind() == ErrorKind::WouldBlock => continue,
                        Ok(n) if n > 0 => return i32::try_from(n).unwrap_or(-1),
                        _ => return -1,
                    }
                }
            });
        }
        loop {
            match tunnel.pipe.try_recv(packet) {
                Err(error) if error.kind() == ErrorKind::WouldBlock => {
                    if tunnel.runtime.block_on(tunnel.pipe.readable()).is_err() {
                        return -1;
                    }
                }
                Ok(n) if n > 0 => return i32::try_from(n).unwrap_or(-1),
                _ => return -1,
            }
        }
    })
}

/// # Safety
/// The caller must keep length bytes readable and unchanged until return.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_write(handle: u64, packet: *const u8, length: usize) -> i32 {
    ffi_boundary(-1, || {
        let Some(tunnel) = TUNNELS.get(handle) else { return -1 };
        if packet.is_null() || !(1..=MTU).contains(&length) {
            return -1;
        }
        // SAFETY: The non-null input is readable for length bytes, aligned for u8 and borrowed only here.
        let packet = unsafe { std::slice::from_raw_parts(packet, length) };
        let pipe = tunnel
            .dns_pipe
            .as_ref()
            .filter(|_| packet[0] >> 4 == 4 && packet.get(16..20) == Some(dns::GATEWAY.octets().as_slice()))
            .unwrap_or(&tunnel.pipe);
        loop {
            match pipe.try_send(packet) {
                Err(error) if error.kind() == ErrorKind::WouldBlock => {
                    if tunnel.runtime.block_on(pipe.writable()).is_err() {
                        return -1;
                    }
                }
                Ok(n) => return i32::try_from(n).unwrap_or(-1),
                Err(_) => return -1,
            }
        }
    })
}

#[unsafe(no_mangle)]
pub extern "C" fn ripdpi_queue_drops(handle: u64) -> u64 {
    ffi_boundary(u64::MAX, || {
        TUNNELS
            .get(handle)
            .map_or(u64::MAX, |tunnel| tunnel.stats.tun.tun_queue_drops.load(std::sync::atomic::Ordering::Relaxed))
    })
}

#[unsafe(no_mangle)]
pub extern "C" fn ripdpi_stop(handle: u64) -> i32 {
    ffi_boundary(-1, || {
        let Some(tunnel) = TUNNELS.remove(handle) else { return -1 };
        tunnel.cancel.cancel();
        let worker = tunnel.worker.lock().unwrap_or_else(std::sync::PoisonError::into_inner).take();
        match worker.map(JoinHandle::join) {
            Some(Ok(Ok(()))) => 0,
            _ => -1,
        }
    })
}

#[repr(C)]
#[derive(Clone, Copy, Debug, Default, Eq, PartialEq)]
pub struct RipdpiUdpFailure {
    count: u64,
    at_millis: u64,
    code: u32,
}

impl RipdpiUdpFailure {
    fn record(&mut self, failure: UdpFailure) {
        self.count = self.count.saturating_add(1);
        self.at_millis =
            std::time::UNIX_EPOCH.elapsed().map_or(0, |elapsed| u64::try_from(elapsed.as_millis()).unwrap_or(u64::MAX));
        self.code = match failure {
            UdpFailure::AssociateRejected => 1,
            UdpFailure::RelayMismatch => 2,
            UdpFailure::SetupTimeout => 3,
            UdpFailure::SetupFailed => 4,
            UdpFailure::ControlClosed => 5,
        };
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn ripdpi_udp_failure(handle: u64) -> RipdpiUdpFailure {
    ffi_boundary(RipdpiUdpFailure::default(), || {
        TUNNELS.get(handle).map_or_else(RipdpiUdpFailure::default, |tunnel| {
            *tunnel.udp_failure.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
        })
    })
}

fn valid_server(server: IpAddr) -> bool {
    if server.is_unspecified() || server.is_multicast() {
        return false;
    }
    match server {
        IpAddr::V4(ip) => ip != Ipv4Addr::BROADCAST,
        IpAddr::V6(ip) => !ip.is_unicast_link_local() && ip.to_ipv4_mapped().is_none(),
    }
}
