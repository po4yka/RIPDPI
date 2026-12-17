mod fake;
mod flags;
mod fragments;
mod host_fake;
mod invariant;
mod seq_overlap;
mod tls_prelude;
mod typed;

pub use fake::{TcpFakeOrdering, TcpFakePayload};
pub use flags::TcpFlagOverrides;
pub use fragments::{TcpIpFragPayload, TcpIpv6ExtensionPayload};
pub use host_fake::TcpHostFakePayload;
pub use invariant::{TcpPayloadField, TcpStepPayloadInvariantError};
pub use seq_overlap::TcpSeqOverlapPayload;
pub use tls_prelude::TcpTlsRandRecPayload;
use typed::TcpStepPayloadStorage;
pub use typed::{TcpStepCommon, TcpStepPayload, TcpTypedChainStep};

use crate::{ActivationFilter, OffsetExpr, TcpChainStepKind};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TcpChainStep {
    common: TcpStepCommon,
    payload: TcpStepPayloadStorage,
}

impl TcpChainStep {
    pub const fn new(kind: TcpChainStepKind, offset: OffsetExpr) -> Self {
        Self { common: TcpStepCommon::new(offset), payload: TcpStepPayloadStorage::default_for_kind(kind) }
    }

    pub const fn kind(&self) -> TcpChainStepKind {
        self.payload.kind()
    }

    pub const fn offset(&self) -> OffsetExpr {
        self.common.offset
    }

    pub fn with_offset(mut self, offset: OffsetExpr) -> Self {
        self.common.offset = offset;
        self
    }

    pub const fn activation_filter(&self) -> Option<ActivationFilter> {
        self.common.activation_filter
    }

    pub fn with_activation_filter(mut self, activation_filter: Option<ActivationFilter>) -> Self {
        self.common.activation_filter = activation_filter;
        self
    }

    pub fn with_midhost_offset(mut self, midhost_offset: Option<OffsetExpr>) -> Self {
        self.payload.set_midhost_offset(midhost_offset);
        self
    }

    pub fn with_fake_host_template(mut self, fake_host_template: Option<String>) -> Self {
        self.payload.set_fake_host_template(fake_host_template);
        self
    }

    pub fn with_random_fake_host(mut self, random_fake_host: bool) -> Self {
        self.payload.set_random_fake_host(random_fake_host);
        self
    }

    pub const fn inter_segment_delay_ms(&self) -> u32 {
        self.common.inter_segment_delay_ms
    }

    pub fn with_inter_segment_delay_ms(mut self, delay_ms: u32) -> Self {
        self.common.inter_segment_delay_ms = delay_ms;
        self
    }

    pub fn inherits_multidisorder_settings(&self, first: &Self) -> bool {
        let flags = self.original_flag_overrides();
        let first_flags = first.original_flag_overrides();
        let set = flags.set.unwrap_or_default();
        let unset = flags.unset.unwrap_or_default();
        (set == 0 || set == first_flags.set.unwrap_or_default())
            && (unset == 0 || unset == first_flags.unset.unwrap_or_default())
            && (self.inter_segment_delay_ms() == 0 || self.inter_segment_delay_ms() == first.inter_segment_delay_ms())
    }

    pub fn with_fake_payload(mut self, payload: TcpFakePayload) -> Self {
        self.apply_fake_payload(payload);
        self
    }

    pub(crate) fn apply_fake_payload(&mut self, payload: TcpFakePayload) {
        self.payload.set_fake_ordering(payload.ordering);
        self.payload.set_fake_flag_overrides(payload.fake_flags);
        self.payload.set_original_flag_overrides(payload.original_flags);
    }

    pub fn fake_payload(&self) -> Option<TcpFakePayload> {
        self.payload.fake_payload()
    }

    pub const fn fake_ordering(&self) -> TcpFakeOrdering {
        self.payload.fake_ordering()
    }

    pub const fn fake_flag_overrides(&self) -> TcpFlagOverrides {
        self.payload.fake_flag_overrides()
    }

    pub const fn original_flag_overrides(&self) -> TcpFlagOverrides {
        self.payload.original_flag_overrides()
    }

    pub fn with_seq_overlap_payload(mut self, payload: TcpSeqOverlapPayload) -> Self {
        self.payload.set_seq_overlap_payload(payload);
        self
    }

    pub(crate) const fn seq_overlap_storage_active(&self) -> bool {
        self.payload.seq_overlap_storage_active()
    }

    pub(crate) fn hostfake_storage_active(&self) -> bool {
        self.payload.hostfake_storage_active()
    }

    pub fn with_tls_randrec_payload(mut self, payload: TcpTlsRandRecPayload) -> Self {
        self.payload.set_tls_randrec_payload(payload);
        self
    }

    pub fn with_ip_frag_payload(mut self, payload: TcpIpFragPayload) -> Self {
        self.payload.set_ip_frag_payload(payload);
        self
    }

    pub(crate) const fn ipv6_extension_payload(&self) -> TcpIpv6ExtensionPayload {
        self.payload.ipv6_extension_payload()
    }

    pub(crate) const fn fragment_storage_active(&self) -> bool {
        self.payload.fragment_storage_active()
    }

    pub fn validate_payload_family(&self) -> Result<(), TcpStepPayloadInvariantError> {
        let kind = self.kind();
        if self.fake_ordering() != TcpFakeOrdering::before_each_duplicate() {
            TcpPayloadField::FakeOrdering.check_for(kind)?;
        }
        if self.fake_flag_overrides() != TcpFlagOverrides::disabled() {
            TcpPayloadField::FakeTcpFlags.check_for(kind)?;
        }
        if self.original_flag_overrides() != TcpFlagOverrides::disabled() {
            TcpPayloadField::OriginalTcpFlags.check_for(kind)?;
        }
        if self.seq_overlap_storage_active() {
            TcpPayloadField::SeqOverlap.check_for(kind)?;
        }
        if self.hostfake_storage_active() {
            TcpPayloadField::HostFake.check_for(kind)?;
        }
        if self.fragment_storage_active() {
            TcpPayloadField::Fragmentation.check_for(kind)?;
        }
        if self.ipv6_extension_payload() != TcpIpv6ExtensionPayload::default() {
            TcpPayloadField::Ipv6Fragmentation.check_for(kind)?;
        }
        Ok(())
    }

    pub fn from_typed_step(step: TcpTypedChainStep<'_>) -> Self {
        Self { common: step.common(), payload: TcpStepPayloadStorage::from_typed_step(step) }
    }

    pub fn typed_step(&self) -> TcpTypedChainStep<'_> {
        self.payload.typed_step(self.common)
    }

    pub fn try_typed_step(&self) -> Result<TcpTypedChainStep<'_>, TcpStepPayloadInvariantError> {
        self.validate_payload_family()?;
        Ok(self.typed_step())
    }

    pub fn typed_payload(&self) -> TcpStepPayload<'_> {
        self.payload.typed_payload()
    }

    pub const fn common(&self) -> TcpStepCommon {
        self.common
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    use crate::{FakeOrder, FakeSeqMode, OffsetBase, OffsetExpr, SeqOverlapFakeMode, TcpChainStep, TcpChainStepKind};

    #[test]
    fn seq_overlap_payload_round_trips_through_compatible_fields() {
        let payload = TcpSeqOverlapPayload {
            overlap_size: 16,
            fake_mode: SeqOverlapFakeMode::Rand,
            fake_flags: TcpFlagOverrides { set: Some(0x18), unset: Some(0x02) },
        };
        let step = TcpChainStep::new(TcpChainStepKind::SeqOverlap, OffsetExpr::marker(OffsetBase::Host, 2))
            .with_seq_overlap_payload(payload);

        assert_eq!(step.typed_payload(), TcpStepPayload::SeqOverlap(payload));
        assert_eq!(step.fake_flag_overrides(), TcpFlagOverrides { set: Some(0x18), unset: Some(0x02) });
    }

    #[test]
    fn payload_accessors_are_variant_specific() {
        let step = TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::absolute(3));

        assert_eq!(step.typed_payload(), TcpStepPayload::Plain);
    }

    #[test]
    fn host_fake_payload_borrows_compatible_fields() {
        let step = TcpChainStep::new(TcpChainStepKind::HostFake, OffsetExpr::marker(OffsetBase::Host, 1))
            .with_midhost_offset(Some(OffsetExpr::marker(OffsetBase::HostMid, 0)))
            .with_fake_host_template(Some("cdn.example".to_string()))
            .with_random_fake_host(true)
            .with_fake_payload(TcpFakePayload {
                ordering: TcpFakeOrdering { order: FakeOrder::AllFakesFirst, seq_mode: FakeSeqMode::Sequential },
                fake_flags: TcpFlagOverrides::disabled(),
                original_flags: TcpFlagOverrides::disabled(),
            });

        let TcpStepPayload::HostFake(payload) = step.typed_payload() else {
            panic!("hostfake payload");
        };

        assert_eq!(payload.midhost_offset, Some(OffsetExpr::marker(OffsetBase::HostMid, 0)));
        assert_eq!(payload.fake_host_template, Some("cdn.example"));
        assert!(payload.random_fake_host);
        assert_eq!(
            payload.ordering,
            TcpFakeOrdering { order: FakeOrder::AllFakesFirst, seq_mode: FakeSeqMode::Sequential }
        );
    }

    #[test]
    fn ip_frag_payload_groups_fragment_and_ipv6_fields() {
        let payload = TcpIpFragPayload {
            fragment_count: 2,
            min_fragment_size: 8,
            max_fragment_size: 32,
            disorder: true,
            ipv6_extensions: TcpIpv6ExtensionPayload {
                hop_by_hop: true,
                dest_opt: true,
                dest_opt2: false,
                routing: true,
                second_frag_next_override: Some(6),
            },
        };
        let step = TcpChainStep::new(TcpChainStepKind::IpFrag2, OffsetExpr::absolute(5)).with_ip_frag_payload(payload);

        assert_eq!(step.typed_payload(), TcpStepPayload::IpFrag(payload));
        assert_eq!(step.ipv6_extension_payload(), payload.ipv6_extensions);
    }

    #[test]
    fn typed_payload_separates_step_families() {
        let seq = TcpChainStep::new(TcpChainStepKind::SeqOverlap, OffsetExpr::absolute(3));
        assert!(matches!(seq.typed_payload(), TcpStepPayload::SeqOverlap(_)));

        let split = TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::absolute(3));
        assert_eq!(split.typed_payload(), TcpStepPayload::Plain);
    }

    #[test]
    fn typed_step_projects_plain_step() {
        let step = TcpChainStep::new(TcpChainStepKind::Split, OffsetExpr::absolute(3));

        assert!(matches!(step.try_typed_step(), Ok(TcpTypedChainStep::Plain { .. })));
    }

    #[test]
    fn typed_step_ignores_hostfake_payload_on_fake_step() {
        let step = TcpChainStep::new(TcpChainStepKind::Fake, OffsetExpr::absolute(3))
            .with_fake_host_template(Some("example.invalid".to_string()));

        assert!(matches!(step.typed_payload(), TcpStepPayload::Fake(_)));
        assert!(matches!(step.try_typed_step(), Ok(TcpTypedChainStep::Fake { .. })));
    }

    #[test]
    fn typed_step_projects_ipfrag_without_other_payload_families() {
        let payload = TcpIpFragPayload {
            fragment_count: 2,
            min_fragment_size: 8,
            max_fragment_size: 32,
            disorder: true,
            ipv6_extensions: TcpIpv6ExtensionPayload { hop_by_hop: true, ..Default::default() },
        };
        let step = TcpChainStep::new(TcpChainStepKind::IpFrag2, OffsetExpr::absolute(3)).with_ip_frag_payload(payload);

        let typed = step.try_typed_step().expect("typed ipfrag");

        assert!(matches!(typed, TcpTypedChainStep::IpFrag { payload: typed_payload, .. } if typed_payload == payload));
    }

    #[test]
    fn typed_step_constructor_owns_hostfake_template() {
        let common = TcpStepCommon::new(OffsetExpr::marker(OffsetBase::Host, 1));
        let template = String::from("cdn.example");
        let step = TcpChainStep::from_typed_step(TcpTypedChainStep::HostFake {
            common,
            payload: TcpHostFakePayload {
                midhost_offset: Some(OffsetExpr::marker(OffsetBase::HostMid, 0)),
                fake_host_template: Some(template.as_str()),
                random_fake_host: false,
                ordering: TcpFakeOrdering::before_each_duplicate(),
                fake_flags: TcpFlagOverrides::disabled(),
                original_flags: TcpFlagOverrides::disabled(),
            },
        });
        drop(template);

        assert!(matches!(
            step.typed_payload(),
            TcpStepPayload::HostFake(payload) if payload.fake_host_template == Some("cdn.example")
        ));
    }
}
