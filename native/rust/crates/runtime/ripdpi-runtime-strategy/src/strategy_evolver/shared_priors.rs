//! Strategy-facing shared-priors helpers.

pub use ripdpi_shared_priors::{
    ACTIVE_BROAD_BETA_PSEUDO_FAILURES, AppliedPriors, ApplyError, ManifestError, ProtocolThreatPriors,
    SHARED_PRIORS_PUB_KEY, SharedPriorsError, SharedPriorsManifest, apply_global_shared_priors,
    apply_global_shared_priors_with_embedded_key, apply_priors, apply_priors_with_embedded_key,
    global_protocol_threat_priors_len, global_shared_priors_len, is_production_key_set, latest_protocol_threat_priors,
    latest_shared_priors, with_shared_priors,
};

#[cfg(test)]
mod tests {
    use ripdpi_config::OffsetBase;
    use ripdpi_desync::{AdaptiveOobBytePlacement, AdaptiveTimingJitterProfile};

    use crate::strategy_evolver::StrategyCombo;
    use crate::strategy_evolver::types::fnv1a_64;

    #[test]
    fn canonical_combo_hash_is_stable_for_default_combo() {
        let combo = StrategyCombo {
            split_offset_base: None,
            tls_record_offset_base: None,
            tlsrandrec_profile: None,
            udp_burst_profile: None,
            quic_fake_profile: None,
            fake_ttl: None,
            entropy_mode: None,
            timing_jitter_profile: None,
            oob_byte_placement: None,
        };
        let expected = fnv1a_64(&[0, 0xFF, 1, 0xFF, 2, 0xFF, 3, 0xFF, 4, 0xFF, 5, 0xFF, 6, 0xFF]);
        assert_eq!(combo.canonical_hash(), expected);
    }

    #[test]
    fn canonical_combo_hash_differs_for_different_combos() {
        let combo_a = StrategyCombo {
            split_offset_base: Some(OffsetBase::AutoHost),
            tls_record_offset_base: None,
            tlsrandrec_profile: None,
            udp_burst_profile: None,
            quic_fake_profile: None,
            fake_ttl: Some(8),
            entropy_mode: None,
            timing_jitter_profile: None,
            oob_byte_placement: None,
        };
        let combo_b = StrategyCombo {
            split_offset_base: Some(OffsetBase::MidSld),
            tls_record_offset_base: None,
            tlsrandrec_profile: None,
            udp_burst_profile: None,
            quic_fake_profile: None,
            fake_ttl: Some(8),
            entropy_mode: None,
            timing_jitter_profile: None,
            oob_byte_placement: None,
        };
        assert_ne!(combo_a.canonical_hash(), combo_b.canonical_hash());
    }

    #[test]
    fn canonical_combo_hash_separates_timing_and_oob_dimensions() {
        let timing = StrategyCombo {
            timing_jitter_profile: Some(AdaptiveTimingJitterProfile::Balanced),
            ..StrategyCombo::default_combo()
        };
        let oob = StrategyCombo {
            oob_byte_placement: Some(AdaptiveOobBytePlacement::PostSni),
            ..StrategyCombo::default_combo()
        };

        assert_ne!(timing.canonical_hash(), StrategyCombo::default_combo().canonical_hash());
        assert_ne!(oob.canonical_hash(), StrategyCombo::default_combo().canonical_hash());
        assert_ne!(timing.canonical_hash(), oob.canonical_hash());
    }

    #[test]
    fn canonical_combo_hash_is_stable_for_max_ttl_timing_and_oob() {
        let bare = StrategyCombo {
            split_offset_base: None,
            tls_record_offset_base: None,
            tlsrandrec_profile: None,
            udp_burst_profile: None,
            quic_fake_profile: None,
            fake_ttl: None,
            entropy_mode: None,
            timing_jitter_profile: None,
            oob_byte_placement: None,
        };
        let max_ttl = StrategyCombo { fake_ttl: Some(255), ..bare.clone() };
        let timing =
            StrategyCombo { timing_jitter_profile: Some(AdaptiveTimingJitterProfile::Balanced), ..bare.clone() };
        let oob = StrategyCombo { oob_byte_placement: Some(AdaptiveOobBytePlacement::PostSni), ..bare.clone() };
        let head = [0, 0xFF, 1, 0xFF, 2, 0xFF, 3, 0xFF, 4, 0xFF, 5, 0xFF];
        assert_eq!(max_ttl.canonical_hash(), fnv1a_64(&[&head[..], &[5, 0x00, 6, 0xFF]].concat()));
        assert_eq!(timing.canonical_hash(), fnv1a_64(&[&head[..], &[6, 0xFF, 7, 1, 8, 0xFF]].concat()));
        assert_eq!(oob.canonical_hash(), fnv1a_64(&[&head[..], &[6, 0xFF, 7, 0xFF, 8, 1]].concat()));
    }

    #[test]
    fn canonical_combo_hash_separates_absent_fake_ttl_from_max_ttl() {
        // L6 regression: fake_ttl is a raw byte, so Some(255) used to encode
        // as the 0xFF "absent dimension" marker and collide with None.
        let absent = StrategyCombo { fake_ttl: None, ..StrategyCombo::default_combo() };
        let max_ttl = StrategyCombo { fake_ttl: Some(255), ..StrategyCombo::default_combo() };
        let ttl_254 = StrategyCombo { fake_ttl: Some(254), ..StrategyCombo::default_combo() };
        assert_ne!(absent.canonical_hash(), max_ttl.canonical_hash());
        assert_ne!(absent.canonical_hash(), ttl_254.canonical_hash());
        assert_ne!(max_ttl.canonical_hash(), ttl_254.canonical_hash());
    }
}
