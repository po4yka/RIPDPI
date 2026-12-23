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

### Requirement: REQ-SUB-OPTIONS — User-set options survive a refresh

The subscription screen MUST let the user set automatic update, the update interval, the User-Agent, and the URL, interval, and tolerance of the server check. A refresh MUST keep each value that the user set. The user MUST be able to return to the check that the subscription supplies.

#### Scenario: Refresh supplies another check

- **WHEN** the user set the server check and a refresh supplies a different URL, interval, or tolerance
- **THEN** the values of the user stay in effect

#### Scenario: Return to the supplied check

- **WHEN** the user selects the check of the subscription
- **THEN** the last supplied URL, interval, and tolerance are in effect without a network request

#### Scenario: Subscription without a server check

- **WHEN** a refresh supplies a manual selector without a server check
- **THEN** the selector stays manual

#### Scenario: Update interval below the minimum

- **WHEN** the user enters an update interval below 15 minutes
- **THEN** the screen does not save it

### Requirement: REQ-SUB-SOURCE — The user can change the link and the name

The subscription screen MUST let the user change the name of each subscription, except a one-time subscription that is not yet received, and the link of each long-lived subscription that has one. A new link MUST be a usable subscription link, MUST NOT be a bootstrap link, and MUST NOT belong to another subscription. The link MUST stay out of saved instance state and out of screenshots.

#### Scenario: New link

- **WHEN** the user saves a different link
- **THEN** the token, the mirrors, the expiry, the traffic, and the failure of the old source are removed, the update options stay, and a refresh starts

#### Scenario: New link cannot be fetched

- **WHEN** the refresh after a link change fails
- **THEN** the saved servers stay available

#### Scenario: New link is fetched

- **WHEN** the first refresh after a link change succeeds
- **THEN** the AmneziaWG servers that only the old link supplied are removed, except the selected one, and a server that both links supply keeps its key and its name

#### Scenario: One-time subscription not yet received

- **WHEN** a one-time subscription still waits for its delivery
- **THEN** the screen does not offer to edit it

#### Scenario: Link of another subscription

- **WHEN** the user saves a link that another subscription uses
- **THEN** the editor stays open, names the conflict, and nothing is saved

### Requirement: REQ-SUB-SERVER-NAME — A server name that the user set survives a refresh

A refresh MUST keep the name that the user gave to an AmneziaWG server of a subscription. A server that the user did not rename MUST follow the name that the subscription supplies. Migration matching MUST use the supplied name.

#### Scenario: Refresh after a rename

- **WHEN** the user renames an AmneziaWG server of a subscription and the subscription refreshes
- **THEN** the server keeps the name of the user

### Requirement: REQ-SUB-TRAFFIC — Show the traffic that the server reports

The subscription screen MUST show the used traffic and the remaining traffic when the subscription server supplies them. It MUST NOT show a value that the server did not supply, and it MUST NOT show remaining traffic for a total of zero.

#### Scenario: No traffic header

- **WHEN** the server supplies no traffic values
- **THEN** the screen shows no traffic line
