# Manage a learned host

Task ID: `PRX-1796209133322311`

## Why

The host learning screen shows aggregate activity. A user cannot correct a mistaken decision for one website without clearing other learned decisions.

## What Changes

Show stored evidence for each host and network. Let the user run one fresh check or forget that exact entry. Report the result in settings.

## Capabilities

### New Capabilities

- `learned-host-actions` manages one learned decision.

### Modified Capabilities

None.

## Impact

Android settings, native host learning, service lifecycle and the internal JNI contract.
