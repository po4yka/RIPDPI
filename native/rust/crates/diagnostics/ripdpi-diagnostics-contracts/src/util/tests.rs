use std::time::{Duration, Instant};

use super::*;

#[test]
fn scan_io_timeout_is_clamped_to_the_remaining_deadline() {
    let timeout = with_scan_io_deadline(Some(Instant::now() + Duration::from_millis(20)), || {
        bounded_scan_io_timeout(Duration::from_secs(1)).expect("remaining timeout")
    });

    assert!(timeout <= Duration::from_millis(20));
    assert!(!timeout.is_zero());
}

#[test]
fn expired_scan_deadline_rejects_new_io() {
    let result = with_scan_io_deadline(Some(Instant::now() - Duration::from_millis(1)), || {
        bounded_scan_io_timeout(Duration::from_secs(1))
    });

    assert_eq!(result, Err("scan_deadline_exceeded"));
}

#[test]
fn nested_probe_deadline_is_restored_after_unwind() {
    let previous = Instant::now() + Duration::from_millis(500);
    with_scan_io_deadline(Some(previous), || {
        let result = std::panic::catch_unwind(|| {
            with_scan_io_deadline(Some(Instant::now()), || panic!("probe unwind"));
        });
        assert!(result.is_err());
        assert_eq!(active_scan_io_deadline(), Some(previous));
    });
    assert_eq!(active_scan_io_deadline(), None);
}

#[test]
fn stable_probe_hash_is_deterministic() {
    let a = stable_probe_hash(42, "hello");
    let b = stable_probe_hash(42, "hello");
    assert_eq!(a, b);
}

#[test]
fn stable_probe_hash_differs_for_different_inputs() {
    let a = stable_probe_hash(42, "hello");
    let b = stable_probe_hash(42, "world");
    assert_ne!(a, b);
}

#[test]
fn stable_probe_hash_differs_for_different_seeds() {
    let a = stable_probe_hash(1, "hello");
    let b = stable_probe_hash(2, "hello");
    assert_ne!(a, b);
}

#[test]
fn ranged_probe_delay_stays_within_bounds() {
    for seed in 0..100 {
        let result = ranged_probe_delay(seed, "a", "b", 100, 200);
        assert!((100..=200).contains(&result), "got {result}");
    }
}

#[test]
fn ranged_probe_delay_returns_min_when_max_equals_min() {
    assert_eq!(ranged_probe_delay(42, "a", "b", 100, 100), 100);
}

#[test]
fn ranged_probe_delay_returns_min_when_max_less_than_min() {
    assert_eq!(ranged_probe_delay(42, "a", "b", 200, 100), 200);
}

#[test]
fn probe_session_seed_is_deterministic() {
    let a = probe_session_seed(Some("wifi"), "session-1");
    let b = probe_session_seed(Some("wifi"), "session-1");
    assert_eq!(a, b);
}

#[test]
fn probe_session_seed_uses_default_scope_when_none() {
    let with_none = probe_session_seed(None, "session-1");
    let with_default = probe_session_seed(Some("default"), "session-1");
    assert_eq!(with_none, with_default);
}
