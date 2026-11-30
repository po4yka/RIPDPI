mod environment;
mod family;
mod opt_in;
mod selective_matrix;
mod telegram;
mod telegram_record;

use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

pub(super) use environment::EnvironmentRunner;
pub(super) use family::{
    CircumventionRunner, DnsRunner, DohJsonSurveyRunner, QuicRunner, ServiceRunner, TcpRunner, ThroughputRunner,
    WebRunner,
};
pub(super) use opt_in::{Http3Runner, IpFamilyRunner, PmtuRunner, QuicVersionMatrixRunner, TlsHopComparisonRunner};
pub(super) use selective_matrix::SelectiveMatrixRunner;
pub(super) use telegram::TelegramRunner;

fn interrupted(cancel: &AtomicBool) -> bool {
    cancel.load(Ordering::Acquire)
        || crate::util::active_scan_io_deadline().is_some_and(|deadline| Instant::now() >= deadline)
}
