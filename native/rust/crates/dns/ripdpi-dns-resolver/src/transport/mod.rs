mod client;
mod edns;
mod framing;
mod normalize;
mod util;
mod wire;

pub(crate) use client::{
    build_client_config, build_doh_client, build_doh_fallback_client, build_manual_doh_tls_config,
    build_unix_doh_tls_config, doh_request_target, tls_version_refused,
};
pub(crate) use edns::{prepare_query, restore_response, unsigned_message};
pub(crate) use framing::{
    STREAM_CLOSED_BEFORE_FRAME, dns_length_codec, read_length_prefixed_frame_async, write_length_prefixed_frame_async,
};
pub(crate) use normalize::normalize_endpoint;
pub(crate) use util::{format_error_chain, unix_time_secs};
pub use wire::{
    IpAnswerFamily, IpAnswerRecord, ensure_response_matches_query, extract_ip_answer_records, extract_ip_answers,
    extract_ip_answers_for_query, validate_dns_response_for_query,
};
pub(crate) use wire::{build_dns_query, ensure_doq_response_matches_query, ordered_ip_answers};

use std::time::Duration;

pub(crate) const DNS_MESSAGE_MEDIA_TYPE: &str = "application/dns-message";
pub(crate) const DEFAULT_TIMEOUT: Duration = Duration::from_secs(4);
pub(crate) const DOH_H2_KEEP_ALIVE_INTERVAL: Duration = Duration::from_secs(20);
pub(crate) const DOH_H2_KEEP_ALIVE_TIMEOUT: Duration = DEFAULT_TIMEOUT;
