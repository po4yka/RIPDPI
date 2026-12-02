package com.poyka.ripdpi.jni

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poyka.ripdpi.core.runtime.probe.ProcessGlobalStrategyEngineBindings
import com.poyka.ripdpi.platform.hasExtendedPacketControls
import com.poyka.ripdpi.service.catalog.lua.LuaAssetManager
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityMode
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityReason
import com.poyka.ripdpi.service.session.config.strategyCompatibilityReport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StrategyEngineJniInstrumentedTest {
    @Test
    fun importedProfileReportsDifferentSocketAndPacketGuarantees() =
        runBlocking {
            val yaml =
                """
                version: 1
                strategies:
                  - id: video
                    steps:
                      - type: lua
                        function: multisplit
                        script_paths: [zapret-lib.lua, zapret-antidpi.lua]
                      - type: ipv6Ext
                """.trimIndent()
            val socket = requireNotNull(strategyCompatibilityReport(yaml, StrategyCompatibilityMode.Proxy))
            val vpnMode = StrategyCompatibilityMode.from("vpn", hasExtendedPacketControls)
            val packet = requireNotNull(strategyCompatibilityReport(yaml, vpnMode))
            assertEquals(listOf(1, 2), socket.rows.map { it.step })
            assertEquals(listOf("video", "video"), socket.rows.map { it.strategy })
            val socketReasons =
                listOf(StrategyCompatibilityReason.OrderedBytes, StrategyCompatibilityReason.PacketRequired)
            assertEquals(socketReasons, socket.rows.map { it.reason })
            val vpnReasons =
                if (hasExtendedPacketControls) {
                    List(
                        2,
                    ) { StrategyCompatibilityReason.PacketConditional }
                } else {
                    socketReasons
                }
            assertEquals(vpnReasons, packet.rows.map { it.reason })
        }

    @Test
    fun luaLoadScriptLoadsBundledZapretScriptsAfterExtraction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val luaDir = LuaAssetManager.ensureExtracted(context).toFile()
        val bindings = ProcessGlobalStrategyEngineBindings()

        // The <filesDir>/lua base dir seeds the jail (first-wins) on load; no
        // trust-on-first-use and no separate seed surface.
        assertNull(bindings.luaValidateScript(File(luaDir, "zapret-lib.lua").absolutePath))
        assertNull(bindings.luaLoadScript(luaDir.absolutePath, File(luaDir, "zapret-lib.lua").absolutePath))
        assertNull(bindings.luaLoadScript(luaDir.absolutePath, File(luaDir, "zapret-antidpi.lua").absolutePath))

        assertTrue(bindings.luaListStrategies().orEmpty().contains("multisplit"))
    }

    @Test
    fun luaLoadScriptMissingPathReturnsErrorString() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val luaDir = LuaAssetManager.ensureExtracted(context).toFile()
        val missingPath = File(context.filesDir, "lua/missing.lua").absolutePath

        assertNotNull(ProcessGlobalStrategyEngineBindings().luaLoadScript(luaDir.absolutePath, missingPath))
    }

    @Test
    fun luaLoadScriptRejectsPathOutsideSeededJail() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val luaDir = LuaAssetManager.ensureExtracted(context).toFile()
        val bindings = ProcessGlobalStrategyEngineBindings()

        // A real file outside the seeded jail must be rejected as an escape,
        // even though it exists and is readable.
        val outsideScript = File(context.cacheDir, "outside.lua").apply { writeText("return 0\n") }
        try {
            assertNotNull(bindings.luaLoadScript(luaDir.absolutePath, outsideScript.absolutePath))
        } finally {
            outsideScript.delete()
        }
    }

    @Test
    fun strategyConfigValidationAcceptsRegistryYaml() {
        val yaml =
            """
            version: 1
            strategies:
              - id: fake_chain
                steps:
                  - type: fake
              - id: quic_udplen
                match:
                  proto: [quic]
                steps:
                  - type: udplen
                    delta: 4
              - id: tcp_ipv6_ext
                match:
                  proto: [tls]
                steps:
                  - type: ipv6Ext
                    ext_type: destopts
            """.trimIndent()

        assertNull(ProcessGlobalStrategyEngineBindings().validateStrategyConfigText(yaml))
    }

    @Test
    fun strategyConfigValidationRejectsInvalidYaml() {
        assertNotNull(ProcessGlobalStrategyEngineBindings().validateStrategyConfigText("version: ["))
    }
}
