## Context

The native proxy uses encrypted DNS for ordinary client names. Android can resolve a hostname through a specific Network. The existing VPN split-DNS policy controls intercepted DNS packets.

## Goals / Non-Goals

Enable a user-selected Wi-Fi DNS route for local names in ordinary proxy mode. Preserve the VPN and remote-resolver policies.

## Decisions

Persist only a privacy-safe network key. Match the selected physical Wi-Fi network before lookup and check it again before use. Resolve through the selected Network, without using the process default or the public DNS cache. Honor address family, deadlines, disabled resolution and destination restrictions.

## Risks / Trade-offs

Android can redact network identity. Refuse selection when the app cannot distinguish the network. Do not store or log queried private names.
