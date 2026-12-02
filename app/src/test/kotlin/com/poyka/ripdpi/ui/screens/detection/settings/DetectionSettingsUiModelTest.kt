package com.poyka.ripdpi.ui.screens.detection.settings

import com.poyka.ripdpi.data.diagnostics.network.DetectionResolverMode
import com.poyka.ripdpi.data.diagnostics.network.DnsPreset
import com.poyka.ripdpi.proto.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionSettingsUiModelTest {
    @Test
    fun cloudflarePresetPopulatesLockedDnsFields() {
        val state =
            DetectionSettingsUiState
                .from(AppSettings.getDefaultInstance())
                .selectDnsPreset(DetectionDnsPreset.CLOUDFLARE)

        assertEquals(DetectionDnsPreset.CLOUDFLARE, state.dnsPreset)
        assertEquals("1.1.1.1, 1.0.0.1", state.dnsDirectServers)
        assertEquals("https://cloudflare-dns.com/dns-query", state.dnsDohUrl)
        assertFalse(state.dnsFieldsEditable)
    }

    @Test
    fun customDnsPresetKeepsFieldsEditable() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckDnsPreset("custom")
                    .setDetectionCheckDnsDirectServers("9.9.9.9")
                    .setDetectionCheckDnsDohUrl("https://dns.example/dns-query")
                    .build(),
            )

        assertEquals(DetectionDnsPreset.CUSTOM, state.dnsPreset)
        assertEquals("9.9.9.9", state.dnsDirectServers)
        assertEquals("https://dns.example/dns-query", state.dnsDohUrl)
        assertTrue(state.dnsFieldsEditable)
    }

    @Test
    fun dnsFieldsShowOnlyForTheResolverModeThatUsesThem() {
        fun stateFor(mode: String) =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckDnsResolverMode(mode)
                    .build(),
            )

        val system = stateFor("system")
        assertFalse(system.dnsProviderFieldsVisible)
        assertFalse(system.dnsDohFieldsVisible)

        val direct = stateFor("direct")
        assertTrue(direct.dnsProviderFieldsVisible)
        assertFalse(direct.dnsDohFieldsVisible)

        val doh = stateFor("doh")
        assertTrue(doh.dnsProviderFieldsVisible)
        assertTrue(doh.dnsDohFieldsVisible)
    }

    @Test
    fun disabledNetworkRequestsDimDependentControls() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckNetworkRequestsEnabled(false)
                    .build(),
            )

        assertEquals(0.38f, state.networkDependentAlpha, 0.001f)
        assertFalse(state.networkDependentEnabled)
    }

    @Test
    fun randomDiagnosticHostnamesSettingMapsFromAppSettings() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionDiagnosticRandomHostnamesEnabled(true)
                    .build(),
            )

        assertTrue(state.diagnosticRandomHostnamesEnabled)
    }

    @Test
    fun tlsKeylogPathMapsFromAppSettingsWhenDebugModeEnabled() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckDebugModeEnabled(true)
                    .setDetectionDiagnosticTlsKeylogPath("/app/files/diagnostics/tls.keys")
                    .build(),
            )

        assertTrue(state.tlsKeylogPathVisible)
        assertEquals("/app/files/diagnostics/tls.keys", state.tlsKeylogPath)
        assertEquals("/app/files/diagnostics/tls.keys", state.effectiveTlsKeylogPath)
    }

    @Test
    fun tlsKeylogPathIsHiddenWhenDebugModeDisabled() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckDebugModeEnabled(false)
                    .setDetectionDiagnosticTlsKeylogPath("/app/files/diagnostics/tls.keys")
                    .build(),
            )

        assertFalse(state.tlsKeylogPathVisible)
        assertEquals(null, state.effectiveTlsKeylogPath)
    }

    @Test
    fun privacyModeSuppressesEffectiveTlsKeylogPath() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckDebugModeEnabled(true)
                    .setDetectionCheckPrivacyModeEnabled(true)
                    .setDetectionDiagnosticTlsKeylogPath("/app/files/diagnostics/tls.keys")
                    .build(),
            )

        assertTrue(state.tlsKeylogPathVisible)
        assertEquals(null, state.effectiveTlsKeylogPath)
    }

    @Test
    fun customPortRangeCountsInclusiveValidPorts() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckPortRangeMode("custom")
                    .setDetectionCheckCustomPortStart(1080)
                    .setDetectionCheckCustomPortEnd(1082)
                    .build(),
            )

        assertEquals(DetectionPortRangeMode.CUSTOM, state.portRangeMode)
        assertEquals(3, state.customPortCount)
        assertTrue(state.customPortRangeValid)
    }

    @Test
    fun directResolverConfigUsesCustomServers() {
        val config =
            AppSettings
                .newBuilder()
                .setDetectionCheckDnsResolverMode("direct")
                .setDetectionCheckDnsPreset("custom")
                .setDetectionCheckDnsDirectServers("9.9.9.9, 149.112.112.112")
                .build()
                .toDetectionResolverConfig()

        assertEquals(DetectionResolverMode.DIRECT, config.resolverMode)
        assertEquals(listOf("9.9.9.9", "149.112.112.112"), config.directDnsServers)
    }

    @Test
    fun dohResolverConfigUsesPresetUrlAndBootstrapServers() {
        val config =
            AppSettings
                .newBuilder()
                .setDetectionCheckDnsResolverMode("doh")
                .setDetectionCheckDnsPreset("google")
                .build()
                .toDetectionResolverConfig()

        assertEquals(DetectionResolverMode.DOH, config.resolverMode)
        assertEquals(DnsPreset.GOOGLE, config.dohPreset)
        assertEquals(DnsPreset.GOOGLE.servers, config.dohBootstrapIps)
    }

    @Test
    fun customDohResolverConfigUsesConfiguredEndpointHost() {
        val config =
            AppSettings
                .newBuilder()
                .setDetectionCheckDnsResolverMode("doh")
                .setDetectionCheckDnsPreset("custom")
                .setDetectionCheckDnsDirectServers("9.9.9.9")
                .setDetectionCheckDnsDohUrl("https://dns.quad9.net/dns-query")
                .setDetectionCheckDnsDohBootstrapIps("149.112.112.112, 2620:fe::fe")
                .build()
                .toDetectionResolverConfig()

        assertEquals(DetectionResolverMode.DOH, config.resolverMode)
        assertEquals("custom", config.dohPreset.id)
        assertEquals("https://dns.quad9.net/dns-query", config.dohPreset.dohUrl)
        assertEquals("dns.quad9.net", config.dohPreset.dohHost)
        assertEquals(listOf("149.112.112.112", "2620:fe::fe"), config.dohBootstrapIps)
    }

    @Test
    fun customDnsPresetExposesDohBootstrapField() {
        val state =
            DetectionSettingsUiState.from(
                AppSettings
                    .newBuilder()
                    .setDetectionCheckDnsPreset("custom")
                    .setDetectionCheckDnsDohBootstrapIps("149.112.112.112")
                    .build(),
            )

        assertEquals("149.112.112.112", state.dnsDohBootstrapIps)
    }
}
