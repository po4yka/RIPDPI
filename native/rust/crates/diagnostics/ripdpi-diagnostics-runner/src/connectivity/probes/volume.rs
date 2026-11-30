use ripdpi_diagnostics_fat_header::fat_header::{VolumeLegObservation, VolumeStatus, run_volume_leg};

use crate::connectivity::adapters::tls::{ApplicationProtocolPolicy, ProbeStreamOptions, TlsClientProfile};
use crate::connectivity::adapters::transport::{TargetAddress, TransportConfig};
use crate::types::ProbeDetail;
use ripdpi_diagnostics_tls::tls::open_probe_stream_targets_with_options_and_abort;

pub fn volume_leg_applies(outcome: &str) -> bool {
    matches!(outcome, "tls_ok" | "tls_version_split")
}

pub fn volume_leg_for(
    outcome: &str,
    tls13_ok: bool,
    tls12_ok: bool,
    aborted: bool,
    run: impl FnOnce(TlsClientProfile) -> VolumeLegObservation,
) -> Option<VolumeLegObservation> {
    if !volume_leg_applies(outcome) {
        return None;
    }
    if aborted {
        return Some(VolumeLegObservation::not_run("scan_cancelled"));
    }
    Some(run(match (tls13_ok, tls12_ok) {
        (true, false) => TlsClientProfile::Tls13Only,
        (false, true) => TlsClientProfile::Tls12Only,
        _ => TlsClientProfile::Auto,
    }))
}

pub fn run_tls_volume_leg(
    targets: &[TargetAddress],
    port: u16,
    transport: &TransportConfig,
    host: &str,
    path: &str,
    profile: TlsClientProfile,
    options: &ProbeStreamOptions<'_>,
    should_abort: &(dyn Fn() -> Option<&'static str> + Sync),
) -> VolumeLegObservation {
    let options = ProbeStreamOptions {
        profile,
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

#[cfg(test)]
mod tests {
    use super::*;

    fn verified(profile: TlsClientProfile) -> VolumeLegObservation {
        VolumeLegObservation {
            status: VolumeStatus::Verified,
            error: Some(format!("{profile:?}")),
            ..VolumeLegObservation::not_run("fixture")
        }
    }

    #[test]
    fn the_leg_reuses_the_handshake_that_succeeded() {
        for (tls13, tls12, profile) in [
            (true, true, TlsClientProfile::Auto),
            (true, false, TlsClientProfile::Tls13Only),
            (false, true, TlsClientProfile::Tls12Only),
        ] {
            let leg = volume_leg_for("tls_version_split", tls13, tls12, false, verified).unwrap();
            assert_eq!(leg.error.as_deref(), Some(format!("{profile:?}").as_str()));
            assert_eq!(apply_volume_verdict("tls_version_split", &leg), "tls_version_split");
        }
        assert!(volume_leg_for("tls_handshake_failed", false, false, false, verified).is_none());
    }

    #[test]
    fn cancellation_before_the_leg_weakens_tls_ok_like_cancellation_inside_it() {
        let before = volume_leg_for("tls_ok", true, true, true, |_| unreachable!("the leg must not run")).unwrap();
        let inside = VolumeLegObservation::not_run("scan_cancelled");
        assert_eq!(before.status, VolumeStatus::NotRun);
        assert_eq!(apply_volume_verdict("tls_ok", &before), "tls_handshake_only");
        assert_eq!(apply_volume_verdict("tls_ok", &before), apply_volume_verdict("tls_ok", &inside));
    }
}
