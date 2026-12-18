<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Diagnóstico de red y control de conexiones en Android</strong><br>
  Compara tiempos de respuesta, averigua por qué falla un sitio y gestiona el tráfico en tu dispositivo.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>Descargar APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">Todas las versiones</a> ·
  <a href="docs/README.md">Documentación</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">Informar de un problema</a>
</p>

<p align="center">Android 8.1+ · Sin acceso root · <a href="LICENSING.md">AGPL-3.0 o licencia comercial</a></p>

<p align="center"><a href="README.md">English</a> | <a href="README-ru.md">Русский</a> | <b>Español</b> | <a href="README-de.md">Deutsch</a> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <a href="README-hi.md">हिन्दी</a> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## Capturas de pantalla

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="Estado de la conexión — pausa o desconexión"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="Análisis de red — tiempos de respuesta de DNS, TCP y QUIC"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="Posible filtrado del proveedor — acceso a sitios y velocidad de descarga"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="Selección de un servidor DNS con cifrado"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="Respaldo adaptativo — reintentos y registro de rutas que funcionan"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="Importación de un servidor mediante enlace, código QR o archivo"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="Intercambio de claves poscuántico — X25519 + ML-KEM-768 en servidores REALITY compatibles"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="Código abierto en GitHub (AGPL-3.0-only)"></a></p>

## Primeros pasos

1. Instala el APK universal de [GitHub Releases](https://github.com/po4yka/RIPDPI/releases/latest). Consulta los [canales de distribución](docs/distribution.md) para ver otras versiones.
2. Abre **Diagnóstico → Panel** y pulsa **Comprobar red**. Una prueba directa de la red puede interrumpir temporalmente una conexión activa de RIPDPI.
3. Consulta los resultados en **Diagnóstico → Escaneo**. Para comparar redes, repite la prueba con Wi-Fi y datos móviles y abre **Historial**.

> Las **compilaciones de desarrollo** de `main` pueden incluir cambios incompatibles y migraciones de datos. Para el uso diario, elige una versión publicada.

## Qué puedes comprobar

| Pregunta | Dónde consultar |
| --- | --- |
| ¿Por qué tarda en cargar un sitio? | **Diagnóstico → Escaneo** muestra los tiempos de respuesta de DNS, TCP, QUIC y cada sitio. |
| ¿En qué condiciones falla la conexión? | **Diagnóstico → Herramientas** compara la disponibilidad de los sitios, los tamaños de descarga y los transportes HTTPS. |
| ¿Qué ajustes funcionan en esta red? | **Conexión** muestra los resultados de las pruebas de estrategias. **Respaldo adaptativo** puede reintentar la conexión con un destino y recordar la ruta que funciona. |
| ¿Qué ha cambiado desde la última prueba? | **Historial** muestra las conexiones, las sesiones de diagnóstico y los eventos. |

Una prueba puede fallar por filtrado, un error del servidor o un problema temporal de red. Un solo resultado no permite determinar la política del proveedor de internet.

## Modos de conexión

Elige un modo en **Conexión**. Ambos funcionan sin servidor de retransmisión.

| Modo | Tráfico que procesa RIPDPI |
| --- | --- |
| **Todo el dispositivo** | Android dirige el tráfico al servicio VPN local. Usa el túnel dividido para elegir las aplicaciones. |
| **Solo proxy** | Solo el tráfico de las aplicaciones que configures para usar el proxy SOCKS5 local. |

En una conexión directa, RIPDPI procesa el tráfico en el dispositivo y conserva la IP pública de tu red. Para usar un servidor de retransmisión, abre **Conexión → Añadir servidor** y pega un enlace, escanea un código QR o importa un archivo de WireGuard o AmneziaWG.

- **DNS** admite DoH, DoT, DNSCrypt y DoQ. Consulta los [ajustes del servidor DNS](docs/specs/dns-resolver-settings.md).
- Los **perfiles de retransmisión** ofrecen distintas opciones para TCP y UDP. Consulta los [protocolos compatibles](docs/native/README.md#relay-protocols) y la [importación de perfiles](docs/specs/in-app-import-surfaces.md).
- El **intercambio de claves poscuántico** está disponible con servidores REALITY compatibles. El cliente propone el esquema híbrido X25519 + ML-KEM-768 y puede recurrir a X25519. Consulta el [intercambio de claves TLS](docs/specs/tls-kem-audit-contracts.md).

## Privacidad

RIPDPI guarda el historial de diagnóstico en el dispositivo. De forma predeterminada, no registra el contenido de los paquetes ni los secretos TLS. Las pruebas contactan con los destinos seleccionados. Si usas un servidor de retransmisión, su operador procesa el tráfico que envías a través de él.

- La **captura de paquetes** requiere consentimiento específico y una VPN activa. Las capturas originales se guardan en archivos PCAP locales. Puedes exportar una copia sin datos sensibles por separado del archivo de diagnóstico.
- Los **informes anónimos** están desactivados de forma predeterminada. Si los activas, se envían por el túnel activo. Con Wi-Fi, la aplicación también puede consultar directamente al servidor de informes de la suscripción para obtener información de la red. Consulta el [envío de informes](docs/specs/field-report-client.md).

Para comunicar una vulnerabilidad, sigue las [instrucciones de notificación privada](SECURITY.md).

## Compilar desde el código fuente

Instala JDK 21, [Android SDK Platform 37.2 y NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` y `lefthook`. Usa la [versión fijada de Rust y los destinos de Android indicados](native/rust/rust-toolchain.toml).

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

El APK de depuración para GitHub se guarda en `app/build/outputs/apk/github/debug/`. Las compilaciones locales usan por defecto la ABI del equipo anfitrión.

<details>
<summary>Dependencias nativas y pruebas</summary>

Para los perfiles Xray, prepara el [AAR de libXray con los parches](docs/native/libxray-packaging.md#build). Es obligatorio para las versiones de distribución y la integración continua. La compilación local de depuración usa un sustituto si falta el AAR.

Las compilaciones de depuración también usan lanzadores simulados para Snowflake, obfs4, WebTunnel y la herramienta de publicación de Cloudflare. Para compilar estos componentes, instala Go y Git y permite el acceso a las [versiones fijadas del código fuente](native/pluggable-transports/sources.json).

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

Consulta el [rendimiento de la compilación](docs/contributor/build-performance.md), las [pruebas](docs/testing.md) y el [laboratorio de red local](test-lab/README.md).

</details>

## Documentación y contribuciones

- [Índice de documentación](docs/README.md) · [Arquitectura](docs/architecture/ARCHITECTURE.md) · [Modos de ejecución](docs/architecture/RUNTIME_MODES.md)
- [Módulos nativos](docs/native/README.md) · [Estrategias de procesamiento de paquetes](docs/packet-strategy-runtime.md) · [Contrato JNI](docs/architecture/JNI_CONTRACT.md)
- [Hoja de ruta](ROADMAP.md) · [Diseño](DESIGN.md) · [Integración continua](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

Para añadir o mejorar una traducción, sigue la [guía de localización](docs/localization.md). El [registro de traducciones](docs/localization-provenance.md) indica qué idiomas necesitan revisión.

## Licencia

RIPDPI está disponible bajo [AGPL-3.0-only](LICENSE) o una [licencia comercial](LICENSING.md). Para contribuir debes aceptar el [acuerdo de licencia para colaboradores](CLA.md).
