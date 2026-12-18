<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Netzwerkdiagnose und Verbindungssteuerung für Android</strong><br>
  Vergleiche Antwortzeiten, untersuche Ladefehler und steuere den Datenverkehr auf deinem Gerät.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>APK herunterladen</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">Alle Versionen</a> ·
  <a href="docs/README.md">Dokumentation</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">Problem melden</a>
</p>

<p align="center">Android 8.1+ · Kein Root-Zugriff erforderlich · <a href="LICENSING.md">AGPL-3.0 oder kommerzielle Lizenz</a></p>

<p align="center"><a href="README.md">English</a> | <a href="README-ru.md">Русский</a> | <a href="README-es.md">Español</a> | <b>Deutsch</b> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <a href="README-hi.md">हिन्दी</a> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## Screenshots

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="Verbindungsstatus — Verbindung pausieren oder trennen"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="Netzwerkanalyse — Antwortzeiten für DNS, TCP und QUIC"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="Mögliche Filter des Internetanbieters — Erreichbarkeit und Downloadgeschwindigkeit"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="Auswahl eines DNS-Servers mit Verschlüsselung"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="Adaptives Fallback — erneute Versuche und gespeicherte Routen"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="Server per Link, QR-Code oder Konfigurationsdatei hinzufügen"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="Postquanten-Schlüsselaustausch — X25519 + ML-KEM-768 mit kompatiblen REALITY-Servern"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="Offener Quellcode auf GitHub (AGPL-3.0-only)"></a></p>

## Erste Schritte

1. Installiere die universelle APK aus den [GitHub Releases](https://github.com/po4yka/RIPDPI/releases/latest). Weitere Varianten findest du unter [Vertriebswege](docs/distribution.md).
2. Öffne **Diagnose → Dashboard** und tippe auf **Netz prüfen**. Ein direkter Netzwerktest kann eine aktive RIPDPI-Verbindung kurz unterbrechen.
3. Die Ergebnisse findest du unter **Diagnose → Scan**. Zum Vergleich teste das WLAN und das Mobilfunknetz und öffne dann **Verlauf**.

> **Entwicklungsversionen** aus `main` können inkompatible Änderungen und Datenmigrationen enthalten. Verwende im Alltag eine veröffentlichte Version.

## Was du prüfen kannst

| Frage | Wo finde ich die Antwort? |
| --- | --- |
| Warum lädt eine Website langsam? | **Diagnose → Scan** zeigt die Antwortzeiten für DNS, TCP, QUIC und einzelne Websites. |
| Wann scheitern Verbindungen? | **Diagnose → Werkzeuge** vergleicht die Erreichbarkeit von Websites, Downloadgrößen und HTTPS-Transportverfahren. |
| Welche Einstellungen funktionieren in diesem Netz? | **Verbindung** zeigt die Ergebnisse der Strategietests. **Adaptives Fallback** kann ein Ziel erneut ansteuern und sich die funktionierende Route merken. |
| Was hat sich seit dem letzten Test geändert? | **Verlauf** listet Verbindungen, Diagnosesitzungen und Ereignisse auf. |

Filter, Serverfehler oder vorübergehende Netzprobleme können einen Test scheitern lassen. Ein einzelnes Ergebnis belegt keine bestimmte Filterregel deines Internetanbieters.

## Verbindungsmodi

Wähle unter **Verbindung** einen Modus. Beide funktionieren ohne Relay-Server.

| Modus | Von RIPDPI verarbeiteter Datenverkehr |
| --- | --- |
| **Ganzes Gerät** | Android leitet den Datenverkehr über den lokalen VPN-Dienst. Mit Split-Tunneling wählst du einzelne Apps aus. |
| **Nur Proxy** | Nur Datenverkehr von Apps, die du für den lokalen SOCKS5-Proxy eingerichtet hast. |

Bei einer direkten Verbindung verarbeitet RIPDPI den Datenverkehr auf dem Gerät. Die öffentliche IP-Adresse deines Netzes bleibt erhalten. Für ein Relay öffne **Verbindung → Server hinzufügen** und füge einen Link ein, scanne einen QR-Code oder importiere eine WireGuard- oder AmneziaWG-Datei.

- **DNS** unterstützt DoH, DoT, DNSCrypt und DoQ. Siehe [Resolver-Einstellungen](docs/specs/dns-resolver-settings.md).
- **Relay-Profile** unterscheiden sich in ihrer Unterstützung für TCP und UDP. Siehe [unterstützte Protokolle](docs/native/README.md#relay-protocols) und [Profilimport](docs/specs/in-app-import-surfaces.md).
- **Postquanten-Schlüsselaustausch** ist mit kompatiblen REALITY-Servern möglich. Der Client bietet das hybride Verfahren X25519 + ML-KEM-768 an und kann auf X25519 zurückgreifen. Siehe [TLS-Schlüsselaustausch](docs/specs/tls-kem-audit-contracts.md).

## Datenschutz

RIPDPI speichert den Diagnoseverlauf auf dem Gerät. Standardmäßig zeichnet die App weder Paketinhalte noch TLS-Geheimnisse auf. Netzwerktests kontaktieren die ausgewählten Testziele. Der Betreiber eines Relays verarbeitet den Datenverkehr, den du darüber leitest.

- **Paketmitschnitte** erfordern eine gesonderte Zustimmung und eine aktive VPN-Verbindung. Die Originale bleiben in lokalen PCAP-Dateien. Eine um sensible Daten bereinigte Kopie kannst du getrennt vom Diagnosearchiv exportieren.
- **Anonyme Berichte** sind standardmäßig deaktiviert. Wenn du sie aktivierst, sendet die App sie durch den aktiven Tunnel. Im WLAN kann sie Netzwerkinformationen auch direkt beim Berichtsserver deines Abonnements abfragen. Siehe [Berichtsversand](docs/specs/field-report-client.md).

Beachte bei Sicherheitsproblemen die [Anleitung zur vertraulichen Meldung](SECURITY.md).

## Aus dem Quellcode bauen

Installiere JDK 21, [Android SDK Platform 37.2 und NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` und `lefthook`. Verwende die [festgelegte Rust-Toolchain und die angegebenen Android-Zielplattformen](native/rust/rust-toolchain.toml).

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

Die Debug-APK für GitHub liegt unter `app/build/outputs/apk/github/debug/`. Lokale Builds verwenden standardmäßig die ABI des Build-Rechners.

<details>
<summary>Native Abhängigkeiten und Tests</summary>

Bereite für Xray-Profile das [gepatchte libXray-AAR](docs/native/libxray-packaging.md#build) vor. Release-Builds und CI benötigen es. Lokale Debug-Builds verwenden ohne AAR einen Platzhalter.

Debug-Builds verwenden auch für Snowflake, obfs4, WebTunnel und das Cloudflare-Veröffentlichungswerkzeug Platzhalter statt der Startprogramme. Um diese Komponenten zu bauen, installiere Go und Git und erlaube den Zugriff auf die [festgelegten Quellversionen](native/pluggable-transports/sources.json).

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

Siehe [Build-Leistung](docs/contributor/build-performance.md), [Tests](docs/testing.md) und [lokales Netzwerklabor](test-lab/README.md).

</details>

## Dokumentation und Mitarbeit

- [Dokumentationsübersicht](docs/README.md) · [Architektur](docs/architecture/ARCHITECTURE.md) · [Betriebsmodi](docs/architecture/RUNTIME_MODES.md)
- [Native Module](docs/native/README.md) · [Paketstrategien](docs/packet-strategy-runtime.md) · [JNI-Vertrag](docs/architecture/JNI_CONTRACT.md)
- [Roadmap](ROADMAP.md) · [Design](DESIGN.md) · [Kontinuierliche Integration](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

Wenn du eine Übersetzung hinzufügen oder verbessern möchtest, folge dem [Leitfaden zur Lokalisierung](docs/localization.md). Die [Übersetzungsübersicht](docs/localization-provenance.md) zeigt, welche Sprachen noch geprüft werden müssen.

## Lizenz

RIPDPI steht unter [AGPL-3.0-only](LICENSE) oder einer [kommerziellen Lizenz](LICENSING.md) zur Verfügung. Für Beiträge ist die Zustimmung zur [Lizenzvereinbarung für Mitwirkende](CLA.md) erforderlich.
