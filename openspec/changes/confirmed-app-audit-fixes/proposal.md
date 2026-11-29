# Repair confirmed app audit defects

Task ID: `AND-1795939460486188`

## Why

The audit found failures in initialization, data access, and service lifecycle. Affected users can lose VPN availability, share private data, or retain artifacts after a reset.

## What Changes

- Keep native callbacks callable in release builds. Return a JNI error on initialization or validation failure.
- Restrict support links and content imports. Apply diagnostic redaction to shared text and remove artifacts on reset.
- Retain service ownership on failed stops. Bound readiness and release resources on cancellation.
- Check local and privileged socket admission and preserve active VPN routing protection.

## Capabilities

### New Capabilities

- `app-audit-boundaries`: App behavior at native, data-access, and service boundaries.

### Modified Capabilities

- None.

## Impact

App support links accept only the fields and values approved for support. Existing profiles, wire formats outside the private helper, and non-root operation remain supported.
