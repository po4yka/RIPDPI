//! Capture-set management for the PCAP bridge.
//!
//! Each tunnel session can have ONE active capture-set at a time
//! (extensibility for multiple-per-session is intentionally deferred).
//! The per-session registry is keyed by tunnel
//! handle (the same opaque handle that `create_session` returns) so the
//! stop / list / redact calls can locate the capture without
//! re-plumbing it through Kotlin.
//!
//! The functions in this module take Rust types (PathBuf,
//! i64, etc.) so they are unit-testable without spinning up a JVM.
//! The JNI wrappers in `ripdpi-tunnel-android` convert JNI-layer types
//! and dispatch into here.

use std::collections::HashMap;
use std::fs::File;
use std::io::{BufReader, BufWriter, ErrorKind};
use std::os::fd::{FromRawFd, OwnedFd};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, LazyLock, Mutex};

use ripdpi_pcap::rewrite_endpoints;
#[cfg(test)]
use ripdpi_tunnel_core::PacketObserver;
use ripdpi_tunnel_core::Stats;

use super::TunnelSessionId;
use super::registry::{TunnelSessionState, lookup_tunnel_session};
use crate::pcap::{
    PcapCaptureMetadata, PcapCaptureSet, PcapWriterFailure, WriterStopResult, cleanup_captures, list_captures,
};

struct ActiveCapture {
    set: PcapCaptureSet,
    stats: Option<Arc<Stats>>,
    retired: bool,
}

impl ActiveCapture {
    fn request_stop(&mut self) {
        self.set.request_stop();
        if let Some(stats) = self.stats.take() {
            stats.clear_packet_observer();
        }
    }
}

static REGISTRY: LazyLock<Mutex<HashMap<TunnelSessionId, ActiveCapture>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
static NEXT_SET_ID: LazyLock<AtomicU64> = LazyLock::new(|| {
    let seed = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .ok()
        .and_then(|elapsed| i64::try_from(elapsed.as_micros()).ok())
        .unwrap_or(1);
    AtomicU64::new(seed.max(1) as u64)
});

/// Inner entry: start a capture set bound to the given session handle.
/// Returns a positive capture-set ID on success, 0 on failure
/// (directory missing, writer-thread spawn failed, registry mutex
/// poisoned, or a capture is already active for this session).
pub fn pcap_start(session_handle: TunnelSessionId, capture_dir: PathBuf, max_file_bytes: i64, max_files: i32) -> i64 {
    let Ok(session) = lookup_tunnel_session(session_handle) else { return 0 };
    let state = session.state.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    let TunnelSessionState::Running { stats, .. } = &*state else { return 0 };
    start_capture(
        session_handle,
        stats.clone(),
        capture_dir,
        u64::try_from(max_file_bytes).unwrap_or(0),
        u32::try_from(max_files).unwrap_or(0),
    )
}

fn start_capture(
    session_handle: TunnelSessionId,
    stats: Arc<Stats>,
    capture_dir: PathBuf,
    max_file_bytes: u64,
    max_files: u32,
) -> i64 {
    let Ok(mut reg) = REGISTRY.lock() else {
        log::error!("start_capture: registry mutex poisoned");
        return 0;
    };
    let capture_dir = match capture_dir.canonicalize() {
        Ok(capture_dir) => capture_dir,
        Err(error) => {
            log::warn!("start_capture: could not resolve capture directory: {error}");
            return 0;
        }
    };
    reap_retired(&mut reg);
    if reg.contains_key(&session_handle) || reg.values().any(|active| active.set.dir() == capture_dir) {
        log::warn!("start_capture: capture session or directory already has a writer");
        return 0;
    }
    let set_id = NEXT_SET_ID.fetch_add(1, Ordering::Relaxed);
    let set = match PcapCaptureSet::start(set_id, capture_dir, max_file_bytes, max_files) {
        Ok(s) => s,
        Err(err) => {
            log::warn!("start_capture: PcapCaptureSet::start failed: {err}");
            return 0;
        }
    };
    let observer = set.observer_handle();
    reg.insert(session_handle, ActiveCapture { set, stats: Some(stats.clone()), retired: false });
    stats.set_packet_observer(observer);
    set_id as i64
}

enum CaptureStop {
    Absent,
    Pending,
    TimedOut,
    Finished(WriterStopResult),
}

fn stop_capture(session_handle: TunnelSessionId, finished_only: bool) -> CaptureStop {
    let mut reg = REGISTRY.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    let Some(active) = reg.get_mut(&session_handle) else {
        return CaptureStop::Absent;
    };
    if finished_only && !active.set.writer_finished() {
        return CaptureStop::Pending;
    }
    active.request_stop();
    if !active.set.wait_finished() {
        // Keep ownership of the files while the writer is in kernel I/O.
        return CaptureStop::TimedOut;
    }
    let Some(active) = reg.remove(&session_handle) else {
        return CaptureStop::Absent;
    };
    let capture_dir = active.set.dir().to_path_buf();
    let result = active.set.stop();
    let active_set_ids =
        reg.values().filter(|other| other.set.dir() == capture_dir).map(|other| other.set.set_id()).collect();
    if let Err(error) = cleanup_captures(&capture_dir, &active_set_ids) {
        log::warn!("pcap stop: capture storage cleanup failed: {error}");
    }
    CaptureStop::Finished(result)
}

/// JSON contract returned from PCAP stop. `files` contains only files which
/// were flushed, fsynced and atomically renamed from `.pcap.active`; a writer
/// failure never turns an incomplete raw file into a completed capture.
#[derive(Default, serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct PcapStopResponse {
    was_active: bool,
    files: Vec<PcapCaptureMetadata>,
    /// Packets the capture queue dropped over the whole set, also when no file was finalized.
    total_drops: u64,
    failure: Option<PcapWriterFailure>,
    pending: bool,
    limit_reached: bool,
}

/// Inner entry: stop the capture-set bound to the session and return a typed
/// completion response. `wasActive` distinguishes an idle session from a
/// completed capture with no packets. `failure` is a stable, non-sensitive
/// writer code for UI and support diagnostics.
pub fn pcap_stop(session_handle: TunnelSessionId, finished_only: bool) -> Option<String> {
    let response = match stop_capture(session_handle, finished_only) {
        CaptureStop::Finished(result) => PcapStopResponse {
            was_active: true,
            files: result.files,
            total_drops: result.total_drops,
            failure: result.failure,
            limit_reached: result.limit_reached,
            pending: false,
        },
        CaptureStop::Pending => PcapStopResponse { was_active: true, pending: true, ..PcapStopResponse::default() },
        CaptureStop::TimedOut => PcapStopResponse {
            was_active: true,
            failure: Some(PcapWriterFailure::Timeout),
            ..PcapStopResponse::default()
        },
        CaptureStop::Absent => PcapStopResponse::default(),
    };
    serde_json::to_string(&response).map_err(|err| log::error!("pcap_stop: serialize completion response: {err}")).ok()
}

pub(crate) fn pcap_retire(session_handle: TunnelSessionId) {
    let mut registry = REGISTRY.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    if let Some(active) = registry.get_mut(&session_handle) {
        active.request_stop();
        active.retired = true;
        if active.set.writer_finished() {
            registry.remove(&session_handle);
        }
    }
}

/// Inner entry: list captures on disk for the given directory. Used by
/// the capture-list UI to enumerate previously-captured files.
pub fn pcap_list_captures(capture_dir: PathBuf, cleanup_only: bool) -> Option<String> {
    let result = if cleanup_only {
        cleanup_capture_store(&capture_dir).map(|()| Vec::new())
    } else {
        list_captures(&capture_dir)
    };
    let files = result.map_err(|err| log::warn!("pcap_list_captures: capture store: {err}")).ok()?;
    serde_json::to_string(&files).map_err(|err| log::error!("pcap_list_captures: serialize files: {err}")).ok()
}

fn reap_retired(registry: &mut HashMap<TunnelSessionId, ActiveCapture>) {
    registry.retain(|_, active| !active.retired || !active.set.writer_finished());
}

fn cleanup_capture_store(capture_dir: &std::path::Path) -> std::io::Result<()> {
    let capture_dir = match capture_dir.canonicalize() {
        Ok(dir) => dir,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(error),
    };
    let mut registry = REGISTRY.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    reap_retired(&mut registry);
    let active_set_ids =
        registry.values().filter(|active| active.set.dir() == capture_dir).map(|active| active.set.set_id()).collect();
    cleanup_captures(&capture_dir, &active_set_ids)
}

/// Adopt the destination fd transferred by `ParcelFileDescriptor.detachFd()`.
/// This must be called before any fallible JNI or filesystem work so every
/// exit path closes the transferred descriptor.
pub fn adopt_pcap_dest_fd(dest_fd: i32) -> Option<OwnedFd> {
    if dest_fd < 0 {
        return None;
    }
    // SAFETY: Kotlin transfers exclusive ownership via
    // `ParcelFileDescriptor.detachFd()`. The returned `OwnedFd` is therefore
    // the sole owner and closes the descriptor exactly once on drop.
    Some(unsafe { OwnedFd::from_raw_fd(dest_fd) })
}

/// Inner entry: read `source_path`, clear endpoint addresses, unknown options,
/// and packet payloads, then write the rewritten pcap stream to `dest_fd`.
/// Returns bytes written, -1 for an incomplete source, or 0 for another failure.
///
pub fn pcap_redact(source_path: PathBuf, dest_owned: OwnedFd) -> i64 {
    let source = match File::open(&source_path) {
        Ok(f) => BufReader::new(f),
        Err(err) => {
            log::warn!("pcap_redact: open source: {err}");
            return 0;
        }
    };
    let dest_file = File::from(dest_owned);
    let dest = BufWriter::new(dest_file);
    match rewrite_endpoints(source, dest) {
        Ok(written) => i64::try_from(written).unwrap_or(0),
        Err(err) if err.kind() == ErrorKind::UnexpectedEof => -1,
        Err(err) => {
            log::warn!("pcap_redact: rewrite_endpoints: {err}");
            0
        }
    }
}

/// Return a `PacketObserver` view of the active capture-set for the
/// given session, suitable for installing via
/// `Stats::set_packet_observer`. `None` if no capture is bound.
#[cfg(test)]
pub(crate) fn observer_for_session(session_handle: TunnelSessionId) -> Option<Arc<dyn PacketObserver>> {
    let reg = REGISTRY.lock().ok()?;
    let active = reg.get(&session_handle)?;
    (!active.retired && active.stats.is_some()).then(|| active.set.observer_handle() as Arc<dyn PacketObserver>)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::OpenOptions;
    use std::os::fd::IntoRawFd;
    use std::sync::atomic::{AtomicI64, Ordering as TestOrdering};
    use tempfile::TempDir;

    /// Per-test session handles are drawn from a high-numbered atomic
    /// counter so concurrent tests cannot collide on the shared global
    /// REGISTRY map.
    static TEST_SESSION_HANDLE: AtomicI64 = AtomicI64::new(1_000_000);

    fn next_test_handle() -> TunnelSessionId {
        TunnelSessionId::from_i64(TEST_SESSION_HANDLE.fetch_add(1, TestOrdering::Relaxed))
    }

    fn test_stats() -> Arc<Stats> {
        Arc::new(Stats::new())
    }

    fn serial_pcap_test() -> std::sync::MutexGuard<'static, ()> {
        crate::pcap::TEST_PCAP_LOCK.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
    }

    fn wait_for_live_writer_count(expected: u64) {
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(1);
        while crate::pcap::LIVE_WRITER_THREADS.load(TestOrdering::Relaxed) != expected
            && std::time::Instant::now() < deadline
        {
            std::thread::sleep(std::time::Duration::from_millis(5));
        }
        assert_eq!(crate::pcap::LIVE_WRITER_THREADS.load(TestOrdering::Relaxed), expected);
    }

    #[test]
    fn pcap_start_entry_then_stop_entry_roundtrips_metadata() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let handle = next_test_handle();
        let set_id = start_capture(handle, test_stats(), dir.path().to_path_buf(), 1024 * 1024, 3);
        assert!(set_id > 0, "expected positive set id, got {set_id}");
        let json = pcap_stop(handle, false).unwrap();
        // Must be parseable typed completion JSON.
        let parsed: serde_json::Value = serde_json::from_str(&json).expect("metadata must be valid json");
        assert!(parsed.is_object(), "stop should return a JSON object, got {parsed}");
        assert_eq!(parsed["wasActive"], true);
        assert!(parsed["files"].is_array());
        // Kotlin PcapStopResult reads `totalDrops` and defaults a missing field to 0.
        assert_eq!(parsed["totalDrops"], 0, "the completion receipt must carry the drop count");
    }

    #[test]
    fn completion_poll_leaves_running_writer_alone_and_collects_capacity_result() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let handle = next_test_handle();
        let stats = test_stats();
        assert!(start_capture(handle, stats.clone(), dir.path().to_path_buf(), 68, 1) > 0);
        let read = || {
            let json = pcap_stop(handle, true).unwrap();
            serde_json::from_str::<serde_json::Value>(&json).unwrap()
        };
        assert_eq!(read()["pending"], true);

        let packet = [0x45; 28];
        observer_for_session(handle).unwrap().on_inbound(&packet);
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(1);
        let terminal = loop {
            let result = read();
            if result["pending"] == false {
                break result;
            }
            assert!(std::time::Instant::now() < deadline, "capacity did not finalize");
            std::thread::sleep(std::time::Duration::from_millis(5));
        };

        assert_eq!(terminal["limitReached"], true);
        assert_eq!(terminal["files"][0]["byteSize"], 68);
        assert_eq!(terminal["files"][0]["packetCount"], 1);
        assert_eq!(terminal["failure"], serde_json::Value::Null);
        assert!(!stats.packet_observer_present.load(TestOrdering::Relaxed));
        assert_eq!(read()["wasActive"], false);
    }

    #[test]
    fn pcap_stop_entry_unknown_session_reports_inactive_capture() {
        let handle = next_test_handle();
        let parsed: serde_json::Value = serde_json::from_str(&pcap_stop(handle, false).unwrap()).unwrap();
        assert_eq!(parsed["wasActive"], false);
        assert_eq!(parsed["totalDrops"], 0);
        assert_eq!(parsed["failure"], serde_json::Value::Null);
    }

    #[test]
    fn pcap_start_entry_rejects_missing_directory() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let missing = dir.path().join("does-not-exist");
        let handle = next_test_handle();
        let set_id = start_capture(handle, test_stats(), missing, 1024, 1);
        assert_eq!(set_id, 0, "expected 0 (failure) for missing dir, got {set_id}");
        // Nothing should be left in the registry.
        let parsed: serde_json::Value = serde_json::from_str(&pcap_stop(handle, false).unwrap()).unwrap();
        assert_eq!(parsed["wasActive"], false);
    }

    #[test]
    fn pcap_start_and_stop_enforce_global_completed_capture_budget() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        for set_id in 10..=14u64 {
            std::fs::write(dir.path().join(format!("{set_id:016x}-1-00.pcap")), b"old").unwrap();
        }
        let handle = next_test_handle();

        assert!(start_capture(handle, test_stats(), dir.path().to_path_buf(), 1024, 1) > 0);
        assert!(
            list_captures(dir.path()).unwrap().len() <= 2,
            "start must prune completed captures before creating a new set",
        );

        for set_id in 20..=24u64 {
            std::fs::write(dir.path().join(format!("{set_id:016x}-1-00.pcap")), b"old").unwrap();
        }
        let _ = pcap_stop(handle, false).unwrap();

        assert!(
            list_captures(dir.path()).unwrap().len() <= 3,
            "stop must prune completed captures after finalizing the set",
        );
    }

    #[test]
    fn pcap_start_entry_refuses_double_start_for_same_session() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let handle = next_test_handle();
        let first = start_capture(handle, test_stats(), dir.path().to_path_buf(), 1024, 1);
        assert!(first > 0);
        let second = start_capture(handle, test_stats(), dir.path().to_path_buf(), 1024, 1);
        assert_eq!(second, 0, "second start for same session must return 0");
        let other_handle = next_test_handle();
        assert_eq!(start_capture(other_handle, test_stats(), dir.path().to_path_buf(), 1024, 1), 0);
        let other_dir = TempDir::new().unwrap();
        let next = start_capture(other_handle, test_stats(), other_dir.path().to_path_buf(), 1024, 1);
        assert_eq!(next, first + 1, "rejected double-start must not allocate or spawn a capture");
        let _ = pcap_stop(handle, false).unwrap();
        let _ = pcap_stop(other_handle, false).unwrap();
    }

    #[test]
    fn pcap_list_captures_entry_empty_dir_returns_empty_array() {
        let dir = TempDir::new().unwrap();
        let json = pcap_list_captures(dir.path().to_path_buf(), false).unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&json).expect("must parse");
        assert!(parsed.is_array());
        assert_eq!(parsed.as_array().unwrap().len(), 0);
    }

    #[test]
    fn pcap_list_reports_an_inaccessible_store_separately_from_a_missing_store() {
        let dir = TempDir::new().unwrap();
        let missing = dir.path().join("absent");
        assert_eq!(pcap_list_captures(missing, false).as_deref(), Some("[]"));

        let not_a_dir = dir.path().join("regular_file");
        std::fs::write(&not_a_dir, b"not a directory").unwrap();
        assert_eq!(pcap_list_captures(not_a_dir, false), None);
    }

    #[test]
    fn pcap_list_captures_entry_skips_non_pcap_files() {
        let dir = TempDir::new().unwrap();
        std::fs::write(dir.path().join("foo.txt"), b"hi").unwrap();
        std::fs::write(dir.path().join("real.pcap"), b"\xa1\xb2\xc3\xd4").unwrap();
        let json = pcap_list_captures(dir.path().to_path_buf(), false).unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&json).expect("must parse");
        let arr = parsed.as_array().expect("must be array");
        assert_eq!(arr.len(), 1, "should only list .pcap files");
    }

    #[test]
    fn pcap_redact_entry_invalid_source_returns_zero() {
        let dir = TempDir::new().unwrap();
        let dest = dir.path().join("out.pcap");
        let file = File::create(&dest).expect("create dest");
        // IntoRawFd transfers ownership; the entry function takes
        // responsibility for closing.
        let dest_fd = file.into_raw_fd();
        let dest_owned = adopt_pcap_dest_fd(dest_fd).expect("adopt destination fd");
        let bytes = pcap_redact(dir.path().join("does-not-exist.pcap"), dest_owned);
        assert_eq!(bytes, 0);
        // SAFETY: `dest_fd` is used only as an integer probe after ownership
        // was consumed; F_GETFD does not dereference memory or take ownership.
        assert_eq!(unsafe { libc::fcntl(dest_fd, libc::F_GETFD) }, -1);
        assert_eq!(std::io::Error::last_os_error().raw_os_error(), Some(libc::EBADF));
    }

    #[test]
    fn pcap_redact_entry_negative_fd_returns_zero() {
        assert!(adopt_pcap_dest_fd(-1).is_none());
    }

    #[test]
    fn pcap_redact_entry_distinguishes_an_incomplete_source() {
        let dir = TempDir::new().unwrap();
        let src = dir.path().join("incomplete.pcap");
        std::fs::write(&src, b"\xd4\xc3\xb2\xa1").unwrap();
        let dest = File::create(dir.path().join("draft.pcap")).unwrap();
        assert_eq!(pcap_redact(src, dest.into()), -1);
    }

    #[test]
    fn pcap_redact_entry_roundtrips_an_empty_pcap() {
        // Author a minimal but valid pcap (just the 24-byte global
        // header, no records). rewrite_endpoints should accept it and
        // emit a header-only output pcap of the same shape.
        let dir = TempDir::new().unwrap();
        let src_path = dir.path().join("src.pcap");
        {
            use ripdpi_pcap::{PcapWriter, SNAPLEN_DEFAULT};
            let src_file = File::create(&src_path).expect("create src");
            let mut writer = PcapWriter::new(src_file, SNAPLEN_DEFAULT).expect("pcap header");
            writer.flush().expect("flush header");
        }
        let dest_path = dir.path().join("dest.pcap");
        let dest_file = OpenOptions::new().write(true).create(true).truncate(true).open(&dest_path).expect("dest");
        let dest_fd = dest_file.into_raw_fd();
        let dest_owned = adopt_pcap_dest_fd(dest_fd).expect("adopt destination fd");
        let bytes = pcap_redact(src_path, dest_owned);
        // 24-byte pcap global header must be present.
        assert!(bytes >= 24, "expected >=24 bytes (pcap global header), got {bytes}");
    }

    #[test]
    fn observer_for_session_returns_none_when_no_capture() {
        let handle = next_test_handle();
        assert!(observer_for_session(handle).is_none());
    }

    #[test]
    fn observer_for_session_returns_some_when_capture_active() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let handle = next_test_handle();
        let set_id = start_capture(handle, test_stats(), dir.path().to_path_buf(), 1024, 1);
        assert!(set_id > 0);
        let observer = observer_for_session(handle);
        assert!(observer.is_some(), "expected observer Arc once capture is active");
        // Drop the observer Arc explicitly so the stop path can
        // try_unwrap the set without contention.
        drop(observer);
        let _ = pcap_stop(handle, false).unwrap();
    }

    #[test]
    fn observer_for_session_packets_reach_capture_queue() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let handle = next_test_handle();
        let set_id = start_capture(handle, test_stats(), dir.path().to_path_buf(), 1024 * 1024, 3);
        assert!(set_id > 0);
        // Build a tiny IPv4 packet (header only).
        let mut pkt = vec![0u8; 28];
        pkt[0] = 0x45;
        pkt[2..4].copy_from_slice(&28u16.to_be_bytes());
        pkt[9] = 17;
        let observer = observer_for_session(handle).expect("observer present");
        for _ in 0..3 {
            observer.on_inbound(&pkt);
            observer.on_outbound(&pkt);
        }
        // Give the writer thread time to drain.
        std::thread::sleep(std::time::Duration::from_millis(150));
        drop(observer);
        let json = pcap_stop(handle, false).unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&json).expect("metadata json");
        let arr = parsed["files"].as_array().expect("files array");
        let total_packets: u64 =
            arr.iter().filter_map(|f| f.get("packetCount").and_then(serde_json::Value::as_u64)).sum();
        assert!(total_packets >= 1, "expected >=1 packet captured, got {total_packets}: {json}");
    }

    #[test]
    fn retiring_capture_stops_writer_and_clears_stats_observer() {
        let _serial = serial_pcap_test();
        let dir = TempDir::new().unwrap();
        let handle = next_test_handle();
        let stats = test_stats();
        let live_before = crate::pcap::LIVE_WRITER_THREADS.load(TestOrdering::Relaxed);
        let set_id = start_capture(handle, stats.clone(), dir.path().to_path_buf(), 1024, 1);
        assert!(set_id > 0);
        wait_for_live_writer_count(live_before + 1);
        assert!(stats.packet_observer_present.load(TestOrdering::Relaxed));

        pcap_retire(handle);

        wait_for_live_writer_count(live_before);
        assert!(!stats.packet_observer_present.load(TestOrdering::Relaxed));
        assert!(observer_for_session(handle).is_none());
    }
}
