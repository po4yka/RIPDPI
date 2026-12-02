# Select a reachable IP address for local proxy connections

Task ID: `PRX-1796184734691427`

## Why

The local TCP proxy discards all but one encrypted DNS answer. A service with a working address can appear unreachable.

## What Changes

Use eligible DNS candidates for domain TCP connections and stagger direct connection attempts. Forward the client stream once.

## Capabilities

### New Capabilities

- `local-proxy-address-selection` selects a usable address for a local TCP proxy request.

### Modified Capabilities

None.

## Impact

Native DNS and proxy runtime. Existing client wire formats and Android configuration apply.
