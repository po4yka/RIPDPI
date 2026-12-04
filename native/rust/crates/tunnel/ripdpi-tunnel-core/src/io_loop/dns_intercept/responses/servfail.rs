use tracing::debug;

pub(super) fn servfail_payload(query: &[u8], reason: &str) -> Option<Vec<u8>> {
    match crate::dns::servfail_response(query) {
        Ok(servfail) => Some(servfail),
        Err(servfail_err) => {
            debug!("failed to synthesize SERVFAIL after {reason}: {servfail_err}");
            None
        }
    }
}
