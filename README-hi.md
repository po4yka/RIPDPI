<h1 align="center"><img src="assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>Android पर नेटवर्क की जाँच और कनेक्शन का प्रबंधन</strong><br>
  प्रतिक्रिया समय की तुलना करें, पता लगाएँ कि कोई साइट क्यों नहीं खुल रही है और अपने डिवाइस का ट्रैफ़िक नियंत्रित करें।
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>APK डाउनलोड करें</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">सभी रिलीज़</a> ·
  <a href="docs/README.md">दस्तावेज़</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">समस्या की सूचना दें</a>
</p>

<p align="center">Android 8.1+ · रूट एक्सेस की ज़रूरत नहीं · <a href="LICENSING.md">AGPL-3.0 या व्यावसायिक लाइसेंस</a></p>

<p align="center"><a href="README.md">English</a> | <a href="README-ru.md">Русский</a> | <a href="README-es.md">Español</a> | <a href="README-de.md">Deutsch</a> | <a href="README-fr.md">Français</a> | <a href="docs/fa/README.md">فارسی</a> | <a href="README-zh-CN.md">简体中文</a> | <b>हिन्दी</b> | <a href="README-pt-BR.md">Português (Brasil)</a></p>

## स्क्रीनशॉट

<p align="center"><a href="assets/readme/raw/status.png"><img src="assets/readme/cards/01.png" width="164" alt="कनेक्शन की स्थिति — कभी भी विराम दें या डिस्कनेक्ट करें"></a><a href="assets/readme/raw/latency.png"><img src="assets/readme/cards/02.png" width="164" alt="नेटवर्क विश्लेषण — DNS, TCP और QUIC के प्रतिक्रिया समय की तुलना"></a><a href="assets/readme/raw/filtering.png"><img src="assets/readme/cards/03.png" width="164" alt="इंटरनेट प्रोवाइडर की संभावित फ़िल्टरिंग — साइट तक पहुँच और डाउनलोड की गति की जाँच"></a><a href="assets/readme/raw/dns.png"><img src="assets/readme/cards/04.png" width="164" alt="एन्क्रिप्शन वाला DNS रिज़ॉल्वर चुनें"></a><br>
<a href="assets/readme/raw/adaptive.png"><img src="assets/readme/cards/05.png" width="164" alt="अनुकूली फ़ॉलबैक — दोबारा कनेक्ट करने की कोशिश और सफल रूट को याद रखना"></a><a href="assets/readme/raw/server.png"><img src="assets/readme/cards/06.png" width="164" alt="लिंक, QR कोड या कॉन्फ़िगरेशन फ़ाइल से सर्वर जोड़ें"></a><a href="assets/readme/raw/protocols.png"><img src="assets/readme/cards/07.png" width="164" alt="पोस्ट-क्वांटम कुंजी विनिमय — संगत REALITY सर्वर पर X25519 + ML-KEM-768"></a><a href="assets/readme/raw/source.png"><img src="assets/readme/cards/08.png" width="164" alt="GitHub पर खुला स्रोत कोड (AGPL-3.0-only)"></a></p>

## शुरुआत कैसे करें

1. [GitHub Releases](https://github.com/po4yka/RIPDPI/releases/latest) से यूनिवर्सल APK इंस्टॉल करें। दूसरे बिल्ड के लिए [वितरण के माध्यम](docs/distribution.md) देखें।
2. **जाँच → डैशबोर्ड** खोलें और **नेटवर्क जाँचें** पर टैप करें। नेटवर्क की सीधी जाँच से RIPDPI का सक्रिय कनेक्शन कुछ समय के लिए रुक सकता है।
3. **जाँच → स्कैन** में नतीजे देखें। नेटवर्क की तुलना के लिए Wi-Fi और मोबाइल डेटा पर अलग-अलग जाँच करें और फिर **इतिहास** खोलें।

> `main` के **डेवलपमेंट बिल्ड** में ऐसे बदलाव हो सकते हैं जो पुराने संस्करणों के साथ काम न करें। इनमें डेटा माइग्रेशन भी हो सकता है। रोज़मर्रा के इस्तेमाल के लिए प्रकाशित रिलीज़ चुनें।

## आप क्या जाँच सकते हैं

| सवाल | जवाब कहाँ मिलेगा |
| --- | --- |
| साइट खुलने में देर क्यों लगती है? | **जाँच → स्कैन** में DNS, TCP, QUIC और हर साइट का प्रतिक्रिया समय दिखता है। |
| किन स्थितियों में कनेक्शन विफल होता है? | **जाँच → टूल** में साइट की उपलब्धता, डाउनलोड के आकार और HTTPS ट्रांसपोर्ट की तुलना करें। |
| इस नेटवर्क पर कौन सी सेटिंग्स काम करती हैं? | **कनेक्शन** में रणनीतियों की जाँच के नतीजे दिखते हैं। **अनुकूली फ़ॉलबैक** उसी गंतव्य से फिर जुड़ने की कोशिश कर सकता है और सफल रूट याद रख सकता है। |
| पिछली जाँच के बाद क्या बदला? | **इतिहास** में कनेक्शन, डायग्नोस्टिक्स सत्र और इवेंट दिखते हैं। |

फ़िल्टरिंग, सर्वर की गड़बड़ी या नेटवर्क की अस्थायी समस्या से जाँच विफल हो सकती है। सिर्फ़ एक नतीजे से इंटरनेट प्रोवाइडर की नीति का पता नहीं चलता।

## कनेक्शन के मोड

**कनेक्शन** में मोड चुनें। दोनों मोड रिले सर्वर के बिना काम करते हैं।

| मोड | RIPDPI कौन सा ट्रैफ़िक संभालता है |
| --- | --- |
| **पूरा डिवाइस** | Android ट्रैफ़िक को स्थानीय VPN सेवा से भेजता है। ऐप चुनने के लिए स्प्लिट टनलिंग का इस्तेमाल करें। |
| **केवल प्रॉक्सी** | सिर्फ़ उन ऐप का ट्रैफ़िक जिनमें आपने स्थानीय SOCKS5 प्रॉक्सी सेट किया है। |

सीधे कनेक्शन में RIPDPI डिवाइस पर ही ट्रैफ़िक संभालता है और नेटवर्क का सार्वजनिक IP पता वही रहता है। रिले के लिए **कनेक्शन → सर्वर जोड़ें** खोलें और लिंक पेस्ट करें, QR कोड स्कैन करें या WireGuard या AmneziaWG की फ़ाइल आयात करें।

- **DNS** में DoH, DoT, DNSCrypt और DoQ का समर्थन है। [रिज़ॉल्वर की सेटिंग्स](docs/specs/dns-resolver-settings.md) देखें।
- अलग-अलग **रिले प्रोफ़ाइल** में TCP और UDP की क्षमताएँ अलग होती हैं। [समर्थित प्रोटोकॉल](docs/native/README.md#relay-protocols) और [प्रोफ़ाइल आयात करने का तरीका](docs/specs/in-app-import-surfaces.md) देखें।
- **पोस्ट-क्वांटम कुंजी विनिमय** संगत REALITY सर्वर पर उपलब्ध है। क्लाइंट हाइब्रिड X25519 + ML-KEM-768 का प्रस्ताव देता है और ज़रूरत पड़ने पर X25519 पर लौट सकता है। [TLS कुंजी विनिमय](docs/specs/tls-kem-audit-contracts.md) देखें।

## गोपनीयता

RIPDPI जाँच का इतिहास डिवाइस पर रखता है। डिफ़ॉल्ट रूप से यह पैकेट की सामग्री या TLS के गुप्त मान रिकॉर्ड नहीं करता। नेटवर्क की जाँच के दौरान चुने गए परीक्षण सर्वर से संपर्क होता है। रिले का ऑपरेटर उस ट्रैफ़िक को संभालता है जो आप रिले से भेजते हैं।

- **पैकेट कैप्चर** के लिए अलग से सहमति और सक्रिय VPN ज़रूरी हैं। रॉ कैप्चर स्थानीय PCAP फ़ाइलों में रहते हैं। आप संवेदनशील जानकारी हटाकर एक प्रति डायग्नोस्टिक्स आर्काइव से अलग निर्यात कर सकते हैं।
- **अनाम रिपोर्ट** डिफ़ॉल्ट रूप से बंद रहती हैं। इन्हें चालू करने पर रिपोर्ट सक्रिय टनल से जाती हैं। Wi-Fi पर ऐप नेटवर्क की जानकारी के लिए सदस्यता के रिपोर्ट सर्वर से सीधे भी संपर्क कर सकता है। [रिपोर्ट भेजने की प्रक्रिया](docs/specs/field-report-client.md) देखें।

सुरक्षा समस्या की सूचना देने के लिए [निजी तौर पर रिपोर्ट करने के निर्देश](SECURITY.md) देखें।

## स्रोत कोड से बिल्ड बनाएँ

JDK 21, [Android SDK Platform 37.2 और NDK 30.0.16248370](gradle.properties), CMake 4.1.2, Python 3, `just` और `lefthook` इंस्टॉल करें। [निर्धारित Rust टूलचेन और Android लक्ष्य](native/rust/rust-toolchain.toml) इस्तेमाल करें।

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

GitHub का डीबग APK `app/build/outputs/apk/github/debug/` में मिलता है। स्थानीय बिल्ड डिफ़ॉल्ट रूप से होस्ट कंप्यूटर की ABI इस्तेमाल करते हैं।

<details>
<summary>नेटिव निर्भरताएँ और टेस्ट</summary>

Xray प्रोफ़ाइल के लिए [पैच किया हुआ libXray AAR](docs/native/libxray-packaging.md#build) तैयार करें। रिलीज़ बिल्ड और CI में यह ज़रूरी है। इसके बिना स्थानीय डीबग बिल्ड में स्टब इस्तेमाल होता है।

डीबग बिल्ड में Snowflake, obfs4, WebTunnel और Cloudflare के प्रकाशन टूल के लिए भी स्टब लॉन्चर होते हैं। इन घटकों को बनाने के लिए Go और Git इंस्टॉल करें और [स्रोत कोड के निर्धारित संस्करणों](native/pluggable-transports/sources.json) तक पहुँच दें।

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

[बिल्ड का प्रदर्शन](docs/contributor/build-performance.md), [टेस्ट](docs/testing.md) और [स्थानीय नेटवर्क प्रयोगशाला](test-lab/README.md) देखें।

</details>

## दस्तावेज़ और योगदान

- [दस्तावेज़ों की सूची](docs/README.md) · [आर्किटेक्चर](docs/architecture/ARCHITECTURE.md) · [रनटाइम मोड](docs/architecture/RUNTIME_MODES.md)
- [नेटिव मॉड्यूल](docs/native/README.md) · [पैकेट की रणनीतियाँ](docs/packet-strategy-runtime.md) · [JNI अनुबंध](docs/architecture/JNI_CONTRACT.md)
- [रोडमैप](ROADMAP.md) · [डिज़ाइन](DESIGN.md) · [निरंतर एकीकरण](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

अनुवाद जोड़ने या सुधारने के लिए [स्थानीयकरण की गाइड](docs/localization.md) देखें। [अनुवाद का रिकॉर्ड](docs/localization-provenance.md) बताता है कि किन भाषाओं की समीक्षा बाकी है।

## लाइसेंस

RIPDPI [AGPL-3.0-only](LICENSE) या [व्यावसायिक लाइसेंस](LICENSING.md) के तहत उपलब्ध है। योगदान देने के लिए [योगदानकर्ता लाइसेंस समझौता](CLA.md) स्वीकार करना ज़रूरी है।
