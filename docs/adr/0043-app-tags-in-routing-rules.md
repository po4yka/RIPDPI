# ADR 0043: match app routing rules by a tag inside the app scope

> Status: Accepted. Decision date: 2026-12-23.

## Context

The tunnel already sends an opaque app scope to the proxy with each
connection. The scope is a random UUID that changes in each session, so
that late results of an old session cannot reach the current one. A
routing policy is compiled before the session and needs a value that it
can match later. Package names must not enter native configuration.

## Decision

The first 18 characters of a scope are the app tag. The tag is a hash of
the package name and a random salt of the process. The rest of the scope
stays random. A rule contains only tags. The tag does not contain the UID
or the version, so an app update or a new installation does not disable a
rule. Apps that share a UID use the UID in place of the
package name.

The tunnel sends `vpn08:unresolved` when Android does not identify the
owner. Then a block rule blocks and a direct rule stays in the tunnel. A
client that is not the tunnel sends no scope, and app rules ignore it.
An uncertain app rule does not hide a later block rule. When a policy has
app rules, the tunnel waits up to 1 second for the owner, not 100 ms.

DNS queries have no app identity. An app rule therefore counts as a rule
with route constraints in split DNS, and its query stays in the tunnel.
An app rule without a domain does this for all names, so rules below it
have no DNS effect. They still apply to connections.

## Consequences

Kotlin and Rust must use the same tag length and digest field. A shared
digest vector in both test suites checks this. A process restart changes
all tags, so a tag must not be stored.
