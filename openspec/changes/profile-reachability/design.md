## Context

nfqws2 selects the first matching profile. The native proxy also has retry groups and adaptive selection. Each engine needs its own analysis.

## Goals / Non-Goals

Identify a proven catch-all and its affected user groups. Allow the user to keep, edit and save the configuration.

## Decisions

Use nfqws2 profile boundaries and filter semantics for that command. Use the proxy configuration parser for native groups. Report the scope of the result for each backend. Show the warning for the current draft. Do not start an engine or open external rule files to analyze a draft.

## Risks / Trade-offs

Incomplete commands, unknown options and dynamic selection can prevent proof. Suppress a warning when the available input does not establish coverage.

## Migration Plan

Existing configurations need no migration.
