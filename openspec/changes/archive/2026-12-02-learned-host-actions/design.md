## Context

The proxy owns live learned records and writes a versioned store at shutdown. Each host belongs to a network scope. Editing the file alone can let an old in-memory record return.

## Goals / Non-Goals

Show the stored decision and let the user correct it. Keep the existing full reset and automatic learning.

## Decisions

Address a record by network scope and exact normalized host. Coordinate changes with the owner of the live store. Keep data local. Only an explicit recheck can send a request for the selected host. Report unavailable, missing and failed outcomes. Do not send a direct request on another network.

## Risks / Trade-offs

A handover, concurrent forgetting or shutdown can invalidate an in-flight result. Validate ownership before committing feedback. Show stored evidence as such, including the absence of a preferred group.
