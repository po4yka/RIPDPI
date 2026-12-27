# iOS packet engine

## Purpose

Expose the packet tunnel to an iOS provider without a file descriptor or JNI.

## Requirements

### Requirement: IOS-ENGINE — Each handle owns an independent packet loop

#### Scenario: Start and exchange IP packets

- **WHEN** a caller passes a numeric IPv4 SOCKS5 address and a nonzero port to `ripdpi_start`
- **THEN** the engine returns a nonzero handle only after the packet loop is ready. Failure returns zero. Readiness does not establish connectivity to the server.
- **AND** the engine raises the process open-file limit to 2048, or to the hard limit when that is lower, so that all UDP associations and TCP sessions can hold their sockets. It never lowers the limit, and a refused change does not fail startup.
- **AND** `ripdpi_write` accepts one IP packet of up to 1500 bytes. `ripdpi_read` fills an exclusive initialized buffer of at least 1500 bytes with one packet. Both return the byte count or -1.
- **AND** the caller keeps each buffer valid for the call and uses separate blocking queues for input and output. The engine retains no caller pointer.

#### Scenario: Read queue drops

- **WHEN** a caller polls `ripdpi_queue_drops` for a running handle
- **THEN** it returns the current worker's queue drop count. Each new worker starts at zero. A retired handle returns `UINT64_MAX`.

#### Scenario: Stop with pending input or output

- **WHEN** the caller invokes `ripdpi_stop` from a separate queue
- **THEN** the engine retires the handle, cancels the packet loop, wakes blocked calls and joins the worker. A successful stop returns zero. A failed stop or a stale handle returns -1.
- **AND** later calls with the retired handle cannot affect a new session.

#### Scenario: Read the latest UDP failure

- **WHEN** the caller reads `ripdpi_udp_failure`
- **THEN** the engine returns one consistent snapshot with the worker failure count, Unix time in milliseconds and the latest code. The codes identify a denied association, relay mismatch, setup timeout, other setup failure or loss of the control connection.
- **AND** a new or retired handle returns zeros. Cancellation and idle expiry do not count as failures. The event contains no endpoint, error text or packet data.

#### Scenario: Exchange packets over Trojan TLS

- **WHEN** the caller supplies a numeric IPv4 server, port, valid TLS name and password to `ripdpi_start_trojan`
- **THEN** the engine copies the strings before return. TCP and UDP use Trojan over TLS. DNS uses the same packet path. The engine does not start a local proxy or retry over SOCKS5.
- **AND** the TLS client checks the server name and certificate. A caller can add a trusted certificate in PEM format. The default trust store uses Mozilla roots.
- **AND** readiness confirms only the packet loop. Each connection must verify TLS. Each test must check a payload because the protocol has no password acknowledgement.
