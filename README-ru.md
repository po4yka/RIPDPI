<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Диагностика сети и управление подключением на Android</strong><br>
  Сравнивайте время отклика, выясняйте, почему сайт не открывается, и управляйте трафиком на устройстве.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>Скачать APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">Все версии</a> ·
  <a href="docs/README.md">Документация</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">Сообщить об ошибке</a>
</p>

<p align="center">Android 8.1+ · Root-доступ не нужен · <a href="LICENSING.md">AGPL-3.0 или коммерческая лицензия</a></p>

<p align="center"><a href="README.md">English</a> | <b>Русский</b> | <a href="README-es.md">Español</a> | <a href="README-de.md">Deutsch</a> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <a href="README-hi.md">हिन्दी</a> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## Скриншоты

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="Состояние подключения — пауза и отключение"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="Анализ сети — сравнение времени отклика DNS, TCP и QUIC"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="Проверка возможных ограничений провайдера — доступность сайтов и скорость загрузки"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="Выбор DNS-сервера с шифрованием"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="Адаптивный резерв — повторное подключение и сохранение рабочего маршрута"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="Добавление сервера по ссылке, QR-коду или файлу конфигурации"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="Постквантовый обмен ключами — X25519 + ML-KEM-768 на совместимых серверах REALITY"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="Открытый исходный код на GitHub (AGPL-3.0-only)"></a></p>

## С чего начать

1. Установите универсальный APK из [релизов на GitHub](https://github.com/po4yka/RIPDPI/releases/latest). Другие сборки перечислены в разделе [«Каналы распространения»](docs/distribution.md).
2. Откройте **Диагностика → Панель** и нажмите **Проверить сеть**. Проверка сети напрямую может временно прервать активное подключение RIPDPI.
3. Посмотрите результаты в разделе **Диагностика → Сканирование**. Чтобы сравнить сети, повторите проверку по Wi-Fi и через мобильную сеть, затем откройте раздел **«История»**.

> **Сборки из ветки `main`** могут содержать несовместимые изменения и миграции данных. Для повседневного использования выберите опубликованный релиз.

## Что можно проверить

| Вопрос | Где искать ответ |
| --- | --- |
| Почему сайт медленно загружается? | В разделе **Диагностика → Сканирование** видно время отклика DNS, TCP, QUIC и отдельных сайтов. |
| При каких условиях возникают сбои? | В разделе **Диагностика → Инструменты** можно сравнить доступность сайтов, объёмы загрузки и способы передачи данных по HTTPS. |
| Какие настройки подходят для этой сети? | В разделе **«Подключение»** есть результаты проверки стратегий. Функция **«Адаптивный резерв»** может повторить попытку соединения и запомнить рабочий маршрут. |
| Что изменилось с прошлой проверки? | В разделе **«История»** собраны подключения, сеансы диагностики и события. |

Проверка может завершиться неудачно из-за фильтрации, ошибки сервера или временных неполадок в сети. По одному результату нельзя судить о политике провайдера.

## Режимы подключения

Выберите режим в разделе **«Подключение»**. Оба режима работают без промежуточного сервера.

| Режим | Какой трафик обрабатывает RIPDPI |
| --- | --- |
| **Всё устройство** | Android направляет трафик через локальную службу VPN. Раздельное туннелирование позволяет выбрать приложения. |
| **Только прокси** | Только трафик приложений, в которых настроен локальный прокси SOCKS5. |

При прямом подключении RIPDPI обрабатывает трафик на устройстве. Внешний IP-адрес сети сохраняется. Чтобы подключить промежуточный сервер, откройте **Подключение → Добавить сервер** и вставьте ссылку, отсканируйте QR-код или импортируйте файл WireGuard или AmneziaWG.

- **DNS** поддерживает DoH, DoT, DNSCrypt и DoQ. Подробнее в [настройках DNS](docs/specs/dns-resolver-settings.md).
- **Профили промежуточных серверов** различаются по поддержке TCP и UDP. См. [список протоколов](docs/native/README.md#relay-protocols) и [импорт профилей](docs/specs/in-app-import-surfaces.md).
- **Постквантовый обмен ключами** доступен с совместимыми серверами REALITY. Клиент предлагает гибридный вариант X25519 + ML-KEM-768 и при необходимости может перейти на X25519. Подробнее об [обмене ключами в TLS](docs/specs/tls-kem-audit-contracts.md).

## Конфиденциальность

RIPDPI хранит историю диагностики на устройстве. По умолчанию приложение не записывает содержимое пакетов и секреты TLS. При проверке сети оно обращается к выбранным тестовым узлам. Оператор промежуточного сервера обрабатывает трафик, который вы направляете через него.

- **Захват пакетов** требует отдельного согласия и активного VPN. Исходные данные остаются в локальных файлах PCAP. Копию без чувствительных данных можно экспортировать отдельно от архива диагностики.
- **Анонимные отчёты** по умолчанию отключены. Если вы их включите, приложение отправит отчёты через активный туннель. При подключении по Wi-Fi оно также может напрямую запросить сведения о сети у сервера отчётов из подписки. Подробнее об [отправке отчётов](docs/specs/field-report-client.md).

Об уязвимостях сообщайте [конфиденциально по инструкции](SECURITY.md).

## Сборка из исходного кода

Установите JDK 21, [Android SDK Platform 37.2 и NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` и `lefthook`. Используйте [указанную версию Rust и целевые платформы Android](native/rust/rust-toolchain.toml).

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

Отладочный APK для GitHub появится в `app/build/outputs/apk/github/debug/`. По умолчанию локальная сборка использует ABI компьютера, на котором она выполняется.

<details>
<summary>Нативные зависимости и тесты</summary>

Для профилей Xray подготовьте [AAR с исправлениями libXray](docs/native/libxray-packaging.md#build). Он обязателен для релизных сборок и CI. В локальной отладочной сборке без AAR используется заглушка.

В отладочных сборках также используются заглушки для запуска Snowflake, obfs4, WebTunnel и утилиты публикации Cloudflare. Чтобы собрать эти компоненты, установите Go и Git и обеспечьте доступ к [зафиксированным версиям исходного кода](native/pluggable-transports/sources.json).

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

См. [ускорение сборки](docs/contributor/build-performance.md), [тестирование](docs/testing.md) и [локальную сетевую лабораторию](test-lab/README.md).

</details>

## Документация и участие в проекте

- [Содержание документации](docs/README.md) · [Архитектура](docs/architecture/ARCHITECTURE.md) · [Режимы работы](docs/architecture/RUNTIME_MODES.md)
- [Нативные модули](docs/native/README.md) · [Стратегии обработки пакетов](docs/packet-strategy-runtime.md) · [Контракт JNI](docs/architecture/JNI_CONTRACT.md)
- [Планы развития](ROADMAP.md) · [Дизайн](DESIGN.md) · [Непрерывная интеграция](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

Чтобы добавить или улучшить перевод, откройте [руководство по локализации](docs/localization.md). В [реестре переводов](docs/localization-provenance.md) указано, какие языки ещё требуют проверки.

## Лицензия

RIPDPI доступен по лицензии [AGPL-3.0-only](LICENSE) или [коммерческой лицензии](LICENSING.md). Для участия в разработке необходимо принять [соглашение с участником проекта](CLA.md).
