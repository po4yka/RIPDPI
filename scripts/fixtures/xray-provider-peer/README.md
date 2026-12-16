# Xray provider fixture

This peer runs the pinned Xray core with real VLESS REALITY TCP and xHTTP
transports. It belongs to the Android functional acceptance tier. It proves
traffic, identity rejection, and service lifecycle behavior; it does not prove
packet behavior on a physical network.

The patched Xray core blocks private destinations after outbound redirects.
Each fixture-owned outbound has a `finalRules` entry that permits only its
owned listener address, port, and protocol. A final block rule rejects
all other destinations. The default routing outbound remains `blackhole`.

The published transport ports use fixture-owned TCP forwarding listeners. Xray
listens on separate loopback ports in the same host or network namespace. These
listeners forward bytes without changing protocol messages or authentication.
The pinned Xray version's xHTTP `Listener.Close` closes the listening socket,
but does not close the HTTP/2 server's established connections. A pooled client
can otherwise open a new stream and reach the echo handler after `/peer/stop`.

`/peer/stop` closes the published listeners and both ends of each accepted
connection, cancels pending backend dials, and joins the forwarding goroutines
before it closes the core and acknowledges the request. Registration and stop
share a lock, so a concurrent accept cannot escape cleanup. `/peer/start` keeps
the public ports and identity. A failed start closes the partial runtime. The
management endpoint, direct sentinel, and owned targets remain available.

Run the host checks with `go test -mod=readonly ./...` and
`go test -race -mod=readonly ./...`. The pooled-client regression fixes XMUX to
one connection to force reuse across stop; the client instance remains alive
through rejection and recovery. No external server is required.

The owned quality origin exposes one authenticated 262144-byte object at the
exact `quality-a.example.test` and `quality-b.example.test` routes and the two
reserved IP controls `192.0.2.81` and `192.0.2.82`. HEAD and GET
share its Content-Length. GET sends one byte, then holds the rest for 1.5 s so
a loaded HEAD can complete during the transfer on the Android emulator. The
Android failover test can hold the remaining body until timeout on the active
route. The manifest carries only the public test certificate and digest. Android trust is
injected by test fixtures; production trust validation is unchanged. All other
destinations retain the default blackhole route.

`--connectivity-check` adds one public IPv4 route: TCP 443 to `connectivitycheck.gstatic.com`. The Android client probes this host through a new relay before it reports the VPN connected, so every scenario that starts a native VLESS relay through this peer needs it. The own-server VLESS journey and the three migration peers enable it. It requires host internet access. The Hysteria peer allows the same single route in its ACL.
