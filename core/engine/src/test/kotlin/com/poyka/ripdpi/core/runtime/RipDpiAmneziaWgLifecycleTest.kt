package com.poyka.ripdpi.core.runtime

import com.poyka.ripdpi.core.ResolvedRipDpiAmneziaWgConfig
import com.poyka.ripdpi.core.RipDpiAmneziaWgBindings
import com.poyka.ripdpi.data.status.NativeError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RipDpiAmneziaWgLifecycleTest {
    @Test
    fun earlyExitClearsReadinessSignal() =
        runTest {
            val bindings =
                object : RipDpiAmneziaWgBindings {
                    override fun create(configJson: String): Long {
                        val payload = Json.parseToJsonElement(configJson).jsonObject
                        assertEquals(JsonPrimitive(1330), payload["mtu"])
                        val obfuscation = payload.getValue("amnezia").jsonObject
                        assertEquals(
                            setOf(
                                "wireProfile",
                                "jc",
                                "jmin",
                                "jmax",
                                "s1",
                                "s2",
                                "s3",
                                "s4",
                                "h1",
                                "h2",
                                "h3",
                                "h4",
                                "i1",
                                "i2",
                                "i3",
                                "i4",
                                "i5",
                                // AWG 3.x keys; the bridge encodes defaults, and Rust accepts the all-off object.
                                "v3",
                            ),
                            obfuscation.keys,
                        )
                        assertEquals(
                            false,
                            obfuscation
                                .getValue("v3")
                                .jsonObject["randomTrailers"]
                                ?.toString()
                                ?.toBoolean(),
                        )
                        assertEquals(JsonPrimitive("awg-3.1-ranges-v1"), obfuscation["wireProfile"])
                        return 1L
                    }

                    override fun start(handle: Long): Int = 0

                    override fun stop(handle: Long) = Unit

                    override fun pollTelemetry(handle: Long): String? = null

                    override fun destroy(handle: Long) = Unit
                }
            val awg = RipDpiAmneziaWg(bindings)
            val config = amneziaConfig()

            assertEquals(0, awg.start(config))
            assertTrue(runCatching { awg.awaitReady() }.exceptionOrNull() is NativeError.NotRunning)
        }

    @Test
    fun stopLeavesHandleOwnedUntilNativeStartReturns() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val unblockStart = CompletableDeferred<Unit>()
            val destroyed = CompletableDeferred<Long>()
            val awg =
                RipDpiAmneziaWg(
                    object : RipDpiAmneziaWgBindings {
                        override fun create(configJson: String): Long = 1L

                        override fun start(handle: Long): Int {
                            started.complete(Unit)
                            runBlocking { withTimeout(10_000L) { unblockStart.await() } }
                            return 0
                        }

                        override fun stop(handle: Long) = Unit

                        override fun pollTelemetry(handle: Long): String? = null

                        override fun destroy(handle: Long) {
                            destroyed.complete(handle)
                        }
                    },
                )
            val config = amneziaConfig()
            val start = async { awg.start(config) }
            started.await()

            try {
                awg.stop()
                assertFalse(destroyed.isCompleted)
                assertTrue(runCatching { awg.start(config) }.exceptionOrNull() is NativeError.AlreadyRunning)
            } finally {
                unblockStart.complete(Unit)
            }

            assertEquals(0, start.await())
            assertEquals(1L, destroyed.await())
        }

    private fun amneziaConfig(): ResolvedRipDpiAmneziaWgConfig =
        ResolvedRipDpiAmneziaWgConfig(
            enabled = true,
            profileId = "profile",
            privateKey = "private-key",
            peerPublicKey = "peer-public-key",
            endpointHost = "example.test",
            endpointPort = 443,
            interfaceAddressV4 = "10.0.0.2/32",
            localSocksHost = "127.0.0.1",
            localSocksPort = 1080,
        )
}
