Task ID: `UIX-1796230496656872`

## Why

The same strategy can run against a byte stream or a packet. Users need to know the guarantees before they start a session.

## What Changes

Show a local compatibility report for imported strategies. In Extended, also report nfqws2 commands for the selected service mode.

## Capabilities

### New Capabilities

- `zapret-profile-compatibility` describes each step before startup.

## Impact

The report reads the draft and selected settings. Activation and import validation retain their existing contracts.
Play gives a generic invalid-configuration message for unsupported commands and excludes the Extended command analyzer, helper request code, and related text.
