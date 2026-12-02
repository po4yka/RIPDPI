# Separate subnet and network measurements

Task ID: `DGN-1796216862766947`

## Why

A successful connection followed by a TLS failure can label a subnet as allowed. The URL detector can classify the whole network with one successful host or an empty control.

## What Changes

Keep transport and HTTPS observations for each sampled subnet. Route the network check through the existing selective availability matrix. Require independent controls and repeated observations.

## Capabilities

### New Capabilities

- `diagnostics/subnet-network-evidence`: Separate individual samples from network conclusions.

## Impact

Android diagnostic tools, CSV exports, matrix summary and tests.
