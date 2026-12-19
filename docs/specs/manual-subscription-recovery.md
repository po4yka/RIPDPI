# manual-subscription-recovery Specification

## Purpose
Allow an explicit user action to recover a renewed subscription without replaying bootstrap delivery or causing automatic retry loops.

## Requirements

### Requirement: REQ-SUB-MANUAL-RECOVER - Recheck cached terminal state

The status screen MUST offer manual refresh for expired and invalidated long-lived subscriptions. Manual refresh MUST fetch a long-lived subscription despite a cached terminal failure or expired token. A valid non-expired response MUST replace the old expiry and clear the failure.

#### Scenario: Same URL renewed

- **WHEN** the user refreshes a subscription with expired metadata or a terminal failure and the server returns valid current profiles
- **THEN** the existing group becomes active with current server metadata and members

### Requirement: REQ-SUB-RECOVERY-SAFETY - Preserve retry and expiry safeguards

Automatic refresh MUST continue to skip cached terminal state and expiry. Every refresh MUST reject bootstrap replay and expired response content. An empty 304 response MUST NOT clear a cached failure. A failed nonterminal manual recheck MUST preserve a prior terminal block on automatic retries.

#### Scenario: Background or bootstrap attempt

- **WHEN** background refresh sees terminal or expired metadata, or manual refresh targets bootstrap
- **THEN** no HTTP request is sent

#### Scenario: Server still rejects recovery

- **WHEN** a manual recheck returns a terminal HTTP failure, an expired payload, or an empty 304 response
- **THEN** the attempt fails and existing members are preserved

### Requirement: REQ-SUB-INTERVAL - Schedule each subscription independently

The periodic worker MUST stay scheduled at the shortest eligible interval, with a minimum of 15 minutes. Each group MUST wait for its own interval after its last attempt unless the worker must retry that group or the clock moved backwards. Manual refresh does not wait.

#### Scenario: Mixed intervals

- **WHEN** two subscriptions refreshed together have intervals of 45 and 360 minutes
- **THEN** the next run at 45 minutes fetches only the first subscription

#### Scenario: Retry after a partial failure

- **WHEN** a batch has successful, non-retryable and retryable results
- **THEN** only the retryable groups can refresh before their next interval. A successful fetch clears the stored retry decision.

#### Scenario: Clock moves backwards

- **WHEN** the clock moves backwards and the first automatic attempt returns HTTP 404
- **THEN** the worker waits one group interval from that attempt even if the last success has a later timestamp.
