---
id: DNS-1795610470133161
title: Replace the deprecated DnsResolver lookup in HttpsRrResolver
area: dns
priority: low
---

## Goal

`core/diagnostics` `dpi/HttpsRrResolver.kt` calls the deprecated `DnsResolver.getInstance()`. A deleted `TODO(author)` said that it needs Context plumbing.

## Acceptance criteria

The resolver gets what it needs through injection, the deprecated call and its suppression are removed, and the HTTPS RR tests stay green.

## Remaining steps

- [ ] Define implementation and verification
