## Context

The TLS hop profile already accepts a control name and a test name. It runs on the direct network after the user starts the scan.

## Goals / Non-Goals

Compare availability of verified TLS at two selected addresses. A server can reject a name because of its own configuration. The measurements alone cannot establish a filtering cause.

## Decisions

Add an optional second IP to the existing request. With that field present, require two distinct IP literals and two distinct DNS names. Connect directly to each address on port 443. Use each name for SNI and certificate verification. A successful cell requires a completed TLS handshake. See [RFC 6066 section 3](https://www.rfc-editor.org/rfc/rfc6066#section-3) and [RFC 9525 section 6](https://www.rfc-editor.org/rfc/rfc9525#section-6).

Use four cells in address-major order. Preserve cells when a run stops. Store endpoint identities in a separate local detail. Ordinary redacted reports retain typed outcomes. Reuse the existing manual profile, consent and direct-network restrictions.

## Risks / Trade-offs

Measurements run in sequence. Temporary network loss, certificate errors and endpoint configuration can affect them. Withhold pattern claims if results are incomplete or network scope changes.

## Migration Plan

Requests that omit the second address use the existing hop comparison. Each mode has its own result detail.
