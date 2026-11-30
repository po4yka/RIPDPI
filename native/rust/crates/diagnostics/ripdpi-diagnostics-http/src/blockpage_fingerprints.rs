pub use crate::http::match_blockpage;
pub use ripdpi_failure_classifier::{BlockpageFingerprint, load_blockpage_fingerprints as load_fingerprints};

#[cfg(test)]
mod tests {
    use super::*;
    use ripdpi_failure_classifier::FingerprintLocation;

    #[test]
    fn load_fingerprints_parses_bundled_csv() {
        let fps = load_fingerprints();
        assert!(!fps.is_empty());
        assert!(fps.iter().any(|f| f.name == "rkn_standard"));
    }

    #[test]
    fn load_fingerprints_parses_header_location() {
        let fps = load_fingerprints();
        let mts = fps.iter().find(|f| f.name == "mts_header").expect("mts header fingerprint");
        assert!(matches!(&mts.location, FingerprintLocation::Header(h) if h == "server"));
    }
}
