package com.poyka.ripdpi.core.preferences

import com.poyka.ripdpi.core.RipDpiFakePacketConfig
import com.poyka.ripdpi.core.RipDpiParserEvasionConfig
import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyJsonCodec
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiQuicConfig
import com.poyka.ripdpi.core.RipDpiWarpAmneziaConfig
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.proto.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RipDpiProxyUIPreferencesSettingsWriterTest {
    @Test
    fun `TCP window buffer shift keeps automatic and explicit values after settings persistence`() {
        for (scale in listOf(null, -1, 0, 14)) {
            val preferences =
                RipDpiProxyUIPreferences(
                    fakePackets = RipDpiFakePacketConfig(wsizeWindow = 4096, wsizeScale = scale),
                )
            val stored =
                AppSettings.parseFrom(
                    preferences.applyToSettings(AppSettings.getDefaultInstance()).toByteArray(),
                )
            val projected = RipDpiProxyUIPreferences.fromSettings(stored).fakePackets
            val expected = scale ?: -1

            assertEquals("stored scale $scale", expected, stored.wsizeScale)
            assertEquals("projected scale $scale", expected, projected.wsizeScale)
            assertEquals(4096, projected.wsizeWindow)
        }
    }

    @Test
    fun `WARP preset enable state survives native preferences and protobuf projection`() {
        val presets = listOf("off", "random", "quic_imitation", "tls_imitation", "dns_imitation", "custom")
        for (preset in presets) {
            for (enabled in listOf(false, true)) {
                val preferences =
                    RipDpiProxyUIPreferences(
                        warp =
                            RipDpiWarpConfig(
                                amneziaPreset = preset,
                                amnezia = RipDpiWarpAmneziaConfig(enabled = enabled),
                            ),
                    )
                val stored =
                    AppSettings.parseFrom(
                        preferences.applyToSettings(AppSettings.getDefaultInstance()).toByteArray(),
                    )
                val projected = RipDpiProxyUIPreferences.fromSettings(stored).warp
                val expected = enabled && preset !in setOf("off", "random")

                assertEquals("$preset/$enabled", expected, stored.warpAmneziaEnabled)
                assertEquals(expected, projected.amnezia.enabled)
            }
        }
    }

    @Test
    fun `TCP recommendation preserves unmeasured QUIC and unrelated settings`() {
        val settings =
            AppSettings
                .newBuilder()
                .setProxyIp("192.0.2.10")
                .setProxyPort(2080)
                .setMaxConnections(17)
                .setRelayEnabled(true)
                .setRelayServer("relay.example")
                .setWarpEnabled(true)
                .setQuicFakeProfile("realistic_initial")
                .setQuicBindLowPort(true)
                .setDesyncUdp(true)
                .build()
        val preferences =
            RipDpiProxyUIPreferences(
                parserEvasions = RipDpiParserEvasionConfig(httpHostExtraSpace = true),
                fakePackets = RipDpiFakePacketConfig(fakeTtl = 12),
            )

        val updated = preferences.applyStrategyToSettings(settings, applyTcp = true, applyQuic = false)

        assertTrue(updated.httpHostExtraSpace)
        assertEquals(12, updated.fakeTtl)
        assertEquals(settings.proxyIp, updated.proxyIp)
        assertEquals(settings.proxyPort, updated.proxyPort)
        assertEquals(settings.maxConnections, updated.maxConnections)
        assertEquals(settings.relayEnabled, updated.relayEnabled)
        assertEquals(settings.relayServer, updated.relayServer)
        assertEquals(settings.warpEnabled, updated.warpEnabled)
        assertEquals(settings.quicFakeProfile, updated.quicFakeProfile)
        assertEquals(settings.quicBindLowPort, updated.quicBindLowPort)
        assertEquals(settings.desyncUdp, updated.desyncUdp)
    }

    @Test
    fun `QUIC recommendation preserves unmeasured TCP settings`() {
        val settings =
            AppSettings
                .newBuilder()
                .setFakeTtl(19)
                .setHttpHostExtraSpace(true)
                .setDesyncHttps(true)
                .setTcpFastOpen(true)
                .build()
        val preferences =
            RipDpiProxyUIPreferences(
                protocols = RipDpiProtocolConfig(desyncHttp = false, desyncHttps = false, desyncUdp = true),
                quic = RipDpiQuicConfig(fakeProfile = "realistic_initial"),
            )

        val updated = preferences.applyStrategyToSettings(settings, applyTcp = false, applyQuic = true)

        assertEquals("realistic_initial", updated.quicFakeProfile)
        assertTrue(updated.desyncUdp)
        assertEquals(settings.fakeTtl, updated.fakeTtl)
        assertEquals(settings.httpHostExtraSpace, updated.httpHostExtraSpace)
        assertEquals(settings.desyncHttps, updated.desyncHttps)
        assertEquals(settings.tcpFastOpen, updated.tcpFastOpen)
    }

    @Test
    fun `parser evasions survive applying preferences to settings`() {
        val preferences =
            RipDpiProxyUIPreferences(
                parserEvasions = RipDpiParserEvasionConfig(httpHostExtraSpace = true, httpHostTab = true),
            )

        val updated = preferences.applyToSettings(AppSettings.getDefaultInstance())

        assertTrue(updated.httpHostExtraSpace)
        assertTrue(updated.httpHostTab)
    }

    @Test
    fun `range headers and signature programs survive settings persistence and native projection`() {
        val config =
            RipDpiWarpAmneziaConfig(
                enabled = true,
                h1 = "100-199",
                h2 = "200-299",
                h3 = "300-399",
                h4 = "400-499",
                i1 = "<b 0xf0><r 16><rd 4><rc 4><t>",
                i2 = "<b 0x02>",
                i3 = "<r 8>",
                i4 = "<rd 8>",
                i5 = "<rc 8>",
                s3 = 12,
                s4 = 12,
            )
        val preferences = RipDpiProxyUIPreferences(warp = RipDpiWarpConfig(amneziaPreset = "custom", amnezia = config))
        val stored = AppSettings.parseFrom(preferences.applyToSettings(AppSettings.getDefaultInstance()).toByteArray())
        assertEquals("100-199", stored.warpAmneziaH1)
        assertEquals(config, RipDpiProxyUIPreferences.fromSettings(stored).warp.amnezia)
        val nativeJson = RipDpiProxyUIPreferences.fromSettings(stored).toNativeConfigJson()
        assertTrue(nativeJson.contains("100-199"))
        assertTrue(nativeJson.contains("<b 0xf0><r 16><rd 4><rc 4><t>"))
        assertTrue(nativeJson.contains("\"s3\":12") && nativeJson.contains("\"s4\":12"))
    }

    @Test
    fun `settings writer rejects malformed supported profiles before persistence`() {
        listOf(
            RipDpiWarpAmneziaConfig(h1 = "100-199", h2 = "150-250"),
            RipDpiWarpAmneziaConfig(i1 = "deadbeef"),
            RipDpiWarpAmneziaConfig(wireProfile = "future"),
            RipDpiWarpAmneziaConfig(jc = Int.MAX_VALUE),
            RipDpiWarpAmneziaConfig(s3 = 1281),
            RipDpiWarpAmneziaConfig(s4 = -1),
        ).forEach { config ->
            assertThrows(IllegalArgumentException::class.java) {
                RipDpiProxyUIPreferences(warp = RipDpiWarpConfig(amnezia = config))
                    .applyToSettings(AppSettings.getDefaultInstance())
            }
        }
    }

    @Test
    fun `proxy JSON refuses unsupported AWG options before tolerant decoding`() {
        val json = RipDpiProxyUIPreferences().toNativeConfigJson()
        listOf("disableCookies", "headerProtectionKey", "randomTrailers", "contentPaddingAddition").forEach { field ->
            val injected = json.replace("\"wireProfile\":", "\"$field\":true,\"wireProfile\":")
            assertNull(RipDpiProxyJsonCodec.decodeUiPreferences(injected))
        }
    }
}
