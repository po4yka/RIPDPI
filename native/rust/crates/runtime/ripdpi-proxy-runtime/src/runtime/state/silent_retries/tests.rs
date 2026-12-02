use super::*;

fn target(name: &str, port: u16) -> Target {
    Target::new(([192, 0, 2, 1], port).into(), Some(name))
}

#[test]
fn requires_a_recent_reply_from_a_different_host_and_two_finished_series() {
    let start = Instant::now();
    let mut history = RetryHistory::default();
    let target_a = target("A.example.", 443);
    let other_port = target("a.EXAMPLE", 80);
    let target_b = target("b.example", 443);

    history.reply(&other_port, start);
    history.timeout(&target_a, start);
    history.timeout(&target_a, start);
    assert!(!history.paused(&target_a, start));

    history.reply(&target_b, start);
    let stale = start + Duration::from_secs(60);
    history.timeout(&target_a, stale);
    assert!(!history.paused(&target_a, stale));

    history.reply(&target_b, stale);
    history.reply(&target_a, stale);
    history.timeout(&target_a, stale);
    assert!(!history.paused(&target_a, stale));
    history.timeout(&target_a, stale);
    assert!(history.paused(&target_a, stale));
    assert!(!history.paused(&other_port, stale));
    assert!(!history.paused(&target_b, stale));

    history.timeout(&target_a, stale + Duration::from_secs(299));
    assert!(history.paused(&target_a, stale + Duration::from_secs(299)));
    assert!(!history.paused(&target_a, stale + Duration::from_secs(300)));
    history.reply(&target_b, stale + PAUSE);
    history.timeout(&target_a, stale + PAUSE);
    assert!(!history.paused(&target_a, stale + PAUSE));
}

#[test]
fn a_live_connection_refreshes_network_health_and_a_reply_clears_a_pause() {
    let start = Instant::now();
    let later = start + Duration::from_secs(90);
    let mut history = RetryHistory::default();
    let a = target("silent", 80);
    let b = target("healthy", 80);
    let witness = history.reply(&b, start);
    witness.upgrade().unwrap().touch(later);
    history.timeout(&a, later);
    history.timeout(&a, later);
    assert!(history.paused(&a, later));
    history.reply(&a, later);
    assert!(!history.paused(&a, later));
}

#[test]
fn a_new_network_isolated_from_old_completions_and_manual_rechecks_can_recover() {
    use super::super::{EmbeddedProxyControl, NetworkSnapshot, RuntimeConfig};
    let control = Arc::new(EmbeddedProxyControl::new_with_context(None, None));
    let state = RuntimeState::test_with_control(RuntimeConfig::default(), control.clone());
    let address = ([192, 0, 2, 1], 443).into();
    let begin = |host: &str, manual| state.for_retry_series(address, Some(host), manual);
    let change =
        |name: &str| control.update_network_snapshot(NetworkSnapshot { transport: name.into(), ..Default::default() });
    change("wifi");
    begin("b", false).note_target_reply(&mut Weak::new());
    let old = begin("a", false);
    for _ in 0..2 {
        let series = begin("a", false);
        series.note_upstream_timeout(true);
        series.finish_retry_series();
    }
    assert!(old.automatic_retries_paused());
    let manual = begin("a", true);
    assert!(!manual.automatic_retries_paused());
    manual.note_target_reply(&mut Weak::new());
    assert!(!old.automatic_retries_paused());
    change("cellular");
    let mobile = begin("a", false);
    old.note_upstream_timeout(true);
    old.finish_retry_series();
    old.note_target_reply(&mut Weak::new());
    for _ in 0..2 {
        let series = begin("a", false);
        series.note_upstream_timeout(true);
        series.finish_retry_series();
    }
    assert!(!mobile.automatic_retries_paused());
}

#[test]
fn failures_from_many_targets_use_bounded_memory() {
    let now = Instant::now();
    let mut history = RetryHistory::default();
    for port in 1..=512 {
        let key = target("host", port);
        history.reply(&key, now);
        history.timeout(&key, now);
    }
    assert_eq!(history.targets.len(), MAX_TARGETS);
    assert_eq!(history.replies.len(), MAX_TARGETS);
}
