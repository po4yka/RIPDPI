## Context

The connection-wide retry budget bounds work on one connection. It does not remember what happened when the same client previously requested a silent target.

## Goals / Non-Goals

Reduce repeated work for a target while other targets on the same network respond. Keep ordinary connections and explicit diagnostic rechecks available.

## Decisions

Count a completed timeout sequence once. An individual retry within that sequence cannot count as another failed sequence. Use a reply from a different target as evidence of network health. Apply the pause when deciding whether to start an automatic retry. A reply clears the target's history immediately. Measure the windows with a monotonic clock.

## Risks / Trade-offs

A network outage could look like many silent targets. Isolate observations by network and require a fresh reply from another target before starting a pause. Limit retained state so a stream of new destinations cannot cause unbounded growth.
