# Localization provenance & review ledger

This ledger records, per locale, the source revision the translation was
verified against, key-parity status, translation origin (human vs. machine),
and reviewer sign-off. It is the audit trail behind the
[localization pipeline](localization.md).

Update this ledger in the same PR that lands or refreshes a locale.

## Review ledger

Structural revalidation date: **2026-07-14**. `app/src/main/res/values/strings.xml` contains 4,005 translatable `<string>` entries plus 17 `<plurals>` entries; `diagnostics_fallbacks.xml` and `diagnostics_initial_states.xml` contribute another 41 translated strings, for 4,063 app keys. `core/service/src/main/res/values/strings.xml` contributes 4 more, for 4,067 translated keys across both modules. The app has 47 technical entries marked `translatable="false"`, and the service module has 2; these 49 entries are intentionally excluded from locale resources. Every shipped locale has structural key parity across every XML file in its resource directory. This revalidation checks XML/key structure only; it does not replace the linguistic review dates below.

| Locale | Resource dir | Keys | Missing | Origin | MT-origin | Reviewer | Review date |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Russian (ru) | `values-ru/` | 4063 | 0 | pre-existing | unknown | Nikita Pochaev (maintainer) | 2026-05-30 |
| Spanish (es) | `values-es/` | 4063 | 0 | pre-existing | unknown | Nikita Pochaev (maintainer) | 2026-05-30 |
| German (de) | `values-de/` (all XML files) | 5010 | 0 | **pre-existing; AI-authored audited corrections** | **yes for corrections** | Native-speaker review pending for this update | — |
| French (fr) | `values-fr/` | 4063 | 0 | pre-existing | unknown | Nikita Pochaev (maintainer) | 2026-05-30 |
| Persian (fa) | `values-fa/` (all app and service XML files) | 5283 | 0 | **pre-existing; AI-authored audited corrections** | **yes for corrections** | Native-speaker review pending for this update | — |
| Arabic (ar) | `values-ar/` (all app and service XML files) | 5085 | 0 | **machine-translated; AI-authored audited corrections** | **yes** | Native-speaker review pending for this update | — |
| Simplified Chinese (zh-CN) | `values-zh-rCN/` | 4063 | 0 | pre-existing | unknown | Nikita Pochaev (maintainer) | 2026-05-30 |
| Hindi (hi) | `values-hi/` (all XML files) | 4948 | 0 | **machine-translated; audited corrections** | **yes** | Native-speaker review pending | — |
| Brazilian Portuguese (pt-BR) | `values-pt-rBR/` (all app and service XML files) | 5027 | 0 | **machine-translated; AI-authored audited corrections** | **yes** | Native-speaker review pending for this update | — |

Structural revalidation for `pt-BR` (2026-08-25): source grew since the 2026-07-14 pass; the current source set is 4,129 unique translated keys across `app` (4,112 translatable `<string>` entries plus 16 `<plurals>` in `values/strings.xml`, plus 67 keys across the actuator/home-diagnostics/initial-states/fallbacks/archive-disclosure topical files), with `core/service` contributing 4 more. The pt-BR locale was generated against this exact tree and passes `scripts/ci/check-locale-parity.sh` with 0 missing keys.

`core/service` strings (4 translatable) mirror the same locales with 0 missing keys.

### Sign-off

The recorded maintainer sign-off applies to the locale snapshots and dates shown above; it does not imply that strings added later have received a new linguistic pass. Key parity is enforced continuously by
Android lint (`MissingTranslation severity="error"`) and the
[CI export gate](localization.md#ci-export-gate).

### MT-origin disclosure (Arabic)

The Arabic (`ar`) locale was produced by machine translation into Modern
Standard Arabic and reviewed by the maintainer for structural correctness
(placeholder/entity preservation, RTL rendering, key parity). It has **not**
yet had a native-speaker linguistic pass. This is disclosed here and in the
`values-ar/strings.xml` header comment so a future native reviewer (and the
Play Store Data Safety / QA trail) can see the provenance. Native-speaker
review of `ar` is tracked as follow-up; it does not block the locale shipping,
which is the maintainer's explicit decision for first-wave Arabic coverage.

Hindi (`hi`) is machine-translated and structurally complete across its XML files; a native-speaker linguistic review is still pending.

## Hindi and shared presentation corrections — 2026-10-13

The audit baseline is `17172d4a1fe3bfc02faf6366efad868da2ad3dce`.
The change corrects 63 active and seven unused Hindi resource entries.
It also corrects 42 stale profile-editor references in English, German,
French, Persian, Arabic, and Brazilian Portuguese. These references now
use the current editor name.
It translates 46 descriptive settings array labels, two settings literals,
and 21 known diagnostic and built-in host-pack texts. The shared labels
use 45 new keys in all ten locales. Technical option values, array order,
raw evidence, and custom host-pack descriptions remain exact. Catalog dates
read the selected app locale after language changes. Known PT captions
also update when the app language changes and the probe result is retained.
The shared option reader preserves numeric values through Android typed
resources. The final app set has 4,948 strings and 23 plural resources;
the source string manifest has 4,958 keys across app and service.
Three disputed DNS
terms remain unchanged pending technical Hindi review.

The corrections and new translations were authored with an AI assistant.
Resource contracts and behavioral tests provide local evidence; they do not
record a new maintainer or native-speaker sign-off. Verification for
`UIX-1791880509070975` is recorded in
`openspec/changes/fix-audited-hindi-localization/verification.md` at repository
revision `7d9364421d`.

### Full Hindi review — 2026-12-23

The review baseline is `ff7035adee`. The review compared every Hindi string
in `app`, `core/detection`, and `core/service` with its English source. It also
compared `README-hi.md` with `README.md`. The change corrects 2,448 resource
values and does not add or remove a key.

The corrections include wrong meanings, privacy and security statements that
said more than the English source, literal translations, grammar, spelling, and
different translations of the same term. The three disputed DNS terms stay
unchanged.

Kotlin tests pin the exact value of thirteen diagnostic texts. A follow-up
change compared these texts with the English source. It corrects ten texts and
the related test values. Three texts stay unchanged because they are correct:
`diagnostics_dpi_failure_tls_handshake_failure`, `diagnostics_pt_no_detail`, and
`diagnostics_tcp16_row_detected`.

An AI assistant wrote these corrections. Native-speaker review is pending.

### MT-origin disclosure (Brazilian Portuguese)

The Brazilian Portuguese (`pt-BR`) locale was produced by machine translation
into natural Brazilian Portuguese and validated structurally (key parity,
format-specifier and escape preservation, plural quantity sets, pinned canon
terms asserted by `TerminologyCanonTest`, glossary do-not-translate tokens kept
verbatim). It has **not** yet had a native-speaker linguistic pass; this is
disclosed here and in the `values-pt-rBR/strings.xml` header comment.
Native-speaker review of `pt-BR` is tracked as follow-up and does not block the
locale shipping.

## Russian audit corrections (2026-10-12)

The source baseline was `15b634db6d68a152957d388ddcbce83cc0b9f539`.
This pass corrected 147 existing Russian strings from the confirmed audit.
It covers sensitive-settings warnings, permission privacy text, action labels,
update and profile-sharing flows, technical meanings, and browser remediation.
It also moves runtime event counts and active-session counts to Android plurals.

The new diagnostic presentation resources have translations in all ten locales.
The translated source set now has 4,848 app entries (4,827 strings and 21 plural
resources) and 11 service entries (10 strings and one plural resource).
The source string manifest has 4,837 keys. These counts exclude resources marked
`translatable="false"` and the separate Quick Connect resource set.

The new translations were authored with an AI assistant. XML structure, key
parity, format arguments, Russian plural categories, and the audited safety and
action meanings were checked locally. The resource regression suite has four
passing tests; it reports 11 failures against the source baseline. This entry
does not record a new maintainer or native-speaker sign-off for other locales.
It does not claim a device test or a full linguistic review of the app.

### Full Russian review (2026-12-23)

The source baseline was `ff7035adee`. This pass compared all Russian strings,
`README-ru.md`, and the Russian store copy with the English source. It corrected
977 values under 921 keys. A plural category counts as one value.

The corrections cover these areas:

- Privacy text. Redacted copies and archives are now "очищенные". The earlier
  text could promise anonymous data, or a copy without sensitive data.
- Lost or changed meanings, literal translations, and incorrect grammar.
- One term for each concept. The text uses "реле" for a relay, "сеанс" for a
  session, "служба" for an Android service, "журнал" for a log, "фейковый" for a
  fake packet, "набор стратегий" for a strategy pack, and "замер" for a sample.

The keys, format arguments, and markup did not change. Three values stay
because Kotlin tests pin them: `diagnostics_dns_encrypted_unavailable`,
`diagnostics_tool_state_idle`, and `config_chain_step_split_label`. The
"Победитель" titles in the strategy report also stay for this reason.

The corrections were authored with an AI assistant. This entry does not record a
native-speaker review, a device test, or new screenshots.

## Chinese audit corrections (2026-10-12)

The source baseline was `76169878cae9b947e58140d2a2d788dbaf7466bc`.
This pass corrected 116 active Chinese resource entries from the confirmed audit,
plus the dormant redaction message and the Quick Connect tile label. It preserves
credential warnings, explicit-export consent, capture retention, protocol tokens,
and the visible names of recovery actions.

The diagnostic tool and connection-state presentation adds 57 source strings.
Each has a translation in all ten locales. The source set now has 4,905 app
entries (4,884 strings and 21 plural resources), 11 service entries (10 strings
and one plural resource), and 15 separate Quick Connect strings. The source
string manifest has 4,894 keys; it excludes plurals and the Quick Connect set.

The corrections and new translations were authored with an AI assistant.
Resource tests check safety meanings, action references, network terminology,
key types, and format arguments across every locale. The five Chinese resource
tests pass locally and report 116 failures against the audit baseline. Existing
Russian resource tests also pass. This entry does not record a new maintainer
or native-speaker sign-off. Device tests and a full linguistic review of other
locales are not claimed.

### Full review (2026-12-23)

The source baseline was `ff7035adee512c09cd16231ffcaf1d7551566544`.
This pass compared all Simplified Chinese app, extended, Play, detection, and
service strings with their English source. It corrected 1,038 entries. In 281 of
these entries, only the punctuation or the spacing changed.

- Meaning: the corrections include the audit profile scope, the penalty expiry
  time, the privacy-mode subtitle, the stream gate badge, the detection state,
  and the ODoH description. The ODoH text no longer promises anonymous DNS.
- Terms: each concept now has one term. Examples are 伪造 (fake), 拆分 (split),
  载荷 (payload), 数据块 (chunk), 归档 (archive), 复核 (review), 审计 (audit),
  运营方 (relay operator), and 分应用代理 (split tunneling).
- Address: all app strings use 你. The Play Store screenshot copy uses 您, because
  the pinned marketing font has no glyph for 你.
- Punctuation: Chinese text uses full-width punctuation and “” quotation marks.

`README-zh-CN.md` has one term correction. The corrections were authored with an
AI assistant. This entry does not record a native-speaker sign-off or a device
test. The Roborazzi baselines were not recorded again.

## Spanish audit corrections (2026-10-13)

The source baseline was `2f6803083d74880f3c47e209aa83dfe9d6953e33`.
This pass corrected 125 active Spanish resource entries and four unused entries
from the confirmed audit. It covers untranslated warnings and flows, privacy
terms, recovery action names, strategy grammar, and the Quick Connect tile.
Credential warnings, explicit export consent, packet capture retention, and
protocol tokens retain their source meaning.

The diagnostic presentation adds 19 source strings and two plural resources.
Each has a translation in all ten locales. The source set now has 4,926 app
entries (4,903 strings and 23 plural resources), 11 service entries (10 strings
and one plural resource), and 15 separate Quick Connect strings. The source
string manifest has 4,913 keys; it excludes plurals and the Quick Connect set.

The corrections and new translations were authored with an AI assistant.
The five Spanish resource tests check audited copy, safety meanings, action
references, grammar, and resource contracts across all ten locales. They pass
locally; the four copy checks report 123 failures against the audit baseline.
Existing Russian and Chinese resource tests also pass. This entry does not
record a new maintainer or native-speaker sign-off. Device tests and a full
linguistic review of other locales are not claimed.

### Full Spanish review (2026-12-23)

The source baseline was `7386683d7d`. This pass compared all 5,900 Spanish
resource entries with their English source: 5,781 in the main app set, 90 in
the extended set, 4 in the Play set, 5 in detection, and 20 in service. It
corrected 921 entries (912 strings and nine plural resources) and eight
phrases in `README-es.md`. The Spanish store copy needed no change.

The corrections restore changed safety and privacy meanings, remove untranslated
words, and use the informal form of address in all entries. They also apply one
Spanish term for each concept. Examples are relay, bypass, resolvedor, carga
útil, escaneo, handshake, reemplazo, paquete de estrategias, and censurado.
Keys, format arguments, and protocol tokens did not change.

The corrections were authored with an AI assistant. The locale parity,
translation export, and localization regression checks pass locally. A review by
a native speaker is pending. No device test is claimed.

## German audit corrections (2026-10-13)

The source baseline was `ddd0024d494fb2e734223b8c6e77ec239a255bbe`.
This pass corrects exactly 107 active German resource keys and five unused
keys from the confirmed audit. It covers English controls and warnings,
redaction and control-group meanings, recovery actions, metering labels,
option references, and decoding rather than decryption. Disputed URI
Authority/Tail terms and optional editorial preferences remain outside scope.

Diagnostic presentation adds 38 source strings and one plural resource.
Every key is translated in all ten locales. The app has 5,010 translatable
entries (4,986 strings and 24 plurals); service has 11 entries and Quick
Connect has 15 separate strings. The source manifest has 4,996 string keys.

Known Telegram summary captions and readable share prose use resources;
unknown values and raw evidence remain exact. Telegram native rates remain
bytes per second on the wire. UI and share output convert those rates to
bits per second without Long overflow. Telegram and sparkline numbers use
the selected app locale. Core summary headings accept localized text while
the default technical-export headings remain unchanged.

The six German resource regressions reproduced 107 failures on the audit
baseline. After correction, all 26 Russian, Chinese, Spanish, Hindi and
German resource tests pass. Parity/export, format arguments and plural
categories pass for all locales. Kotlin behavior and all eight German render
checks pass. The combined tree passed 2,521 app tests, 1,652 diagnostics tests,
static analysis, app/service lint and 297 Full screenshot tests. The owning
OpenSpec verification artifact records the existing RTL ignore, missing real
Simple bundle and hosted CI status. All local main commits, including the
14 Material 3 commits, were published with explicit user authorization.

Corrections and new captions were authored with an AI assistant. The prior
2026-05-30 German maintainer review does not sign off these new translations.
Native-speaker, device and full linguistic acceptance of the other locales
are not claimed.

### German full review (2026-12-23)

The source baseline was `ff7035adee`. This pass compared every active German
resource value with its English source. It changed 986 resource keys in the app,
flavor and service resources. It also changed two label references in
`README-de.md`. No key was added or removed.

The pass corrected wrong meanings, literal calques, grammar and gender errors,
informal address, compound words, quotation marks and punctuation. The app now
uses one German term for each concept, for example `Voreinstellung` for a
preset, `Prüfung` for a probe, `Köder` for a decoy, `Netzwerkwechsel` for a
handover and `Zugangsdaten` for credentials. The app uses the formal address.
The README and the store copy keep the informal address.

The localization regression tests, locale parity, translation export, format
argument and XML checks pass. An AI assistant wrote the corrections. A review by
a native speaker, a device test and new screenshot baselines are pending.

## French audit corrections (2026-10-14)

The source baseline is `3458ed9c1541d9a5217e5c4618845ecefd4a97bd`.
This pass corrects exactly 138 existing French resource keys from the audit:
134 have a discovered production call site, and four have no discovered
production call site. The four are `status_diagnostics_detection_permission_required`,
`home_mode_card_remote_relay_disabled_hint`, `support_settings_applied_action`,
and `share_link_preview_privacy_message`. They remain separate from active
UI findings. The corrections include 90 English fallback values, consent and
retention warnings, recovery controls, temporary policy suppression, backup
server selection, QUIC transport emphasis, throughput and French grammar.
Disputed metering terms and the RTT heading remain unchanged.

The protocol-filter hint also corrects a source error. It now explains that
clearing HTTP and HTTPS removes the TCP protocol filter, while UDP bypass has
separate settings. This one existing key changes in all ten locales; the nine
non-French changes are separate from the 138 French keys. Runtime matching,
host filters, protocol flags and exported values do not change.

Shared diagnostic presentation adds six source strings for known RTT ranges
and debug-card captions. Every key has a value in all ten locales. RTT bounds
keep the technical `ms` unit. Debug input counts use label-first templates.
The app has 5,016 translatable entries (4,992 strings and 24 plurals); service
has 11 entries, and Quick Connect has 15 separate strings. The regenerated
source manifest has 5,002 string keys.

The French resource tests first reproduced all 90 English fallback failures.
Separate RED and GREEN cycles then checked the confirmed semantic, action and
grammar repairs and the new shared templates. All 40 resource regression tests
for Russian, Chinese, Spanish, Hindi, German and French pass locally. Parity,
translation export, format arguments and native language names pass across
all ten locales. The owning OpenSpec verification artifact records Kotlin,
render, lint, combined-tree and hosted CI evidence separately.

Corrections and new captions were authored with an AI assistant. This entry
records no new maintainer or native-speaker sign-off. Resource tests do not
prove device acceptance or full linguistic correctness of the other locales.

## French review corrections (2026-12-23)

The source baseline is `ff7035adee512c09cd16231ffcaf1d7551566544`.
This pass compared every French string with its English source in the app,
extended, play, detection and service resources. It also compared
`README-fr.md` and the French Play Store copy.

The pass changes 959 resource keys. The wording of 603 keys changes. The other
356 keys change only French spacing: a no-break space goes before a colon,
semicolon, question mark, exclamation mark and percent sign, and inside
guillemets.

The wording changes correct these types of defects:

- Wrong meaning, for example "shared tunnel" for split tunneling and "deleted"
  for a suspended remembered network.
- English words that had a French equivalent, for example "payload", "fake",
  "burst", "listener" and "scan".
- Different names for one concept. The French text now uses one term each for
  application, split, bootstrap, endpoint, handshake and strategy pack.
- Agreement, accent and elision errors.

Two diagnostics captions keep an ordinary space before the colon, because
`DiagnosticsFrenchDebugLocaleTest` pins their exact text:
`diagnostics_performance_input_format` and
`diagnostics_performance_slowest_format`.

No key, placeholder or markup changes. The rendered Play Store images are not
regenerated and still show the earlier French caption for the DNS slide.

Corrections were authored with an AI assistant. This entry records no
maintainer or native-speaker sign-off. A native-speaker review is pending.

## Brazilian Portuguese audit corrections (2026-10-14)

The source baseline is `af004adb89dbf443be8f190a3cead0e275026b24`.
This pass corrects 14 active Brazilian Portuguese resource keys from the audit.
The corrections distinguish cache misses from DNS errors, describe the Noise
prelude length, use the visible fake-ordering options, keep the geosite `full:`
type, name Android DNS particular, identify initial setup checks, restore the
Resume now action, distinguish retries from all attempts, and use the Quick
Connect product name in the connected tile.

Two related Brazilian Portuguese captions also use DNS particular for
consistency with the three audited Android-setting captions. These two
supporting changes are separate from the 14 confirmed findings.

The Noise help also corrects an ambiguous English source. It now states that
a prelude contains random bytes, is sent once before the real payload, and
has a length chosen from the configured range. This existing key changes in
all ten locales; the nine non-Portuguese changes are separate from the 14
Brazilian Portuguese keys. The native encoder and raw configuration do not
change. No resource keys are added or removed.

The app has 5,016 translatable entries (4,992 strings and 24 plurals); service
has 11 entries, for 5,027 entries across both modules. Quick Connect has 15
separate strings. The source string manifest remains at 5,002 keys. The glossary
now lists all ten locales and their nine translated resource directories.

The resource regressions check the audited meanings and action references.
Separate RED and GREEN cycles reproduce each corrected behavior. Resource
contracts check key types, format arguments and native language names across
all ten locales. The owning OpenSpec verification artifact records resource,
Kotlin, render, lint and hosted CI evidence separately.

Corrections and translations were authored with an AI assistant. This entry
records no new maintainer or native-speaker sign-off. Resource tests do not
prove device acceptance or full linguistic correctness of the other locales.

### Complete review (2026-12-23)

The source baseline is `ff7035adee`. This pass compares every Brazilian
Portuguese resource entry with its English source: 5,900 entries in the app,
detection and service modules. It corrects 577 existing entries (562 strings and
15 plurals) and four sentences and one table heading in `README-pt-BR.md`. It
does not add or remove keys.

The pass corrects these types of defects:

- Wrong or incomplete meaning. Examples are the import warning that TLS
  certificate verification is off, the HTTP/2 fallback of the MASQUE relay, and
  the server mismatch message for a subscription.
- One English term with many translations. The locale now uses one term for each
  of these concepts: relay, bypass (`desvio`), remembered network, probe
  (`sondagem`), reachability (`alcance`), handshake, engine, payload, request
  and preset.
- English words in Portuguese sentences, such as `fake`, `engine` and `preset`.
  Literal tokens, such as `fake_burst`, `hostfake` and `fakedsplit`, do not change.
- Text that a user can misread. `Acessibilidade` (accessibility) no longer means
  network reachability, and `retransmissão` now means only TCP retransmission.
- Grammar, agreement and unnatural word order.

The corrections were authored with an AI assistant. A native-speaker review is
pending. This entry records no maintainer sign-off. No device check of the
corrected text was done.

## Arabic and shared Home presentation corrections — 2026-10-15

The audit source is `4e132e8c0e538c96fd46cf5a68abd058a500736e`.
This pass corrects all 86 confirmed active Arabic resource keys. It restores
sensitive-settings warnings and active English text, corrects network and
packet terms, and names the visible Resume now action. The unused resource
entries and editorial questions from the audit stay outside this correction.

The bootstrap-address validation message now names the existing rejection
rules in all ten locales: loopback and unspecified addresses are not allowed.
Private LAN addresses remain valid. Validation behavior does not change.

Shared Home presentation uses 55 new strings and three new plurals in all ten
locales. Known generated summaries, recommendations, network notes and
capability captions use localized resources. Raw evidence, stored English
text, protocol tokens and custom text keep their original values. Arabic
plurals include zero, one, two, few, many and other.

The app source now has 5,074 translatable entries (5,047 strings and 27 plurals).
Service resources add 11 entries; Quick Connect has 15 separate strings. The
source string manifest has 5,057 keys. These counts exclude technical resources
marked `translatable="false"`.

Corrections and translations were authored with an AI assistant. Resource
regressions check meanings, action references and literal tokens. The owning
verification artifact records build, render, lint and hosted CI evidence
separately. This entry records no new maintainer or native-speaker sign-off.

### Full Arabic review — 2026-12-23

The audit source is `ff7035adee512c09cd16231ffcaf1d7551566544`.
This pass compares all 5,900 Arabic resource entries with the English source. It
covers the app, the extended and Play variants, and the detection and service
modules. It corrects 973 resource keys (1,049 values, with each plural form
counted separately). No key is added or removed.

The pass corrects statements that had a different meaning from the English
source. These include the TLS certificate check in the server import, the
Android setting that blocks connections without VPN, and the resolver override.
It uses one Arabic term for each concept, for example fake packets,
configuration profiles, checksum, anti-correlation and the RIPDPI owned stack.
It also corrects agreement, plural forms and punctuation.

Corrections were authored with an AI assistant. This entry records no new
maintainer or native-speaker sign-off. Baseline screenshots that show corrected
text stay unchanged until the maintainer approves new ones.

## Persian and shared presentation corrections — 2026-10-15

The audit source is `a6b286e21ebf52d4d8901c63481b304122a7556d`.
This pass corrects exactly 121 confirmed active Persian resource keys. It
translates active English controls and warnings and corrects exclusion,
restart, local storage, packet, DNS and decoding terms. It preserves the
visible Resume now action, credential warnings, explicit export consent,
local capture retention, and the 64 MiB capture limit. Disputed terms,
unused resources and editorial suggestions remain outside this correction.

Shared Home, Approach and Strategy presentation adds 194 strings and four
plural resources in all ten locales. The plural resources cover failed
stages, additional domains, hosts and detection signals. Arabic has all six
quantity categories; Russian has one, few, many and other. Display templates
preserve protocol names, runtime identifiers and format arguments. Raw
producer records, stored text and export formats do not change.

The app source now has 5,272 translatable entries: 5,241 strings and 31
plurals. Service resources add 11 entries; Quick Connect has 15 separate
strings. The regenerated source string manifest has 5,251 keys. These counts
exclude technical resources marked `translatable="false"`.

The eight Persian resource regressions check confirmed meanings, translated
shared templates, count categories, native language names, resource types
and format arguments. They fail against the audit source and pass after the
correction. Locale parity and translation export checks pass locally. The
owning verification artifact records Kotlin behavior, build, lint, render
and hosted CI evidence separately.

Corrections and translations were authored with an AI assistant. The prior
2026-05-30 maintainer review does not sign off these new translations. This
entry records no new maintainer or native-speaker sign-off. Resource tests
do not prove device acceptance or full linguistic correctness of other
locales.

### Full Persian review — 2026-12-23

The audit source is `ff7035adee512c09cd16231ffcaf1d7551566544`. This pass
compared all 6,011 Persian string values and plural items in the app, detection
and service modules with their English source. It changed 2,097 strings and 37
plural resources in 24 files, and one label in the store copy.

The pass corrected wrong or lost meaning in safety, privacy, redaction, DNS and
diagnostic text. It also corrected missing ezafe marks and text that was not
translated. It then applied one Persian term to each of these concepts: proxy
(پراکسی), strategy (راهبرد), port (پورت), address (نشانی), header (سرآیند),
resolver (حل‌کننده), audit (ممیزی), payload (بار داده), password (گذرواژه),
clipboard (بریده‌دان), share (اشتراک‌گذاری) and rule (قانون). VPN, Wi-Fi and
Android stay in Latin script. Keys, placeholders and markup did not change.

The corrections were authored with an AI assistant. A native-speaker review is
pending. The 2026-05-30 maintainer review does not sign off this text.

## Field-report consent copy — 2026-11-19

`settings_field_report_title`, `settings_field_report_body`, and the changed `data_transparency_no_external_servers` value are AI-authored in all nine translated locales (ru, es, de, fr, fa, ar, zh-CN, hi, pt-BR) for the opt-in field report (DGN-1795085498592630). The body now names the on-device operator code (MCC-MNC) on mobile data and the report-server network hint (ASN and country), fetched outside the tunnel, on Wi-Fi. Native-speaker review is pending for these three keys in every translated locale; the maintainer sign-off above does not cover them.



The brand typeface (Geist Sans / Geist Mono, bundled under
`app/src/main/res/font/`) covers Latin and Cyrillic — so `en`, `ru`, and the
Latin-script locales (`es`, `de`, `fr`) render entirely in Geist. Geist has
**no Arabic-script coverage**, which affects `fa` (Persian) and `ar` (Arabic).

`RipDpiTheme` declares its families as
`FontFamily(Font(R.font.geist_sans_*))` (see
`app/src/main/kotlin/com/poyka/ripdpi/ui/theme/Type.kt`). Android/Compose font
resolution falls back **per missing glyph** to the platform font chain — on
Android that is Noto Naskh Arabic / Noto Sans Arabic — so Persian and Arabic
text renders correctly through the system fallback without bundling an extra
Arabic webfont. This keeps the APK lean (no ~400 KB Arabic font asset) while
guaranteeing glyph coverage.

If brand-consistent Arabic shaping is later desired, bundle Vazirmatn or Noto
Naskh Arabic under `res/font/` and add it as a fallback face — but that is an
enhancement, not a correctness requirement.

## Freshness

When a source string changes, the translation falls out of date silently
(parity stays green because the key still exists). Current workflows detect
key additions/removals, not changed English values under an existing key;
reviewers must inspect source-value changes explicitly. Until a native pass
lands for `ar`, treat its strings as MT drafts subject to revision.
