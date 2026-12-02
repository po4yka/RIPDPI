# Preserve Android diagnostic evidence

Task ID: `DGN-1796211158704779`

## Why

A timeout can create a suite-wide DPI verdict. A successful address can hide another DoH bootstrap address. Subnet CSV rows omit the sample size and the type of response.

## What Changes

Preserve the measured facts in the suite, bootstrap results and subnet export.

## Capabilities

### New Capabilities

- `diagnostics/probe-evidence`: Define the evidence for these three outputs.

## Impact

Android diagnostics, result presentation, unit tests and CSV consumers.
