# Report profiles that worked for every target

Task ID: `DGN-1796145643744456`

## Why

A profile can lead the ranking after testing only one domain. Users need to know which profiles succeeded for their entire target list.

## What Changes

Show confirmed profiles and the run targets in Blockcheck. Export the same result with the existing ranking and observations.

## Capabilities

### New Capabilities

- `blockcheck-profile-coverage` defines full coverage for a user-selected set of domains.

## Impact

This change uses the existing Android probe results and adds fields to the local JSON report.
