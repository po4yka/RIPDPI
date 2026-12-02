# Use the selected network DNS for local names

Task ID: `DNS-1796201205147475`

## Why

A printer or internal service can have a name that the public resolver cannot resolve. The user needs to choose which local network can receive these requests.

## What Changes

Add a per-network rule to the Android local proxy. Show the resolver in settings. Keep private names off public resolvers.

## Capabilities

### New Capabilities

- `local-network-dns` resolves private names only on a selected Wi-Fi network.

### Modified Capabilities

None.

## Impact

Settings, physical network selection, Android proxy session and native DNS dispatch.
