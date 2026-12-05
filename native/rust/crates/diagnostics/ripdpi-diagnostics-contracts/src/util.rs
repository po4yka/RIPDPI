mod constants;
mod deadline;
mod scheduling;
#[cfg(test)]
mod tests;
mod time;

pub use constants::{
    CONNECT_TIMEOUT, DEFAULT_DNS_SERVER, FAT_HEADER_MAX_ALTERNATES, FAT_HEADER_MAX_REQUESTS, FAT_HEADER_REQUESTS,
    FAT_HEADER_THRESHOLD_BYTES, HTTP_FAKE_PROFILE_CLOUDFLARE_GET, IO_TIMEOUT, MAX_HTTP_BYTES,
    MAX_ROUTE_EXPERIMENT_ATTEMPTS, STRATEGY_PROBE_SUITE_FULL_MATRIX_V1, STRATEGY_PROBE_SUITE_QUICK_V1,
    TELEGRAM_CHUNK_SIZE, TELEGRAM_DOWNLOAD_EXPECTED_BYTES, TELEGRAM_SPEED_SAMPLE_INTERVAL,
    TLS_FAKE_PROFILE_GOOGLE_CHROME, TLS_FAKE_PROFILE_GOOGLE_CHROME_HRR, UDP_FAKE_PROFILE_DNS_QUERY,
};
pub use deadline::{active_scan_io_deadline, bounded_scan_io_timeout, with_scan_io_deadline};
pub use scheduling::{probe_session_seed, ranged_probe_delay, stable_probe_hash};
pub use time::now_ms;
