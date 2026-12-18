use crate::{ClassifiedFailure, FailureAction, FailureClass, FailureStage};

use super::block_message::match_body_keyword;
use super::fingerprint_catalog::bundled_blockpage_fingerprints;
use super::http_parse::parse_http_response;
use super::response_fingerprint::match_blockpage_response;

/// Location host fragments that name an ISP block or warning stub, such as `blocked.isp.example`
/// or `lawfilter.isp.example`.
const BLOCK_STUB_HOST_FRAGMENTS: &[&str] = &["block", "filter", "warning"];
/// Location path segment words that name a stub page, such as `/blocked.html` or `/block-page`.
const BLOCK_STUB_PATH_WORDS: &[&str] = &["block", "blocked", "blockpage", "blocklist", "filter", "filtered", "warning"];

pub fn classify_http_response_block(response: &[u8]) -> Option<ClassifiedFailure> {
    let response = parse_http_response(response)?;
    if response.status_code == 429 {
        return None;
    }

    let provider = match_blockpage_response(&response.headers, &response.body, bundled_blockpage_fingerprints());
    let is_redirect = (300..400).contains(&response.status_code);

    if is_redirect {
        if let Some(provider) = &provider {
            return Some(
                ClassifiedFailure::new(
                    FailureClass::Redirect,
                    FailureStage::FirstResponse,
                    FailureAction::RetryWithMatchingGroup,
                    format!("HTTP redirect matched known block fingerprint: {provider}"),
                )
                .with_tag("status", response.status_code.to_string())
                .with_tag("provider", provider.clone()),
            );
        }
        let url_provider = match_redirect_block(&response.headers)?;
        return Some(
            ClassifiedFailure::new(
                FailureClass::HttpBlockpage,
                FailureStage::FirstResponse,
                FailureAction::RetryWithMatchingGroup,
                format!("HTTP redirect to block URL: {url_provider}"),
            )
            .with_tag("status", response.status_code.to_string())
            .with_tag("provider", url_provider),
        );
    }

    // Status 451 (Unavailable For Legal Reasons) is always a blockpage.
    if response.status_code == 451 {
        let mut failure = ClassifiedFailure::new(
            FailureClass::HttpBlockpage,
            FailureStage::HttpResponse,
            FailureAction::RetryWithMatchingGroup,
            "HTTP 451 Unavailable For Legal Reasons".to_string(),
        )
        .with_tag("status", "451".to_string());
        if let Some(provider) = provider {
            failure = failure.with_tag("provider", provider);
        }
        return Some(failure);
    }

    // Try CSV fingerprint first, then fall back to generic keyword matching.
    let provider = provider.filter(|value| !value.trim().is_empty()).or_else(|| {
        if declared_body_is_complete(&response.headers, response.body.len()) {
            match_body_keyword(&response.body)
        } else {
            None
        }
    });
    provider.as_ref()?;

    let mut failure = ClassifiedFailure::new(
        FailureClass::HttpBlockpage,
        FailureStage::HttpResponse,
        FailureAction::RetryWithMatchingGroup,
        format!("HTTP blockpage with status {}", response.status_code),
    )
    .with_tag("status", response.status_code.to_string());
    if let Some(provider) = provider {
        failure = failure.with_tag("provider", provider);
    }
    Some(failure)
}

fn declared_body_is_complete(headers: &[(String, String)], body_len: usize) -> bool {
    let mut declared_length = None;
    for (_, value) in headers.iter().filter(|(name, _)| name.eq_ignore_ascii_case("content-length")) {
        for value in value.split(',') {
            let value = value.trim_matches([' ', '\t']);
            if value.is_empty() || !value.bytes().all(|byte| byte.is_ascii_digit()) {
                return false;
            }
            let Ok(length) = value.parse::<usize>() else {
                return false;
            };
            if declared_length.is_some_and(|previous| previous != length) {
                return false;
            }
            declared_length = Some(length);
        }
    }
    if declared_length.is_some() && headers.iter().any(|(name, _)| name.eq_ignore_ascii_case("transfer-encoding")) {
        return false;
    }
    declared_length.is_none_or(|length| length == body_len)
}

/// Check if the redirect Location names a block stub: a bundled fingerprint anywhere in the URL
/// (such as `domru.ru/block`), a host label that contains a stub word, or a path segment word that
/// is one. Queries and fragments do not count, and neither does a relative Location, which stays
/// on the requested site.
fn match_redirect_block(headers: &[(String, String)]) -> Option<String> {
    let location = headers
        .iter()
        .find(|(name, _)| name.eq_ignore_ascii_case("location"))
        .map(|(_, value)| value.trim().to_lowercase())?;
    let rest = location.split_once("//").map(|(_, rest)| rest)?;
    if let Some(provider) = match_blockpage_response(&[], rest.as_bytes(), bundled_blockpage_fingerprints()) {
        return Some(provider);
    }
    let url = rest.split(['?', '#']).next().unwrap_or_default();
    let (authority, path) = url.split_once('/').unwrap_or((url, ""));
    let host = authority.rsplit('@').next().unwrap_or_default();
    let host = host.split(':').next().unwrap_or_default();
    let host_hit = host.split('.').any(|label| BLOCK_STUB_HOST_FRAGMENTS.iter().any(|word| label.contains(word)));
    let path_hit = path.split(|c: char| !c.is_alphanumeric()).any(|word| BLOCK_STUB_PATH_WORDS.contains(&word));
    (host_hit || path_hit).then(|| "redirect_block_url".to_string())
}
