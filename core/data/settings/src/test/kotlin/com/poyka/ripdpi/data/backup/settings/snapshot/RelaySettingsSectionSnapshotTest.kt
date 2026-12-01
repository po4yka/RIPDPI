package com.poyka.ripdpi.data.backup.settings.snapshot

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.RelaySettingsSection
import com.poyka.ripdpi.data.backup.settings.toSnapshot
import com.poyka.ripdpi.data.dns.effectiveRelayDnsOverTunnelEnabled
import com.poyka.ripdpi.data.normalizeRelayCongestionControl
import com.poyka.ripdpi.data.toRelaySettingsModel
import com.poyka.ripdpi.proto.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Equivalence guard for the relay snapshot mapper after it was migrated to
 * consume [RelaySettingsSection] instead of the whole `AppSettings` proto.
 *
 * `withRelaySnapshot` reads its fields through the section projection now.
 * Because the section is a verbatim copy of the relay proto fields, the
 * resulting [AppSettingsRelaySnapshot] — including every normalization (port
 * fallback, blank-profile fallback) — is byte-identical to the pre-migration
 * output for the same payload.
 */
class RelaySettingsSectionSnapshotTest {
    @Test
    fun `TUIC snapshots retain NewReno without changing generic congestion policy`() {
        for (congestion in listOf("new_reno", "newreno")) {
            val settings = AppSettings.newBuilder().setRelayTuicCongestionControl(congestion).build()
            assertEquals(congestion, settings.toRelaySettingsModel().profile.tuicCongestionControl)
            assertEquals(congestion, settings.toSnapshot().relay.relayTuicCongestionControl)
            assertEquals("bbr", normalizeRelayCongestionControl(congestion))
        }
    }

    @Test
    fun `relay snapshot is derived through the relay section unchanged`() {
        val settings =
            AppSettings
                .newBuilder()
                .setRelayEnabled(true)
                .setRelayKind("vless_reality")
                .setRelayServer("r.example")
                .setRelayServerName("sni.example")
                .setRelayUdpEnabled(true)
                .addAllRelayAppsScriptScriptIds(listOf("a", "b"))
                .build()

        val relay = settings.toSnapshot().relay

        assertEquals(true, relay.relayEnabled)
        assertEquals("r.example", relay.relayServer)
        assertEquals("sni.example", relay.relayServerName)
        assertEquals(true, relay.relayUdpEnabled)
        assertEquals(listOf("a", "b"), relay.relayAppsScriptScriptIds)
        // relay_server_port left 0 -> normalized to the HTTPS default.
        assertEquals(443, relay.relayServerPort)
        // relay_profile_id left blank -> normalized to the default profile id.
        assertEquals(DefaultRelayProfileId, relay.relayProfileId)
        assertTrue(relay.relayKind.isNotBlank())
    }

    @Test
    fun `relay dns over tunnel defaults on when unset and preserves explicit opt out`() {
        val unset = AppSettings.newBuilder().build()
        val explicitOff =
            AppSettings
                .newBuilder()
                .setRelayDnsOverTunnelEnabled(false)
                .build()

        assertEquals(true, unset.effectiveRelayDnsOverTunnelEnabled())
        assertEquals(true, AppSettingsSerializer.defaultValue.effectiveRelayDnsOverTunnelEnabled())
        assertEquals(false, explicitOff.effectiveRelayDnsOverTunnelEnabled())
        assertEquals(false, explicitOff.toSnapshot().relay.relayDnsOverTunnelEnabled)
    }
}
