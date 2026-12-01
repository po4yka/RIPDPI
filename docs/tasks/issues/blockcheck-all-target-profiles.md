---
id: DGN-1796145643744456
title: Report profiles that worked for every Blockcheck target
kind: feature
status: review
area: diagnostics
priority: high
owner: Android diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: blockcheck-all-target-profiles
created: 2026-12-01
updated: 2026-12-01
---

## Goal

List the Blockcheck profiles that succeeded for every domain in a run, on screen and in the JSON report.

## Acceptance criteria

Both outputs use the domain list captured at run start. Repeated success on one domain cannot fill a gap on another. Missing or failed targets exclude the profile. A partial run can still show profiles with complete successful coverage.
