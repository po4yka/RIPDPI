use std::time::Duration;

pub use crate::types::defaults::{STRATEGY_PROBE_SUITE_FULL_MATRIX_V1, STRATEGY_PROBE_SUITE_QUICK_V1};

pub const DEFAULT_DNS_SERVER: &str = "94.140.14.14:53";
pub const CONNECT_TIMEOUT: Duration = Duration::from_millis(2500);
pub const IO_TIMEOUT: Duration = Duration::from_millis(1200);
pub const MAX_ROUTE_EXPERIMENT_ATTEMPTS: usize = 8;
pub const MAX_HTTP_BYTES: usize = 64 * 1024;
pub const FAT_HEADER_MAX_ALTERNATES: usize = 4;
pub const FAT_HEADER_MAX_REQUESTS: usize = 64;
pub const FAT_HEADER_REQUESTS: usize = 16;
pub const FAT_HEADER_THRESHOLD_BYTES: usize = 16 * 1024;
pub const HTTP_FAKE_PROFILE_CLOUDFLARE_GET: &str = "cloudflare_get";
pub const TLS_FAKE_PROFILE_GOOGLE_CHROME: &str = "google_chrome";
pub const TLS_FAKE_PROFILE_GOOGLE_CHROME_HRR: &str = "google_chrome_hrr";
pub const UDP_FAKE_PROFILE_DNS_QUERY: &str = "dns_query";
pub const TELEGRAM_DOWNLOAD_EXPECTED_BYTES: usize = 32_482_836;
pub const TELEGRAM_CHUNK_SIZE: usize = 16 * 1024;
pub const TELEGRAM_SPEED_SAMPLE_INTERVAL: Duration = Duration::from_millis(500);
