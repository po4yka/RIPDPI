# iOS packet provider

## Purpose

Let an iOS 17 or later consumer use the Rust engine from a packet tunnel extension.

## Requirements

### Requirement: IOS-PROVIDER — Install routes before starting packet transfer

#### Scenario: Start with an accepted profile

- **WHEN** a `RipdpiPacketTunnelProvider` subclass receives a profile with a numeric IPv4 or IPv6 SOCKS5 `serverAddress`, integer `port` and one to three distinct canonical IPv4 or IPv6 addresses in the comma-separated `dns` string in `providerConfiguration`
- **THEN** the provider sets IPv4 and IPv6 default routes, excludes only the server host route (/32 or /128) and selects the first DNS resolver for all domains. The MTU is 1500.
- **AND** the provider reports success only after the settings and engine are ready. Invalid settings and engine errors fail startup.
- **AND** the provider transfers IP packets with their address families. A rejected output batch ends the session.

#### Scenario: Select an encrypted resolver

- **WHEN** the `dns` string contains an encrypted endpoint, a vertical bar and one to three comma-separated IP addresses for one TLS name
- **THEN** the provider installs only `10.77.0.2` for DNS. Only the selected proxy server has an excluded host route. The DNS gateway and bootstrap addresses cannot be the proxy address.
- **AND** `https://name/dns-query` and `tls://name` require SOCKS5. The same schemes with the `direct+` prefix require Trojan. Both profiles accept `direct+quic://name`. Invalid routes fail startup. No setting can select an implicit direct fallback.
- **AND** the provider passes this exact canonical value to `ripdpi_start_secure`. Only the app can obtain the user's consent to a direct route. The extension must never add that prefix.

#### Scenario: Switch the plain DNS resolver without a host app or a new tunnel

- **WHEN** a plain DNS profile has two or three resolvers, the provider observes UDP requests to the active resolver. It rejects duplicate addresses, including NAT64 aliases, before startup.
- **THEN** a five-second timeout from the first accepted write, SERVFAIL or REFUSED selects the next address in order. A repeated query cannot extend this timeout. NXDOMAIN and truncated replies do not trigger a switch.
- **AND** the provider applies the same routes with one new DNS address. It does not replay queries, send probes or restart the engine. The system controls retries. Only a successful settings update changes the active address.
- **AND** only one update can run at a time. The provider ignores failures from a retired observer. After a return to the first resolver or a settings error it waits 30 seconds before another failure can trigger an update.
- **AND** path recovery keeps the installed resolver and clears worker observations. A new tunnel starts at the first resolver. For multiple resolvers, worker statistics include the zero-based `dnsResolverIndex` and the count of successful changes in `dnsSwitches`. They contain no addresses.

#### Scenario: Resolve a SOCKS5 or Trojan server name

- **WHEN** the server is a canonical ASCII DNS name, the provider uses the system resolver before it sets the tunnel routes. An unavailable Trojan credential stops startup before the lookup.
- **THEN** it checks A and AAAA answers and skips the tunnel subnets, all configured resolvers, loopback, link-local, multicast and invalid addresses. It compares binary addresses and treats an IPv4 address and its equivalent in the well-known NAT64 prefix as the same destination for both the resolver and the server.
- **AND** it keeps up to eight distinct addresses in system order and moves the first address of the other family to second place. For multiple answers it starts TCP checks 250 ms apart without credentials or application data. The first connection to become ready wins. After four seconds without a winner, startup fails.
- **AND** it closes the probes and uses only the selected address for the excluded route and packet engine. The 12-second startup lookup limit includes TCP selection.
- **AND** it keeps the original server name for credential checks. A path change keeps the address of this session. Each new tunnel start resolves the name again.
- **AND** lookup failure, timeout or Stop prevents startup. A late answer cannot start a replacement session.

#### Scenario: Connect to a SOCKS5 server outside loopback

- **WHEN** the provider has installed the server route and the engine opens a TCP connection or a UDP association
- **THEN** the engine uses the excluded IPv4 or IPv6 address without an Android callback or a Unix socket server.
- **AND** an unspecified UDP relay address selects the control peer. The relay port can differ from the control port. The engine rejects any other relay IP before it sends data.
- **AND** the server route by itself does not authorize direct DNS. Plain DNS packets and proxy-mode encrypted DNS connections use SOCKS5. Only an explicit direct setting authorizes an encrypted connection from the provider to a supplied IP.

#### Scenario: The network path changes

- **WHEN** the active path becomes unavailable
- **THEN** the provider suspends packet transfer and reports that it is reasserting the connection.
- **WHEN** a usable path replaces the previous path
- **THEN** the provider starts a new engine and discards pending packets from the old session. Stop cancels monitoring and shuts down the engine.

#### Scenario: Read statistics after a path change

- **WHEN** the host requests `stats` after a reconnect
- **THEN** the provider counts packets accepted by the local engine, including the accepted part of a batch. It reports discarded input from an old engine in `stalePackets` and worker shutdown failures in `stopFailures`.
- **AND** `queueDrops` counts queue drops for the current worker only. If the worker is unavailable, the provider omits this field.

#### Scenario: Read worker diagnostics

- **WHEN** a worker is active
- **THEN** the provider reports a random nonzero `workerID` for that worker. It resets the ID and both optional observations on replacement. Each of `udpFailure` and `dnsFailure` gives the last `code`, Unix time `atMillis` and cumulative `count` for its category. UDP uses the engine codes 1 through 5.
- **AND** the provider observes up to 128 outstanding single-question IPv4 or IPv6 UDP queries to the configured resolver on port 53. It matches the local endpoint, transaction ID and a temporary hash of the question. Code 6 means no matching reply was observed within five seconds of the last accepted write for a single resolver or the first accepted write for a list. Codes 7 and 8 indicate SERVFAIL and REFUSED for complete replies with no answer or authority records and at most one EDNS(0) OPT record with no extended error. A truncated reply or NXDOMAIN does not indicate a failure.
- **AND** observation sends no traffic and exports no address, transaction ID, question or hash. A timeout does not identify the cause of packet loss.

#### Scenario: Restart a Trojan worker

- **WHEN** the provider receives `transport=trojan`, a profile UUID, a positive revision and a secret reference UUID with the server, port and DNS settings
- **THEN** it requests credentials from the subclass before each worker starts. It keeps the TLS name, password and trust material out of the VPN configuration.
- **AND** the provider retires the old worker before a new lookup. A missing reference, an unsupported selector or a failed lookup prevents startup. No SOCKS5 worker replaces it.

### Requirement: IOS-PACKAGE — Verify the distributed package

#### Scenario: A consumer uses the release archive

- **WHEN** the Apple CI job builds the package
- **THEN** it links the extracted package into an unsigned device extension and runs Swift tests on an arm64 simulator, including a TCP response and a DNS exchange through a SOCKS5 test server on a local IPv4 address outside loopback.

## Consumer check

On macOS with Xcode, install the Rust targets `aarch64-apple-ios` and
`aarch64-apple-ios-sim`. Run `just ios-package` to create
`build/ios/RipdpiKit.zip` and its SHA-256 file. The CI artifact is
`RipdpiKit`; a run that reuses an earlier result does not have it.
Verify the checksum with `shasum -a 256 -c RipdpiKit.zip.sha256`
from the archive directory. Extract the archive and add its `RipdpiKit`
folder as a local Swift package. The binary target uses the bundled
XCFramework. Use the `RipdpiConfiguration` product for validation in the host.
The extension links `RipdpiKit`, which includes the engine and preserves the
public configuration and error types for existing consumers.

The project in `apple/Acceptance` shows how to validate the profile with
`TunnelConfiguration` before saving it. The extension subclasses
`RipdpiPacketTunnelProvider`. A consumer that supplies its own packet
source can use `RipdpiEngine` directly. Call `stop()` from outside the
read and write queues before releasing the engine.

Run `just ios-test` with an available iPhone simulator. Set
`RIPDPI_IOS_SIMULATOR` to select a specific simulator UUID. The test
runs from the extracted archive. The test needs an active Ethernet or Wi-Fi
IPv4 address on the Mac. The IPv4 and IPv6 SOCKS5 servers each check UDP ASSOCIATE with both IPv4 and IPv6 DNS destinations. The IPv6 loopback server also checks TCP.
A loopback listener replies to 1024 UDP packets. A separate local Trojan
server accepts a TLS connection and forwards a packet to a UDP echo target.
The restart test checks that a failed credential lookup retires the worker. The log records elapsed
time and the test process memory footprint. These values include the
simulator and test harness overhead.

## Device acceptance

Use an authorized device and an isolated test network. The acceptance
profile uses SOCKS5 without authentication or encryption. Use a test
server that supports UDP. The Xcode project accepts `DEVELOPMENT_TEAM`
and `ACCEPTANCE_BUNDLE_ID` for the app and extension. Both targets
require the packet tunnel entitlement. Edit `project.yml` and run
`xcodegen generate` in `apple/Acceptance` to change the project.

Verify DNS and both address families on controlled endpoints. Check
start, stop, reconnect, path loss and restoration. Compare idle and
active extension memory and energy in Instruments. For a throughput
sample use a dedicated HTTPS file without redirects or compression.
The app reports an estimate. Its byte counters include all tunnel traffic.
Verify the route separately with server observations. Remove the test
profile when acceptance ends.
