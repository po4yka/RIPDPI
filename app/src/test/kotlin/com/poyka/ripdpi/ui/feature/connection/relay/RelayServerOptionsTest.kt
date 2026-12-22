package com.poyka.ripdpi.ui.feature.connection.relay

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindSnell
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayMasqueTcpProtocolHttp2
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.mutation.applyRelayAfterImage
import com.poyka.ripdpi.data.relay.Hysteria2PortHopping
import com.poyka.ripdpi.data.relay.Hysteria2Realm
import com.poyka.ripdpi.data.relay.RelayXhttpModeStreamUp
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayAnyTlsPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopInterval
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaHopPorts
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayHysteriaPin
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayMasqueTcpProtocol
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayPassword
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelaySnellUserKey
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayVlessFingerprint
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayXhttpMaxConnections
import com.poyka.ripdpi.ui.feature.connection.toConfigDraft
import com.poyka.ripdpi.ui.screens.connection.state.validateConfigDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayServerOptionsTest {
    private val pin = "ab".repeat(32)

    @Test
    fun `hysteria2 options save reload and survive an unrelated edit`() {
        val profile =
            RelayProfileRecord(
                id = Id,
                kind = RelayKindHysteria2,
                hysteriaRealm = Hysteria2Realm("realm-a"),
            )
        val credentials =
            RelayCredentialRecord(
                Id,
                hysteriaPassword = "fixture",
                hysteriaInsecure = true,
                hysteriaRealmToken = "token-fixture",
            )
        val loaded = load(profile, credentials)
        assertTrue(loaded.hysteriaTlsUnverified())

        val edited =
            loaded.copy(
                relayHysteriaPinSha256 = pin.uppercase().chunked(2).joinToString(":"),
                relayHysteriaHopPorts = "443,20000-30000",
                relayHysteriaHopInterval = "10-20.5",
            )
        assertFalse(edited.hysteriaTlsUnverified())
        val (savedProfile, savedCredentials) = edited.save()
        val hopping = Hysteria2PortHopping("443,20000-30000", 10_000L, 20_500L)
        assertEquals(hopping, savedProfile.hysteriaPortHopping)
        assertEquals(pin, savedCredentials.hysteriaPinSha256)

        val (again, secretsAgain) = load(savedProfile, savedCredentials).copy(relayServer = "other.example").save()
        assertEquals(hopping, again.hysteriaPortHopping)
        assertEquals(Hysteria2Realm("realm-a"), again.hysteriaRealm)
        assertEquals(pin, secretsAgain.hysteriaPinSha256)
        assertTrue(secretsAgain.hysteriaInsecure)
        assertEquals("token-fixture", secretsAgain.hysteriaRealmToken)

        val (cleared, _) = load(savedProfile, savedCredentials).copy(relayHysteriaHopPorts = "").save()
        assertNull(cleared.hysteriaPortHopping)
    }

    @Test
    fun `hysteria2 rejects a bad pin bad ports a short interval and hopping with a realm server`() {
        val draft = ConnectionDraft(relayEnabled = true, relayKind = RelayKindHysteria2)
        val invalid =
            validateConfigDraft(draft.copy(relayHysteriaPinSha256 = "ab", relayHysteriaHopPorts = "9-1"))
        assertEquals("invalid_pin", invalid[ConnectionFieldRelayHysteriaPin])
        assertEquals("invalid", invalid[ConnectionFieldRelayHysteriaHopPorts])
        listOf("4", "30-10", "abc", "10.0001").forEach { interval ->
            val errors =
                validateConfigDraft(draft.copy(relayHysteriaHopPorts = "443", relayHysteriaHopInterval = interval))
            assertEquals(interval, "invalid", errors[ConnectionFieldRelayHysteriaHopInterval])
        }
        val realm =
            load(
                RelayProfileRecord(
                    id = Id,
                    kind = RelayKindHysteria2,
                    hysteriaRealm = Hysteria2Realm("realm-a", "https://realm.example"),
                ),
                RelayCredentialRecord(Id),
            )
        assertEquals(
            "conflict_realm",
            validateConfigDraft(realm.copy(relayHysteriaHopPorts = "443"))[ConnectionFieldRelayHysteriaHopPorts],
        )
    }

    @Test
    fun `anytls pin saves reloads and blocks a malformed value`() {
        val credentials = RelayCredentialRecord(Id, anyTlsPassword = "fixture", anyTlsPinSha256 = pin)
        val loaded = load(RelayProfileRecord(id = Id, kind = RelayKindAnyTls), credentials)
        assertEquals(
            pin,
            loaded
                .copy(relayServer = "other.example")
                .save()
                .second.anyTlsPinSha256,
        )
        assertNull(
            loaded
                .copy(relayAnyTlsPinSha256 = "")
                .save()
                .second.anyTlsPinSha256,
        )
        assertEquals(
            "invalid_pin",
            validateConfigDraft(loaded.copy(relayAnyTlsPinSha256 = "zz"))[ConnectionFieldRelayAnyTlsPin],
        )
    }

    @Test
    fun `vless fingerprint and connection limit save reload and accept only runtime values`() {
        listOf(RelayKindVless, RelayKindVlessReality).forEach { kind ->
            val profile =
                RelayProfileRecord(
                    id = Id,
                    kind = kind,
                    vlessTransport = RelayVlessTransportXhttp,
                    xhttpMode = RelayXhttpModeStreamUp,
                    vlessFingerprint = "firefox",
                    xhttpMaxConnections = 2,
                )
            val loaded = load(profile, RelayCredentialRecord(Id))
            val (kept, _) = loaded.copy(relayServer = "other.example").save()
            assertEquals("firefox", kept.vlessFingerprint)
            assertEquals(2, kept.xhttpMaxConnections)
            val (changed, _) =
                loaded.copy(relayVlessFingerprint = "safari", relayXhttpMaxConnections = "4").save()
            assertEquals("safari", changed.vlessFingerprint)
            assertEquals(4, changed.xhttpMaxConnections)

            val errors =
                validateConfigDraft(loaded.copy(relayVlessFingerprint = "random", relayXhttpMaxConnections = "5"))
            assertEquals("unsupported", errors[ConnectionFieldRelayVlessFingerprint])
            assertEquals("out_of_range", errors[ConnectionFieldRelayXhttpMaxConnections])
        }
    }

    @Test
    fun `snell saves reloads and requires its key`() {
        val draft =
            ConnectionDraft(
                relayEnabled = true,
                relayKind = RelayKindSnell,
                relayProfileId = Id,
                relayServer = "snell.example",
                relayServerPort = "8443",
                relaySnellPsk = "psk-fixture",
                relaySnellUserKey = "user-fixture",
            )
        assertEquals(emptyMap<String, String>(), validateConfigDraft(draft))
        val (profile, credentials) = draft.save()
        val (_, again) = load(profile, credentials).copy(relayServer = "other.example").save()
        assertEquals("psk-fixture", again.snellPsk)
        assertEquals("user-fixture", again.snellUserKey)
        assertTrue(RelayKindSnell in addableRelayKinds().map { it.first })

        val errors = validateConfigDraft(draft.copy(relaySnellPsk = "", relaySnellUserKey = "k".repeat(256)))
        assertEquals("required", errors[ConnectionFieldRelayPassword])
        assertEquals("invalid", errors[ConnectionFieldRelaySnellUserKey])
    }

    @Test
    fun `masque http3 for tcp is rejected for a server and for a chain hop until it is changed`() {
        val hop = RelayProfileRecord(id = "hop", kind = RelayKindMasque, masqueTcpProtocol = "http3")
        val loaded = load(hop.copy(id = Id), RelayCredentialRecord(Id))
        assertEquals(
            "http3",
            loaded
                .copy(relayServer = "other.example")
                .save()
                .first.masqueTcpProtocol,
        )
        assertEquals("unsupported", validateConfigDraft(loaded)[ConnectionFieldRelayMasqueTcpProtocol])
        val fixed = loaded.copy(relayMasqueTcpProtocol = RelayMasqueTcpProtocolHttp2)
        assertNull(validateConfigDraft(fixed)[ConnectionFieldRelayMasqueTcpProtocol])
        assertEquals("http2", fixed.save().first.masqueTcpProtocol)

        val entry = RelayProfileRecord(id = "entry", kind = RelayKindVlessReality)
        val chain =
            ConnectionDraft(
                relayEnabled = true,
                relayKind = RelayKindChainRelay,
                relayChainEntryProfileId = entry.id,
                relayChainExitProfileId = hop.id,
            )

        fun chainErrors(exit: RelayProfileRecord) =
            validateConfigDraft(chain, relayProfiles = listOf(entry, exit)).values

        assertTrue("unsupported" in chainErrors(hop))
        assertFalse("unsupported" in chainErrors(hop.copy(masqueTcpProtocol = "http2")))
    }

    @Test
    fun `changing the profile clears every option of the earlier server`() {
        val source = RelayProfileRecord(id = Id, kind = RelayKindHysteria2, vlessFingerprint = "firefox")
        val credentials = RelayCredentialRecord(Id, hysteriaPinSha256 = pin, snellPsk = "psk-fixture")
        val rebound = load(source, credentials).applyRelayDraftEdit { copy(relayProfileId = "other") }
        assertEquals("", rebound.relayHysteriaPinSha256)
        assertEquals("", rebound.relaySnellPsk)
        assertEquals("", rebound.relayVlessFingerprint)
    }

    private fun load(
        profile: RelayProfileRecord,
        credentials: RelayCredentialRecord,
    ): ConnectionDraft =
        AppSettingsSerializer.defaultValue
            .toBuilder()
            .apply { applyRelayAfterImage(profile, enabled = true) }
            .build()
            .toConfigDraft()
            .withRelayArtifacts(profile, credentials)

    private fun ConnectionDraft.save(): Pair<RelayProfileRecord, RelayCredentialRecord> =
        toRelayProfileRecord(Id) to toRelayCredentialRecord(Id)

    private companion object {
        const val Id = "server"
    }
}
