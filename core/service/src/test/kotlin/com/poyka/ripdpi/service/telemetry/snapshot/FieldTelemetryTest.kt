package com.poyka.ripdpi.service.telemetry.snapshot

import com.poyka.ripdpi.data.NativeRuntimeEvent
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import com.poyka.ripdpi.data.status.FailureClass
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.FreshNativeFailureMillis
import com.poyka.ripdpi.data.status.classifyFailureClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.security.SecureRandom

class FieldTelemetryTest {
    @Test
    fun `file backed telemetry salt store is stable until salt file is reset`() {
        val directory = Files.createTempDirectory("telemetry-salt-test")
        val saltFile = directory.resolve("telemetry-salt.txt").toFile()
        saltFile.writeText("persisted-salt")
        val firstStore =
            FileBackedTelemetryInstallSaltStoreDelegate(
                saltFile = saltFile,
                secureRandom = seededSecureRandom(0x01, 0x23, 0x45, 0x67),
            )

        val first = firstStore.loadSalt()
        val second = firstStore.loadSalt()

        assertEquals(first, second)
        assertEquals("persisted-salt", first)
        assertTrue(saltFile.exists())

        assertTrue(saltFile.delete())

        val rotated =
            FileBackedTelemetryInstallSaltStoreDelegate(
                saltFile = saltFile,
                secureRandom =
                    object : SecureRandom() {
                        override fun nextBytes(bytes: ByteArray) {
                            val fixed =
                                ByteArray(32) { it.toByte() }.apply {
                                    this[2] = 0x7f
                                    this[3] = 0x80.toByte()
                                    this[4] = 0xff.toByte()
                                }
                            assertEquals(fixed.size, bytes.size)
                            fixed.copyInto(bytes)
                        }
                    },
            ).loadSalt()

        assertEquals("00017f80ff05060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", rotated)
        assertEquals(rotated, saltFile.readText())
    }

    @Test
    fun `rotateSalt deletes salt file so next load generates a new value`() {
        val directory = Files.createTempDirectory("telemetry-salt-rotate")
        val saltFile = directory.resolve("telemetry-salt.txt").toFile()
        val store =
            FileBackedTelemetryInstallSaltStoreDelegate(
                saltFile = saltFile,
                secureRandom = seededSecureRandom(0xAA, 0xBB, 0xCC, 0xDD),
            )

        val original = store.loadSalt()
        assertTrue(saltFile.exists())

        store.rotateSalt()
        assertTrue(!saltFile.exists())

        val rotated =
            FileBackedTelemetryInstallSaltStoreDelegate(
                saltFile = saltFile,
                secureRandom = seededSecureRandom(0x11, 0x22, 0x33, 0x44),
            ).loadSalt()

        assertNotEquals(original, rotated)
    }

    @Test
    fun `telemetry hash is stable for a salt and differs from scope key`() {
        val fingerprint =
            NetworkFingerprint(
                transport = "wifi",
                networkValidated = true,
                captivePortalDetected = false,
                privateDnsMode = "system",
                dnsServers = listOf("1.1.1.1"),
                wifi =
                    WifiNetworkIdentityTuple(
                        ssid = "ripdpi-lab",
                        bssid = "aa:bb:cc:dd:ee:ff",
                        gateway = "192.0.2.1",
                    ),
            )
        val hasher =
            DefaultTelemetryFingerprintHasher(
                saltStore =
                    object : TelemetryInstallSaltStore {
                        override fun loadSalt(): String = "test-salt"

                        override fun rotateSalt() = Unit
                    },
            )

        val first = hasher.hash(fingerprint)
        val second = hasher.hash(fingerprint)

        assertEquals(first, second)
        assertEquals("v1:79af2d8a93726cb8e0d23d89d721ee4a777e95499a1b4c80410c60707b026a95", first)
        assertTrue(first?.startsWith("v1:") == true)
        assertNotEquals(fingerprint.scopeKey(), first)
    }

    @Test
    fun `failure class comes from typed native failure codes`() {
        val cases =
            mapOf(
                "dns_tampering" to FailureClass.DnsInterference,
                "tls_alert" to FailureClass.TlsInterference,
                "silent_drop" to FailureClass.Timeout,
                "tcp_reset" to FailureClass.ResetAbort,
                "relay_compatibility" to FailureClass.Compatibility,
                "quic_breakage" to FailureClass.NativeIo,
            )

        cases.forEach { (code, expected) ->
            val actual =
                classifyFailureClass(
                    failureReason = null,
                    failureAtMillis = null,
                    proxyTelemetry = NativeRuntimeSnapshot(source = "proxy"),
                    relayTelemetry = NativeRuntimeSnapshot(source = "relay", lastFailureClass = code),
                    warpTelemetry = NativeRuntimeSnapshot(source = "warp"),
                    tunnelTelemetry = NativeRuntimeSnapshot(source = "tunnel"),
                )
            assertEquals("Unexpected mapping for `$code`", expected, actual)
        }
    }

    @Test
    fun `typed tunnel signals still classify DNS and tunnel failures`() {
        fun classify(tunnel: NativeRuntimeSnapshot) =
            classifyFailureClass(
                failureReason = null,
                failureAtMillis = null,
                proxyTelemetry = NativeRuntimeSnapshot(source = "proxy"),
                relayTelemetry = NativeRuntimeSnapshot(source = "relay"),
                warpTelemetry = NativeRuntimeSnapshot(source = "warp"),
                tunnelTelemetry = tunnel,
            )

        assertEquals(
            FailureClass.DnsInterference,
            classify(
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    resolverFallbackActive = true,
                    resolverFallbackReason = "any reason text",
                ),
            ),
        )
        assertEquals(
            FailureClass.TunnelEstablish,
            classify(NativeRuntimeSnapshot(source = "tunnel", lastError = "readiness timed out")),
        )
        assertEquals(null, classify(NativeRuntimeSnapshot(source = "tunnel")))
    }

    @Test
    fun `a raised failure takes a native class only from an event just before it`() {
        val failureAt = 1_000_000L

        fun classify(
            relay: NativeRuntimeSnapshot,
            at: Long? = failureAt,
        ) = classifyFailureClass(
            failureReason = FailureReason.NativeError("relay exited"),
            failureAtMillis = at,
            proxyTelemetry = NativeRuntimeSnapshot(source = "proxy"),
            relayTelemetry = relay,
            warpTelemetry = NativeRuntimeSnapshot(source = "warp"),
            tunnelTelemetry = NativeRuntimeSnapshot(source = "tunnel"),
        )

        fun event(createdAt: Long) =
            NativeRuntimeEvent(
                source = "relay",
                level = "error",
                message = "",
                createdAt = createdAt,
                failureClass = "dns_tampering",
            )

        // The session-long lastFailureClass is stale for a raised reason.
        assertEquals(
            FailureClass.NativeIo,
            classify(NativeRuntimeSnapshot(source = "relay", lastFailureClass = "tcp_reset")),
        )
        assertEquals(
            FailureClass.DnsInterference,
            classify(NativeRuntimeSnapshot(source = "relay", nativeEvents = listOf(event(failureAt - 1_000)))),
        )
        assertEquals(
            FailureClass.NativeIo,
            classify(
                NativeRuntimeSnapshot(
                    source = "relay",
                    nativeEvents = listOf(event(failureAt - FreshNativeFailureMillis - 1)),
                ),
            ),
        )
        assertEquals(
            FailureClass.NativeIo,
            classify(NativeRuntimeSnapshot(source = "relay", nativeEvents = listOf(event(failureAt))), at = null),
        )
    }

    @Test
    fun `message text never changes the failure class`() {
        val messages = listOf("tls handshake timeout", "connection reset by peer", "dns blocked by upstream")

        messages.forEach { message ->
            val actual =
                classifyFailureClass(
                    failureReason = FailureReason.NativeError(message),
                    failureAtMillis = null,
                    proxyTelemetry = NativeRuntimeSnapshot(source = "proxy"),
                    relayTelemetry = NativeRuntimeSnapshot(source = "relay"),
                    warpTelemetry = NativeRuntimeSnapshot(source = "warp"),
                    tunnelTelemetry = NativeRuntimeSnapshot(source = "tunnel", lastError = message),
                )
            assertEquals("Unexpected mapping for `$message`", FailureClass.NativeIo, actual)
        }
    }

    @Test
    fun `explicit failure reason takes precedence over native events and handover`() {
        val actual =
            classifyFailureClass(
                failureReason = FailureReason.TunnelEstablishmentFailed,
                failureAtMillis = null,
                proxyTelemetry =
                    NativeRuntimeSnapshot(
                        source = "proxy",
                        nativeEvents =
                            listOf(
                                NativeRuntimeEvent(
                                    source = "proxy",
                                    level = "error",
                                    message = "dns blocked",
                                    createdAt = 10L,
                                ),
                            ),
                    ),
                relayTelemetry = NativeRuntimeSnapshot(source = "relay"),
                warpTelemetry = NativeRuntimeSnapshot(source = "warp"),
                tunnelTelemetry =
                    NativeRuntimeSnapshot(
                        source = "tunnel",
                        networkHandoverClass = "transport_switch",
                    ),
            )

        assertEquals(FailureClass.TunnelEstablish, actual)
    }
}

private fun seededSecureRandom(vararg seedBytes: Int): SecureRandom =
    SecureRandom.getInstance("SHA1PRNG").apply {
        setSeed(seedBytes.map(Int::toByte).toByteArray())
    }
