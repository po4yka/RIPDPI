use crate::connectivity::{
    VolumeStatus, append_volume_details, apply_volume_verdict, run_tls_volume_leg, volume_leg_for,
};
use crate::tls::ProbeStreamOptions;
use crate::transport::{TargetAddress, TransportConfig, domain_connect_targets};
use crate::types::{DomainTarget, ProbeDetail};

use super::observation_collection::HttpsObservationCollection;
use super::retry_policy::HttpsRetryDecision;

pub(super) struct VolumeVerdict {
    pub(super) outcome: String,
    pub(super) verified: bool,
}

pub(super) fn apply(
    transport: &TransportConfig,
    target: &DomainTarget,
    options: &ProbeStreamOptions<'_>,
    should_abort: &(dyn Fn() -> Option<&'static str> + Sync),
    observations: &HttpsObservationCollection,
    retry: HttpsRetryDecision,
    details: &mut Vec<ProbeDetail>,
) -> VolumeVerdict {
    let outcome = retry.final_outcome;
    let (tls13_ok, tls12_ok) = (observations.tls13.status == "tls_ok", observations.tls12.status == "tls_ok");
    let Some(volume) = volume_leg_for(&outcome, tls13_ok, tls12_ok, should_abort().is_some(), |profile| {
        let connected = [&observations.tls13, &observations.tls12]
            .into_iter()
            .find_map(|attempt| attempt.connected_addr.filter(|_| attempt.status == "tls_ok"));
        let (targets, port) = match connected {
            Some(addr) => (vec![TargetAddress::Ip(addr.ip())], addr.port()),
            None => (domain_connect_targets(target), observations.https_port),
        };
        run_tls_volume_leg(&targets, port, transport, &target.host, &target.http_path, profile, options, should_abort)
    }) else {
        return VolumeVerdict { outcome, verified: false };
    };
    append_volume_details(details, &volume);
    VolumeVerdict {
        outcome: apply_volume_verdict(&outcome, &volume),
        verified: volume.status == VolumeStatus::Verified,
    }
}
