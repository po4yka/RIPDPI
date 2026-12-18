use std::time::{Duration, Instant};

use ripdpi_packets::QuicClientHelloTracker;

const FLIGHT: &[u8] = include_bytes!("fixtures/quic-initial/coalesced-v1.bin");

#[test]
fn concurrent_trackers_share_and_release_the_process_budget() {
    let now = Instant::now();
    let (head, tail) = FLIGHT.split_at(600);
    let mut trackers = std::thread::scope(|scope| {
        let jobs: Vec<_> = (0..4)
            .map(|_| {
                scope.spawn(|| {
                    let mut tracker = QuicClientHelloTracker::default();
                    for flow in 0..32 {
                        assert!(tracker.observe(flow, head, now).is_none());
                    }
                    tracker
                })
            })
            .collect();
        jobs.into_iter().map(|job| job.join().unwrap()).collect::<Vec<_>>()
    });
    let mut extra = QuicClientHelloTracker::default();
    assert!(extra.observe(0, head, now).is_none());
    assert!(extra.observe(0, tail, now).is_none());
    assert_eq!(extra.observe(1, FLIGHT, now).unwrap().host(), b"example.com");

    assert!(trackers[0].observe(0, tail, now).is_some());
    assert!(extra.observe(0, head, now).is_none());
    assert!(extra.observe(0, tail, now).is_some());
    assert!(trackers[0].observe(0, head, now).is_none());

    trackers[1].expire(now + Duration::from_secs(5));
    for flow in 0..32 {
        assert!(extra.observe(flow, head, now).is_none());
    }
    let mut after_drop = QuicClientHelloTracker::default();
    assert!(after_drop.observe(0, head, now).is_none());
    assert!(after_drop.observe(0, tail, now).is_none());
    drop(trackers.pop());
    for flow in 0..32 {
        assert!(after_drop.observe(flow, head, now).is_none());
    }
    for flow in 0..32 {
        assert!(extra.observe(flow, tail, now).is_some());
        assert!(after_drop.observe(flow, tail, now).is_some());
    }
}
