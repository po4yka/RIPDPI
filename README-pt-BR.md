<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Diagnóstico de rede e controle de conexões no Android</strong><br>
  Compare tempos de resposta, descubra por que um site não abre e gerencie o tráfego no seu dispositivo.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>Baixar APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">Todas as versões</a> ·
  <a href="docs/README.md">Documentação</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">Relatar um problema</a>
</p>

<p align="center">Android 8.1+ · Dispensa acesso root · <a href="LICENSING.md">AGPL-3.0 ou licença comercial</a></p>

<p align="center"><a href="README.md">English</a> | <a href="README-ru.md">Русский</a> | <a href="README-es.md">Español</a> | <a href="README-de.md">Deutsch</a> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <a href="README-hi.md">हिन्दी</a> | <b>Português (Brasil)</b></p>

## Capturas de tela

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="Estado da conexão — pausa ou desconexão"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="Análise de rede — tempos de resposta de DNS, TCP e QUIC"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="Possível filtragem pelo provedor — acesso a sites e velocidade de download"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="Escolha de um servidor DNS com criptografia"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="Fallback adaptativo — novas tentativas e registro de rotas que funcionam"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="Adição de servidor por link, código QR ou arquivo de configuração"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="Troca de chaves pós-quântica — X25519 + ML-KEM-768 em servidores REALITY compatíveis"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="Código aberto no GitHub (AGPL-3.0-only)"></a></p>

## Primeiros passos

1. Instale o APK universal disponível nas [versões do GitHub](https://github.com/po4yka/RIPDPI/releases/latest). Para outras opções, consulte os [canais de distribuição](docs/distribution.md).
2. Abra **Diagnóstico → Painel** e toque em **Verificar rede**. Um teste direto da rede pode interromper temporariamente uma conexão ativa do RIPDPI.
3. Consulte os resultados em **Diagnóstico → Varredura**. Para comparar redes, repita o teste no Wi-Fi e nos dados móveis e abra o **Histórico**.

> As **versões de desenvolvimento** da branch `main` podem incluir mudanças incompatíveis e migrações de dados. Para o uso diário, escolha uma versão publicada.

## O que você pode verificar

| Pergunta | Onde consultar |
| --- | --- |
| Por que um site demora para carregar? | **Diagnóstico → Varredura** mostra os tempos de resposta de DNS, TCP, QUIC e de cada site. |
| Quando as conexões falham? | **Diagnóstico → Ferramentas** permite comparar a disponibilidade dos sites, os tamanhos dos downloads e os transportes HTTPS. |
| Quais configurações funcionam nesta rede? | **Conexão** mostra os resultados dos testes de estratégias. O **Fallback adaptativo** pode tentar acessar o destino novamente e guardar a rota que funcionou. |
| O que mudou desde o último teste? | O **Histórico** lista conexões, sessões de diagnóstico e eventos. |

Um teste pode falhar por filtragem, erro do servidor ou problema temporário na rede. Um único resultado não permite determinar a política do provedor de internet.

## Modos de conexão

Escolha um modo em **Conexão**. Os dois funcionam sem servidor de retransmissão.

| Modo | Tráfego processado pelo RIPDPI |
| --- | --- |
| **Dispositivo inteiro** | O Android encaminha o tráfego pelo serviço de VPN local. Use o tunelamento dividido para escolher os aplicativos. |
| **Somente proxy** | Apenas o tráfego dos aplicativos configurados para usar o proxy SOCKS5 local. |

Na conexão direta, o RIPDPI processa o tráfego no dispositivo e mantém o endereço IP público da rede. Para usar um servidor de retransmissão, abra **Conexão → Adicionar servidor** e cole um link, leia um código QR ou importe um arquivo do WireGuard ou do AmneziaWG.

- **DNS** oferece suporte a DoH, DoT, DNSCrypt e DoQ. Veja as [configurações do resolvedor](docs/specs/dns-resolver-settings.md).
- Os **perfis de retransmissão** variam quanto ao suporte a TCP e UDP. Veja os [protocolos compatíveis](docs/native/README.md#relay-protocols) e a [importação de perfis](docs/specs/in-app-import-surfaces.md).
- A **troca de chaves pós-quântica** está disponível com servidores REALITY compatíveis. O cliente propõe o esquema híbrido X25519 + ML-KEM-768 e pode recorrer ao X25519. Veja a [troca de chaves TLS](docs/specs/tls-kem-audit-contracts.md).

## Privacidade

O RIPDPI mantém o histórico de diagnóstico no dispositivo. Por padrão, não registra o conteúdo dos pacotes nem os segredos do TLS. Os testes de rede acessam os destinos selecionados. O operador de um servidor de retransmissão processa o tráfego que você envia por ele.

- A **captura de pacotes** exige consentimento específico e uma VPN ativa. As capturas brutas ficam em arquivos PCAP locais. Você pode exportar uma cópia sem dados sensíveis separadamente do arquivo de diagnóstico.
- Os **relatórios anônimos** vêm desativados por padrão. Se você os ativar, eles passam pelo túnel ativo. No Wi-Fi, o aplicativo também pode consultar diretamente o servidor de relatórios da assinatura para obter informações da rede. Veja o [envio de relatórios](docs/specs/field-report-client.md).

Para comunicar falhas de segurança, siga as [instruções de comunicação privada](SECURITY.md).

## Compilação a partir do código-fonte

Instale o JDK 21, [Android SDK Platform 37.2 e NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` e `lefthook`. Use a [versão indicada das ferramentas Rust e os alvos Android especificados](native/rust/rust-toolchain.toml).

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

O APK de depuração para o GitHub fica em `app/build/outputs/apk/github/debug/`. Por padrão, a compilação local usa a ABI da máquina em que é executada.

<details>
<summary>Dependências nativas e testes</summary>

Para perfis Xray, prepare o [AAR da libXray com as correções](docs/native/libxray-packaging.md#build). Ele é obrigatório nas versões de distribuição e na integração contínua. Na ausência do AAR, a compilação local de depuração usa um substituto.

As versões de depuração também usam inicializadores simulados para Snowflake, obfs4, WebTunnel e a ferramenta de publicação da Cloudflare. Para compilar esses componentes, instale Go e Git e permita o acesso às [versões fixadas do código-fonte](native/pluggable-transports/sources.json).

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

Veja [desempenho da compilação](docs/contributor/build-performance.md), [testes](docs/testing.md) e [laboratório de rede local](test-lab/README.md).

</details>

## Documentação e contribuições

- [Índice da documentação](docs/README.md) · [Arquitetura](docs/architecture/ARCHITECTURE.md) · [Modos de execução](docs/architecture/RUNTIME_MODES.md)
- [Módulos nativos](docs/native/README.md) · [Estratégias de processamento de pacotes](docs/packet-strategy-runtime.md) · [Contrato JNI](docs/architecture/JNI_CONTRACT.md)
- [Plano de desenvolvimento](ROADMAP.md) · [Design](DESIGN.md) · [Integração contínua](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

Para adicionar ou melhorar uma tradução, siga o [guia de localização](docs/localization.md). O [registro de traduções](docs/localization-provenance.md) indica quais idiomas ainda precisam de revisão.

## Licença

O RIPDPI está disponível sob a [AGPL-3.0-only](LICENSE) ou uma [licença comercial](LICENSING.md). Para contribuir, é preciso aceitar o [acordo de licença do colaborador](CLA.md).
