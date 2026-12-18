<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Network diagnostics and connection controls for Android</strong><br>
  Compare response times, check why a site fails, and manage traffic on your device.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>Download APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">All releases</a> ·
  <a href="docs/README.md">Documentation</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">Report an issue</a>
</p>

<p align="center">Android 8.1+ · No root required · <a href="LICENSING.md">AGPL-3.0 or commercial license</a></p>

<p align="center"><b>English</b> | <a href="README-ru.md">Русский</a> | <a href="README-es.md">Español</a> | <a href="README-de.md">Deutsch</a> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <a href="README-hi.md">हिन्दी</a> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## Screenshots

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="Check your status — Pause or disconnect at any time"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="Network analytics — Compare response times across DNS, TCP and QUIC"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="Check for ISP filtering — Test site access and download speeds"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="Choose your DNS — Select an encrypted resolver"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="Adaptive fallback — Retry failed connections and remember what works"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="Add a server — Import a link, QR code or configuration file"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="Post-quantum key exchange — X25519 + ML-KEM-768 on compatible REALITY servers"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="Open source — Explore the source on GitHub (AGPL-3.0-only)"></a></p>

## Get started

1. Install the universal APK from [GitHub Releases](https://github.com/po4yka/RIPDPI/releases/latest). For other builds, see [distribution channels](docs/distribution.md).
2. Open **Diagnostics → Dashboard** and tap **Check network**. A direct network test can temporarily stop an active RIPDPI connection.
3. Review the results in **Diagnostics → Scan**. To compare networks, repeat the check on Wi-Fi and mobile data, then open **History**.

> **Development builds** from `main` can include breaking changes and data migrations. Use a published release for everyday use.

## What you can check

| Question | Where to look |
| --- | --- |
| Why does a site load slowly? | **Diagnostics → Scan** shows response times for DNS, TCP, QUIC and individual sites. |
| Do connections fail under specific conditions? | **Diagnostics → Tools** compares site availability, download sizes and HTTPS transports. |
| Which settings work on this network? | **Connection** shows strategy test results. **Adaptive fallback** can retry a destination and remember the working route. |
| What changed since the last check? | **History** lists connections, diagnostic sessions and events. |

A failed check can indicate filtering, a server error or a temporary network problem. A single result cannot establish your ISP’s policy.

## Connection modes

Choose a mode in **Connection**. Both modes work without a relay server.

| Mode | Traffic handled by RIPDPI |
| --- | --- |
| **Whole device** | Android sends traffic through the local VPN service. Use split tunneling to select apps. |
| **Proxy only** | Apps that you configure to use the local SOCKS5 proxy. |

With a direct connection, RIPDPI processes traffic on the device and keeps your network’s public IP address. To use a relay, open **Connection → Add server** and paste a link, scan a QR code or import a WireGuard or AmneziaWG file.

- **DNS** supports DoH, DoT, DNSCrypt and DoQ. See [resolver settings](docs/specs/dns-resolver-settings.md).
- **Relay profiles** have different TCP and UDP capabilities. See [supported protocols](docs/native/README.md#relay-protocols) and [profile import](docs/specs/in-app-import-surfaces.md).
- **Post-quantum key exchange** is available with compatible REALITY servers. The client offers hybrid X25519 + ML-KEM-768 and can fall back to X25519. See [TLS key exchange](docs/specs/tls-kem-audit-contracts.md).

## Privacy

RIPDPI keeps diagnostic history on the device. By default, it does not record packet contents or TLS secrets. Network checks contact the selected test endpoints. If you use a relay, its operator handles the traffic you send through it.

- **Packet capture** requires separate consent and an active VPN. Raw captures stay in local PCAP files. You can export a redacted copy separately from a diagnostic archive.
- **Anonymous field reports** are off by default. If you opt in, reports travel through the active tunnel. On Wi-Fi, the app can also contact the subscription’s report host directly for network information. See [field reporting](docs/specs/field-report-client.md).

For security issues, follow the [private reporting instructions](SECURITY.md).

## Build from source

Install JDK 21, [Android SDK platform 37.2 and NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` and `lefthook`. Use the [pinned Rust toolchain and Android targets](native/rust/rust-toolchain.toml).

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

The GitHub debug APK is in `app/build/outputs/apk/github/debug/`. Local builds use the host ABI by default.

<details>
<summary>Native dependencies and tests</summary>

Prepare the [patched libXray AAR](docs/native/libxray-packaging.md#build) for Xray profiles. Release builds and CI require it. A local debug build without the AAR uses a stub.

Debug builds also use stub launchers for Snowflake, obfs4, WebTunnel and the Cloudflare publish helper. To build these helpers, install Go and Git and allow access to the [pinned sources](native/pluggable-transports/sources.json).

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

See [build performance](docs/contributor/build-performance.md), [testing](docs/testing.md) and the [local network lab](test-lab/README.md).

</details>

## Documentation and contributions

- [Documentation index](docs/README.md) · [Architecture](docs/architecture/ARCHITECTURE.md) · [Runtime modes](docs/architecture/RUNTIME_MODES.md)
- [Native modules](docs/native/README.md) · [Packet strategies](docs/packet-strategy-runtime.md) · [JNI contract](docs/architecture/JNI_CONTRACT.md)
- [Roadmap](ROADMAP.md) · [Design](DESIGN.md) · [Continuous integration](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

To add or improve a translation, follow the [localization guide](docs/localization.md). The [translation records](docs/localization-provenance.md) show which languages still need review.

## License

RIPDPI is available under [AGPL-3.0-only](LICENSE) or a [commercial license](LICENSING.md). Contributions require the [Contributor License Agreement](CLA.md).
