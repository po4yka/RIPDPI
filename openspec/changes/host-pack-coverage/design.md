## Context

Refreshing the catalog makes a verified pack available. The profile changes only when the user applies the pack.

## Goals / Non-Goals

Preview the selected list and any change of active mode. Preserve manual exceptions and merge semantics.

## Decisions

Compare normalized rules before and after the same transformation used on confirmation. Distinguish added and removed rules from a change of scope. Keep the list of changes accessible for large packs.

## Risks / Trade-offs

The preview describes static list rules. A subtree may contain more specific exceptions.

## Migration Plan

Use existing settings and catalog snapshots.
