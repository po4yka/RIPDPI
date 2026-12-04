use std::io;
use std::net::TcpStream;

use crate::platform;
use crate::strategy_family::restore_ttl_action_name;
use crate::sync::{AtomicBool, Ordering};
use crate::transport_io::{
    get_stream_ttl, log_android_desync_fallback, send_oob_action_named, set_stream_ttl, strategy_execution_error,
    write_payload_progress, write_strategy_payload_named, write_strategy_payload_with_optional_flags_named,
};

use super::OutboundSendError;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum TcpTtlCapabilityState {
    Unknown,
    Unavailable,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct TcpLoweringCapabilities {
    pub(crate) restore_ttl: u8,
    tracked_fake_ttl: Option<u8>,
    fake_ttl_attempted: Option<u8>,
    ttl_write: TcpTtlCapabilityState,
    /// A disorder or disoob chunk left with the default TTL.
    disorder_ttl_skipped: bool,
    /// A fake RST step sent no reset, so its chunk was a plain split write.
    fake_rst_unsent: bool,
}

impl TcpLoweringCapabilities {
    pub(crate) fn snapshot(stream: &TcpStream, default_ttl: u8, session_ttl_unavailable: &AtomicBool) -> Self {
        let restore_ttl = if default_ttl != 0 {
            default_ttl
        } else {
            get_stream_ttl(stream).unwrap_or_else(|_| platform::detect_default_ttl().unwrap_or(64))
        };
        // Ordering: the flag is only a sticky capability cache. Missing a
        // concurrent write can at worst retry a TTL operation once; no memory is
        // published through the flag.
        let ttl_write = if session_ttl_unavailable.load(Ordering::Relaxed) {
            TcpTtlCapabilityState::Unavailable
        } else {
            TcpTtlCapabilityState::Unknown
        };
        Self {
            restore_ttl,
            tracked_fake_ttl: None,
            fake_ttl_attempted: None,
            ttl_write,
            disorder_ttl_skipped: false,
            fake_rst_unsent: false,
        }
    }

    pub(crate) fn track_fake_ttl(&mut self, ttl: Option<u8>) {
        self.tracked_fake_ttl = ttl;
    }

    pub(crate) fn note_fake_ttl_attempt(&mut self, ttl: u8) {
        if self.tracked_fake_ttl == Some(ttl) {
            self.fake_ttl_attempted = Some(ttl);
        }
    }

    pub(crate) fn note_ordered_fake_ttl_attempt(&mut self, segments: &[platform::OrderedTcpSegment<'_>]) {
        for segment in segments {
            if segment.use_fake_timestamp && !segment.payload.is_empty() {
                self.note_fake_ttl_attempt(segment.ttl);
            }
        }
    }

    pub(crate) fn fake_ttl_attempted(self) -> Option<u8> {
        self.fake_ttl_attempted
    }

    pub(crate) fn persist(self, session_ttl_unavailable: &AtomicBool) {
        if self.ttl_actions_unavailable() {
            // Ordering: this is a monotonic "unavailable" marker. Readers do not
            // acquire any associated data, so Relaxed preserves the required
            // eventual visibility without synchronization overhead.
            session_ttl_unavailable.store(true, Ordering::Relaxed);
        }
    }

    pub(crate) fn mark_disorder_ttl_skipped(&mut self) {
        self.disorder_ttl_skipped = true;
    }

    pub(crate) fn disorder_ttl_skipped(self) -> bool {
        self.disorder_ttl_skipped
    }

    pub(crate) fn mark_fake_rst_unsent(&mut self) {
        self.fake_rst_unsent = true;
    }

    pub(crate) fn fake_rst_unsent(self) -> bool {
        self.fake_rst_unsent
    }

    pub(crate) fn ttl_actions_unavailable(self) -> bool {
        self.ttl_write == TcpTtlCapabilityState::Unavailable
    }

    pub(crate) fn set_ttl_named(
        &mut self,
        stream: &TcpStream,
        ttl: u8,
        action: &'static str,
        strategy_family: &'static str,
        fallback: Option<&'static str>,
        bytes_committed: usize,
    ) -> Result<bool, OutboundSendError> {
        if self.ttl_actions_unavailable() {
            return Ok(false);
        }

        match set_stream_ttl(stream, ttl) {
            Ok(()) => Ok(true),
            Err(source) if should_ignore_android_ttl_error(&source) => {
                self.ttl_write = TcpTtlCapabilityState::Unavailable;
                tracing::warn!("TTL desync action unavailable on this Android build: {}", source);
                Ok(false)
            }
            Err(source) => Err(strategy_execution_error(action, strategy_family, fallback, bytes_committed, source)),
        }
    }

    pub(crate) fn restore_default_ttl_named(
        &mut self,
        stream: &TcpStream,
        ttl: u8,
        action: &'static str,
        strategy_family: &'static str,
        fallback: Option<&'static str>,
        bytes_committed: usize,
    ) -> Result<bool, OutboundSendError> {
        if self.ttl_actions_unavailable() {
            return Ok(false);
        }

        match set_stream_ttl(stream, ttl) {
            Ok(()) => Ok(true),
            Err(source) => Err(strategy_execution_error(action, strategy_family, fallback, bytes_committed, source)),
        }
    }
}

#[cfg(any(test, target_os = "android"))]
pub(crate) fn should_ignore_android_ttl_error(err: &io::Error) -> bool {
    use ripdpi_runtime_platform::socket::OsError;
    matches!(
        OsError::of(err),
        Some(
            OsError::ReadOnlyFileSystem
                | OsError::InvalidArgument
                | OsError::ProtocolOptionUnavailable
                | OsError::OperationNotSupported
                | OsError::PermissionDenied
                | OsError::AccessDenied
        )
    )
}

#[cfg(not(any(test, target_os = "android")))]
pub(crate) fn should_ignore_android_ttl_error(_err: &io::Error) -> bool {
    false
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn write_payload_with_android_ttl_fallback(
    lowering: &mut TcpLoweringCapabilities,
    writer: &mut TcpStream,
    bytes: &[u8],
    ttl_modified: bool,
    action: &'static str,
    restore_action: &'static str,
    strategy_family: &'static str,
    fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<(bool, usize), OutboundSendError> {
    match write_payload_progress(writer, bytes) {
        Ok(()) => Ok((ttl_modified, bytes_committed + bytes.len())),
        Err(progress) if ttl_modified && progress.written == 0 && should_ignore_android_ttl_error(&progress.source) => {
            // Restore before marking TTL actions unavailable: an unavailable state
            // makes the restore a no-op and would leave the socket TTL lowered.
            lowering.restore_default_ttl_named(
                writer,
                lowering.restore_ttl,
                restore_action,
                strategy_family,
                fallback,
                bytes_committed,
            )?;
            lowering.ttl_write = TcpTtlCapabilityState::Unavailable;
            let err = strategy_execution_error(action, strategy_family, fallback, bytes_committed, progress.source);
            log_android_desync_fallback(action, fallback.unwrap_or("none"), &err);
            let committed =
                write_strategy_payload_named(writer, bytes, action, strategy_family, fallback, bytes_committed)?;
            Ok((false, committed))
        }
        Err(progress) => Err(strategy_execution_error(
            action,
            strategy_family,
            fallback,
            bytes_committed + progress.written,
            progress.source,
        )),
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn write_ttl_sensitive_payload_with_optional_flags_named(
    lowering: &mut TcpLoweringCapabilities,
    writer: &mut TcpStream,
    bytes: &[u8],
    ttl_modified: bool,
    default_ttl: u8,
    protect_path: Option<&str>,
    md5sig: bool,
    flags: platform::TcpFlagOverrides,
    ip_id_mode: Option<ripdpi_packets::IpIdMode>,
    action: &'static str,
    strategy_family: &'static str,
    fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<(bool, usize), OutboundSendError> {
    if flags.is_empty() {
        write_payload_with_android_ttl_fallback(
            lowering,
            writer,
            bytes,
            ttl_modified,
            action,
            restore_ttl_action_name(strategy_family),
            strategy_family,
            fallback,
            bytes_committed,
        )
    } else {
        let committed = write_strategy_payload_with_optional_flags_named(
            writer,
            bytes,
            default_ttl,
            protect_path,
            md5sig,
            flags,
            ip_id_mode,
            action,
            strategy_family,
            fallback,
            bytes_committed,
        )?;
        Ok((ttl_modified, committed))
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn send_oob_with_android_ttl_fallback(
    lowering: &mut TcpLoweringCapabilities,
    writer: &TcpStream,
    prefix: &[u8],
    urgent_byte: u8,
    ttl_modified: bool,
    action: &'static str,
    restore_action: &'static str,
    strategy_family: &'static str,
    fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<(bool, usize), OutboundSendError> {
    match send_oob_action_named(writer, prefix, urgent_byte, action, strategy_family, fallback, bytes_committed) {
        Ok(committed) => Ok((ttl_modified, committed)),
        // Retry only before any prefix byte was accepted: a replay after progress or after an
        // attempted urgent send could duplicate peer bytes or set a second urgent mark.
        Err(err)
            if ttl_modified
                && !prefix.is_empty()
                && err.bytes_committed() == bytes_committed
                && should_ignore_android_ttl_error(err.source_error()) =>
        {
            // Restore before marking TTL actions unavailable: an unavailable state
            // makes the restore a no-op and would leave the socket TTL lowered.
            lowering.restore_default_ttl_named(
                writer,
                lowering.restore_ttl,
                restore_action,
                strategy_family,
                fallback,
                bytes_committed,
            )?;
            lowering.ttl_write = TcpTtlCapabilityState::Unavailable;
            log_android_desync_fallback(action, fallback.unwrap_or("none"), &err);
            let committed =
                send_oob_action_named(writer, prefix, urgent_byte, action, strategy_family, fallback, bytes_committed)?;
            Ok((false, committed))
        }
        Err(err) => Err(err),
    }
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use super::*;
    use std::net::{TcpListener, TcpStream};
    use std::thread;

    use socket2::SockRef;

    fn connected_pair() -> (TcpStream, TcpStream) {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind");
        let addr = listener.local_addr().expect("listener addr");
        let handle = thread::spawn(move || TcpStream::connect(addr).expect("client connect"));
        let (server, _) = listener.accept().expect("accept");
        let client = handle.join().expect("client");
        (client, server)
    }

    #[test]
    fn snapshot_uses_configured_default_ttl_and_session_seed() {
        let session = AtomicBool::new(true);
        let caps = TcpLoweringCapabilities::snapshot(&connected_pair().0, 42, &session);

        assert_eq!(caps.restore_ttl, 42);
        assert!(caps.ttl_actions_unavailable());
    }

    #[test]
    fn snapshot_uses_active_socket_ttl_when_config_default_is_zero() {
        let (client, _server) = connected_pair();
        client.set_ttl(37).expect("set socket TTL");
        let mut caps = TcpLoweringCapabilities::snapshot(&client, 0, &AtomicBool::new(false));
        assert_eq!(caps.restore_ttl, 37);
        assert!(caps.set_ttl_named(&client, 8, "set_ttl", "fake", None, 0).expect("set fake TTL"));
        assert_eq!(client.ttl().expect("fake TTL"), 8);
        assert!(
            caps.restore_default_ttl_named(&client, caps.restore_ttl, "restore_ttl", "fake", None, 0)
                .expect("restore TTL")
        );
        assert_eq!(client.ttl().expect("restored TTL"), 37);
    }

    #[test]
    fn snapshot_uses_ipv6_socket_hop_limit_when_available() {
        let listener = match TcpListener::bind("[::1]:0") {
            Ok(listener) => listener,
            Err(error) if matches!(error.kind(), io::ErrorKind::AddrNotAvailable | io::ErrorKind::Unsupported) => {
                return;
            }
            Err(error) => panic!("bind IPv6 loopback: {error}"),
        };
        let addr = listener.local_addr().expect("listener addr");
        let handle = thread::spawn(move || TcpStream::connect(addr).expect("IPv6 client connect"));
        let (_server, _) = listener.accept().expect("IPv6 accept");
        let client = handle.join().expect("IPv6 client");
        SockRef::from(&client).set_unicast_hops_v6(37).expect("set hop limit");

        let caps = TcpLoweringCapabilities::snapshot(&client, 0, &AtomicBool::new(false));
        assert_eq!(caps.restore_ttl, 37);
    }

    #[test]
    fn persist_carries_discovered_unavailability_to_session() {
        let session = AtomicBool::new(false);
        TcpLoweringCapabilities {
            restore_ttl: 64,
            tracked_fake_ttl: None,
            fake_ttl_attempted: None,
            ttl_write: TcpTtlCapabilityState::Unavailable,
            disorder_ttl_skipped: false,
            fake_rst_unsent: false,
        }
        .persist(&session);

        assert!(session.load(Ordering::Relaxed));
    }

    #[test]
    fn set_ttl_named_skips_when_marked_unavailable() {
        let (client, _server) = connected_pair();
        let mut caps = TcpLoweringCapabilities {
            restore_ttl: 64,
            tracked_fake_ttl: None,
            fake_ttl_attempted: None,
            ttl_write: TcpTtlCapabilityState::Unavailable,
            disorder_ttl_skipped: false,
            fake_rst_unsent: false,
        };

        assert!(!caps.set_ttl_named(&client, 42, "set_ttl", "disorder", None, 0).unwrap());
    }

    #[test]
    fn restore_ttl_named_skips_when_marked_unavailable() {
        let (client, _server) = connected_pair();
        let mut caps = TcpLoweringCapabilities {
            restore_ttl: 64,
            tracked_fake_ttl: None,
            fake_ttl_attempted: None,
            ttl_write: TcpTtlCapabilityState::Unavailable,
            disorder_ttl_skipped: false,
            fake_rst_unsent: false,
        };

        assert!(!caps.restore_default_ttl_named(&client, 42, "restore_default_ttl", "disorder", None, 0).unwrap());
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    #[test]
    fn failed_restore_reports_error_and_preserves_accepted_progress() {
        let (client, _server) = connected_pair();
        let mut caps = TcpLoweringCapabilities::snapshot(&client, 64, &AtomicBool::new(false));
        assert!(caps.set_ttl_named(&client, 1, "set_ttl_disoob", "disoob", Some("oob"), 0).unwrap());

        // TTL 0 makes the real IPv4 socket reject restoration without a fault seam.
        let error = caps
            .restore_default_ttl_named(&client, 0, "restore_default_ttl_disoob", "disoob", Some("oob"), 17)
            .expect_err("a rejected restore must stop the send");

        assert_eq!(error.bytes_committed(), 17);
        assert_eq!(error.source_error().raw_os_error(), Some(libc::EINVAL));
        assert_eq!(client.ttl().expect("TTL after rejected restore"), 1);
        assert!(!caps.ttl_actions_unavailable(), "restore failure must not suppress the cleanup attempt");
    }

    #[test]
    fn write_with_android_fallback_success() {
        let (mut client, _server) = connected_pair();
        let mut caps = TcpLoweringCapabilities::snapshot(&client, 64, &AtomicBool::new(false));
        let (ttl_modified, committed) = write_payload_with_android_ttl_fallback(
            &mut caps,
            &mut client,
            b"hello",
            true,
            "write_disorder",
            "restore_default_ttl_disorder",
            "disorder",
            Some("split"),
            50,
        )
        .unwrap();
        assert!(ttl_modified);
        assert_eq!(committed, 55);
        assert!(!caps.ttl_actions_unavailable());
    }

    #[test]
    fn send_oob_with_android_fallback_success() {
        let (client, _server) = connected_pair();
        let mut caps = TcpLoweringCapabilities::snapshot(&client, 64, &AtomicBool::new(false));
        let (ttl_modified, committed) = send_oob_with_android_ttl_fallback(
            &mut caps,
            &client,
            b"ab",
            b'!',
            true,
            "send_oob_disoob",
            "restore_default_ttl_disoob",
            "disoob",
            Some("split"),
            10,
        )
        .unwrap();
        assert!(ttl_modified);
        assert_eq!(committed, 12);
    }
}
