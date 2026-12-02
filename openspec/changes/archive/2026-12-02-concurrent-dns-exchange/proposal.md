# Share overlapping DNS lookups

Task ID: `DNS-1796194740828336`

## Why

Concurrent clients can send multiple identical upstream queries before a response arrives.

## What Changes

Share pending exchanges in one resolver context, retain each client transaction ID, and release the exchange when the last client leaves.

## Capabilities

### New Capabilities

- `shared-dns-exchange` combines overlapping DNS queries with the same wire semantics and route.

### Modified Capabilities

None.

## Impact

Native DNS resolution, local proxy lookups and intercepted tunnel DNS.
