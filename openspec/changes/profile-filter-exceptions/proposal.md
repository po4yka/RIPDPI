# Change: Support exact names and exceptions in a profile

Task ID: `ENG-1796142469773520`

## Why

A suffix selects all descendants. Users need to select one name, omit a branch, or exclude a network from the same profile.

## What Changes

Extend the existing host list grammar and apply the same destination rules to native proxy groups and declarative socket and TUN strategies.

## Capabilities

### New Capabilities

- `profile-filter-exceptions` defines domain and network selection within a profile.

## Impact

The editor, CLI and YAML/TOML loader accept the rules in their existing text fields. Saved profiles keep their format.
