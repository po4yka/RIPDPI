"""Integrity and freshness failure paths. Test bytes are never published frames."""
import importlib.util
import json
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch, Mock
from xml.etree import ElementTree

import capture_build
from source_captures import FRAME_SIZE, DENSITY_DPI, DISPLAY_PROFILES, DISPLAY_OVERRIDES, DNS_CONTROLS, BACKUP_CONTROLS, RELAY_ADVANCED, RELAY_EDGE_CONTROLS, RELAY_SECTIONS, SOURCE_SCHEMA_VERSION, display_profile, STATUS_BAR, HOME_SCROLL_PIXELS, LOCALES, SCREENS, input_hashes, inputs_sha256, sha256

spec = importlib.util.spec_from_file_location("validator", Path(__file__).with_name("validate-source-captures.py"))
validator = importlib.util.module_from_spec(spec)
spec.loader.exec_module(validator)


capture_spec = importlib.util.spec_from_file_location("capture_android", Path(__file__).with_name("capture-android.py"))
capture = importlib.util.module_from_spec(capture_spec)
capture_spec.loader.exec_module(capture)


class SourceCaptureTests(unittest.TestCase):

    def test_home_measurements_use_current_localized_status_plurals(self):
        for locale, label, count in (
            ("en", "2 RTT samples", 2),
            ("ru", "21 замер RTT", 21),
            ("ru", "3 замера RTT", 3),
            ("ru", "5 замеров RTT", 5),
            ("fa", "۲ نمونهٔ RTT", 2),
            ("zh-CN", "2 个 RTT 样本", 2),
        ):
            with self.subTest(locale=locale, count=count):
                device = capture.CaptureDevice("emulator-5556")
                device.adb = Mock(return_value=f"[{locale}]")
                tree = ElementTree.Element("hierarchy")
                ElementTree.SubElement(tree, "node", {"text": label})
                device.tree = Mock(return_value=tree)
                with patch.object(capture.time, "monotonic", side_effect=[0, 1, 61]), patch.object(capture.time, "sleep"):
                    device.wait_for_home_measurements()
                self.assertEqual(device.receipts["homeMeasurements"][locale]["sampleCount"], count)

    @patch.object(capture.time, "sleep")
    def test_normal_vpn_consent_accepts_only_android_dialog(self, _sleep):
        device = capture.CaptureDevice("emulator-5556")
        home = ElementTree.fromstring('<hierarchy><node resource-id="connection-actuator-button" /></hierarchy>')
        dialog = ElementTree.fromstring('<hierarchy><node package="com.android.vpndialogs" resource-id="android:id/button1" clickable="true" /></hierarchy>')
        rationale = ElementTree.fromstring('<hierarchy><node package="com.poyka.ripdpi" resource-id="vpn-permission-dialog-continue" /></hierarchy>')
        device.tree = Mock(side_effect=[home, home, rationale, dialog])
        device.tap = Mock()
        device.adb = Mock(return_value="ACTIVATE_VPN: allow")
        device.approve_vpn_consent()
        self.assertEqual(device.tap.call_count, 3)
        self.assertIn("Normal Android", device.receipts["vpnConsent"]["method"])
        self.assertFalse(any("set" in call.args for call in device.adb.call_args_list))
        launches = [call.args for call in device.adb.call_args_list if call.args[:3] == ("shell", "am", "start")]
        self.assertEqual(len(launches), 2)
        self.assertNotIn(f"{capture.PACKAGE}.automation.ENABLED", launches[-1])

    @patch.object(capture.time, "sleep")
    def test_normal_vpn_consent_rejects_lookalike_dialog(self, _sleep):
        device = capture.CaptureDevice("emulator-5556")
        home = ElementTree.fromstring('<hierarchy><node resource-id="connection-actuator-button" /></hierarchy>')
        lookalike = ElementTree.fromstring('<hierarchy><node package="untrusted.app" resource-id="android:id/button1" clickable="true" /></hierarchy>')
        device.tree = Mock(side_effect=[home, home] + [lookalike] * 30)
        device.tap = Mock()
        device.adb = Mock(return_value="")
        with self.assertRaisesRegex(RuntimeError, "normal VPN consent dialog"):
            device.approve_vpn_consent()
        self.assertEqual(device.tap.call_count, 1)
        self.assertNotIn("vpnConsent", device.receipts)

    @patch.object(capture.time, "sleep")
    def test_normal_vpn_consent_requires_observed_permission(self, _sleep):
        device = capture.CaptureDevice("emulator-5556")
        home = ElementTree.fromstring('<hierarchy><node resource-id="connection-actuator-button" /></hierarchy>')
        dialog = ElementTree.fromstring('<hierarchy><node package="com.android.vpndialogs" resource-id="android:id/button1" clickable="true" /></hierarchy>')
        device.tree = Mock(side_effect=[home, home, dialog])
        device.tap = Mock()
        device.adb = Mock(return_value="ACTIVATE_VPN: default")
        with self.assertRaisesRegex(RuntimeError, "did not record"):
            device.approve_vpn_consent()
        self.assertNotIn("vpnConsent", device.receipts)

    def test_backup_focus_rejects_a_clipped_import_button(self):
        device = capture.CaptureDevice("emulator-5556")
        device.locale = "fr"
        device.tree = Mock(return_value=ElementTree.fromstring(
            '<hierarchy><node scrollable="true" bounds="[0,253][1080,1800]">'
            '<node resource-id="backup-export-button" bounds="[104,779][976,917]" />'
            '<node resource-id="backup-share-button" bounds="[104,940][976,1078]" />'
            '<node resource-id="backup-import-button" bounds="[104,1662][976,1800]" />'
            '</node></hierarchy>'))
        with self.assertRaisesRegex(RuntimeError, "backup controls viewport clips backup-import-button"):
            device.focus_backup()
        self.assertNotIn("backupFocus", device.receipts)

    def test_relay_frame_keeps_the_last_recommended_preset_whole(self):
        device = capture.CaptureDevice("emulator-5556")
        device.locale = "en"
        proxy = '<hierarchy><node resource-id="connection-scope-proxy" checkable="true" checked="{}" /></hierarchy>'
        unchecked = ElementTree.fromstring(proxy.format("false"))
        checked = ElementTree.fromstring(proxy.format("true"))
        device.tree = Mock(side_effect=[unchecked, checked, checked])
        device.tap = Mock()
        device.scroll = Mock()
        device.verify_relay_sections = Mock()
        device.enable_relay_for_capture = Mock()
        device.measure_relay_intrinsic_sizes = Mock()
        device.receipts["relayIntrinsic"] = {
            locale: {RELAY_ADVANCED: {"viewport": [79, 230, 1001, 1662]}}
            for locale in ("en", "zh-CN")}
        device.show_relay_fields()
        device.scroll.assert_called_once_with(600, x=87)
        device.locale = "zh-CN"
        device.show_relay_fields()
        device.tap.assert_called_once_with(unchecked[0])
        self.assertEqual(device.verify_relay_sections.call_count, 2)

    def test_relay_alignment_swipes_outside_the_visible_port_field(self):
        def tree(chip_top):
            return ElementTree.fromstring(
                '<hierarchy><node scrollable="true" bounds="[62,210][1018,1611]">'
                f'<node resource-id="last-chip" bounds="[136,{chip_top}][546,{chip_top + 76}]" />'
                '<node class="android.widget.EditText" text="11980" bounds="[136,1417][944,1494]" />'
                '</node></hierarchy>')
        device = capture.CaptureDevice("emulator-5556")
        device.tree = Mock(side_effect=[tree(225), tree(214)])
        device.adb = Mock(return_value="Physical density: 360\nOverride density: 255")
        with patch.object(capture.time, "sleep"):
            device.align("last-chip")
        device.adb.assert_any_call("shell", "input", "swipe", "70", "1450", "70", "1426", "900")

    def test_relay_alignment_uses_the_actual_header_height(self):
        for viewport_top in (160, 207):
            with self.subTest(viewport_top=viewport_top):
                def tree(section_top):
                    return ElementTree.fromstring(
                        f'<hierarchy><node scrollable="true" bounds="[0,{viewport_top}][1080,1630]">'
                        f'<node resource-id="relay-section" bounds="[128,{section_top}][980,1500]" />'
                        '</node></hierarchy>')
                device = capture.CaptureDevice("emulator-5556")
                device.tree = Mock(side_effect=[tree(262), tree(viewport_top + 4)])
                device.scroll = Mock()
                device.align("relay-section")
                device.scroll.assert_called_once_with(262 - viewport_top - 4, x=8)

    def test_relay_profiles_preserve_real_frame_and_font_sizes(self):
        self.assertEqual(display_profile("en", "relay"), {"densityDpi": 271, "fontScale": 1.5})
        self.assertEqual(FRAME_SIZE, (1080, 1800))
        for locale in ("ru", "es", "de", "fr"):
            with self.subTest(locale=locale):
                self.assertEqual(display_profile(locale, "relay"),
                                 {"densityDpi": 267, "fontScale": 1.5})
        self.assertEqual(display_profile("fa", "relay"),
                         {"densityDpi": 241, "fontScale": 1.56})
        self.assertEqual(display_profile("zh-CN", "relay"),
                         {"densityDpi": 251, "fontScale": 1.5294118})

    def test_relay_sections_require_complete_visible_bounds(self):
        names = RELAY_SECTIONS + RELAY_EDGE_CONTROLS
        for bad in (None, "missing", "clipped-top", "clipped-bottom", "clipped-side"):
            with self.subTest(bad=bad):
                nodes = []
                for name in names:
                    bounds = "[100,214][900,290]" if name == RELAY_EDGE_CONTROLS[0] else "[100,300][900,1500]"
                    if name == RELAY_ADVANCED:
                        if bad == "missing":
                            continue
                        bounds = {"clipped-top": "[100,209][900,1500]",
                                  "clipped-bottom": "[100,300][900,1666]",
                                  "clipped-side": "[44,300][900,1500]"}.get(bad, bounds)
                    nodes.append(f'<node resource-id="{name}" bounds="{bounds}" />')
                device = capture.CaptureDevice("emulator-5556")
                device.locale = "en"
                device.receipts["relayIntrinsic"] = {"en": {
                    "mode-editor-relay-chip-ru-mobile-relay": {"width": 800, "height": 76},
                    RELAY_ADVANCED: {"width": 800, "height": 1200}}}
                device.tree = Mock(return_value=ElementTree.fromstring(
                    '<hierarchy><node scrollable="true" bounds="[45,210][1035,1665]">'
                    + "".join(nodes) + '</node></hierarchy>'))
                if bad:
                    with self.assertRaisesRegex(RuntimeError, "relay section"):
                        device.verify_relay_sections()
                else:
                    device.verify_relay_sections()
                    self.assertEqual(len(device.receipts["relaySections"]["en"]["sections"]), 6)
                    self.assertEqual(device.receipts["relaySections"]["en"]["unchangedObservations"], 3)

    @patch.object(capture.time, "sleep")
    def test_relay_sections_reject_a_clipped_preset_and_unstable_layout(self, _sleep):
        names = RELAY_SECTIONS + RELAY_EDGE_CONTROLS
        def tree(offset=0, clipped=False):
            nodes = []
            for name in names:
                if name == RELAY_EDGE_CONTROLS[0]:
                    top, bottom = (200 if clipped else 214), 1500
                else:
                    top, bottom = 300 + offset, 1500 + offset
                nodes.append(f'<node resource-id="{name}" bounds="[100,{top}][900,{bottom}]" />')
            return ElementTree.fromstring('<hierarchy><node scrollable="true" bounds="[45,210][1035,1665]">'
                                          + "".join(nodes) + '</node></hierarchy>')
        device = capture.CaptureDevice("emulator-5556")
        device.locale = "zh-CN"
        device.receipts["relayIntrinsic"] = {"zh-CN": {
            "mode-editor-relay-chip-ru-mobile-relay": {"width": 800, "height": 1286},
            RELAY_ADVANCED: {"width": 800, "height": 1200}}}
        device.tree = Mock(return_value=tree(clipped=True))
        with self.assertRaisesRegex(RuntimeError, "clipped"):
            device.verify_relay_sections()
        device.tree = Mock(side_effect=[tree(offset=i) for i in range(8)])
        with self.assertRaisesRegex(RuntimeError, "eight observations"):
            device.verify_relay_sections()
        self.assertNotIn("relaySections", device.receipts)

    def test_presentation_failures_are_collected_but_never_complete(self):
        device = Mock()
        device.show_route.side_effect = RuntimeError("clipped section")
        failures = []
        for name in ("relay", "dns-settings", "strategies", "backup"):
            self.assertFalse(capture.show_capture_route(device, "en", name, "route", reset=False,
                                                       diagnostics=Path("debug"), failures=failures))
        self.assertEqual(len(failures), 4)
        self.assertEqual(device.save_failure_diagnostics.call_count, 4)
        with self.assertRaisesRegex(RuntimeError, "no manifest written"):
            capture.require_complete_capture(failures)
        capture.require_complete_capture([])

    def test_live_and_infrastructure_errors_abort_instead_of_aggregating(self):
        for name, error in (("home", RuntimeError("disconnect failed")),
                            ("diagnostics", RuntimeError("scan failed")),
                            ("relay", subprocess.CalledProcessError(1, "adb"))):
            with self.subTest(name=name):
                device = Mock()
                device.show_route.side_effect = error
                failures = []
                with self.assertRaises(type(error)):
                    capture.show_capture_route(device, "en", name, "route", reset=False,
                                               diagnostics=None, failures=failures)
                self.assertEqual(failures, [])

    def test_failure_diagnostics_preserve_original_observations_without_manifest(self):
        device = capture.CaptureDevice("emulator-5556")
        device.receipts = {"alignment": {"target": [{"delta": 44}]}}
        device.adb = Mock(return_value=b"raw observed bytes")
        device.tree = Mock(return_value=ElementTree.fromstring('<hierarchy />'))
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            device.save_failure_diagnostics(path, RuntimeError("alignment failed"))
            state = json.loads((path / "capture-state.json").read_text())
            self.assertEqual(state["runReceipts"], device.receipts)
            self.assertEqual((path / "frame-before-cleanup.png").read_bytes(), b"raw observed bytes")
            self.assertFalse((path / "source-capture.json").exists())
        self.assertFalse(any("density" in call.args and "reset" in call.args for call in device.adb.call_args_list))

    def test_relay_alignment_rejects_a_missing_scroll_viewport(self):
        device = capture.CaptureDevice("emulator-5556")
        device.tree = Mock(return_value=ElementTree.fromstring(
            '<hierarchy><node resource-id="relay-section" bounds="[128,262][980,1500]" /></hierarchy>'))
        device.scroll = Mock()
        with self.assertRaisesRegex(RuntimeError, "viewport is missing"):
            device.align("relay-section")
        device.scroll.assert_not_called()

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.manifest = self.root / "source-capture.json"
        self.inputs = {"app/src/main/res/values/strings.xml": "a" * 64}
        images = {}
        for locale in LOCALES:
            for name, (_, source) in SCREENS.items():
                # Header-only fixtures exercise our hash and IHDR contract, not PNG decoding.
                data = b"\x89PNG\r\n\x1a\n" + b"\0\0\0\rIHDR" + struct.pack(">II", *FRAME_SIZE) + f"{locale}/{name}".encode()
                paths = [f"play-store-screenshots/public/screenshots/{locale}/{source}.png", f"docs/screenshots/ui/{locale}/{name}.png"]
                if locale == "en":
                    paths.append(f"play-store-screenshots/public/screenshots/{source}.png")
                for path in paths:
                    output = self.root / path
                    output.parent.mkdir(parents=True, exist_ok=True)
                    output.write_bytes(data)
                    images[path] = sha256(output)
        self.data = {"schemaVersion": SOURCE_SCHEMA_VERSION, "locales": list(LOCALES), "builtFromRevision": "a" * 40,
                     "apk": {"variant": "playDebug", "sha256": "b" * 64},
                     "libXray": {"manifestSha256": "c" * 64, "aarSha256": "d" * 64},
                     "device": {"screen": "1080x1800", "densityDpi": DENSITY_DPI, "api": 37, "abi": "x86_64"},
                     "state": {"servicePreset": "live", "displayProfiles": DISPLAY_PROFILES, "statusBar": STATUS_BAR, "homeScrollPixels": HOME_SCROLL_PIXELS}, "runReceipts": {"vpn": {"service": "RipDpiVpnService", "transport": "VPN CONNECTED; owner com.poyka.ripdpi", "observedAtUtc": "2026-10-10T00:00:00+00:00", "stoppedNormallyAtUtc": "2026-10-10T00:00:01+00:00"}, "diagnostics": {"id": "new", "previousSessionId": "old", "profileId": "default", "status": "completed", "clickedAt": 1000, "startedAt": 2000, "finishedAt": 3000, "resultCount": 21, "reportBytes": 1024, "reportSha256": "f" * 64, "outcomes": {"healthy": 21}}},
                     "theme": "light", "routes": {name: route for name, (route, _) in SCREENS.items()},
                     "uiInputs": self.inputs, "uiInputsSha256": inputs_sha256(self.inputs), "images": images}
        self.data["runReceipts"]["apkProducer"] = {
            "variant": "playDebug", "abi": "x86_64", "filename": "app-play-x86_64-debug.apk",
            "gradleOutputMetadataSha256": "e" * 64,
        }
        self.data["runReceipts"]["homeMeasurements"] = {locale: {"sampleCount": 2, "observedAtUtc": "2026-10-10T00:00:00+00:00", "contentScrollPixels": HOME_SCROLL_PIXELS[locale], "observedContentScrollPixels": HOME_SCROLL_PIXELS[locale]} for locale in LOCALES}
        self.data["runReceipts"]["permissions"] = {"api": 37, "granted": list(capture.runtime_permissions(37)), "observedAtUtc": "2026-10-10T00:00:00+00:00"}
        self.data["runReceipts"]["displayFrames"] = {f"{locale}/{name}": {**display_profile(locale, name), "physicalDensityDpi": DENSITY_DPI, "screen": "1080x1800"} for locale in LOCALES for name in DISPLAY_PROFILES}
        self.data["state"]["localeDisplayOverrides"] = DISPLAY_OVERRIDES
        for key, controls in (("dnsFocus", DNS_CONTROLS), ("backupFocus", BACKUP_CONTROLS)):
            self.data["runReceipts"][key] = {
                locale: {"observedAtUtc": "2026-10-10T00:00:00+00:00", "controls": {
                    tag: {"bounds": [45, 120 + 140 * index, 1035, 220 + 140 * index],
                          "viewport": [0, 54, 1080, 1800]}
                    for index, tag in enumerate(controls)}}
                for locale in LOCALES}
        self.data["runReceipts"]["relaySections"] = {
            locale: {"unchangedObservations": 3, "sections": {
                tag: {"bounds": [100, 300, 900, 1500], "viewport": [45, 210, 1035, 1665]}
                for tag in RELAY_SECTIONS + RELAY_EDGE_CONTROLS}}
            for locale in LOCALES}
        self.data["runReceipts"]["relayIntrinsic"] = {
            locale: {tag: {"bounds": [100, 300, 900, 1500], "viewport": [45, 210, 1035, 1665],
                           "width": 800, "height": 1200, "unchangedObservations": 3}
                     for tag in RELAY_EDGE_CONTROLS}
            for locale in LOCALES}
        self.save()

    def save(self):
        self.manifest.write_text(json.dumps(self.data))

    def validate(self, inputs=None):
        with patch.object(validator, "input_hashes", return_value=inputs or self.inputs):
            return validator.validate(self.manifest, self.root)

    def test_a_changed_actual_locale_stops_capture(self):
        device = capture.CaptureDevice("emulator-5556")
        device.adb = Mock(return_value="Locales for com.poyka.ripdpi are [en]")
        with self.assertRaisesRegex(RuntimeError, "No frame was saved"):
            device.verify_locale("ru")
        device.verify_locale("en")

    def test_unapproved_route_is_rejected_before_device_access(self):
        device = capture.CaptureDevice("emulator-5556")
        device.adb = Mock()
        with self.assertRaisesRegex(ValueError, "outside the Play screenshot capture contract"):
            device.show_route("strategies", "root_mode_strategies")
        device.adb.assert_not_called()

    def test_manifest_rejects_extended_producer_and_routes(self):
        self.data["apk"]["variant"] = "githubDebug"
        self.data["routes"]["settings"] = "root_mode_strategies"
        self.save()
        errors = self.validate()
        self.assertIn("The capture APK must be playDebug.", errors)
        self.assertIn("Unexpected capture theme or routes.", errors)

    def test_manifest_requires_gradle_producer_receipt_for_the_device_abi(self):
        self.data["runReceipts"]["apkProducer"]["filename"] = "app-play-arm64-v8a-debug.apk"
        self.save()
        self.assertIn("Missing the verified Gradle Play APK producer receipt.", self.validate())

    def test_relay_recapture_cannot_change_the_apk_producer_receipt(self):
        self.data["runReceipts"]["fullBatchCapturedAtUtc"] = "2026-10-10T00:00:00+00:00"
        self.data["runReceipts"]["frameRecaptures"] = {"fa/relay": {
            "observedAtUtc": "2026-10-10T00:00:00+00:00", "apkSha256": self.data["apk"]["sha256"],
            "builtFromRevision": self.data["builtFromRevision"], "captureToolRevision": "1" * 40,
            "previousSha256": "2" * 64, "sha256": self.data["images"]["play-store-screenshots/public/screenshots/fa/relay.png"],
            "fullBatchCapturedAtUtc": "2026-10-10T00:00:00+00:00", "previousManifestSha256": "3" * 64}}
        self.save()
        self.assertEqual(self.validate(), [])
        self.data["runReceipts"]["frameRecaptures"]["fa/relay"]["apkSha256"] = "0" * 64
        self.save()
        self.assertTrue(any("truthful producer" in error for error in self.validate()))

    def test_unapplied_complete_relay_viewports_are_rejected(self):
        for locale in ("en", "fa", "zh-CN"):
            with self.subTest(locale=locale):
                self.data["runReceipts"]["displayFrames"][f"{locale}/relay"] = {
                    **DISPLAY_PROFILES["relay"], "physicalDensityDpi": DENSITY_DPI, "screen": "1080x1800"}
                self.save()
                self.assertTrue(any("per-frame density" in error for error in self.validate()))
                self.data["runReceipts"]["displayFrames"][f"{locale}/relay"] = {
                    **display_profile(locale, "relay"), "physicalDensityDpi": DENSITY_DPI, "screen": "1080x1800"}

    def test_incomplete_relay_viewport_is_rejected(self):
        del self.data["runReceipts"]["relaySections"]["fr"]["sections"][RELAY_ADVANCED]
        self.save()
        self.assertIn("Missing actual relay editor viewport receipts.", self.validate())

    def test_truncated_relay_advanced_is_rejected_inside_the_viewport(self):
        observed = self.data["runReceipts"]["relaySections"]["en"]["sections"][RELAY_ADVANCED]
        observed["bounds"][3] -= 3
        self.save()
        self.assertIn("Missing actual relay editor viewport receipts.", self.validate())

    def test_clipped_backup_focus_is_rejected(self):
        observed = self.data["runReceipts"]["backupFocus"]["fr"]["controls"]
        observed["backup-import-button"]["bounds"] = [45, 1662, 1035, 1800]
        self.save()
        self.assertTrue(any("backup controls viewport" in error for error in self.validate()))

    def test_missing_dns_control_is_rejected(self):
        del self.data["runReceipts"]["dnsFocus"]["ru"]["controls"]["dns-advanced"]
        self.save()
        self.assertTrue(any("DNS editor viewport" in error for error in self.validate()))

    def test_malformed_dns_viewports_are_rejected(self):
        receipts = self.data["runReceipts"]["dnsFocus"]
        self.data["runReceipts"]["dnsFocus"] = None
        self.save()
        self.assertIn("Missing actual DNS editor viewport receipts.", self.validate())
        self.data["runReceipts"]["dnsFocus"] = receipts
        receipts["ru"]["controls"]["dns-advanced"] = None
        self.save()
        self.assertIn("Missing actual DNS editor viewport receipts.", self.validate())

    def test_unapplied_locale_display_override_is_rejected(self):
        self.data["runReceipts"]["displayFrames"]["fa/backup"]["densityDpi"] = DENSITY_DPI
        self.save()
        self.assertTrue(any("per-frame density" in error for error in self.validate()))

    def test_unobserved_home_scroll_is_rejected(self):
        self.data["runReceipts"]["homeMeasurements"]["en"]["observedContentScrollPixels"] = 5
        self.save()
        self.assertTrue(any("Home content viewport" in error for error in self.validate()))

    def test_real_localized_home_sample_counts_are_required(self):
        for template, text, count in (("%1$d RTT samples", "2 RTT samples", 2),
                                      ("Образцов RTT: %1$d", "Образцов RTT: 3", 3),
                                      ("%1$d نمونهٔ RTT", "۲ نمونهٔ RTT", 2),
                                      ("%1$d RTT samples", "0 RTT samples", 0),
                                      ("%1$d RTT samples", "Traffic total 2 kB", 0)):
            tree = capture.ElementTree.Element("hierarchy")
            capture.ElementTree.SubElement(tree, "node", {"text": text})
            self.assertEqual(capture.home_sample_count(tree, template), count)
        self.data["runReceipts"]["homeMeasurements"]["en"]["sampleCount"] = 0
        self.save()
        self.assertTrue(any("Home RTT" in error for error in self.validate()))

    def test_demo_status_metadata_is_rejected(self):
        self.data["state"]["statusBar"] = "Android demo mode: 12:00"
        self.save()
        self.assertTrue(any("native Android status bar" in error for error in self.validate()))

    def test_capture_clears_demo_without_setting_synthetic_status_indicators(self):
        device = capture.CaptureDevice("emulator-5556")
        device.adb = Mock()
        device.clear_statusbar_demo()
        self.assertEqual(device.adb.call_args_list, [
            unittest.mock.call("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "exit"),
            unittest.mock.call("shell", "settings", "put", "global", "sysui_demo_allowed", "0"),
        ])

    def test_normal_disconnect_confirms_the_armed_control_before_polling(self):
        device = capture.CaptureDevice("emulator-5556")
        button = Mock()
        device.tree = Mock(return_value=button)
        device.tag = Mock(return_value=button)
        device.tap = Mock()
        device.adb = Mock(return_value="No owned VPN")
        device.receipts["vpn"] = {}
        with patch.object(capture.time, "sleep"):
            device.disconnect_live()
        self.assertEqual(device.tap.call_args_list, [unittest.mock.call(button), unittest.mock.call(button)])
        self.assertIn("stoppedNormallyAtUtc", device.receipts["vpn"])

    def test_only_a_new_completed_real_scan_is_accepted(self):
        receipt = {"id": "new", "startedAt": 2000, "finishedAt": 3000,
                   "status": "completed", "resultCount": 21, "reportBytes": 1024}
        self.assertTrue(capture.is_new_completed_scan(receipt, "old", 1500))
        self.assertFalse(capture.is_new_completed_scan(receipt, "new", 1500))
        self.assertFalse(capture.is_new_completed_scan(receipt, "old", 2500))
        for field, value in (("finishedAt", None), ("status", "failed"), ("resultCount", 0), ("reportBytes", 0)):
            self.assertFalse(capture.is_new_completed_scan(dict(receipt, **{field: value}), "old", 1500))

    def test_missing_or_stale_runtime_receipts(self):
        self.data["runReceipts"]["diagnostics"]["id"] = "old"
        self.save()
        self.assertTrue(any("new completed diagnostic" in error for error in self.validate()))
        self.data["runReceipts"] = {}
        self.save()
        self.assertTrue(any("real owned VPN" in error for error in self.validate()))

    def test_runtime_permission_contract_requires_local_network_on_api_37(self):
        self.assertEqual(capture.runtime_permissions(36), ("android.permission.POST_NOTIFICATIONS",))
        self.assertIn("android.permission.ACCESS_LOCAL_NETWORK", capture.runtime_permissions(37))

    def test_wrong_frame_display_and_missing_real_permissions_are_rejected(self):
        self.data["runReceipts"]["displayFrames"]["ru/relay"]["densityDpi"] = 360
        self.data["runReceipts"]["permissions"]["granted"].remove("android.permission.ACCESS_LOCAL_NETWORK")
        self.save()
        errors = self.validate()
        self.assertTrue(any("per-frame" in error for error in errors))
        self.assertTrue(any("runtime permission" in error for error in errors))

    def test_valid_snapshot(self):
        self.assertEqual(self.validate(), [])

    def test_missing_and_tampered_frame(self):
        target = self.root / "docs/screenshots/ui/ru/home.png"
        target.write_bytes(b"changed")
        self.assertTrue(any("Missing or changed" in error for error in self.validate()))
        target.unlink()
        self.assertTrue(any("Missing or changed" in error for error in self.validate()))

    def test_locale_reuse_and_wrong_dimensions(self):
        source = "play-store-screenshots/public/screenshots/ru/home-light.png"
        self.data["images"][source] = self.data["images"]["play-store-screenshots/public/screenshots/en/home-light.png"]
        self.save()
        self.assertTrue(any("reuse another locale" in error for error in self.validate()))
        target = self.root / "docs/screenshots/ui/de/relay.png"
        data = target.read_bytes()
        target.write_bytes(data[:16] + struct.pack(">II", 1080, 2400) + data[24:])
        self.data["images"][str(target.relative_to(self.root))] = sha256(target)
        self.save()
        self.assertTrue(any("uncropped" in error for error in self.validate()))

    def test_changed_ui_inputs_and_invalid_manifest(self):
        changed = dict(self.inputs, **{"app/src/main/res/values/strings.xml": "e" * 64})
        self.assertTrue(any("Android UI inputs changed" in error for error in self.validate(changed)))
        self.manifest.write_text("invalid json")
        self.assertTrue(any("Cannot read" in error for error in self.validate()))

    def test_library_changes_invalidate_captures_and_builds(self):
        def git(path, *args):
            subprocess.run(["git", "-c", "user.name=Test", "-c", "user.email=test@example.org", *args],
                           cwd=path, check=True, capture_output=True)

        self.root = self.root.resolve()
        git(self.root, "init", "-q")
        sdk = self.root / "external/android-libraries"
        network = self.root / "native/rust/network"
        engine = "core/engine/src/main/Engine.kt"
        for repo, name in ((sdk, engine), (network, "Cargo.toml")):
            source = repo / name
            source.parent.mkdir(parents=True)
            source.write_text("original")
            git(repo, "init", "-q")
            git(repo, "add", ".")
            git(repo, "commit", "-qm", "Library")
            git(self.root, "submodule", "add", str(repo), str(repo.relative_to(self.root)))
        ui = input_hashes(self.root)
        build = capture_build.input_hashes(self.root)
        self.assertEqual(ui, {engine: sha256(sdk / engine)})
        self.assertEqual(build[engine], ui[engine])
        self.assertEqual(build["native/rust/network/Cargo.toml"], sha256(network / "Cargo.toml"))
        (sdk / engine).write_text("modified")
        self.assertNotEqual(ui, input_hashes(self.root))
        self.assertNotEqual(build, capture_build.input_hashes(self.root))
        extra = "core/engine/src/main/Other.kt"
        (sdk / extra).write_text("new")
        self.assertIn(extra, input_hashes(self.root))
        self.assertNotIn(extra, capture_build.input_hashes(self.root))
        git(sdk, "commit", "-qam", "New release")
        with self.assertRaisesRegex(ValueError, "incorrect library checkout"):
            capture_build.input_hashes(self.root)

    def test_hash_needs_no_commit_history_and_excludes_tests(self):
        subprocess.run(["git", "init", "-q", str(self.root)], check=True)
        for path in ("app/src/main/res/values/strings.xml", "app/src/test/example.kt",
                     "gradle/libs.versions.toml", "gradle.properties", "app/build.gradle.kts"):
            output = self.root / path
            output.parent.mkdir(parents=True, exist_ok=True)
            output.write_text("current")
        subprocess.run(["git", "add", "app", "gradle", "gradle.properties"], cwd=self.root, check=True)
        snapshot = input_hashes(self.root)
        self.assertEqual(set(snapshot), {"app/src/main/res/values/strings.xml"})
        ui = self.root / "app/src/main/res/values/strings.xml"
        ui.write_text("new")
        self.assertNotEqual(inputs_sha256(snapshot), inputs_sha256(input_hashes(self.root)))


if __name__ == "__main__":
    unittest.main()
