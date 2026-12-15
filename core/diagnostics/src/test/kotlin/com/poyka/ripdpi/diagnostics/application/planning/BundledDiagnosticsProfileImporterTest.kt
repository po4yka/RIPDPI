package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.TargetPackVersionEntity
import com.poyka.ripdpi.diagnostics.application.home.stage.EmptyBundledDiagnosticsCatalogOverrideSource
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticProfileWire
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticsCatalogWire
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticsPackWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileExecutionPolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.domain.decodeProfileSpecWire
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.ConcurrencyProbeTargetMetadata
import com.poyka.ripdpi.diagnostics.model.DiagnosticsLegalSafety
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileIntentBucket
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixProfileId
import com.poyka.ripdpi.diagnostics.model.probe.TargetClassCdn
import com.poyka.ripdpi.diagnostics.model.probe.TargetClassForeignDatacenter
import com.poyka.ripdpi.diagnostics.model.probe.withUserHosts
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledDiagnosticsProfileImporterTest {
    private val json = diagnosticsTestJson()

    @Test(expected = IllegalArgumentException::class)
    fun `catalog rejects concurrency targets that are not safe or bounded for the suite`() =
        runTest {
            val catalog =
                BundledDiagnosticsCatalogWire(
                    schemaVersion = 2,
                    profiles =
                        listOf(
                            BundledDiagnosticProfileWire(
                                id = "unsafe-axis-m",
                                name = "Unsafe axis M",
                                version = 1,
                                request =
                                    ProfileSpecWire(
                                        profileId = "unsafe-axis-m",
                                        displayName = "Unsafe axis M",
                                        legalSafety = DiagnosticsLegalSafety.SENSITIVE,
                                        strategyProbe = StrategyProbeRequest(suiteId = "full_matrix_v1"),
                                        domainTargets =
                                            listOf(
                                                DomainTarget(
                                                    host = "example.test",
                                                    concurrencyProbe =
                                                        ConcurrencyProbeTargetMetadata(
                                                            cohortId = "fixture",
                                                            maxParallelism = 4,
                                                        ),
                                                ),
                                            ),
                                    ),
                            ),
                        ),
                )
            BundledDiagnosticsProfileImporter(
                profileSource = StaticBundledDiagnosticsProfileSource(json.encodeToString(catalog)),
                overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                profileCatalog = FakeDiagnosticsHistoryStores(),
                clock = TestDiagnosticsHistoryClock(),
                json = json,
            ).importProfiles()
        }

    @Test
    fun `importer loads bundled profiles into an empty repository`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 10L)
            val importer =
                BundledDiagnosticsProfileImporter(
                    profileSource = StaticBundledDiagnosticsProfileSource(sampleBundledProfilesJson(json)),
                    overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                    profileCatalog = stores,
                    clock = clock,
                    json = json,
                )

            importer.importProfiles()

            assertFalse(stores.profilesState.value.isEmpty())
            val firstProfile = stores.profilesState.value.first()
            assertTrue(firstProfile.requestJson.isNotBlank())
            assertEquals(firstProfile.version, stores.getPackVersion("default-pack")?.version)
        }

    @Test
    fun `importer updates older bundled versions`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 10L)
            val importer =
                BundledDiagnosticsProfileImporter(
                    profileSource = StaticBundledDiagnosticsProfileSource(sampleBundledProfilesJson(json)),
                    overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                    profileCatalog = stores,
                    clock = clock,
                    json = json,
                )
            importer.importProfiles()
            val bundledProfile = stores.profilesState.value.first()
            stores.upsertProfile(
                bundledProfile.copy(
                    name = "Outdated profile",
                    version = bundledProfile.version - 1,
                ),
            )
            stores.upsertPackVersion(
                TargetPackVersionEntity(
                    packId = "default-pack",
                    version = bundledProfile.version - 1,
                    importedAt = 1L,
                ),
            )

            importer.importProfiles()

            assertEquals(bundledProfile.name, stores.getProfile(bundledProfile.id)?.name)
            assertEquals(bundledProfile.version, stores.getPackVersion("default-pack")?.version)
        }

    @Test
    fun `saved class-less matrix profile is replaced on upgrade and a stale copy still validates`() =
        runTest {
            val bundledJson = java.io.File("src/main/assets/diagnostics/default_profiles.json").readText()
            val bundled = json.decodeFromString(BundledDiagnosticsCatalogWire.serializer(), bundledJson)
            val bundledMatrix = bundled.profiles.single { it.id == SelectiveMatrixProfileId }
            val classless =
                bundledMatrix.request.selectiveMatrix!!.let { matrix ->
                    matrix.copy(targets = matrix.targets.map { it.copy(targetClass = null, destinationAsn = null) })
                }
            val stores = FakeDiagnosticsHistoryStores()
            stores.upsertProfile(
                DiagnosticProfileEntity(
                    id = bundledMatrix.id,
                    name = bundledMatrix.name,
                    source = "bundled",
                    version = 1,
                    requestJson =
                        json.encodeToString(
                            ProfileSpecWire.serializer(),
                            bundledMatrix.request.copy(selectiveMatrix = classless),
                        ),
                    updatedAt = 1L,
                ),
            )
            classless.validate()
            classless.withUserHosts(listOf("example.com"))

            BundledDiagnosticsProfileImporter(
                profileSource = StaticBundledDiagnosticsProfileSource(bundledJson),
                overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                profileCatalog = stores,
                clock = TestDiagnosticsHistoryClock(currentTime = 10L),
                json = json,
            ).importProfiles()

            val saved = stores.getProfile(SelectiveMatrixProfileId)!!
            assertEquals(bundledMatrix.version, saved.version)
            val matrix = json.decodeFromString(ProfileSpecWire.serializer(), saved.requestJson).selectiveMatrix!!
            matrix.validate()
            assertEquals(
                setOf("domestic_hosting", "foreign_datacenter", "cdn"),
                matrix.targets.map { it.targetClass }.toSet(),
            )
            assertTrue(matrix.targets.all { it.destinationAsn != null })
            val foreignHosts =
                matrix.targets
                    .filter { it.targetClass == TargetClassCdn || it.targetClass == TargetClassForeignDatacenter }
                    .map { java.net.URI(it.url).host }
            val quicHosts = bundledMatrix.request.quicTargets.map { it.host }
            assertTrue(quicHosts.isNotEmpty() && foreignHosts.containsAll(quicHosts))
            val providers =
                matrix.targets
                    .filter { java.net.URI(it.url).host in quicHosts }
                    .map { it.infrastructureGroup }
                    .distinct()
            assertTrue(providers.size >= 2)
        }

    @Test
    fun `importer leaves newer local versions untouched`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 10L)
            val importer =
                BundledDiagnosticsProfileImporter(
                    profileSource = StaticBundledDiagnosticsProfileSource(sampleBundledProfilesJson(json)),
                    overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                    profileCatalog = stores,
                    clock = clock,
                    json = json,
                )
            importer.importProfiles()
            val bundledProfile = stores.profilesState.value.first()
            stores.upsertProfile(
                bundledProfile.copy(
                    name = "Custom newer profile",
                    version = bundledProfile.version + 1,
                ),
            )
            stores.upsertPackVersion(
                TargetPackVersionEntity(
                    packId = "default-pack",
                    version = bundledProfile.version + 1,
                    importedAt = 1L,
                ),
            )

            importer.importProfiles()

            assertEquals("Custom newer profile", stores.getProfile(bundledProfile.id)?.name)
            assertEquals(bundledProfile.version + 1, stores.getPackVersion("default-pack")?.version)
        }

    @Test(expected = kotlinx.serialization.SerializationException::class)
    fun `importer rejects malformed bundled catalog shape`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 10L)
            val importer =
                BundledDiagnosticsProfileImporter(
                    profileSource = StaticBundledDiagnosticsProfileSource("[]"),
                    overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                    profileCatalog = stores,
                    clock = clock,
                    json = json,
                )

            importer.importProfiles()
        }

    @Test
    fun `importer applies a local override catalog by profile id`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 10L)
            val importer =
                BundledDiagnosticsProfileImporter(
                    profileSource = StaticBundledDiagnosticsProfileSource(sampleBundledProfilesJson(json)),
                    overrideSource =
                        StaticBundledDiagnosticsCatalogOverrideSource(
                            sampleOverrideProfilesJson(json),
                        ),
                    profileCatalog = stores,
                    clock = clock,
                    json = json,
                )

            importer.importProfiles()

            val profile = requireNotNull(stores.getProfile("default"))
            val spec = json.decodeProfileSpecWire(profile.requestJson)
            assertEquals("Default override", profile.name)
            assertEquals(4, profile.version)
            assertEquals(DiagnosticsProfileIntentBucket.MANUAL_SENSITIVE, spec.intentBucket)
            assertEquals(DiagnosticsLegalSafety.SENSITIVE, spec.legalSafety)
            assertEquals(listOf("override-pack@4"), spec.packRefs)
            assertEquals(listOf("cloudflare.com"), spec.domainTargets.map(DomainTarget::host))
            assertEquals(4, stores.getPackVersion("override-pack")?.version)
        }
}

private class StaticBundledDiagnosticsProfileSource(
    private val payload: String,
) : BundledDiagnosticsProfileSource {
    override fun readProfilesJson(): String = payload
}

private class StaticBundledDiagnosticsCatalogOverrideSource(
    private val payload: String?,
) : BundledDiagnosticsCatalogOverrideSource {
    override fun readProfilesJsonOrNull(): String? = payload
}

private fun sampleBundledProfilesJson(json: kotlinx.serialization.json.Json): String =
    json.encodeToString(
        BundledDiagnosticsCatalogWire.serializer(),
        BundledDiagnosticsCatalogWire(
            schemaVersion = 1,
            generatedAt = "2026-03-22",
            packs = listOf(BundledDiagnosticsPackWire(id = "default-pack", version = 3)),
            profiles =
                listOf(
                    BundledDiagnosticProfileWire(
                        id = "default",
                        name = "Default",
                        version = 3,
                        request =
                            ProfileSpecWire(
                                profileId = "default",
                                displayName = "Default",
                                executionPolicy =
                                    ProfileExecutionPolicyWire(
                                        manualOnly = false,
                                        allowBackground = false,
                                        requiresRawPath = false,
                                        probePersistencePolicy =
                                            com.poyka.ripdpi.diagnostics.contract.profile
                                                .ProbePersistencePolicyWire
                                                .MANUAL_ONLY,
                                    ),
                                packRefs = listOf("default-pack@3"),
                                domainTargets = listOf(DomainTarget(host = "example.org")),
                            ),
                    ),
                ),
        ),
    )

private fun sampleOverrideProfilesJson(json: kotlinx.serialization.json.Json): String =
    json.encodeToString(
        BundledDiagnosticsCatalogWire.serializer(),
        BundledDiagnosticsCatalogWire(
            schemaVersion = 1,
            generatedAt = "2026-04-20",
            packs = listOf(BundledDiagnosticsPackWire(id = "override-pack", version = 4)),
            profiles =
                listOf(
                    BundledDiagnosticProfileWire(
                        id = "default",
                        name = "Default override",
                        version = 4,
                        request =
                            ProfileSpecWire(
                                profileId = "default",
                                displayName = "Default override",
                                intentBucket = DiagnosticsProfileIntentBucket.MANUAL_SENSITIVE,
                                legalSafety = DiagnosticsLegalSafety.SENSITIVE,
                                executionPolicy =
                                    ProfileExecutionPolicyWire(
                                        manualOnly = true,
                                        allowBackground = false,
                                        requiresRawPath = false,
                                        probePersistencePolicy =
                                            com.poyka.ripdpi.diagnostics.contract.profile
                                                .ProbePersistencePolicyWire
                                                .MANUAL_ONLY,
                                    ),
                                packRefs = listOf("override-pack@4"),
                                domainTargets = listOf(DomainTarget(host = "cloudflare.com")),
                            ),
                    ),
                ),
        ),
    )
