# Match DNS in strategy profiles

Task ID: `ENG-1796146745181240`

## Why

Lua can identify DNS queries and responses, but a profile cannot select DNS with its protocol filter.

## What Changes

Accept `dns` in a profile's `match.proto` list. Use the existing DNS classification on the socket and TUN backends.

## Capabilities

### New Capabilities

- `dns-profile-condition` specifies how a typed DNS filter selects traffic.

## Impact

The change extends the YAML and TOML strategy schema and its two runtime matchers.
