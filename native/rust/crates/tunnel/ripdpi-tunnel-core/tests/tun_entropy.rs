//! Interface restarts must not repeat the TUN-facing TCP sequence stream.

mod support;

use std::io;
use std::sync::Arc;
#[cfg(not(target_os = "ios"))]
use std::sync::mpsc;
use std::time::Duration;

use ripdpi_tunnel_core::Stats;
#[cfg(not(target_os = "ios"))]
use ripdpi_tunnel_core::run_tunnel_with_ready;
use tokio_util::sync::CancellationToken;

use support::config::test_tunnel_config;
#[cfg(not(target_os = "ios"))]
use support::fake_tun::socketpair_tun;
use support::packets::{build_tcp_syn, tcp_flags, tcp_seq_ack};

#[cfg(not(target_os = "ios"))]
fn first_tunnel_syn_ack() -> Vec<u8> {
    let (tun_fd, harness) = socketpair_tun().expect("packet socketpair");
    let config = test_tunnel_config("127.0.0.1:1080".parse().expect("loopback proxy"));
    let cancel = CancellationToken::new();
    let worker_cancel = cancel.clone();
    let (ready_tx, ready_rx) = mpsc::sync_channel(1);
    let worker = std::thread::spawn(move || {
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().expect("test runtime");
        runtime.block_on(run_tunnel_with_ready(config, tun_fd, worker_cancel, Arc::new(Stats::new()), move || {
            ready_tx.send(()).expect("report runtime readiness");
        }))
    });
    let packet = ready_rx.recv_timeout(Duration::from_secs(2)).map_err(io::Error::other).and_then(|()| {
        harness.inject_packet(&build_tcp_syn([10, 0, 0, 99], [127, 0, 0, 1], 40_000, 443))?;
        harness.recv_packet(Duration::from_secs(2))
    });
    cancel.cancel();
    worker.join().expect("join tunnel worker").expect("stop tunnel worker");
    packet.expect("SYN-ACK from fresh tunnel")
}

#[cfg(not(target_os = "ios"))]
#[test]
fn fresh_tunnel_instances_do_not_repeat_initial_sequence_numbers() {
    let first = first_tunnel_syn_ack();
    let second = first_tunnel_syn_ack();
    assert_eq!(tcp_flags(&first), 0x12);
    assert_eq!(tcp_flags(&second), 0x12);
    let (first_isn, first_ack) = tcp_seq_ack(&first);
    let (second_isn, second_ack) = tcp_seq_ack(&second);
    assert_eq!((first_ack, second_ack), (1, 1), "both tunnels must accept the same first SYN");
    assert_ne!(first_isn, second_isn, "new tunnel interfaces must not replay their initial sequence stream");
}

#[tokio::test]
/// # Cancel safety:
/// NOT cancel-safe: signal the token and join the tunnel before dropping its peer.
async fn packet_pipe_matches_descriptor_and_restarts_after_backpressure() {
    use ripdpi_packet_io::{PacketIo, PacketPipe};
    use ripdpi_tunnel_core::run_packet_tunnel;
    use std::sync::atomic::Ordering;
    use tokio::time::timeout;

    #[cfg(not(target_os = "ios"))]
    let reference = first_tunnel_syn_ack();
    let config = test_tunnel_config("127.0.0.1:1080".parse().unwrap());
    let syn = |port| build_tcp_syn([10, 0, 0, 99], [127, 0, 0, 1], port, 443);
    for _ in 0..2 {
        let (host, port) = PacketPipe::pair(1500, 1).unwrap();
        let stats = Arc::new(Stats::new());
        let cancel = CancellationToken::new();
        let (ready, started) = tokio::sync::oneshot::channel();
        let runtime = run_packet_tunnel(config.clone(), port, cancel.clone(), stats.clone(), || {
            ready.send(()).unwrap();
        });
        let client = async {
            started.await.unwrap();
            host.try_send(&syn(40_000)).unwrap();
            host.readable().await.unwrap();
            let mut response = [0; 1500];
            let n = host.try_recv(&mut response).unwrap();
            let reply = &response[..n];
            assert_eq!(tcp_flags(reply), 0x12);
            assert_eq!(tcp_seq_ack(reply).1, 1);
            assert_eq!(&reply[12..20], &[127, 0, 0, 1, 10, 0, 0, 99]);
            assert_eq!(&reply[20..24], &[1, 187, 156, 64]);
            #[cfg(not(target_os = "ios"))]
            assert_eq!(&reply[12..24], &reference[12..24]);

            host.try_send(&syn(40_001)).unwrap();
            host.readable().await.unwrap();
            host.try_send(&syn(40_002)).unwrap();
            while stats.tun.tx_packets.load(Ordering::Relaxed) < 3 {
                tokio::task::yield_now().await;
            }
            assert_eq!(stats.tun.rx_packets.load(Ordering::Acquire), 2);
        };
        let (result, outcome) = tokio::join!(runtime, async {
            let outcome = timeout(Duration::from_secs(5), client).await;
            cancel.cancel();
            outcome
        });
        result.unwrap();
        outcome.unwrap();
        assert_eq!(host.try_send(&syn(40_003)).unwrap_err().kind(), io::ErrorKind::BrokenPipe);
    }
}

#[tokio::test]
/// # Cancel safety:
/// cancel-safe: both exits occur before any packet can be consumed.
async fn invalid_or_cancelled_packet_session_never_reports_ready() {
    use ripdpi_packet_io::PacketPipe;
    use ripdpi_tunnel_core::run_packet_tunnel;

    for invalid in [true, false] {
        let (_host, port) = PacketPipe::pair(1500, 1).unwrap();
        let mut config = test_tunnel_config("127.0.0.1:1080".parse().unwrap());
        let token = CancellationToken::new();
        if invalid {
            Arc::make_mut(&mut config).tunnel.mtu = 0;
        } else {
            token.cancel();
        }
        let result =
            run_packet_tunnel(config, port, token, Arc::new(Stats::new()), || panic!("unexpected start")).await;
        if invalid {
            assert_eq!(result.unwrap_err().kind(), io::ErrorKind::InvalidInput);
        } else {
            result.unwrap();
        }
    }
}
