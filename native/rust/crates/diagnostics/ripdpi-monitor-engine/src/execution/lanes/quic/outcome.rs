pub(super) fn quic_sample_quality(outcome: &str) -> usize {
    if outcome == "quic_initial_response" { 4 } else { 0 }
}
