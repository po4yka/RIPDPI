use std::collections::BTreeSet;
use std::net::IpAddr;

pub(crate) fn ip_set(values: &[String]) -> BTreeSet<String> {
    values.iter().cloned().collect()
}

fn ipv4_prefix_24(value: &str) -> Option<[u8; 3]> {
    match value.parse::<IpAddr>().ok()? {
        IpAddr::V4(addr) => {
            let octets = addr.octets();
            Some([octets[0], octets[1], octets[2]])
        }
        IpAddr::V6(_) => None,
    }
}

fn ipv6_prefix_48(value: &str) -> Option<[u16; 3]> {
    match value.parse::<IpAddr>().ok()? {
        IpAddr::V4(_) => None,
        IpAddr::V6(addr) => {
            let segments = addr.segments();
            Some([segments[0], segments[1], segments[2]])
        }
    }
}

fn looks_like_sinkhole(value: &str) -> bool {
    match value.parse::<IpAddr>() {
        Ok(IpAddr::V4(addr)) => {
            addr.is_unspecified()
                || addr.is_loopback()
                || addr.is_link_local()
                || addr.is_broadcast()
                || addr.is_private()
                || addr.is_documentation()
                || addr.is_multicast()
        }
        Ok(IpAddr::V6(addr)) => {
            let first_segment = addr.segments()[0];
            let is_unique_local = (first_segment & 0xfe00) == 0xfc00;
            let is_link_local = (first_segment & 0xffc0) == 0xfe80;
            addr.is_unspecified() || addr.is_loopback() || addr.is_multicast() || is_unique_local || is_link_local
        }
        Err(_) => true,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum DnsAnswerOverlap {
    Match,
    CompatibleDivergence,
    SinkholeSubstitution,
}

impl DnsAnswerOverlap {
    pub(crate) fn classify(udp: &[String], encrypted: &[String]) -> Self {
        let udp_set = ip_set(udp);
        let enc_set = ip_set(encrypted);
        if udp_set.symmetric_difference(&enc_set).any(|ip| looks_like_sinkhole(ip)) {
            return Self::SinkholeSubstitution;
        }
        if !udp_set.is_disjoint(&enc_set) {
            return Self::Match;
        }
        let udp_v4: BTreeSet<[u8; 3]> = udp_set.iter().filter_map(|ip| ipv4_prefix_24(ip)).collect();
        let enc_v4: BTreeSet<[u8; 3]> = enc_set.iter().filter_map(|ip| ipv4_prefix_24(ip)).collect();
        if !udp_v4.is_disjoint(&enc_v4) {
            return Self::Match;
        }
        let udp_v6: BTreeSet<[u16; 3]> = udp_set.iter().filter_map(|ip| ipv6_prefix_48(ip)).collect();
        let enc_v6: BTreeSet<[u16; 3]> = enc_set.iter().filter_map(|ip| ipv6_prefix_48(ip)).collect();
        if !udp_v6.is_disjoint(&enc_v6) {
            return Self::Match;
        }
        Self::CompatibleDivergence
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ip_set_deduplicates_values() {
        let input = vec!["1.1.1.1".to_string(), "2.2.2.2".to_string(), "1.1.1.1".to_string()];
        let result = ip_set(&input);
        assert_eq!(result.len(), 2);
        assert!(result.contains("1.1.1.1"));
        assert!(result.contains("2.2.2.2"));
    }

    #[test]
    fn answer_overlap_matches_on_shared_ip() {
        let overlap = DnsAnswerOverlap::classify(
            &["1.2.3.4".to_string(), "5.6.7.8".to_string()],
            &["5.6.7.8".to_string(), "9.9.9.9".to_string()],
        );
        assert_eq!(overlap, DnsAnswerOverlap::Match);
    }

    #[test]
    fn answer_overlap_matches_on_shared_slash24() {
        let overlap = DnsAnswerOverlap::classify(&["104.16.132.229".to_string()], &["104.16.132.12".to_string()]);
        assert_eq!(overlap, DnsAnswerOverlap::Match);
    }

    #[test]
    fn answer_overlap_diverges_for_disjoint_public_anycast() {
        let overlap = DnsAnswerOverlap::classify(&["142.250.75.78".to_string()], &["172.217.20.206".to_string()]);
        assert_eq!(overlap, DnsAnswerOverlap::CompatibleDivergence);
    }

    #[test]
    fn answer_overlap_flags_substitution_on_private_ip() {
        let overlap = DnsAnswerOverlap::classify(&["10.1.1.1".to_string()], &["142.250.75.78".to_string()]);
        assert_eq!(overlap, DnsAnswerOverlap::SinkholeSubstitution);
    }

    #[test]
    fn answer_overlap_flags_substitution_on_loopback() {
        let overlap = DnsAnswerOverlap::classify(&["127.0.0.1".to_string()], &["104.16.132.229".to_string()]);
        assert_eq!(overlap, DnsAnswerOverlap::SinkholeSubstitution);
    }

    #[test]
    fn answer_overlap_flags_substitution_on_ipv6_private_and_link_local() {
        let unique_local = DnsAnswerOverlap::classify(&["fd00::53".to_string()], &["2606:4700:4700::1111".to_string()]);
        assert_eq!(unique_local, DnsAnswerOverlap::SinkholeSubstitution);
        let link_local = DnsAnswerOverlap::classify(&["fe80::53".to_string()], &["2606:4700:4700::1111".to_string()]);
        assert_eq!(link_local, DnsAnswerOverlap::SinkholeSubstitution);
    }

    #[test]
    fn answer_overlap_matches_on_shared_v6_slash48() {
        let overlap =
            DnsAnswerOverlap::classify(&["2606:4700:4700::1111".to_string()], &["2606:4700:4700::1001".to_string()]);
        assert_eq!(overlap, DnsAnswerOverlap::Match);
    }

    #[test]
    fn answer_overlap_does_not_hide_extra_sinkholes_behind_public_overlap() {
        for (udp, encrypted) in [
            (vec!["1.1.1.1", "127.0.0.1"], vec!["1.1.1.1"]),
            (vec!["104.16.132.229", "10.0.0.1"], vec!["104.16.132.12"]),
            (vec!["2606:4700:4700::1111", "::1"], vec!["2606:4700:4700::1001"]),
            (vec!["1.1.1.1"], vec!["1.1.1.1", "127.0.0.1"]),
        ] {
            let udp = udp.into_iter().map(str::to_string).collect::<Vec<_>>();
            let encrypted = encrypted.into_iter().map(str::to_string).collect::<Vec<_>>();
            assert_eq!(DnsAnswerOverlap::classify(&udp, &encrypted), DnsAnswerOverlap::SinkholeSubstitution);
        }
    }

    #[test]
    fn answer_overlap_preserves_agreed_private_answers() {
        for answers in [vec!["10.0.0.1"], vec!["1.1.1.1", "127.0.0.1"], vec!["fd00::53"]] {
            let answers = answers.into_iter().map(str::to_string).collect::<Vec<_>>();
            assert_eq!(DnsAnswerOverlap::classify(&answers, &answers), DnsAnswerOverlap::Match);
        }
    }

    #[test]
    fn sinkhole_detects_unspecified_and_private() {
        assert!(looks_like_sinkhole("0.0.0.0"));
        assert!(looks_like_sinkhole("127.0.0.1"));
        assert!(looks_like_sinkhole("10.1.2.3"));
        assert!(looks_like_sinkhole("192.168.0.1"));
        assert!(looks_like_sinkhole("::1"));
        assert!(looks_like_sinkhole("fc12:3456::1"));
        assert!(looks_like_sinkhole("fd12:3456::1"));
        assert!(looks_like_sinkhole("fe80::1"));
        assert!(looks_like_sinkhole("febf:ffff::1"));
        assert!(!looks_like_sinkhole("142.250.75.78"));
        assert!(!looks_like_sinkhole("2606:4700:4700::1111"));
        assert!(looks_like_sinkhole("not-an-ip"));
    }
}
