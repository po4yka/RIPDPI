---
id: DGN-1798093781392043
title: Evaluate offline allowlist context alongside diagnostics
area: diagnostics
priority: low
---

## Goal

Allow an analyst to compare the timing of already-exported diagnostic batches
with independent aggregate mobile-network observations without incorporating
external labels into the on-device classifier, learning, or acceptance gates.
Start with Taucloud's public operator/district datasets
([methodology and CC BY 4.0 attribution](https://www.taucloud.ru/belye-spiski/karta),
[current JSON](https://www.taucloud.ru/belye-spiski/karta/data.json),
[daily history JSON](https://www.taucloud.ru/belye-spiski/karta/history.json)).
The inspected 2026-12-24 snapshots include explicit observation durations and a
missing-data state; the historical series begins on 2026-09-24.

These are independent modem-point observations aggregated to district, not
provider or regulator truth and not matching-network evidence. A single
unreachable reference service can have other causes, and a working modem
represents only that observation point. This is contextual corroboration for
the analyst, not validation of specific device reachability or a DPI mechanism.

## Acceptance criteria

- [ ] Establish with a small offline, attributed, dated fixture whether an
  analyst can use the aggregate observation window to interpret an existing
  anonymized diagnostic batch more clearly than a manual link alone. If this
  cannot be established, close without adding an importer.
- [ ] If useful, accept an explicitly supplied local snapshot as an optional
  separate context sidecar to the offline analytics report; record its source,
  digest, observation window, update time, and coverage. No background fetch,
  app networking, account, or new service.
- [ ] Validate known states separately from absence of data; reject invalid or
  out-of-window dates and counts, reject contradictory rows, consider the
  Moscow-day boundary and incomplete current day, and make missing/stale input
  visibly non-authoritative. Test all of these with small synthetic fixtures.
- [ ] Do not infer the operator, district or user location from redacted
  records, add a persistent identifier, or export additional device metadata.
  Context only applies to analyst-selected aggregate windows; without known
  context keep the result uncorrelated.
- [ ] With or without external context, the existing fingerprint, classification,
  recommendation, pack-candidate, learning and promotion outputs are identical.
  Add a regression asserting this. No changes to the runtime or live acceptance.
- [ ] Preserve attribution, source licensing, and offline reproducibility;
  never check a live dataset into an app asset or treat a historical snapshot
  as current. Document limitations in the offline analytics runbook.

## Spec changes on completion

If a contextual report is justified, specify in the offline analytics capability
that independent aggregate observations are optional analyst context only,
never evidence authority or a recommendation input. Keep the current
diagnostics-network-scope, diagnostic-evidence-authority and probe-evidence-freshness
requirements unchanged.
