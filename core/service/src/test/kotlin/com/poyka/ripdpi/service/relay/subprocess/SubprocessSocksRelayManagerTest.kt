package com.poyka.ripdpi.service.relay.subprocess

import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.testsupport.sampleResolvedRelayConfig
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SubprocessSocksRelayManagerTest {
    @Test
    fun `cancelling startup before readiness terminates the owned subprocess`() =
        runBlocking {
            val manager =
                SubprocessSocksRelayManager(
                    context = RuntimeEnvironment.getApplication(),
                    protectPathProvider = ActiveProtectSocketPathProvider(),
                )
            val config =
                sampleResolvedRelayConfig(kind = RelayKindNaiveProxy)
                    .copy(
                        socketProtection = RelaySocketProtection.Inactive,
                        localSocksPort = 0,
                        localSocksUsername = "user",
                        localSocksPassword = "test",
                    )
            val start =
                launch {
                    manager.start(
                        config = config,
                        spec =
                            SubprocessSocksRelayLaunchSpec(
                                binaryName = "sleep",
                                commandArguments = listOf("60"),
                                runtimeKind = RelayKindNaiveProxy,
                            ),
                        preparedBinary = File("/bin/sleep"),
                    )
                }
            try {
                withTimeout(5_000L) {
                    while (manager.pollTelemetry().state != "running") delay(10L)
                }
                assertTrue(start.isActive)

                start.cancelAndJoin()

                assertEquals("idle", manager.pollTelemetry().state)
            } finally {
                manager.stop()
            }
        }
}
