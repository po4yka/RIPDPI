---
id: DAT-1795610465810324
title: Split the large diagnostics DAOs by table
area: data
priority: low
---

## Goal

`DiagnosticsNetworkPreferenceDao` and `DiagnosticsRetentionDao` in `core/diagnostics-data` carry many functions. Deleted source comments excused this with "splitting it would be artificial".

## Acceptance criteria

Each DAO owns the queries of one table, or the reason to keep one DAO is recorded in an ADR. Room schema and existing DAO tests stay green.

## Remaining steps

- [ ] Define implementation and verification
