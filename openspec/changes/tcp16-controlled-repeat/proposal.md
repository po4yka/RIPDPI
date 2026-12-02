# Measure TCP16 transfers and repeat threshold interruptions

Task ID: `DGN-1796219181826371`

## Why

One interrupted transfer does not show whether a threshold recurs. A padding count alone does not show the traffic that each peer sent.

## What Changes

Record send and receive measurements for each target attempt. Repeat an interrupted target once and compare it with an independent HTTPS download. Show all observed attempts and the limits of the comparison.

## Capabilities

### New Capabilities

- `diagnostics/tcp16-controlled-repeat`: Measure a TCP16 transfer and check a threshold interruption.

## Impact

Android diagnostics, standalone and suite results, Blockcheck and localized reports.
