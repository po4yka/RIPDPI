use ripdpi_diagnostics_fat_header::fat_header::{VolumeLegObservation, VolumeStatus, run_volume_leg};

use crate::connectivity::adapters::tls::{ApplicationProtocolPolicy, ProbeStreamOptions, TlsClientProfile};
use crate::connectivity::adapters::transport::{TargetAddress, TransportConfig};
use crate::types::ProbeDetail;
use ripdpi_diagnostics_tls::tls::open_probe_stream_targets_with_options_and_abort;

pub fn volume_leg_applies(outcome: &str) -> bool {
    matches!(outcome, "tls_ok" | "tls_version_split")
}

pub fn run_tls_volume_leg(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    host: &str,
    path: &str,
    options: &ProbeStreamOptions<'_>,
    should_abort: &(dyn Fn() -> Option<&'static str> + Sync),
) -> VolumeLegObservation {
    let options = ProbeStreamOptions {
        profile: TlsClientProfile::Auto,
        application_protocol: ApplicationProtocolPolicy::Http11Only,
        certificate_policy: options.certificate_policy,
        key_log: options.key_log,
    };
    let mut open = || {
        open_probe_stream_targets_with_options_and_abort(targets, port, transport, Some(host), &options, should_abort)
            .map(|result| result.stream)
            .map_err(|error| error.message)
    };
    run_volume_leg(&mut open, host, path, &|| should_abort().is_some())
}

pub fn apply_volume_verdict(outcome: &str, volume: &VolumeLegObservation) -> String {
    match volume.status {
        VolumeStatus::Stalled => "tls_post_handshake_stall",
        VolumeStatus::Verified => outcome,
        _ if outcome == "tls_ok" => "tls_handshake_only",
        _ => outcome,
    }
    .to_string()
}

pub fn append_volume_details(details: &mut Vec<ProbeDetail>, volume: &VolumeLegObservation) {
    let mut push = |key: &str, value: String| details.push(ProbeDetail { key: key.to_string(), value });
    push("volumeStatus", volume.status.as_str().to_string());
    push("volumeUploadBytes", volume.upload_bytes.to_string());
    push("volumeDownloadBytes", volume.download_bytes.to_string());
    push("ordinaryExchange", volume.ordinary_exchange_label().to_string());
    if let (Some(direction), Some(mode)) = (volume.stall_direction, volume.stall_end_mode) {
        push("stallDirection", direction.as_str().to_string());
        push("stallEndMode", mode.as_str().to_string());
        push("stallBytes", volume.stall_bytes.to_string());
    }
}
