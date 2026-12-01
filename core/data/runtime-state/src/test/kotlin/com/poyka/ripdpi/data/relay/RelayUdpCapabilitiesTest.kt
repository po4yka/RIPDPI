package com.poyka.ripdpi.data.relay

import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindMieru
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindObfs4
import com.poyka.ripdpi.data.RelayKindOff
import com.poyka.ripdpi.data.RelayKindShadowTlsV3
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.RelayKindSsh
import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindTuicV5
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayKindWebTunnel
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayUdpCapabilitiesTest {
    @Test
    fun `Shadowsocks UDP requires a supported SS2022 method`() {
        listOf("aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "", "2022-unknown", null).forEach { method ->
            assertFalse(
                method,
                relayProfileSupportsUdpAssociation(
                    RelayKindShadowsocks,
                    true,
                    RelayVlessTransportRealityTcp,
                    RelayVlessFlowVision,
                    method,
                ),
            )
        }
        listOf(
            "2022-blake3-aes-128-gcm",
            "2022-blake3-aes-256-gcm",
            "2022-blake3-chacha20-poly1305",
        ).forEach { method ->
            assertTrue(
                method,
                relayProfileSupportsUdpAssociation(
                    RelayKindShadowsocks,
                    true,
                    RelayVlessTransportRealityTcp,
                    RelayVlessFlowVision,
                    " ${method.uppercase()} ",
                ),
            )
            assertFalse(
                method,
                relayProfileSupportsUdpAssociation(
                    RelayKindShadowsocks,
                    false,
                    RelayVlessTransportRealityTcp,
                    RelayVlessFlowVision,
                    method,
                ),
            )
        }
    }

    @Test
    fun `seven native UDP kinds preserve support and explicit disable`() {
        val supported =
            listOf(
                RelayKindVlessReality,
                RelayKindHysteria2,
                RelayKindMasque,
                RelayKindAnyTls,
                RelayKindShadowsocks,
                RelayKindTrojan,
                RelayKindTuicV5,
            )
        supported.forEach { kind ->
            assertTrue(kind, relayKindSupportsUdpAssociation(kind))
            listOf(true, false).forEach { enabled ->
                assertEquals(
                    kind,
                    enabled,
                    relayProfileSupportsUdpAssociation(
                        kind,
                        enabled,
                        RelayVlessTransportRealityTcp,
                        RelayVlessFlowVision,
                        shadowsocksMethod = "2022-blake3-aes-128-gcm",
                    ),
                )
            }
        }
    }

    @Test
    fun `TCP only and unknown kinds cannot acquire UDP from a Reality flow`() {
        listOf(
            RelayKindOff,
            RelayKindChainRelay,
            RelayKindCloudflareTunnel,
            RelayKindShadowTlsV3,
            RelayKindNaiveProxy,
            RelayKindTor,
            RelayKindGoogleAppsScript,
            RelayKindSnowflake,
            RelayKindWebTunnel,
            RelayKindObfs4,
            RelayKindMieru,
            RelayKindSsh,
            "unknown",
            "",
        ).forEach { kind ->
            assertFalse(kind, relayKindSupportsUdpAssociation(kind))
            assertFalse(
                kind,
                relayProfileSupportsUdpAssociation(kind, true, RelayVlessTransportRealityTcp, RelayVlessFlowVision),
            )
        }
    }

    @Test
    fun `TLS VLESS UDP requires xHTTP with the empty flow`() {
        assertTrue(relayKindSupportsUdpAssociation(RelayKindVless))
        listOf("", " ", "none", "off").forEach { flow ->
            assertTrue(flow, relayProfileSupportsUdpAssociation(RelayKindVless, true, RelayVlessTransportXhttp, flow))
            assertFalse(flow, relayProfileSupportsUdpAssociation(RelayKindVless, false, RelayVlessTransportXhttp, flow))
        }
        listOf(RelayVlessFlowVision, RelayVlessFlowVisionUdp443, "unsupported-flow").forEach { flow ->
            assertFalse(flow, relayProfileSupportsUdpAssociation(RelayKindVless, true, RelayVlessTransportXhttp, flow))
            assertFalse(
                flow,
                relayProfileSupportsUdpAssociation(RelayKindVless, true, RelayVlessTransportRealityTcp, flow),
            )
        }
        assertFalse(relayProfileSupportsUdpAssociation(RelayKindVless, true, RelayVlessTransportRealityTcp, ""))
    }

    @Test
    fun `Reality UDP requires explicit TCP transport and a supported nonempty flow`() {
        listOf(RelayVlessFlowVision, RelayVlessFlowVisionUdp443).forEach { flow ->
            assertTrue(
                relayProfileSupportsUdpAssociation(RelayKindVlessReality, true, RelayVlessTransportRealityTcp, flow),
            )
            assertTrue(
                relayProfileSupportsUdpAssociation(
                    RelayKindVlessReality,
                    true,
                    RelayVlessTransportRealityTcp,
                    " $flow ",
                ),
            )
            listOf(RelayVlessTransportXhttp, "", "unknown").forEach { transport ->
                assertFalse(relayProfileSupportsUdpAssociation(RelayKindVlessReality, true, transport, flow))
            }
        }
        listOf("", " ", "unsupported-flow").forEach { flow ->
            assertFalse(
                relayProfileSupportsUdpAssociation(RelayKindVlessReality, true, RelayVlessTransportRealityTcp, flow),
            )
        }
        assertTrue(relayProfileSupportsUdpAssociation(RelayKindVlessReality, true, RelayVlessTransportXhttp, ""))
    }
}
