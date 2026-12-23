<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Diagnostic réseau et gestion des connexions sur Android</strong><br>
  Comparez les temps de réponse, identifiez les causes d’un échec de chargement et gérez le trafic de votre appareil.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>Télécharger l’APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">Toutes les versions</a> ·
  <a href="docs/README.md">Documentation</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">Signaler un problème</a>
</p>

<p align="center">Android 8.1+ · Accès root non requis · <a href="LICENSING.md">AGPL-3.0 ou licence commerciale</a></p>

<p align="center"><a href="README.md">English</a> | <a href="README-ru.md">Русский</a> | <a href="README-es.md">Español</a> | <a href="README-de.md">Deutsch</a> | <b>Français</b> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <a href="README-hi.md">हिन्दी</a> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## Captures d’écran

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="État de la connexion — mise en pause ou déconnexion"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="Analyse du réseau — temps de réponse DNS, TCP et QUIC"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="Filtrage éventuel du fournisseur d’accès — disponibilité des sites et débit de téléchargement"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="Choix d’un résolveur DNS avec chiffrement"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="Repli adaptatif — nouvelles tentatives et mémorisation des routes qui fonctionnent"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="Ajout d’un serveur par lien, code QR ou fichier de configuration"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="Échange de clés post-quantique — X25519 + ML-KEM-768 sur les serveurs REALITY compatibles"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="Code source ouvert sur GitHub (AGPL-3.0-only)"></a></p>

## Premiers pas

1. Installez l’APK universel depuis [GitHub Releases](https://github.com/po4yka/RIPDPI/releases/latest). Consultez les [canaux de distribution](docs/distribution.md) pour les autres versions.
2. Ouvrez **Diagnostics → Tableau de bord** et appuyez sur **Vérifier le réseau**. Un test direct du réseau peut interrompre temporairement une connexion RIPDPI active.
3. Consultez les résultats dans **Diagnostics → Analyse**. Pour comparer les réseaux, refaites le test en Wi-Fi et sur le réseau mobile, puis ouvrez **Historique**.

> Les **versions de développement** issues de `main` peuvent inclure des changements incompatibles et des migrations de données. Pour un usage quotidien, choisissez une version publiée.

## Points à vérifier

| Question | Où chercher la réponse |
| --- | --- |
| Pourquoi un site se charge-t-il lentement ? | **Diagnostics → Analyse** affiche les temps de réponse pour DNS, TCP, QUIC et chaque site. |
| Dans quelles conditions la connexion échoue-t-elle ? | **Diagnostics → Outils** permet de comparer la disponibilité des sites, les volumes téléchargés et les transports HTTPS. |
| Quels réglages fonctionnent sur ce réseau ? | **Connexion** affiche les résultats des tests de stratégie. La fonction **Repli adaptatif** peut réessayer de joindre une destination et retenir la route qui fonctionne. |
| Qu’est-ce qui a changé depuis le dernier test ? | **Historique** répertorie les connexions, les sessions de diagnostic et les événements. |

Un échec peut provenir d’un filtrage, d’une erreur du serveur ou d’un problème réseau temporaire. Un seul résultat ne suffit pas à établir la politique de votre fournisseur d’accès.

## Modes de connexion

Choisissez un mode dans **Connexion**. Les deux modes fonctionnent sans serveur relais.

| Mode | Trafic traité par RIPDPI |
| --- | --- |
| **Tout l'appareil** | Android dirige le trafic vers le service VPN local. Utilisez le tunnel fractionné pour sélectionner les applications. |
| **Proxy uniquement** | Uniquement le trafic des applications configurées pour utiliser le proxy SOCKS5 local. |

En connexion directe, RIPDPI traite le trafic sur l’appareil et conserve l’adresse IP publique du réseau. Pour utiliser un relais, ouvrez **Connexion → Ajouter un serveur**, puis collez un lien, scannez un code QR ou importez un fichier WireGuard ou AmneziaWG.

- **DNS** prend en charge DoH, DoT, DNSCrypt et DoQ. Consultez les [réglages du résolveur](docs/specs/dns-resolver-settings.md).
- Les **profils de relais** diffèrent par leur prise en charge de TCP et d’UDP. Consultez les [protocoles compatibles](docs/native/README.md#relay-protocols) et [l’importation de profils](docs/specs/in-app-import-surfaces.md).
- L’**échange de clés post-quantique** est disponible avec les serveurs REALITY compatibles. Le client propose le mécanisme hybride X25519 + ML-KEM-768 et peut revenir à X25519. Voir [l’échange de clés TLS](docs/specs/tls-kem-audit-contracts.md).

## Confidentialité

RIPDPI conserve l’historique des diagnostics sur l’appareil. Par défaut, l’application n’enregistre ni le contenu des paquets ni les secrets TLS. Les tests contactent les destinations sélectionnées. Si vous utilisez un relais, son opérateur traite le trafic que vous lui confiez.

- La **capture de paquets** nécessite un consentement distinct et un VPN actif. Les captures brutes restent dans des fichiers PCAP locaux. Vous pouvez exporter une copie sans données sensibles séparément de l’archive de diagnostic.
- Les **rapports anonymes** sont désactivés par défaut. Si vous les activez, ils transitent par le tunnel actif. En Wi-Fi, l’application peut aussi contacter directement le serveur de rapports de l’abonnement pour obtenir des informations sur le réseau. Voir [l’envoi de rapports](docs/specs/field-report-client.md).

Pour signaler une faille de sécurité, suivez la [procédure de signalement confidentiel](SECURITY.md).

## Compilation à partir du code source

Installez JDK 21, [Android SDK Platform 37.2 et NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` et `lefthook`. Utilisez la [chaîne d’outils Rust et les cibles Android indiquées](native/rust/rust-toolchain.toml).

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

L’APK de débogage pour GitHub se trouve dans `app/build/outputs/apk/github/debug/`. Par défaut, les compilations locales utilisent l’ABI de la machine hôte.

<details>
<summary>Dépendances natives et tests</summary>

Pour les profils Xray, préparez [l’AAR corrigé de libXray](docs/native/libxray-packaging.md#build). Les versions de distribution et l’intégration continue l’exigent. En son absence, la compilation locale de débogage utilise un substitut.

Les versions de débogage utilisent aussi des lanceurs factices pour Snowflake, obfs4, WebTunnel et l’outil de publication Cloudflare. Pour compiler ces composants, installez Go et Git et autorisez l’accès aux [versions fixées des sources](native/pluggable-transports/sources.json).

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

Consultez les [performances de compilation](docs/contributor/build-performance.md), les [tests](docs/testing.md) et le [laboratoire réseau local](test-lab/README.md).

</details>

## Documentation et contributions

- [Index de la documentation](docs/README.md) · [Architecture](docs/architecture/ARCHITECTURE.md) · [Modes d’exécution](docs/architecture/RUNTIME_MODES.md)
- [Modules natifs](docs/native/README.md) · [Stratégies de traitement des paquets](docs/packet-strategy-runtime.md) · [Contrat JNI](docs/architecture/JNI_CONTRACT.md)
- [Feuille de route](ROADMAP.md) · [Conception](DESIGN.md) · [Intégration continue](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

Pour ajouter ou améliorer une traduction, suivez le [guide de localisation](docs/localization.md). Le [registre des traductions](docs/localization-provenance.md) indique les langues qui restent à relire.

## Licence

RIPDPI est disponible sous [AGPL-3.0-only](LICENSE) ou sous [licence commerciale](LICENSING.md). Toute contribution nécessite l’acceptation de [l’accord de licence des contributeurs](CLA.md).
