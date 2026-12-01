## Context

Blockcheck captures observations per strategy and domain. It also keeps a ranking by success rate. The domain editor can change during a run.

## Goals / Non-Goals

Report confirmed coverage for one run. Preserve the existing ranking and the user's editable input.

## Decisions

Capture the effective domains at start. Group observations by stable profile ID and domain. Require success without DNS tampering on each target. Treat conflicting observations as a failure for that profile. Report incomplete coverage separately. The view and export share the calculation.

## Risks / Trade-offs

A cancelled run can prove full coverage for one profile while other profiles still lack observations.

## Migration Plan

The JSON report keeps its existing fields. No stored data requires migration.
