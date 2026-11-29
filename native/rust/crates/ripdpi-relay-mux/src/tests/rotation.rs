use tokio::io::{AsyncReadExt, AsyncWriteExt, Join, Repeat, Sink, join, repeat, sink};

use super::*;
use crate::CarrierBudget;

#[derive(Clone, Default)]
struct RotationFactory {
    creations: Arc<AtomicUsize>,
}

struct RotationSession;

impl RelaySession for RotationSession {
    type Stream = Join<Repeat, Sink>;
    type Datagram = ();
    type Error = Infallible;

    async fn open_stream(&self, _target: &str) -> Result<Self::Stream, Self::Error> {
        Ok(join(repeat(b'x'), sink()))
    }

    async fn open_datagram(&self) -> Result<Self::Datagram, Self::Error> {
        Ok(())
    }
}

impl RelaySessionFactory for RotationFactory {
    type Session = RotationSession;
    type Error = Infallible;

    fn capabilities(&self) -> RelayCapabilities {
        RelayCapabilities { tcp: true, udp: false, reusable: true }
    }

    async fn create_session(&self) -> Result<Arc<Self::Session>, Self::Error> {
        self.creations.fetch_add(1, Ordering::SeqCst);
        Ok(Arc::new(RotationSession))
    }

    async fn shutdown(&self) -> Result<(), Self::Error> {
        Ok(())
    }
}

fn mux_with(budget: CarrierBudget) -> (RelayMux<RotationFactory>, Arc<AtomicUsize>) {
    let factory = RotationFactory::default();
    let creations = Arc::clone(&factory.creations);
    (RelayMux::new(factory, RelayPoolConfig { carrier_budget: budget, ..RelayPoolConfig::default() }), creations)
}

/// # Cancel safety:
/// cancel-safe: the test owns and drops every lease.
#[tokio::test(flavor = "current_thread")]
async fn byte_budget_rotates_to_a_fresh_carrier_and_the_old_lease_drains() {
    let (mux, creations) = mux_with(CarrierBudget { max_bytes: Some(10), ..CarrierBudget::default() });
    let mut old = mux.open_stream("a.example:443").await.expect("first lease");
    let second = mux.open_stream("b.example:443").await.expect("under budget the carrier is shared");
    assert_eq!(creations.load(Ordering::SeqCst), 1);

    old.write_all(b"123456").await.expect("write");
    let mut echo = [0_u8; 6];
    old.read_exact(&mut echo).await.expect("read");
    let fresh = mux.open_stream("c.example:443").await.expect("lease after budget");

    assert_eq!(creations.load(Ordering::SeqCst), 2, "12 bytes exceed the 10 byte budget");
    assert_eq!(mux.health().rotations, 1);
    old.write_all(b"still usable").await.expect("an existing lease drains on the retired carrier");
    drop((old, second, fresh));
    let health = mux.health();
    assert_eq!((health.busy_streams, health.idle_streams), (0, 1), "only the fresh carrier stays cached");
}

/// # Cancel safety:
/// cancel-safe: the test owns and drops every lease.
#[tokio::test(flavor = "current_thread")]
async fn lease_budget_caps_leases_per_carrier() {
    let (mux, creations) = mux_with(CarrierBudget { max_leases: Some(2), ..CarrierBudget::default() });
    let _leases = [
        mux.open_stream("1.example:443").await.expect("lease 1"),
        mux.open_stream("2.example:443").await.expect("lease 2"),
    ];
    assert_eq!(creations.load(Ordering::SeqCst), 1);
    let _third = mux.open_stream("3.example:443").await.expect("lease 3");
    assert_eq!(creations.load(Ordering::SeqCst), 2, "the third lease needs a fresh carrier");
    assert_eq!(mux.health().rotations, 1);
}

/// # Cancel safety:
/// cancel-safe: the test owns and drops every lease.
#[tokio::test(flavor = "current_thread")]
async fn age_budget_retires_an_old_carrier_even_with_an_active_lease() {
    let (mux, creations) =
        mux_with(CarrierBudget { max_age: Some(Duration::from_millis(40)), ..CarrierBudget::default() });
    let _old = mux.open_stream("a.example:443").await.expect("first lease");
    sleep(Duration::from_millis(80)).await;
    let _fresh = mux.open_stream("b.example:443").await.expect("lease after age budget");
    assert_eq!(creations.load(Ordering::SeqCst), 2);
}

/// # Cancel safety:
/// cancel-safe: the test owns and drops every lease.
#[tokio::test(flavor = "current_thread")]
async fn no_budget_never_rotates() {
    let (mux, creations) = mux_with(CarrierBudget::default());
    let mut first = mux.open_stream("a.example:443").await.expect("first lease");
    first.write_all(&[0_u8; 4096]).await.expect("write");
    let _second = mux.open_stream("b.example:443").await.expect("second lease");
    assert_eq!(creations.load(Ordering::SeqCst), 1);
    assert_eq!(mux.health().rotations, 0);
}

/// # Cancel safety:
/// cancel-safe: the test owns and drops every lease.
#[tokio::test(flavor = "current_thread")]
async fn retire_carrier_sends_new_leases_to_a_fresh_carrier_and_drains_old_ones() {
    let (mux, creations) = mux_with(CarrierBudget::default());
    assert!(!mux.retire_carrier(), "nothing cached yet");
    let mut old = mux.open_stream("a.example:443").await.expect("first lease");

    assert!(mux.retire_carrier());
    let fresh = mux.open_stream("b.example:443").await.expect("lease after retirement");

    assert_eq!(creations.load(Ordering::SeqCst), 2);
    assert_eq!(mux.health().rotations, 1);
    old.write_all(b"drain").await.expect("the retired carrier still serves its lease");
    drop((old, fresh));
    let health = mux.health();
    assert_eq!((health.busy_streams, health.idle_streams), (0, 1));
}
