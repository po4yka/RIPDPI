## Context

A proxy configuration can contain ordered groups with host, network, port and protocol filters. Users need the initial static decision for a specific destination, including any exclusion that allows a later group to win.

## Goals / Non-Goals

Show the decision from the current editor configuration. The preview describes static eligibility. It makes no claim about connectivity, retry outcomes or adaptive routing.

## Decisions

Pass the editor's configuration and the supplied destination to Rust. Reuse native group matching for both selection and explanation, including exact names, subtrees and network exclusions. Keep display text in Android resources. Evaluate the input locally without a live proxy or a network lookup.

## Risks / Trade-offs

An absent host name or IP supplies no evidence for the corresponding condition. Show an invalid-input or unavailable result if the input or configuration cannot be evaluated. Prevent results from an earlier address or configuration from appearing as the current answer.

## Migration Plan

The preview does not change saved profile data.
