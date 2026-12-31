---
id: DGN-1798180290371568
title: Evaluate local DNS responder metadata as optional diagnostic evidence
area: diagnostics
priority: medium
---

## Goal

Evaluate whether self-reported DNS Name Server Identifier (NSID, RFC 5001) adds useful diagnostic context beyond the existing query-bound RCODE, flags, SOA, TTL and numeric EDE facts. A December 20 field report described inconsistent DNS answers and responder labels from existing public resolver measurements; its raw Atlas measurements were not public and its actor attribution is not established. NSID is optional opaque metadata, not proof of responder identity, route, or interference. Legitimate anycast and resolver deployments can return different identifiers.

Use the existing diagnostic DNS semantics owner in ripdpi-network (the application pins commit 4fb113bcca76385e6cafaf57a47db3814048403c at proposal time). Evaluate only in an isolated, explicit diagnostic context. No runtime resolver, target set, automatic probe, failover, routing, classifier, strategy, fingerprint or learning changes. No new service or upstream dependency.

## Acceptance criteria

- [ ] Compare the existing evidence model against a synthetic, owned local resolver fixture that distinguishes matching responses with and without optional NSID. Demonstrate an incremental troubleshooting benefit over RCODE/flags/EDE alone; if not useful, close the task without implementation.
- [ ] Use the existing query validation and bounds, and handle missing, malformed, truncated, duplicate, unsolicited and oversized options safely. Treat the identifier as opaque untrusted bytes; never parse it as a trusted hostname or interpret control text.
- [ ] Any later optional evidence is limited to scan-local presence or equality/disagreement and explicit unknown states. Absence, disagreement, or an apparent match must never prove substitution or actor identity. Legitimate anycast variation, transport errors, and unsatisfied controls must remain inconclusive.
- [ ] Keep raw identifiers, hashes, resolver fingerprints, and packet contents out of persistent storage, telemetry, exports, and logs. Preserve existing no-data semantics for old reports. Do not add traffic to a user session without separate, informed consent.
- [ ] If the evaluation justifies implementation, use the existing Rust query-bound DNS parser and contract owner, tests for invalid/legacy input and redaction, Kotlin contract tests and existing privacy/diagnostic gates. Record local and hosted verification separately. Do not roll out or change resolver behavior.

## Spec changes on completion

If implementation is justified, describe the bounded optional observation in extended-dns-semantics and preserve the uncertainty and privacy rules in diagnosis-protocol-evidence and diagnostic-evidence-authority. Otherwise remove this task. No current spec changes.

## References

- RFC 5001: https://www.rfc-editor.org/rfc/rfc5001 (opaque NSID, optional, neither authenticated nor globally stable).
- Field report, 2026-12-20: https://habr.com/ru/companies/redatlas/articles/1122314/ (private underlying Atlas measurements; useful hypothesis, not established attribution).
- Current parser: https://github.com/po4yka/ripdpi-network/blob/4fb113bcca76385e6cafaf57a47db3814048403c/crates/diagnostics/ripdpi-diagnostics-dns/src/dns/semantics.rs
