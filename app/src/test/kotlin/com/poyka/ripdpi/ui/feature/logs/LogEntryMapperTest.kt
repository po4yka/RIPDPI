package com.poyka.ripdpi.ui.feature.logs

import com.poyka.ripdpi.data.NativeRuntimeEvent
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.platform.locale.LocalizedTimestampFormatter
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class LogEntryMapperTest {
    private fun mapper(): LogEntryMapper {
        val context = RuntimeEnvironment.getApplication()
        return LogEntryMapper(AndroidStringResolver(context), LocalizedTimestampFormatter(context))
    }

    @Test
    @Config(qualifiers = "de")
    fun `service lifecycle line is one translated sentence`() {
        val started = mapper().serviceLifecycleEntry(Mode.VPN, started = true, LogSeverity.Info, createdAtMs = 1L)
        val stopped = mapper().serviceLifecycleEntry(Mode.Proxy, started = false, LogSeverity.Info, createdAtMs = 2L)

        assertEquals("VPN-Dienst gestartet", started.message)
        assertEquals("Proxy-Dienst gestoppt", stopped.message)
    }

    @Test
    fun `runtime subsystem names map to log subsystems in any letter case`() {
        val expected =
            mapOf(
                "service" to LogSubsystem.Service,
                "proxy" to LogSubsystem.Proxy,
                "autolearn" to LogSubsystem.Proxy,
                "tunnel" to LogSubsystem.Tunnel,
                "worker" to LogSubsystem.Tunnel,
                "relay" to LogSubsystem.Relay,
                "warp" to LogSubsystem.Warp,
                "amneziawg" to LogSubsystem.AmneziaWg,
                "awg" to LogSubsystem.AmneziaWg,
                "diagnostics" to LogSubsystem.Diagnostics,
                "dns" to LogSubsystem.Diagnostics,
                "domain" to LogSubsystem.Diagnostics,
                "tcp" to LogSubsystem.Diagnostics,
                "quic" to LogSubsystem.Diagnostics,
                "telegram" to LogSubsystem.Diagnostics,
                "throughput" to LogSubsystem.Diagnostics,
                "strategy" to LogSubsystem.Diagnostics,
                "unknown-subsystem" to LogSubsystem.Service,
            )
        val cases =
            expected.flatMap { (name, subsystem) ->
                listOf(name, name.uppercase(), name.replaceFirstChar(Char::uppercase)).map { it to subsystem }
            }

        val bySubsystem =
            mapper().runtimeEvents(
                cases.map { (name, _) ->
                    NativeRuntimeEvent(
                        source = "native",
                        level = "info",
                        message = name,
                        createdAt = 1L,
                        subsystem = name,
                    )
                },
                defaultSubsystem = LogSubsystem.Service,
                isActiveSession = false,
            )
        val bySource =
            mapper().runtimeEvents(
                cases.map { (name, _) ->
                    NativeRuntimeEvent(source = name, level = "info", message = name, createdAt = 1L)
                },
                defaultSubsystem = LogSubsystem.Service,
                isActiveSession = false,
            )

        assertEquals(cases.map { it.second }, bySubsystem.map { it.subsystem })
        assertEquals(cases.map { it.second }, bySource.map { it.subsystem })
    }
}
