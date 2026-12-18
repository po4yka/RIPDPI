<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Android 网络诊断与连接管理</strong><br>
  比较响应时间，排查网站无法打开的原因，管理设备上的网络流量。
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>下载 APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">所有版本</a> ·
  <a href="docs/README.md">文档</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">反馈问题</a>
</p>

<p align="center">Android 8.1+ · 无需 root 权限 · <a href="LICENSING.md">AGPL-3.0 或商业许可</a></p>

<p align="center"><a href="README.md">English</a> | <a href="README-ru.md">Русский</a> | <a href="README-es.md">Español</a> | <a href="README-de.md">Deutsch</a> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <b>简体中文</b> | <a href="README-hi.md">हिन्दी</a> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## 应用截图

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="连接状态 — 随时暂停或断开连接"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="网络分析 — 比较 DNS、TCP 和 QUIC 的响应时间"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="排查运营商可能采取的过滤措施 — 测试网站可访问性和下载速度"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="选择支持加密的 DNS 解析器"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="自适应回退 — 重试失败的连接并记住可用路径"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="通过链接、二维码或配置文件添加服务器"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="后量子密钥交换 — 在兼容的 REALITY 服务器上使用 X25519 + ML-KEM-768"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="在 GitHub 上查看开放源代码（AGPL-3.0-only）"></a></p>

## 快速上手

1. 从 [GitHub 发布页](https://github.com/po4yka/RIPDPI/releases/latest)安装通用 APK。如需其他构建版本，请查看[分发渠道](docs/distribution.md)。
2. 打开 **诊断 → 仪表板**，点按 **检查网络**。直接测试网络可能会暂时中断当前的 RIPDPI 连接。
3. 在 **诊断 → 扫描** 中查看结果。要比较不同网络，请分别使用 Wi-Fi 和移动数据进行测试，然后打开 **历史**。

> `main` 分支的**开发版本**可能包含不兼容的变更和数据迁移。日常使用请选用正式发布的版本。

## 可以检查哪些问题

| 问题 | 查看位置 |
| --- | --- |
| 为什么网站加载缓慢？ | **诊断 → 扫描** 显示 DNS、TCP、QUIC 以及各网站的响应时间。 |
| 在哪些情况下会连接失败？ | 在 **诊断 → 工具** 中可以比较网站的可访问性、下载大小和 HTTPS 传输方式。 |
| 哪些设置适合当前网络？ | **连接** 显示策略测试结果。**自适应回退** 可以重新尝试连接目标，并记住可用路径。 |
| 上次检查后发生了哪些变化？ | **历史** 列出连接、诊断会话和事件。 |

检查失败可能是由网络过滤、服务器错误或临时网络故障引起的。仅凭一次检查无法判断网络运营商的策略。

## 连接模式

在 **连接** 中选择模式。两种模式均可在没有中继服务器的情况下使用。

| 模式 | RIPDPI 处理的流量 |
| --- | --- |
| **整台设备** | Android 将流量转入本地 VPN 服务。可通过分应用隧道设置选择应用。 |
| **仅代理** | 仅处理已配置为使用本地 SOCKS5 代理的应用流量。 |

直接连接时，RIPDPI 在设备上处理流量，保留当前网络的公网 IP 地址。如需使用中继，请打开 **连接 → 添加服务器**，粘贴链接、扫描二维码或导入 WireGuard 或 AmneziaWG 文件。

- **DNS** 支持 DoH、DoT、DNSCrypt 和 DoQ。详见[解析器设置](docs/specs/dns-resolver-settings.md)。
- 不同的**中继配置**对 TCP 和 UDP 的支持有所不同。详见[支持的协议](docs/native/README.md#relay-protocols)和[配置导入](docs/specs/in-app-import-surfaces.md)。
- 兼容的 REALITY 服务器支持**后量子密钥交换**。客户端提供 X25519 + ML-KEM-768 混合方案，也可回退到 X25519。详见 [TLS 密钥交换](docs/specs/tls-kem-audit-contracts.md)。

## 隐私

RIPDPI 将诊断记录保存在设备上，默认不记录数据包内容或 TLS 机密信息。网络检查会访问选定的测试目标。如果使用中继，中继运营方会处理经其转发的流量。

- **抓包**需要单独授权，并要求 VPN 处于连接状态。原始数据保留在本地 PCAP 文件中。脱敏副本可以与诊断归档分开导出。
- **匿名报告**默认关闭。启用后，报告通过当前隧道发送。使用 Wi-Fi 时，应用还可能直接访问订阅指定的报告服务器，以获取网络信息。详见[报告发送机制](docs/specs/field-report-client.md)。

如发现安全问题，请按照[私下报告指南](SECURITY.md)提交。

## 从源码构建

安装 JDK 21、[Android SDK Platform 37.2 和 NDK 30.0.16248370](gradle.properties)、CMake 4.1.2、Python 3、`just` 和 `lefthook`。请使用[指定的 Rust 工具链和 Android 编译目标](native/rust/rust-toolchain.toml)。

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

GitHub 调试版 APK 位于 `app/build/outputs/apk/github/debug/`。本地构建默认使用主机的 ABI。

<details>
<summary>原生依赖与测试</summary>

如需使用 Xray 配置，请准备[已应用补丁的 libXray AAR](docs/native/libxray-packaging.md#build)。发布构建和持续集成必须使用此文件。本地调试构建在缺少 AAR 时使用占位实现。

调试构建还会为 Snowflake、obfs4、WebTunnel 和 Cloudflare 发布工具使用占位启动器。要构建这些组件，请安装 Go 和 Git，并允许访问[指定版本的源码](native/pluggable-transports/sources.json)。

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

另请参阅[构建性能](docs/contributor/build-performance.md)、[测试](docs/testing.md)和[本地网络实验室](test-lab/README.md)。

</details>

## 文档与贡献

- [文档目录](docs/README.md) · [架构](docs/architecture/ARCHITECTURE.md) · [运行模式](docs/architecture/RUNTIME_MODES.md)
- [原生模块](docs/native/README.md) · [数据包处理策略](docs/packet-strategy-runtime.md) · [JNI 接口约定](docs/architecture/JNI_CONTRACT.md)
- [路线图](ROADMAP.md) · [设计](DESIGN.md) · [持续集成](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

要新增或改进翻译，请参阅[本地化指南](docs/localization.md)。[翻译记录](docs/localization-provenance.md)列出了仍需审核的语言。

## 许可证

RIPDPI 采用 [AGPL-3.0-only](LICENSE) 或[商业许可](LICENSING.md)。提交贡献前须同意[贡献者许可协议](CLA.md)。
