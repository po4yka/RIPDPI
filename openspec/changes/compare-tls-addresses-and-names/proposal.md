# Compare two TLS names on two addresses

Task ID: `DGN-1796147865887665`

## Why

A difference between two names on one endpoint can also reflect that endpoint's configuration. Test both names on a second endpoint to see which differences repeat.

## What Changes

Add a two-address mode to the manual TLS comparison. Record the result of each verified TLS handshake and show which address or name has a repeated failure.

## Capabilities

### New Capabilities

- `tls-address-name-matrix` specifies the measurements, their interpretation and report privacy.

## Impact

The Android input form, diagnostics request, native TLS runner and saved evidence change. The catalog supplies no target.
