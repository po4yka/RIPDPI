# Limit automatic retries for a silent target

Task ID: `PRX-1796207109047618`

## Why

A new connection can repeat an entire sequence of attempts to a target that gave no reply. Several applications can repeat this work even while other targets respond normally.

## What Changes

After two connection sequences end in silence, temporarily skip expensive automatic retries for that target if a different target recently replied on the same network. Continue to allow an initial connection and an explicit recheck.

## Capabilities

### New Capabilities

- `silent-target-retries` limits repeated automatic work for a silent target.

### Modified Capabilities

None.

## Impact

The native proxy makes the decision in memory. The change requires no setting or storage migration.
