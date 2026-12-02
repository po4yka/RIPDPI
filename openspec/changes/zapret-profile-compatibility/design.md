## Context

The strategy editor imports YAML or TOML. The command-line editor accepts nfqws2 in eligible builds. Each path has distinct requirements.

## Goals / Non-Goals

Explain supported steps, steps with different behavior and steps that need another mode. Show uncertainty for unknown code.

## Decisions

Use the native strategy schema for file imports and the existing tokenizer for commands. Report the selected path and its guarantees. Do not inspect external files or run a strategy during analysis.

## Risks / Trade-offs

Root authorization does not prove that the helper or kernel facilities are available. Lua outcomes can depend on input and script contents.

## Migration Plan

Existing settings need no migration.
