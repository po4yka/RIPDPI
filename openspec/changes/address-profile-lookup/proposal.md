# Change: Explain static profile selection for an address

Task ID: `ENG-1796216031858069`

## Why

Users can read each filter in the editor. They need to see how the filters combine for one destination before they open a connection.

## What Changes

Add a local address check to the editor. Evaluate the supplied host name, IP address, port and protocol against the configured groups and explain the result.

## Capabilities

### New Capabilities

- `address-profile-lookup` defines the editor preview of static profile selection.

## Impact

The editor calls native selection through the engine bridge. The preview requires no running proxy, DNS query or stored connection result.
