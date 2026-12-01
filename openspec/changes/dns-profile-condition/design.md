## Context

The existing classifier returns DNS with a query flag for a plausible DNS header on source or destination port 53 or 5353. For TCP it requires a two-byte length prefix and a DNS header.

## Goals / Non-Goals

Use this classification when a profile selects DNS. Preserve the existing Lua query and response subtypes.

## Decisions

Socket UDP and TUN UDP evaluate each datagram. Socket TCP can accumulate the initial stream bytes within its existing classification window. TUN TCP evaluates each packet and requires payload evidence for DNS. Its existing TCP-wide selectors keep their behavior on control packets. Port and destination filters continue to apply.

## Risks / Trade-offs

TUN can miss a header split across TCP segments. Recognition describes plaintext DNS and inherits the existing detector's limits.

## Migration Plan

Existing YAML and TOML profiles need no changes.
