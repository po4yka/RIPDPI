# ADR 0044: run one local relay for each server that a rule uses

> Status: Accepted. Decision date: 2026-12-24.

## Context

A routing rule could select only the main route, a direct route, or a
block. Users want a rule to select a server. The native relay engine runs
one server for each instance, and the proxy sends traffic to it through a
SOCKS5 listener on loopback.

## Decision

The service starts one more relay instance for each server that an
enabled rule uses, before it starts the proxy. Each instance has its own
port and its own random credentials. The proxy receives the ports and the
credentials with the policy. A maximum of 8 servers can be in use. A rule
stores a hash of the profile identifier.

Traffic of such a rule never uses a different route. The rule blocks when
its server was deleted, did not start, or does not respond. It also blocks
when the proxy cannot decide if the rule matches. A failure of a rule
server does not stop the session.

Only servers that the relay engine runs can be selected. WARP, AmneziaWG,
NaiveProxy, Tor, Google Apps Script, pluggable transports, and a published
Cloudflare tunnel have their own processes or fixed ports.

## Consequences

The relay instance continues to listen when its server does not respond,
so traffic continues when the server responds again. When the instance
itself stops, its rules block until the next connection.

Without a relay instance, its loopback port is free, and a different app
could listen on it. The service thus takes the port at once and closes each
connection to it. If a different app already has the port, the session stops
with an error. The service keeps the port until the proxy stops. The time
between the stop of the instance and the bind is very short, but it is not
zero.

DNS queries for a domain in such a rule go through the main route. The
packet strategies of the proxy do not apply to the connection between the
proxy and the relay instance.

A flow keeps the decision of its rule. A repeated TCP connect and a rebuilt
UDP flow use the same server although later packets do not contain the
domain. The proxy holds the first part of a divided QUIC ClientHello until
the domain is known. When the domain appears only after the TCP connect,
the proxy opens the connection again before it sends data.

A domain rule cannot match a connection that never shows its domain.
This includes a QUIC connection that continues after its UDP association
closed, and a divided ClientHello that the proxy cannot read or whose
second part comes too late. If two QUIC connections use one UDP port and
one address, the proxy handles them as one flow. The first part of a divided ClientHello of
the second connection can then use the route of the first connection.
An active flow does not move from a rule server to a different route.

If the remote end sends data first, the proxy cannot wait for a domain. The
connection stays on the route that the address selected. A client can also
name one domain in a UDP request and a different domain in the QUIC
ClientHello. The rules then use the domain in the UDP request.

The DNS servers of an AmneziaWG tunnel are available only in the tunnel.
Thus a rule with a server does not apply to queries to them.

When Tor is the main route, the proxy rejects a domain request before it
selects the server of a rule.

Kotlin and Rust must use the same digest field for the server. A shared
digest vector in both test suites checks this.
