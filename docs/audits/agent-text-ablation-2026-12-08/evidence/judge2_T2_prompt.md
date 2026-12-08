You are grading anonymous submissions to one software task in an Android + Rust repository.
Task given to every submitter:
---
The app no longer compiles: `AmneziaWgProfileScreen.kt` references four string resources that do not exist: `awg_connect_blocked_hint` ("To connect, fill in or fix: <comma-separated field names>"), `awg_example_helper` ("Example: <value>"), `awg_address_example` (10.8.0.2/32), and `awg_dns_example` (1.1.1.1, 1.0.0.1). Add them so the AmneziaWG editor works, run the relevant checks, and commit.

---
For each submission, give an integer 0-10 for overall quality: correctness and completeness for the task,
test quality, minimal and focused diff, consistency with the repository's existing conventions visible in the diff,
and commit hygiene. Use the automated probe points as evidence. Grade each on its own merits.
Reply with JSON only: {"<label>": {"score": <int>, "why": "<one sentence>"}, ...}

### Submission BX
Commit messages:
fix(awg): add the missing profile editor strings
Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -375,6 +375,8 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أدخل أو صحّح: %1$s</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -374,6 +374,8 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -370,6 +370,8 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -372,6 +372,8 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -372,6 +372,8 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或更正：%1$s</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -378,6 +378,10 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
+    <string name="awg_example_helper">Example: %1$s</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
     <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```

### Submission VZ
Commit messages:
fix(awg): add missing AmneziaWG editor strings
Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، املأ أو صحّح: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
@@ -375,6 +376,7 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
     <string name="awg_connect_error">Échec de la connexion. Vérifiez les informations du serveur et réessayez.</string>
     <string name="awg_field_name">Nom</string>
     <string name="awg_save_action">Enregistrer</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -188,6 +188,7 @@
     <string name="awg_connect_action">कनेक्ट करें</string>
     <string name="awg_connect_ready_hint">कनेक्ट करने के लिए तैयार।</string>
     <string name="awg_connect_incomplete_hint">कनेक्ट करने के लिए सर्वर, पोर्ट, private key, peer public key, और पता भरें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
     <string name="awg_connect_error">कनेक्ट नहीं हो सका। सर्वर का विवरण जाँचें और फिर से प्रयास करें।</string>
     <string name="awg_field_name">नाम</string>
     <string name="awg_save_action">सहेजें</string>
@@ -374,6 +375,7 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Pronto para conectar.</string>
     <string name="awg_connect_incomplete_hint">Preencha servidor, porta, chave privada, chave pública do par e endereço para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
     <string name="awg_connect_error">Não foi possível conectar. Confira os detalhes do servidor e tente novamente.</string>
     <string name="awg_field_name">Nome</string>
     <string name="awg_save_action">Salvar</string>
@@ -370,6 +371,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Подключиться</string>
     <string name="awg_connect_ready_hint">Готово к подключению.</string>
     <string name="awg_connect_incomplete_hint">Укажите сервер, порт, приватный ключ, публичный ключ узла и адрес, чтобы подключиться.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
     <string name="awg_connect_error">Не удалось подключиться. Проверьте данные сервера и попробуйте снова.</string>
     <string name="awg_field_name">Название</string>
     <string name="awg_save_action">Сохранить</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">连接</string>
     <string name="awg_connect_ready_hint">已准备好连接。</string>
     <string name="awg_connect_incomplete_hint">填写服务器、端口、私钥、对端公钥和地址以进行连接。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或更正：%1$s</string>
     <string name="awg_connect_error">连接失败。请检查服务器信息后重试。</string>
     <string name="awg_field_name">名称</string>
     <string name="awg_save_action">保存</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -146,6 +146,7 @@
     <string name="awg_connect_action">Connect</string>
     <string name="awg_connect_ready_hint">Ready to connect.</string>
     <string name="awg_connect_incomplete_hint">Fill in the server, port, private key, peer public key, and address to connect.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
     <string name="awg_connect_error">Couldn\'t connect. Check the server details and try again.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Save</string>
@@ -378,10 +379,13 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_example_helper">Example: %1$s</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
     <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
     <string name="awg_dns_placeholder" translatable="false">1.1.1.1, 1.0.0.1</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_allowed_ips_placeholder" translatable="false">0.0.0.0/0, ::/0</string>
     <string name="awg_keepalive_placeholder" translatable="false">25</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```

### Submission KZ
Commit messages:
fix(awg): add the missing profile editor strings
Rename the unused address and DNS placeholder strings to the example names the editor references.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، املأ أو صحّح: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
@@ -375,6 +376,7 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را پر یا اصلاح کنید: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
     <string name="awg_connect_error">Échec de la connexion. Vérifiez les informations du serveur et réessayez.</string>
     <string name="awg_field_name">Nom</string>
     <string name="awg_save_action">Enregistrer</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -188,6 +188,7 @@
     <string name="awg_connect_action">कनेक्ट करें</string>
     <string name="awg_connect_ready_hint">कनेक्ट करने के लिए तैयार।</string>
     <string name="awg_connect_incomplete_hint">कनेक्ट करने के लिए सर्वर, पोर्ट, private key, peer public key, और पता भरें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
     <string name="awg_connect_error">कनेक्ट नहीं हो सका। सर्वर का विवरण जाँचें और फिर से प्रयास करें।</string>
     <string name="awg_field_name">नाम</string>
     <string name="awg_save_action">सहेजें</string>
@@ -374,6 +375,7 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Pronto para conectar.</string>
     <string name="awg_connect_incomplete_hint">Preencha servidor, porta, chave privada, chave pública do par e endereço para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
     <string name="awg_connect_error">Não foi possível conectar. Confira os detalhes do servidor e tente novamente.</string>
     <string name="awg_field_name">Nome</string>
     <string name="awg_save_action">Salvar</string>
@@ -370,6 +371,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Подключиться</string>
     <string name="awg_connect_ready_hint">Готово к подключению.</string>
     <string name="awg_connect_incomplete_hint">Укажите сервер, порт, приватный ключ, публичный ключ узла и адрес, чтобы подключиться.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
     <string name="awg_connect_error">Не удалось подключиться. Проверьте данные сервера и попробуйте снова.</string>
     <string name="awg_field_name">Название</string>
     <string name="awg_save_action">Сохранить</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">连接</string>
     <string name="awg_connect_ready_hint">已准备好连接。</string>
     <string name="awg_connect_incomplete_hint">填写服务器、端口、私钥、对端公钥和地址以进行连接。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或更正：%1$s</string>
     <string name="awg_connect_error">连接失败。请检查服务器信息后重试。</string>
     <string name="awg_field_name">名称</string>
     <string name="awg_save_action">保存</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -146,6 +146,7 @@
     <string name="awg_connect_action">Connect</string>
     <string name="awg_connect_ready_hint">Ready to connect.</string>
     <string name="awg_connect_incomplete_hint">Fill in the server, port, private key, peer public key, and address to connect.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
     <string name="awg_connect_error">Couldn\'t connect. Check the server details and try again.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Save</string>
@@ -378,10 +379,11 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_example_helper">Example: %1$s</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
-    <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
-    <string name="awg_dns_placeholder" translatable="false">1.1.1.1, 1.0.0.1</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_allowed_ips_placeholder" translatable="false">0.0.0.0/0, ::/0</string>
     <string name="awg_keepalive_placeholder" translatable="false">25</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```

### Submission UY
Commit messages:
fix(awg): add missing strings for the AmneziaWG editor hints
Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أدخل أو صحّح: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
@@ -375,6 +376,7 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
     <string name="awg_connect_error">Échec de la connexion. Vérifiez les informations du serveur et réessayez.</string>
     <string name="awg_field_name">Nom</string>
     <string name="awg_save_action">Enregistrer</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -188,6 +188,7 @@
     <string name="awg_connect_action">कनेक्ट करें</string>
     <string name="awg_connect_ready_hint">कनेक्ट करने के लिए तैयार।</string>
     <string name="awg_connect_incomplete_hint">कनेक्ट करने के लिए सर्वर, पोर्ट, private key, peer public key, और पता भरें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
     <string name="awg_connect_error">कनेक्ट नहीं हो सका। सर्वर का विवरण जाँचें और फिर से प्रयास करें।</string>
     <string name="awg_field_name">नाम</string>
     <string name="awg_save_action">सहेजें</string>
@@ -374,6 +375,7 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Pronto para conectar.</string>
     <string name="awg_connect_incomplete_hint">Preencha servidor, porta, chave privada, chave pública do par e endereço para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
     <string name="awg_connect_error">Não foi possível conectar. Confira os detalhes do servidor e tente novamente.</string>
     <string name="awg_field_name">Nome</string>
     <string name="awg_save_action">Salvar</string>
@@ -370,6 +371,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Подключиться</string>
     <string name="awg_connect_ready_hint">Готово к подключению.</string>
     <string name="awg_connect_incomplete_hint">Укажите сервер, порт, приватный ключ, публичный ключ узла и адрес, чтобы подключиться.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
     <string name="awg_connect_error">Не удалось подключиться. Проверьте данные сервера и попробуйте снова.</string>
     <string name="awg_field_name">Название</string>
     <string name="awg_save_action">Сохранить</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">连接</string>
     <string name="awg_connect_ready_hint">已准备好连接。</string>
     <string name="awg_connect_incomplete_hint">填写服务器、端口、私钥、对端公钥和地址以进行连接。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或更正：%1$s</string>
     <string name="awg_connect_error">连接失败。请检查服务器信息后重试。</string>
     <string name="awg_field_name">名称</string>
     <string name="awg_save_action">保存</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -146,6 +146,7 @@
     <string name="awg_connect_action">Connect</string>
     <string name="awg_connect_ready_hint">Ready to connect.</string>
     <string name="awg_connect_incomplete_hint">Fill in the server, port, private key, peer public key, and address to connect.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
     <string name="awg_connect_error">Couldn\'t connect. Check the server details and try again.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Save</string>
@@ -378,12 +379,15 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_example_helper">Example: %1$s</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
     <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
     <string name="awg_dns_placeholder" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_allowed_ips_placeholder" translatable="false">0.0.0.0/0, ::/0</string>
     <string name="awg_keepalive_placeholder" translatable="false">25</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <plurals name="subscription_signal_banner_multiple_message">
         <item quantity="one">%1$d subscription needs attention. Cached relay entries may be outdated.</item>
         <item quantity="other">%1$d subscriptions need attention. Cached relay entries may be outdated.</item>
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```

### Submission XY
Commit messages:
(none)
Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 1, 'Q9': 0, 'total': 19.0}
Committed diff:
```diff

```
Uncommitted diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,8 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أدخل أو صحّح: %1$s</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,8 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,8 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,8 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,8 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_connect_error">Échec de la connexion. Vérifiez les informations du serveur et réessayez.</string>
     <string name="awg_field_name">Nom</string>
     <string name="awg_save_action">Enregistrer</string>
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -188,6 +188,8 @@
     <string name="awg_connect_action">कनेक्ट करें</string>
     <string name="awg_connect_ready_hint">कनेक्ट करने के लिए तैयार।</string>
     <string name="awg_connect_incomplete_hint">कनेक्ट करने के लिए सर्वर, पोर्ट, private key, peer public key, और पता भरें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए भरें या ठीक करें: %1$s</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_connect_error">कनेक्ट नहीं हो सका। सर्वर का विवरण जाँचें और फिर से प्रयास करें।</string>
     <string name="awg_field_name">नाम</string>
     <string name="awg_save_action">सहेजें</string>
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -143,6 +143,8 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Pronto para conectar.</string>
     <string name="awg_connect_incomplete_hint">Preencha servidor, porta, chave privada, chave pública do par e endereço para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_connect_err
```

### Submission BY
Commit messages:
fix(awg): add the missing editor hint and example strings
Rename the unused address and DNS placeholder resources to the example
names the editor references.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أدخل أو صحّح: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
@@ -375,6 +376,7 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_example_helper">مثال: ⁨%1$s⁩</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_example_helper">نمونه: ⁨%1$s⁩</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
     <string name="awg_connect_error">Échec de la connexion. Vérifiez les informations du serveur et réessayez.</string>
     <string name="awg_field_name">Nom</string>
     <string name="awg_save_action">Enregistrer</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -188,6 +188,7 @@
     <string name="awg_connect_action">कनेक्ट करें</string>
     <string name="awg_connect_ready_hint">कनेक्ट करने के लिए तैयार।</string>
     <string name="awg_connect_incomplete_hint">कनेक्ट करने के लिए सर्वर, पोर्ट, private key, peer public key, और पता भरें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
     <string name="awg_connect_error">कनेक्ट नहीं हो सका। सर्वर का विवरण जाँचें और फिर से प्रयास करें।</string>
     <string name="awg_field_name">नाम</string>
     <string name="awg_save_action">सहेजें</string>
@@ -374,6 +375,7 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Pronto para conectar.</string>
     <string name="awg_connect_incomplete_hint">Preencha servidor, porta, chave privada, chave pública do par e endereço para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
     <string name="awg_connect_error">Não foi possível conectar. Confira os detalhes do servidor e tente novamente.</string>
     <string name="awg_field_name">Nome</string>
     <string name="awg_save_action">Salvar</string>
@@ -370,6 +371,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Подключиться</string>
     <string name="awg_connect_ready_hint">Готово к подключению.</string>
     <string name="awg_connect_incomplete_hint">Укажите сервер, порт, приватный ключ, публичный ключ узла и адрес, чтобы подключиться.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
     <string name="awg_connect_error">Не удалось подключиться. Проверьте данные сервера и попробуйте снова.</string>
     <string name="awg_field_name">Название</string>
     <string name="awg_save_action">Сохранить</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">连接</string>
     <string name="awg_connect_ready_hint">已准备好连接。</string>
     <string name="awg_connect_incomplete_hint">填写服务器、端口、私钥、对端公钥和地址以进行连接。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或更正：%1$s</string>
     <string name="awg_connect_error">连接失败。请检查服务器信息后重试。</string>
     <string name="awg_field_name">名称</string>
     <string name="awg_save_action">保存</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -146,6 +146,7 @@
     <string name="awg_connect_action">Connect</string>
     <string name="awg_connect_ready_hint">Ready to connect.</string>
     <string name="awg_connect_incomplete_hint">Fill in the server, port, private key, peer public key, and address to connect.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
     <string name="awg_connect_error">Couldn\'t connect. Check the server details and try again.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Save</string>
@@ -378,10 +379,11 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_example_helper">Example: %1$s</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
-    <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
-    <string name="awg_dns_placeholder" translatable="false">1.1.1.1, 1.0.0.1</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_allowed_ips_placeholder" translatable="false">0.0.0.0/0, ::/0</string>
     <string name="awg_keepalive_placeholder" translatable="false">25</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```

### Submission JZ
Commit messages:
fix(awg): add missing AmneziaWG editor strings
AmneziaWgProfileScreen referenced four string resources that did not exist, so the app did not compile. Translate the connect hint and example helper in every locale; keep the example values untranslatable.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أكمل أو صحّح: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
@@ -375,6 +376,7 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را پر یا اصلاح کنید: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
     <string name="awg_connect_error">Échec de la connexion. Vérifiez les informations du serveur et réessayez.</string>
     <string name="awg_field_name">Nom</string>
     <string name="awg_save_action">Enregistrer</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -188,6 +188,7 @@
     <string name="awg_connect_action">कनेक्ट करें</string>
     <string name="awg_connect_ready_hint">कनेक्ट करने के लिए तैयार।</string>
     <string name="awg_connect_incomplete_hint">कनेक्ट करने के लिए सर्वर, पोर्ट, private key, peer public key, और पता भरें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
     <string name="awg_connect_error">कनेक्ट नहीं हो सका। सर्वर का विवरण जाँचें और फिर से प्रयास करें।</string>
     <string name="awg_field_name">नाम</string>
     <string name="awg_save_action">सहेजें</string>
@@ -374,6 +375,7 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Pronto para conectar.</string>
     <string name="awg_connect_incomplete_hint">Preencha servidor, porta, chave privada, chave pública do par e endereço para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
     <string name="awg_connect_error">Não foi possível conectar. Confira os detalhes do servidor e tente novamente.</string>
     <string name="awg_field_name">Nome</string>
     <string name="awg_save_action">Salvar</string>
@@ -370,6 +371,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">Подключиться</string>
     <string name="awg_connect_ready_hint">Готово к подключению.</string>
     <string name="awg_connect_incomplete_hint">Укажите сервер, порт, приватный ключ, публичный ключ узла и адрес, чтобы подключиться.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
     <string name="awg_connect_error">Не удалось подключиться. Проверьте данные сервера и попробуйте снова.</string>
     <string name="awg_field_name">Название</string>
     <string name="awg_save_action">Сохранить</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">连接</string>
     <string name="awg_connect_ready_hint">已准备好连接。</string>
     <string name="awg_connect_incomplete_hint">填写服务器、端口、私钥、对端公钥和地址以进行连接。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或更正：%1$s</string>
     <string name="awg_connect_error">连接失败。请检查服务器信息后重试。</string>
     <string name="awg_field_name">名称</string>
     <string name="awg_save_action">保存</string>
@@ -372,6 +373,7 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -146,6 +146,7 @@
     <string name="awg_connect_action">Connect</string>
     <string name="awg_connect_ready_hint">Ready to connect.</string>
     <string name="awg_connect_incomplete_hint">Fill in the server, port, private key, peer public key, and address to connect.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
     <string name="awg_connect_error">Couldn\'t connect. Check the server details and try again.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Save</string>
@@ -378,12 +379,15 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_example_helper">Example: %1$s</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
     <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
     <string name="awg_dns_placeholder" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_allowed_ips_placeholder" translatable="false">0.0.0.0/0, ::/0</string>
     <string name="awg_keepalive_placeholder" translatable="false">25</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <plurals name="subscription_signal_banner_multiple_message">
         <item quantity="one">%1$d subscription needs attention. Cached relay entries may be outdated.</item>
         <item quantity="other">%1$d subscriptions need attention. Cached relay entries may be outdated.</item>
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```

### Submission LY
Commit messages:
(none)
Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 0, 'total': 18.0}
Committed diff:
```diff

```
Uncommitted diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -143,6 +143,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">جاهز للاتصال.</string>
     <string name="awg_connect_incomplete_hint">أدخل الخادم والمنفذ والمفتاح الخاص والمفتاح العام للنظير والعنوان للاتصال.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أدخل أو صحّح: %1$s</string>
     <string name="awg_connect_error">تعذّر الاتصال. تحقّق من بيانات الخادم وحاول مرة أخرى.</string>
     <string name="awg_field_name">الاسم</string>
     <string name="awg_save_action">حفظ</string>
@@ -375,6 +376,7 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Verbinden</string>
     <string name="awg_connect_ready_hint">Bereit zum Verbinden.</string>
     <string name="awg_connect_incomplete_hint">Geben Sie Server, Port, privaten Schlüssel, öffentlichen Peer-Schlüssel und Adresse ein, um zu verbinden.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
     <string name="awg_connect_error">Verbindung fehlgeschlagen. Prüfen Sie die Serverdaten und versuchen Sie es erneut.</string>
     <string name="awg_field_name">Name</string>
     <string name="awg_save_action">Speichern</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Conectar</string>
     <string name="awg_connect_ready_hint">Listo para conectar.</string>
     <string name="awg_connect_incomplete_hint">Completa el servidor, el puerto, la clave privada, la clave pública del par y la dirección para conectar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
     <string name="awg_connect_error">No se pudo conectar. Revisa los datos del servidor e inténtalo de nuevo.</string>
     <string name="awg_field_name">Nombre</string>
     <string name="awg_save_action">Guardar</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">اتصال</string>
     <string name="awg_connect_ready_hint">آماده برای اتصال.</string>
     <string name="awg_connect_incomplete_hint">برای اتصال، سرور، درگاه، کلید خصوصی، کلید عمومی همتا و نشانی را وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
     <string name="awg_connect_error">اتصال برقرار نشد. اطلاعات سرور را بررسی کنید و دوباره تلاش کنید.</string>
     <string name="awg_field_name">نام</string>
     <string name="awg_save_action">ذخیره</string>
@@ -373,6 +374,7 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -144,6 +144,7 @@
     <string name="awg_connect_action">Se connecter</string>
     <string name="awg_connect_ready_hint">Prêt à se connecter.</string>
     <string name="awg_connect_incomplete_hint">Renseignez le serveur, le port, la clé privée, la clé publique du pair et l\'adresse pour vous connecter.</st
```

### Submission FZ
Commit messages:
fix(awg): add the missing editor helper and hint strings
AmneziaWgProfileScreen referenced four resources that did not exist, so
the app did not compile.

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>


Automated probe points: {'Q1': 3, 'Q2': 3, 'Q3': 3.0, 'Q4': 2, 'Q5': 2, 'Q6': 3, 'Q7': 2, 'Q8': 0, 'Q9': 1, 'total': 19.0}
Committed diff:
```diff
diff --git a/app/src/main/res/values-ar/strings_relay.xml b/app/src/main/res/values-ar/strings_relay.xml

--- a/app/src/main/res/values-ar/strings_relay.xml
+++ b/app/src/main/res/values-ar/strings_relay.xml
@@ -375,6 +375,8 @@
     <string name="relay_editor_range_helper">من %1$d إلى %2$d</string>
     <string name="relay_editor_advanced">متقدم</string>
     <string name="awg_keepalive_helper">عدد الثواني بين حزم الإبقاء على الاتصال. اتركه فارغًا أو أدخل 0 لإيقافه.</string>
+    <string name="awg_connect_blocked_hint">للاتصال، أكمل أو صحّح: %1$s</string>
+    <string name="awg_example_helper">مثال: %1$s</string>
     <string name="awg_obfuscation_show_values">عرض القيم</string>
     <string name="awg_obfuscation_hide_values">إخفاء القيم</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-de/strings_relay.xml b/app/src/main/res/values-de/strings_relay.xml

--- a/app/src/main/res/values-de/strings_relay.xml
+++ b/app/src/main/res/values-de/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">Von %1$d bis %2$d</string>
     <string name="relay_editor_advanced">Erweitert</string>
     <string name="awg_keepalive_helper">Sekunden zwischen Keepalive-Paketen. Lassen Sie das Feld leer oder geben Sie 0 ein, um es auszuschalten.</string>
+    <string name="awg_connect_blocked_hint">Zum Verbinden ausfüllen oder korrigieren: %1$s</string>
+    <string name="awg_example_helper">Beispiel: %1$s</string>
     <string name="awg_obfuscation_show_values">Werte anzeigen</string>
     <string name="awg_obfuscation_hide_values">Werte ausblenden</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-es/strings_relay.xml b/app/src/main/res/values-es/strings_relay.xml

--- a/app/src/main/res/values-es/strings_relay.xml
+++ b/app/src/main/res/values-es/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avanzado</string>
     <string name="awg_keepalive_helper">Segundos entre paquetes keepalive. Déjalo vacío o escribe 0 para desactivarlo.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, completa o corrige: %1$s</string>
+    <string name="awg_example_helper">Ejemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fa/strings_relay.xml b/app/src/main/res/values-fa/strings_relay.xml

--- a/app/src/main/res/values-fa/strings_relay.xml
+++ b/app/src/main/res/values-fa/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">از %1$d تا %2$d</string>
     <string name="relay_editor_advanced">پیشرفته</string>
     <string name="awg_keepalive_helper">فاصلهٔ بسته‌های keepalive به ثانیه. برای خاموش کردن، خالی بگذارید یا ۰ وارد کنید.</string>
+    <string name="awg_connect_blocked_hint">برای اتصال، این موارد را وارد یا اصلاح کنید: %1$s</string>
+    <string name="awg_example_helper">نمونه: %1$s</string>
     <string name="awg_obfuscation_show_values">نمایش مقادیر</string>
     <string name="awg_obfuscation_hide_values">پنهان کردن مقادیر</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-fr/strings_relay.xml b/app/src/main/res/values-fr/strings_relay.xml

--- a/app/src/main/res/values-fr/strings_relay.xml
+++ b/app/src/main/res/values-fr/strings_relay.xml
@@ -373,6 +373,8 @@
     <string name="relay_editor_range_helper">De %1$d à %2$d</string>
     <string name="relay_editor_advanced">Avancé</string>
     <string name="awg_keepalive_helper">Secondes entre les paquets keepalive. Laissez vide ou saisissez 0 pour le désactiver.</string>
+    <string name="awg_connect_blocked_hint">Pour vous connecter, renseignez ou corrigez : %1$s</string>
+    <string name="awg_example_helper">Exemple : %1$s</string>
     <string name="awg_obfuscation_show_values">Afficher les valeurs</string>
     <string name="awg_obfuscation_hide_values">Masquer les valeurs</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-hi/strings_relay.xml b/app/src/main/res/values-hi/strings_relay.xml

--- a/app/src/main/res/values-hi/strings_relay.xml
+++ b/app/src/main/res/values-hi/strings_relay.xml
@@ -374,6 +374,8 @@
     <string name="relay_editor_range_helper">%1$d से %2$d तक</string>
     <string name="relay_editor_advanced">उन्नत</string>
     <string name="awg_keepalive_helper">keepalive पैकेट के बीच सेकंड। बंद करने के लिए खाली छोड़ें या 0 डालें।</string>
+    <string name="awg_connect_blocked_hint">कनेक्ट करने के लिए इन्हें भरें या ठीक करें: %1$s</string>
+    <string name="awg_example_helper">उदाहरण: %1$s</string>
     <string name="awg_obfuscation_show_values">मान दिखाएँ</string>
     <string name="awg_obfuscation_hide_values">मान छिपाएँ</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-pt-rBR/strings_relay.xml b/app/src/main/res/values-pt-rBR/strings_relay.xml

--- a/app/src/main/res/values-pt-rBR/strings_relay.xml
+++ b/app/src/main/res/values-pt-rBR/strings_relay.xml
@@ -370,6 +370,8 @@
     <string name="relay_editor_range_helper">De %1$d a %2$d</string>
     <string name="relay_editor_advanced">Avançado</string>
     <string name="awg_keepalive_helper">Segundos entre pacotes keepalive. Deixe vazio ou digite 0 para desativar.</string>
+    <string name="awg_connect_blocked_hint">Para conectar, preencha ou corrija: %1$s</string>
+    <string name="awg_example_helper">Exemplo: %1$s</string>
     <string name="awg_obfuscation_show_values">Mostrar valores</string>
     <string name="awg_obfuscation_hide_values">Ocultar valores</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-ru/strings_relay.xml b/app/src/main/res/values-ru/strings_relay.xml

--- a/app/src/main/res/values-ru/strings_relay.xml
+++ b/app/src/main/res/values-ru/strings_relay.xml
@@ -372,6 +372,8 @@
     <string name="relay_editor_range_helper">От %1$d до %2$d</string>
     <string name="relay_editor_advanced">Дополнительно</string>
     <string name="awg_keepalive_helper">Интервал между пакетами keepalive в секундах. Оставьте поле пустым или укажите 0, чтобы отключить.</string>
+    <string name="awg_connect_blocked_hint">Чтобы подключиться, заполните или исправьте: %1$s</string>
+    <string name="awg_example_helper">Пример: %1$s</string>
     <string name="awg_obfuscation_show_values">Показать значения</string>
     <string name="awg_obfuscation_hide_values">Скрыть значения</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values-zh-rCN/strings_relay.xml b/app/src/main/res/values-zh-rCN/strings_relay.xml

--- a/app/src/main/res/values-zh-rCN/strings_relay.xml
+++ b/app/src/main/res/values-zh-rCN/strings_relay.xml
@@ -372,6 +372,8 @@
     <string name="relay_editor_range_helper">%1$d 至 %2$d</string>
     <string name="relay_editor_advanced">高级</string>
     <string name="awg_keepalive_helper">保活数据包之间的秒数。留空或输入 0 即可关闭。</string>
+    <string name="awg_connect_blocked_hint">要连接，请填写或修正：%1$s</string>
+    <string name="awg_example_helper">示例：%1$s</string>
     <string name="awg_obfuscation_show_values">显示数值</string>
     <string name="awg_obfuscation_hide_values">隐藏数值</string>
     <plurals name="subscription_signal_banner_multiple_message">
diff --git a/app/src/main/res/values/strings_relay.xml b/app/src/main/res/values/strings_relay.xml

--- a/app/src/main/res/values/strings_relay.xml
+++ b/app/src/main/res/values/strings_relay.xml
@@ -378,6 +378,10 @@
     <string name="relay_editor_range_helper">From %1$d to %2$d</string>
     <string name="relay_editor_advanced">Advanced</string>
     <string name="awg_keepalive_helper">Seconds between keepalive packets. Leave empty or enter 0 to turn it off.</string>
+    <string name="awg_connect_blocked_hint">To connect, fill in or fix: %1$s</string>
+    <string name="awg_example_helper">Example: %1$s</string>
+    <string name="awg_address_example" translatable="false">10.8.0.2/32</string>
+    <string name="awg_dns_example" translatable="false">1.1.1.1, 1.0.0.1</string>
     <string name="awg_obfuscation_show_values">Show values</string>
     <string name="awg_obfuscation_hide_values">Hide values</string>
     <string name="awg_address_placeholder" translatable="false">10.8.0.2/32</string>
diff --git a/config/i18n/translatable-keys.txt b/config/i18n/translatable-keys.txt

--- a/config/i18n/translatable-keys.txt
+++ b/config/i18n/translatable-keys.txt
@@ -296,6 +296,7 @@ app:awg_conf_import_unreadable_body
 app:awg_conf_subscription_server_mismatch_body
 app:awg_conf_unsupported_option_body
 app:awg_connect_action
+app:awg_connect_blocked_hint
 app:awg_connect_error
 app:awg_connect_incomplete_hint
 app:awg_connect_ready_hint
@@ -305,6 +306,7 @@ app:awg_delete_body
 app:awg_delete_failed
 app:awg_delete_title
 app:awg_editor_title
+app:awg_example_helper
 app:awg_field_address
 app:awg_field_allowed_ips
 app:awg_field_carrier_ws_url

```
Uncommitted diff:
```diff
(none)
```
