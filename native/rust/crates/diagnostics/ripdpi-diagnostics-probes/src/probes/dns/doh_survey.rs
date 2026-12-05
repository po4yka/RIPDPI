//! DoH-survey probe: per-resolver reachability across public DoH endpoints.
//!
//! Split into two halves:
//!
//! **Half 1 — pure adapter** ([`DohSurveyProbe`]): accepts pre-captured
//! [`DohResolverResult`] values and produces a [`ProbeOutcome`] with no I/O.
//! This half is always usable in unit tests and in the offline classification
//! pipeline.
//!
//! **Half 2 — async runner** ([`DohSurveyRunner`]): fires one vendor JSON GET
//! query per resolver in parallel and builds a [`DohSurveyProbe`] from the
//! responses. The runner is generic over an HTTP client trait so the parent
//! crate can wire whatever HTTP stack is available without pulling a new
//! dependency through this crate.
//!
//! # HTTP client integration
//!
//! ```text
//! The async runner requires an HTTP client that implements `DohHttpClient`.
//! Wire the concrete client in the runner crate by wrapping the available HTTP
//! stack in a newtype and passing it to `DohSurveyRunner`.
//! ```

use ripdpi_diagnostics_contracts::ProbeTaskFamily;
use ripdpi_diagnostics_contracts::doh_json::{DohJsonResponse, parse_doh_json_response};
use ripdpi_diagnostics_http::http::build_doh_json_query_url;

use crate::{Probe, ProbeContext, ProbeOutcome, ProbeVerdict};

// ── stable probe id ───────────────────────────────────────────────────────────

/// Stable probe identifier. Embedded in goldens and telemetry.
pub const DOH_SURVEY_PROBE_ID: &str = "doh_survey";

// ── result types (produced by the runner, consumed by the probe) ──────────────

/// Reachability status of a single DoH resolver.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DohResolverStatus {
    /// The local endpoint or query is invalid; no request was sent.
    InvalidRequest {
        /// Description of the invalid local input.
        detail: String,
    },
    /// The resolver answered with at least one usable A or AAAA record.
    Ok {
        /// First IP address returned by the resolver.
        answered_ip: String,
    },
    /// The queried name does not exist (RCODE 3).
    NxDomain,
    /// NOERROR without an address of the requested type.
    NoData,
    /// The resolver returned another DNS error.
    DnsError {
        /// DNS response code.
        rcode: u16,
    },
    /// The resolver did not reply within the configured timeout.
    Timeout,
    /// The resolver replied with a non-2xx HTTP status.
    HttpError {
        /// HTTP status code returned by the resolver endpoint.
        status: u16,
    },
    /// TLS handshake failed.
    TlsError {
        /// Short description of the TLS failure.
        detail: String,
    },
    /// The response body did not satisfy the vendor DNS JSON contract.
    MalformedJson {
        /// Short description of the response failure.
        detail: String,
    },
    /// Network failure.
    NetworkError {
        /// Short description of the network or response failure.
        detail: String,
    },
}

impl DohResolverStatus {
    /// Returns `true` when the resolver successfully answered a query.
    fn is_ok(&self) -> bool {
        matches!(self, Self::Ok { .. })
    }

    /// Returns `true` for a DNS response without the requested address.
    fn is_dns_result_without_address(&self) -> bool {
        matches!(self, Self::NxDomain | Self::NoData | Self::DnsError { .. })
    }
}

/// Outcome for a single DoH resolver endpoint.
#[derive(Debug, Clone)]
pub struct DohResolverResult {
    /// Short human-readable label for the resolver (e.g. `"cloudflare"`,
    /// `"google"`, `"user-active"`).
    pub resolver_label: String,
    /// Reachability status observed for this resolver.
    pub status: DohResolverStatus,
    /// Round-trip time in milliseconds, when a response was received.
    pub round_trip_ms: Option<u64>,
}

// ── Half 1: pure probe adapter ────────────────────────────────────────────────

/// Surveys public DoH resolvers and reports per-resolver reachability.
///
/// Constructed from upstream-captured [`DohResolverResult`] values (typically
/// produced by [`DohSurveyRunner::survey`]). `run` is pure — no I/O.
///
/// ## Verdict mapping
///
/// | Condition | Verdict |
/// |---|---|
/// | At least one resolver returned `Ok` | `Pass` |
/// | All resolvers returned negative DNS or DNS error results | `Inconclusive` |
/// | Resolver HTTP or transport failures, without a usable answer | `Inconclusive` |
/// | Mixed `Ok`/non-`Ok` (at least one `Ok`) | `Pass` |
/// | No resolvers configured | `Inconclusive { reason: "no resolvers configured" }` |
#[derive(Debug, Clone)]
pub struct DohSurveyProbe {
    results: Vec<DohResolverResult>,
}

impl DohSurveyProbe {
    /// Construct from a pre-captured list of resolver results.
    ///
    /// Pass an empty `Vec` to get an `Inconclusive` verdict indicating that no
    /// resolvers were configured.
    pub fn new(results: Vec<DohResolverResult>) -> Self {
        Self { results }
    }
}

impl Probe for DohSurveyProbe {
    fn id(&self) -> &'static str {
        DOH_SURVEY_PROBE_ID
    }

    fn family(&self) -> ProbeTaskFamily {
        ProbeTaskFamily::Dns
    }

    fn run(&self, _ctx: &ProbeContext) -> ProbeOutcome {
        let verdict = if self.results.is_empty() {
            ProbeVerdict::Inconclusive { reason: "no resolvers configured".to_string() }
        } else if self.results.iter().any(|r| r.status.is_ok()) {
            ProbeVerdict::Pass
        } else if self.results.iter().all(|r| r.status.is_dns_result_without_address()) {
            ProbeVerdict::Inconclusive { reason: "no resolver answered".to_string() }
        } else {
            // HTTP and transport failures alone do not establish blocking.
            ProbeVerdict::Inconclusive { reason: "no resolver answered".to_string() }
        };

        ProbeOutcome { probe_id: self.id(), family: self.family(), verdict }
    }
}

// ── Half 2: async runner ──────────────────────────────────────────────────────

/// A single DoH resolver endpoint to query during a survey.
#[derive(Debug, Clone)]
pub struct DohResolverEndpoint {
    /// Short human-readable label (e.g. `"cloudflare"`, `"google"`).
    pub label: String,
    /// Vendor JSON DoH endpoint URL
    /// (e.g. `"https://cloudflare-dns.com/dns-query"`). Existing query parameters
    /// are retained; reserved query fields, fragments and user information are
    /// rejected. HTTP is allowed only for literal loopback test endpoints.
    pub url: String,
}

/// Minimal HTTP response contract needed by the survey runner.
///
/// Implement this for a `reqwest::Client` newtype, a `hyper` wrapper, or a
/// test double. The runner crate is responsible for the concrete implementation
/// — this crate stays HTTP-stack agnostic.
///
/// ```text
/// Implement this trait for the HTTP client used by the runner crate.
/// For reqwest, wrap `reqwest::Client` in a newtype and call
/// `client.get(url).timeout(timeout).send().await`.
/// For hyper, build a request and drive it through hyper's client.
/// ```
pub trait DohHttpClient: Send + Sync {
    /// Execute a GET request to `url` and return the raw body bytes and HTTP
    /// status code, or an error string if the request failed at the
    /// network/TLS layer. Vendor clients must request `application/dns-json`
    /// with the Accept header; a `ct` parameter is provider-specific.
    ///
    /// The future must complete within `timeout`; implementations should
    /// enforce the deadline internally and return `Err("timeout")` (or an
    /// equivalent string) when exceeded.
    fn get<'a>(&'a self, url: &'a str, timeout: std::time::Duration) -> DohHttpFuture<'a>;
}

/// Future returned by [`DohHttpClient::get`]. Aliased to keep the trait
/// signature readable.
pub type DohHttpFuture<'a> =
    std::pin::Pin<Box<dyn std::future::Future<Output = Result<(u16, Vec<u8>), String>> + Send + 'a>>;

/// Fires one vendor JSON DoH GET per configured resolver in parallel and
/// returns a fully populated [`DohSurveyProbe`].
///
/// The runner itself does no verdict computation; that is the probe's
/// responsibility.
#[derive(Debug, Clone)]
pub struct DohSurveyRunner<C> {
    /// Hostname to query (e.g. `"example.com"`).
    pub query_host: String,
    /// Per-request timeout. Exceeded requests map to
    /// [`DohResolverStatus::Timeout`].
    pub timeout: std::time::Duration,
    /// Resolver endpoints to survey. When [`ProbeContext::resolver_hint`] is
    /// present, a synthetic `"user-active"` endpoint is prepended at runtime.
    /// This JSON adapter accepts endpoint URLs; opaque resolver IDs yield
    /// `InvalidRequest` without network I/O.
    pub resolvers: Vec<DohResolverEndpoint>,
    /// HTTP client implementation. Generic so the parent wires whatever stack
    /// is available without touching this crate's `Cargo.toml`.
    pub client: C,
}

impl<C: DohHttpClient> DohSurveyRunner<C> {
    /// Survey configured resolvers and the optional user-active endpoint in parallel.
    /// Return a probe ready for verdict computation.
    ///
    /// # Cancel safety:
    /// cancel-safe: provided client GET futures release local resources on drop,
    /// cancelling at `client.get(...).await` or `join_all(...).await` discards
    /// only local URLs and results. A resolver may already have received a request.
    pub async fn survey(&self, ctx: &ProbeContext) -> DohSurveyProbe {
        // Build the effective resolver list: user-active first (audit fix A-1),
        // then the statically configured resolvers.
        let mut effective: Vec<DohResolverEndpoint> = Vec::new();
        if let Some(hint) = &ctx.resolver_hint {
            effective.push(DohResolverEndpoint { label: "user-active".to_string(), url: hint.clone() });
        }
        effective.extend(self.resolvers.iter().cloned());

        let futures: Vec<_> = effective
            .into_iter()
            .map(|ep| {
                let url = build_doh_json_query_url(&ep.url, &self.query_host);
                let timeout = self.timeout;
                let client = &self.client;
                let label = ep.label.clone();
                async move {
                    let url = match url {
                        Ok(url) => url,
                        Err(detail) => {
                            return DohResolverResult {
                                resolver_label: label,
                                status: DohResolverStatus::InvalidRequest { detail: detail.to_string() },
                                round_trip_ms: None,
                            };
                        }
                    };
                    let start = std::time::Instant::now();
                    let raw = client.get(&url, timeout).await;
                    let round_trip_ms = Some(start.elapsed().as_millis() as u64);

                    let status = match raw {
                        Ok((code, body)) if (200..300).contains(&code) => {
                            // Parse the JSON response body for an A/AAAA answer.
                            // JSON resolver format: {"Answer":[{"data":"<ip>"},...]}
                            parse_doh_answer(&body, &self.query_host)
                        }
                        Ok((code, _)) if is_timeout_code(code) => DohResolverStatus::Timeout,
                        Ok((code, _)) => DohResolverStatus::HttpError { status: code },
                        Err(e) if is_tls_error(&e) => DohResolverStatus::TlsError { detail: e },
                        Err(e) if e.contains("timeout") || e.contains("timed out") => DohResolverStatus::Timeout,
                        Err(e) => DohResolverStatus::NetworkError { detail: e },
                    };

                    DohResolverResult { resolver_label: label, status, round_trip_ms }
                }
            })
            .collect();

        let results = futures::future::join_all(futures).await;
        DohSurveyProbe::new(results)
    }
}

// ── private helpers ───────────────────────────────────────────────────────────

/// Parse a DoH JSON response body and return the appropriate status.
fn parse_doh_answer(body: &[u8], query_host: &str) -> DohResolverStatus {
    match parse_doh_json_response(body, query_host, 1) {
        Ok(DohJsonResponse::Answer(ip)) => DohResolverStatus::Ok { answered_ip: ip.to_string() },
        Ok(DohJsonResponse::NoData) => DohResolverStatus::NoData,
        Ok(DohJsonResponse::NxDomain) => DohResolverStatus::NxDomain,
        Ok(DohJsonResponse::DnsError { rcode }) => DohResolverStatus::DnsError { rcode },
        Err(detail) => DohResolverStatus::MalformedJson { detail: detail.to_string() },
    }
}

/// Returns `true` for HTTP status codes that conventionally indicate a
/// gateway/proxy timeout rather than an explicit server error.
fn is_timeout_code(code: u16) -> bool {
    matches!(code, 408 | 504 | 524)
}

/// Returns `true` when the error string indicates a TLS-layer failure.
fn is_tls_error(e: &str) -> bool {
    e.contains("tls") || e.contains("TLS") || e.contains("ssl") || e.contains("SSL") || e.contains("certificate")
}

// ── tests ─────────────────────────────────────────────────────────────────────

#[cfg(test)]
mod tests {
    use super::*;

    fn parse_doh_answer(body: &[u8]) -> DohResolverStatus {
        super::parse_doh_answer(body, "example.com")
    }

    fn ok_result(label: &str, ip: &str) -> DohResolverResult {
        DohResolverResult {
            resolver_label: label.to_string(),
            status: DohResolverStatus::Ok { answered_ip: ip.to_string() },
            round_trip_ms: Some(12),
        }
    }

    fn net_err_result(label: &str) -> DohResolverResult {
        DohResolverResult {
            resolver_label: label.to_string(),
            status: DohResolverStatus::NetworkError { detail: "connection refused".to_string() },
            round_trip_ms: None,
        }
    }

    fn nxdomain_result(label: &str) -> DohResolverResult {
        DohResolverResult {
            resolver_label: label.to_string(),
            status: DohResolverStatus::NxDomain,
            round_trip_ms: Some(8),
        }
    }

    #[test]
    fn empty_results_yields_inconclusive() {
        let probe = DohSurveyProbe::new(vec![]);
        let outcome = probe.run(&ProbeContext::empty());
        match outcome.verdict {
            ProbeVerdict::Inconclusive { reason } => assert!(reason.contains("resolvers"), "reason: {reason}"),
            other => panic!("expected Inconclusive, got {other:?}"),
        }
    }

    #[test]
    fn any_ok_yields_pass() {
        let results = vec![
            net_err_result("cloudflare"),
            ok_result("google", "8.8.8.8"),
            DohResolverResult {
                resolver_label: "quad9".to_string(),
                status: DohResolverStatus::Timeout,
                round_trip_ms: None,
            },
        ];
        let outcome = DohSurveyProbe::new(results).run(&ProbeContext::empty());
        assert_eq!(outcome.verdict, ProbeVerdict::Pass);
    }

    #[test]
    fn all_network_errors_are_inconclusive() {
        let results = vec![
            net_err_result("cloudflare"),
            DohResolverResult {
                resolver_label: "google".to_string(),
                status: DohResolverStatus::TlsError { detail: "cert verify failed".to_string() },
                round_trip_ms: None,
            },
            DohResolverResult {
                resolver_label: "quad9".to_string(),
                status: DohResolverStatus::HttpError { status: 403 },
                round_trip_ms: Some(50),
            },
        ];
        match DohSurveyProbe::new(results).run(&ProbeContext::empty()).verdict {
            ProbeVerdict::Inconclusive { reason } => assert_eq!(reason, "no resolver answered"),
            other => panic!("expected Inconclusive, got {other:?}"),
        }
    }

    #[test]
    fn provider_http_errors_do_not_establish_blocking() {
        for status in [403, 429, 500, 503] {
            let result = DohResolverResult {
                resolver_label: "local".to_string(),
                status: DohResolverStatus::HttpError { status },
                round_trip_ms: Some(1),
            };
            let outcome = DohSurveyProbe::new(vec![result, nxdomain_result("negative")]).run(&ProbeContext::empty());
            assert!(matches!(outcome.verdict, ProbeVerdict::Inconclusive { .. }), "HTTP {status}");
        }
    }

    #[test]
    fn all_nxdomain_is_inconclusive_without_a_control() {
        let results = vec![nxdomain_result("cloudflare"), nxdomain_result("google"), nxdomain_result("quad9")];
        match DohSurveyProbe::new(results).run(&ProbeContext::empty()).verdict {
            ProbeVerdict::Inconclusive { reason } => assert_eq!(reason, "no resolver answered"),
            other => panic!("expected Inconclusive, got {other:?}"),
        }
    }

    #[test]
    fn mixed_nxdomain_and_ok_yields_pass() {
        let results = vec![nxdomain_result("cloudflare"), ok_result("google", "8.8.8.8")];
        assert_eq!(DohSurveyProbe::new(results).run(&ProbeContext::empty()).verdict, ProbeVerdict::Pass);
    }

    #[test]
    fn preserves_dns_response_kinds_without_claiming_blocking() {
        for (rcode, expected) in [
            (0, DohResolverStatus::NoData),
            (3, DohResolverStatus::NxDomain),
            (2, DohResolverStatus::DnsError { rcode: 2 }),
        ] {
            let body = format!(r#"{{"Status":{rcode},"Question":[{{"name":"example.com.","type":1}}],"Answer":[]}}"#);
            let status = parse_doh_answer(body.as_bytes());
            assert_eq!(status, expected);
            let result = DohResolverResult { resolver_label: "resolver".to_string(), status, round_trip_ms: Some(1) };
            assert!(matches!(
                DohSurveyProbe::new(vec![result]).run(&ProbeContext::empty()).verdict,
                ProbeVerdict::Inconclusive { .. }
            ));
        }
    }

    #[test]
    fn probe_id_and_family_match_constants() {
        let probe = DohSurveyProbe::new(vec![ok_result("test", "1.2.3.4")]);
        let outcome = probe.run(&ProbeContext::empty());
        assert_eq!(outcome.probe_id, DOH_SURVEY_PROBE_ID);
        assert_eq!(outcome.family, ProbeTaskFamily::Dns);
    }

    #[test]
    fn timeout_result_is_inconclusive() {
        let results = vec![DohResolverResult {
            resolver_label: "cloudflare".to_string(),
            status: DohResolverStatus::Timeout,
            round_trip_ms: None,
        }];
        match DohSurveyProbe::new(results).run(&ProbeContext::empty()).verdict {
            ProbeVerdict::Inconclusive { reason } => assert_eq!(reason, "no resolver answered"),
            other => panic!("expected Inconclusive, got {other:?}"),
        }
    }

    #[test]
    fn parse_doh_answer_ok_extracts_ip() {
        let body =
            br#"{"Status":0,"TC":false,"Answer":[{"name":"example.com.","type":1,"TTL":300,"data":"93.184.216.34"}],"Question":[{"name":"example.com.","type":1}]}"#;
        match parse_doh_answer(body) {
            DohResolverStatus::Ok { answered_ip } => assert_eq!(answered_ip, "93.184.216.34"),
            other => panic!("expected Ok, got {other:?}"),
        }
    }

    #[test]
    fn parse_doh_answer_rejects_nested_status_and_malformed_json() {
        assert_eq!(
            parse_doh_answer(
                br#"{"Status":0,"Metadata":{"Status":3,"data":"192.0.2.1"},"Answer":[{"type":1,"data":"203.0.113.7","name":"example.com."}],"Question":[{"name":"example.com.","type":1}]}"#
            ),
            DohResolverStatus::Ok { answered_ip: "203.0.113.7".to_string() }
        );
        for body in [
            br#"{"Metadata":{"Status":0},"Answer":[{"data":"192.0.2.1","name":"example.com."}],"Question":[{"name":"example.com.","type":1}]}"#.as_slice(),
            br#"{"Status":0,"Answer":[{"data":"192.0.2.1"}"#.as_slice(),
        ] {
            assert!(matches!(parse_doh_answer(body), DohResolverStatus::MalformedJson { .. }));
        }
        assert_eq!(
            parse_doh_answer(br#"{"Status":0,"Answer":[{"type":5,"data":"alias.example","name":"example.com."}],"Question":[{"name":"example.com.","type":1}]}"#),
            DohResolverStatus::NoData
        );
        assert!(matches!(
            parse_doh_answer(br#"{"Status":2,"Answer":[{"type":1,"data":"192.0.2.1","name":"example.com."}],"Question":[{"name":"example.com.","type":1}]}"#),
            DohResolverStatus::DnsError { rcode: 2 }
        ));
    }

    #[test]
    fn parse_doh_answer_nxdomain_status_3() {
        let body = br#"{"Status":3,"Authority":[],"Question":[{"name":"example.com.","type":1}]}"#;
        assert_eq!(parse_doh_answer(body), DohResolverStatus::NxDomain);
    }
}
