package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageKind
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageSpecs
import com.poyka.ripdpi.diagnostics.application.home.stage.QuickScanStageSpecs
import com.poyka.ripdpi.diagnostics.contract.engine.DiagnosticsEngineSchemaVersion
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProgressWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.contract.engine.repoFixture
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticsCatalogSchemaVersion
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticsCatalogWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsContractGovernanceTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `shared contract fixtures decode successfully`() {
        val currentProfileSpec =
            json.decodeFromString(
                ProfileSpecWire.serializer(),
                repoFixture("diagnostics-contract-fixtures/profile_spec_current.json").readText(),
            )
        val engineRequest =
            json.decodeFromString(
                EngineScanRequestWire.serializer(),
                repoFixture("diagnostics-contract-fixtures/engine_request_current.json").readText(),
            )
        val engineReport =
            json.decodeFromString(
                EngineScanReportWire.serializer(),
                repoFixture("diagnostics-contract-fixtures/engine_report_current.json").readText(),
            )
        val engineProgress =
            json.decodeFromString(
                EngineProgressWire.serializer(),
                repoFixture("diagnostics-contract-fixtures/engine_progress_current.json").readText(),
            )
        val outcomeTaxonomy =
            json
                .parseToJsonElement(
                    repoFixture("diagnostics-contract-fixtures/outcome_taxonomy_current.json").readText(),
                ).jsonObject

        assertNotNull(currentProfileSpec.executionPolicy)
        assertNotNull(currentProfileSpec.executionPolicy?.probePersistencePolicy)
        assertEquals(DiagnosticsEngineSchemaVersion, engineRequest.schemaVersion)
        assertEquals(DiagnosticsEngineSchemaVersion, engineReport.schemaVersion)
        assertEquals(DiagnosticsEngineSchemaVersion, engineProgress.schemaVersion)
        assertEquals("execution_plan_v1", engineReport.executionPlan?.planVersion)
        assertEquals("18446744073709551615", engineReport.executionPlan?.strategy?.probeSeed)
        assertEquals(1, outcomeTaxonomy["schemaVersion"]?.jsonPrimitive?.content?.toInt())
    }

    @Test
    fun `bundled catalog fixture matches committed asset and schema version`() {
        val assetFile = repoFixture("core/diagnostics/src/main/assets/diagnostics/default_profiles.json")
        val fixtureFile = repoFixture("diagnostics-contract-fixtures/profile_catalog_current.json")
        val assetCatalog = json.decodeFromString(BundledDiagnosticsCatalogWire.serializer(), assetFile.readText())
        val fixtureCatalog = json.decodeFromString(BundledDiagnosticsCatalogWire.serializer(), fixtureFile.readText())

        assertEquals(BundledDiagnosticsCatalogSchemaVersion, assetCatalog.schemaVersion)
        assertEquals(assetCatalog, fixtureCatalog)
    }

    @Test
    fun `home composite profile scan stages resolve from bundled catalog`() {
        val catalog =
            json.decodeFromString(
                BundledDiagnosticsCatalogWire.serializer(),
                repoFixture("core/diagnostics/src/main/assets/diagnostics/default_profiles.json").readText(),
            )
        val catalogProfileIds = catalog.profiles.mapTo(mutableSetOf()) { it.id }
        val compositeProfileIds =
            (HomeCompositeStageSpecs + QuickScanStageSpecs)
                .filter { it.kind == HomeCompositeStageKind.PROFILE_SCAN }
                .mapTo(sortedSetOf()) { it.profileId }

        assertTrue(
            "Composite profile ids missing from bundled catalog: ${compositeProfileIds - catalogProfileIds}",
            catalogProfileIds.containsAll(compositeProfileIds),
        )
    }

    @Test
    fun `engine schema version matches rust contract constant`() {
        val rustWire =
            repoFixture("native/rust/network/crates/diagnostics/ripdpi-diagnostics-contracts/src/wire.rs").readText()
        val match =
            Regex("""DIAGNOSTICS_ENGINE_SCHEMA_VERSION:\s*u32\s*=\s*(\d+)""")
                .find(rustWire)
        assertNotNull(match)
        assertEquals(DiagnosticsEngineSchemaVersion, match!!.groupValues[1].toInt())
    }

    @Test
    fun `restricted diagnostics hosts are absent from shipped assets fixtures and governance sources`() {
        val violations =
            restrictedDiagnosticsScanTargets()
                .flatMap { target ->
                    val files =
                        if (target.isDirectory) {
                            target
                                .walkTopDown()
                                .filter { it.isFile && (it.extension == "kt" || it.extension == "json") }
                                .toList()
                        } else {
                            listOf(target)
                        }
                    files.flatMap { file ->
                        val text = file.readText().lowercase()
                        restrictedDiagnosticsHosts()
                            .filter { host -> text.contains(host) }
                            .map { host -> "${file.relativeTo(repoFixture("."))}: $host" }
                    }
                }

        assertTrue(
            "Restricted diagnostics hosts detected:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}

private fun restrictedDiagnosticsHosts(): List<String> =
    listOf(
        listOf("meduza", "io").joinToString("."),
        listOf("www", "svoboda", "org").joinToString("."),
        listOf("www", "dw", "com").joinToString("."),
        listOf("www", "torproject", "org").joinToString("."),
        listOf("protonvpn", "com").joinToString("."),
        listOf("psiphon", "ca").joinToString("."),
        listOf("riseup", "net").joinToString("."),
    )

private fun restrictedDiagnosticsScanTargets(): List<java.io.File> =
    listOf(
        repoFixture("core/diagnostics/src/main/assets/diagnostics/default_profiles.json"),
        repoFixture("diagnostics-contract-fixtures/profile_catalog_current.json"),
        repoFixture("build-logic/convention/src/main/kotlin"),
        repoFixture("core/diagnostics/src/test/kotlin/com/poyka/ripdpi/diagnostics"),
    )
