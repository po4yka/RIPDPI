# Confirm block pages independently of DNS

Task ID: `DGN-1796215120779600`

## Why

A repeated UDP address and a redirect to that address can yield a confirmed page when no encrypted resolver answered.

## What Changes

Keep DNS observations. Require independent HTTP evidence for a block page. Show the source of the observation.

## Capabilities

### New Capabilities

- `diagnostics/blockpage-confirmation`: Define confirmation in the domain reachability suite.

## Impact

Android diagnostics, suite results, page details and regression tests.
