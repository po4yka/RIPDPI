package com.poyka.ripdpi.service.provider.warp.enrollment

import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.profile.GlobalWarpEndpointScopeKey
import com.poyka.ripdpi.data.profile.WarpCredentialStore
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.profile.WarpEndpointStore
import com.poyka.ripdpi.data.profile.WarpProfile
import com.poyka.ripdpi.data.profile.WarpProfileStore
import com.poyka.ripdpi.data.warp.DefaultWarpProfileId
import com.poyka.ripdpi.data.warp.WarpAccountKindConsumerFree
import com.poyka.ripdpi.data.warp.WarpAccountKindConsumerPlus
import com.poyka.ripdpi.data.warp.WarpAccountKindZeroTrust
import com.poyka.ripdpi.data.warp.WarpScannerModeAutomatic
import com.poyka.ripdpi.data.warp.WarpScannerModeManual
import com.poyka.ripdpi.data.warp.WarpSetupStateNeedsAttention
import com.poyka.ripdpi.data.warp.WarpSetupStateNotConfigured
import com.poyka.ripdpi.data.warp.WarpSetupStateProvisioned
import com.poyka.ripdpi.service.provider.warp.WarpBootstrapLoopbackPortAllocator
import com.poyka.ripdpi.service.provider.warp.WarpBootstrapProxyRuntimePolicy
import com.poyka.ripdpi.service.provider.warp.endpoint.BuiltInWarpEndpointPoolV4
import com.poyka.ripdpi.service.provider.warp.endpoint.BuiltInWarpEndpointPoolV6
import com.poyka.ripdpi.service.provider.warp.endpoint.BuiltInWarpEndpointPorts
import com.poyka.ripdpi.service.provider.warp.endpoint.DefaultWarpEndpointScanner
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpCredentialStore
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpEndpointProbe
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpEndpointStore
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpProfileStore
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpProvisioningClient
import com.poyka.ripdpi.service.provider.warp.endpoint.FastWarpEndpointPorts
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointProbe
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointResolutionOrigin
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpEndpointScanner
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpProvisioningClient
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpProvisioningResult
import com.poyka.ripdpi.service.provider.warp.endpoint.WarpRegisterDeviceRequest
import com.poyka.ripdpi.service.provider.warp.endpoint.sampleWarpProvisioningResult
import com.poyka.ripdpi.service.provider.warp.endpoint.sampleZeroTrustImportRequest
import com.poyka.ripdpi.service.runtime.bootstrap.ManagedWarpBootstrapProxyRunner
import com.poyka.ripdpi.service.runtime.proxy.DefaultProxyRuntimeSupervisorFactory
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.wiring.BootstrapProxyRuntimeSupervisorSessionFactory
import com.poyka.ripdpi.service.session.config.HostAutolearnStoreController
import com.poyka.ripdpi.service.testsupport.OverlapTracker
import com.poyka.ripdpi.service.testsupport.TestAppSettingsRepository
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestProfileMutationCoordinator
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class WarpEnrollmentOrchestratorTest {
    @Test
    fun `older profile reset captures deletion before store mutex and preserves newer pause`() =
        runTest {
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val profiles = FakeWarpProfileStore()
            val credentials = FakeWarpCredentialStore()
            val endpoints = FakeWarpEndpointStore()
            val backing = TestProfileMutationCoordinator(TestAppSettingsRepository(), profiles, credentials, endpoints)
            var outcome: com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome? = null
            val mutations =
                object : com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator by backing {
                    override suspend fun captureMutation(
                        origin: com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin,
                    ) = com.poyka.ripdpi.data.profile
                        .ProfileMutationPreparation(origin, authority.reference())

                    override suspend fun deleteWarp(
                        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
                        profileId: String,
                        clearActive: Boolean,
                    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
                        outcome =
                            authority.invalidateForMutation(
                                preparation.origin,
                                "blocked-reset",
                                preparation.expectedPauseAuthority,
                            )
                        backing.deleteWarp(preparation, profileId, clearActive)
                        return checkNotNull(outcome)
                    }
                }
            val lock = WarpStoreMutationLock()
            lock.mutex.lock()
            val service = DefaultWarpCredentialProfileMutationService(profiles, credentials, endpoints, lock, mutations)
            val reset =
                async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { service.resetProfile("reset-fixture") }
            assertFalse(reset.isCompleted)
            val newer = authority.begin(com.poyka.ripdpi.data.status.Mode.Proxy, 300_000, authority.snapshotAuthority())
            lock.mutex.unlock()
            reset.await()
            assertEquals(com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome.Superseded, outcome)
            assertEquals(newer, authority.snapshot())
        }

    @Test
    fun `consumer registration stores profile credentials endpoint and app metadata`() =
        runTest {
            val appSettingsRepository = TestAppSettingsRepository()
            val profileStore = FakeWarpProfileStore()
            val credentialStore = FakeWarpCredentialStore()
            val endpointStore = FakeWarpEndpointStore()
            val provisioningClient =
                FakeWarpProvisioningClient(
                    registerResult =
                        sampleProvisioningResult().copy(
                            accountType = "free",
                            warpPlus = false,
                            license = "free-account-license",
                        ),
                )
            val orchestrator =
                createWarpEnrollmentOrchestrator(
                    appSettingsRepository = appSettingsRepository,
                    profileStore = profileStore,
                    credentialStore = credentialStore,
                    endpointStore = endpointStore,
                    provisioningClient = provisioningClient,
                )

            val snapshot =
                orchestrator.registerConsumerFree(
                    displayName = "Home WARP",
                    request = WarpRegisterDeviceRequest(publicKey = "pub", privateKey = "priv"),
                    profileId = "home-warp",
                    networkScopeKey = "wifi:home",
                )

            assertEquals("home-warp", snapshot.profile.id)
            assertEquals(WarpAccountKindConsumerFree, snapshot.profile.accountKind)
            assertEquals("home-warp", appSettingsRepository.snapshot().warpProfileId)
            assertEquals(WarpAccountKindConsumerFree, appSettingsRepository.snapshot().warpAccountKind)
            assertEquals(WarpSetupStateProvisioned, appSettingsRepository.snapshot().warpSetupState)
            assertEquals(WarpScannerModeAutomatic, appSettingsRepository.snapshot().warpLastScannerMode)
            assertEquals("home-warp", credentialStore.load("home-warp")?.profileId)
            assertEquals("free-account-license", credentialStore.load("home-warp")?.license)
            assertEquals("wifi:home", endpointStore.load("home-warp", "wifi:home")?.networkScopeKey)
        }

    @Test
    fun `local license attach and removal preserve saved account and setup state`() =
        runTest {
            listOf(WarpAccountKindConsumerFree, WarpAccountKindConsumerPlus).forEach { savedKind ->
                val settings = TestAppSettingsRepository()
                val profiles = FakeWarpProfileStore()
                val credentials = FakeWarpCredentialStore()
                val endpoints = FakeWarpEndpointStore()
                val profile =
                    WarpProfile(
                        accountKind = savedKind,
                        displayName = "Consumer",
                        setupState = WarpSetupStateNeedsAttention,
                    )
                profiles.save(profile)
                profiles.setActiveProfileId(profile.id)
                credentials.save(
                    profile.id,
                    WarpCredentials(
                        deviceId = "device-1",
                        accessToken = fixtureAccessValue("consumer"),
                        accountKind = savedKind,
                    ),
                )
                val orchestrator = createWarpEnrollmentOrchestrator(settings, profiles, credentials, endpoints)

                orchestrator.attachWarpPlusLicense(profile.id, "license-123")
                assertEquals(profile, profiles.load(profile.id))
                assertEquals(savedKind, credentials.load(profile.id)?.accountKind)
                assertEquals(savedKind, settings.snapshot().warpAccountKind)
                assertEquals(WarpSetupStateNeedsAttention, settings.snapshot().warpSetupState)
                assertEquals("license-123", credentials.load(profile.id)?.license)

                orchestrator.removeWarpPlusLicense(profile.id)
                assertEquals(profile, profiles.load(profile.id))
                assertEquals(savedKind, credentials.load(profile.id)?.accountKind)
                assertEquals(savedKind, settings.snapshot().warpAccountKind)
                assertEquals(WarpSetupStateNeedsAttention, settings.snapshot().warpSetupState)
                assertNull(credentials.load(profile.id)?.license)
            }
        }

    @Test
    fun `consumer refresh reconciles server account state and preserves local license`() =
        runTest {
            val free = sampleProvisioningResult().copy(accountType = "free", warpPlus = false)
            val cases =
                listOf(
                    Triple(WarpAccountKindConsumerPlus, free, WarpAccountKindConsumerFree),
                    Triple(
                        WarpAccountKindConsumerFree,
                        free.copy(accountType = "unlimited"),
                        WarpAccountKindConsumerPlus,
                    ),
                    Triple(WarpAccountKindConsumerFree, free.copy(warpPlus = true), WarpAccountKindConsumerPlus),
                )
            cases.forEach { (savedKind, provider, expectedKind) ->
                val settings = TestAppSettingsRepository()
                val profiles = FakeWarpProfileStore()
                val credentials = FakeWarpCredentialStore()
                val endpoints = FakeWarpEndpointStore()
                val profile = WarpProfile(accountKind = savedKind, displayName = "User name")
                profiles.save(profile)
                profiles.setActiveProfileId(profile.id)
                credentials.save(
                    profile.id,
                    provider.credentials.copy(
                        accountKind = savedKind,
                        displayName = "User name",
                        license = "local-license",
                    ),
                )
                endpoints.save(provider.endpoint.copy(networkScopeKey = GlobalWarpEndpointScopeKey))
                val orchestrator =
                    createWarpEnrollmentOrchestrator(
                        settings,
                        profiles,
                        credentials,
                        endpoints,
                        FakeWarpProvisioningClient(provider.copy(license = "server-license")),
                    )

                val refreshed = orchestrator.refreshActiveProfile()

                assertEquals(expectedKind, refreshed.profile.accountKind)
                assertEquals(expectedKind, credentials.load(profile.id)?.accountKind)
                assertEquals(expectedKind, settings.snapshot().warpAccountKind)
                assertEquals("User name", refreshed.profile.displayName)
                assertEquals("local-license", credentials.load(profile.id)?.license)
            }
        }

    @Test
    fun `zero trust import stores organization and activates profile`() =
        runTest {
            val zeroTrustAccessValue = fixtureAccessValue("corp")
            val appSettingsRepository = TestAppSettingsRepository()
            val profileStore = FakeWarpProfileStore()
            val credentialStore = FakeWarpCredentialStore()
            val endpointStore = FakeWarpEndpointStore()
            val orchestrator =
                createWarpEnrollmentOrchestrator(
                    appSettingsRepository = appSettingsRepository,
                    profileStore = profileStore,
                    credentialStore = credentialStore,
                    endpointStore = endpointStore,
                )

            val snapshot =
                orchestrator.importZeroTrustProfile(
                    sampleZeroTrustImportRequest().copy(accessToken = zeroTrustAccessValue),
                )

            assertEquals(WarpAccountKindZeroTrust, snapshot.profile.accountKind)
            assertEquals("acme", snapshot.profile.zeroTrustOrg)
            assertEquals("corp", appSettingsRepository.snapshot().warpProfileId)
            assertEquals(WarpAccountKindZeroTrust, appSettingsRepository.snapshot().warpAccountKind)
            assertEquals("acme", appSettingsRepository.snapshot().warpZeroTrustOrg)
            assertEquals(WarpScannerModeManual, appSettingsRepository.snapshot().warpLastScannerMode)
            assertEquals("127.0.0.1", snapshot.endpoint?.ipv4)
            assertEquals("corp", snapshot.endpoint?.profileId)
        }

    @Test
    fun `reset clears active profile metadata and stored records`() =
        runTest {
            val resetAccessValue = fixtureAccessValue("reset")
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpProfileId("corp")
                            .setWarpAccountKind(WarpAccountKindZeroTrust)
                            .setWarpZeroTrustOrg("acme")
                            .setWarpSetupState(WarpSetupStateProvisioned)
                            .build(),
                )
            val profileStore = FakeWarpProfileStore()
            val credentialStore = FakeWarpCredentialStore()
            val endpointStore = FakeWarpEndpointStore()
            profileStore.save(
                WarpProfile(
                    id = "corp",
                    accountKind = WarpAccountKindZeroTrust,
                    displayName = "Corp",
                    zeroTrustOrg = "acme",
                    setupState = WarpSetupStateProvisioned,
                ),
            )
            profileStore.setActiveProfileId("corp")
            credentialStore.save(
                "corp",
                WarpCredentials(
                    profileId = "corp",
                    deviceId = "device",
                    accessToken = resetAccessValue,
                ),
            )
            endpointStore.save(
                WarpEndpointCacheEntry(
                    profileId = "corp",
                    networkScopeKey = "wifi:corp",
                    host = "engage.cloudflareclient.com",
                    port = 2408,
                ),
            )
            val orchestrator =
                createWarpEnrollmentOrchestrator(
                    appSettingsRepository = appSettingsRepository,
                    profileStore = profileStore,
                    credentialStore = credentialStore,
                    endpointStore = endpointStore,
                )

            orchestrator.resetProfile("corp")

            assertNull(profileStore.load("corp"))
            assertNull(credentialStore.load("corp"))
            assertNull(endpointStore.load("corp", "wifi:corp"))
            assertEquals(DefaultWarpProfileId, appSettingsRepository.snapshot().warpProfileId)
            assertEquals(WarpAccountKindConsumerFree, appSettingsRepository.snapshot().warpAccountKind)
            assertEquals("", appSettingsRepository.snapshot().warpZeroTrustOrg)
            assertEquals(WarpSetupStateNotConfigured, appSettingsRepository.snapshot().warpSetupState)
        }

    @Test
    fun `managed bootstrap proxy runner starts transient proxy for provisioning`() =
        runTest {
            val appSettingsRepository = TestAppSettingsRepository()
            val proxyFactory = TestRipDpiProxyFactory()
            val bootstrapSessionFactory =
                object : BootstrapProxyRuntimeSupervisorSessionFactory {
                    override fun create(scope: kotlinx.coroutines.CoroutineScope): ProxyRuntimeSupervisor =
                        DefaultProxyRuntimeSupervisorFactory(
                            proxyFactory,
                            NoStoreHostAutolearnController,
                            com.poyka.ripdpi.data.network
                                .DiagnosticsNetworkEpochProvider { null },
                        ).create(
                            scope = scope,
                            dispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                            networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                        )
                }
            val runner =
                ManagedWarpBootstrapProxyRunner(
                    portAllocator = WarpBootstrapLoopbackPortAllocator(),
                    runtimePolicy = WarpBootstrapProxyRuntimePolicy(appSettingsRepository),
                    bootstrapProxyRuntimeSupervisorSessionFactory = bootstrapSessionFactory,
                    scope = backgroundScope,
                )

            var seenProxy: WarpBootstrapProxyConfig? = null
            val result =
                runner.withBootstrapProxy { proxy ->
                    seenProxy = proxy
                    "ok"
                }

            assertEquals("ok", result)
            assertNotNull(seenProxy)
            assertEquals("127.0.0.1", seenProxy?.host)
            assertNotNull(proxyFactory.lastRuntime.lastPreferences)
            val preferences = proxyFactory.lastRuntime.lastPreferences as RipDpiProxyUIPreferences
            assertFalse(preferences.relay.enabled)
            assertFalse(preferences.warp.enabled)
            assertTrue(
                preferences.hosts.entries
                    .orEmpty()
                    .contains("api.cloudflareclient.com"),
            )
            assertEquals(seenProxy?.port, preferences.listen.port)
            assertEquals(1, proxyFactory.lastRuntime.stopCount)
        }

    @Test
    fun `refresh marks active profile needs attention when auth fails and keeps credentials`() =
        runTest {
            val accessValue = fixtureAccessValue("refresh")
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpProfileId(DefaultWarpProfileId)
                            .build(),
                )
            val profileStore = FakeWarpProfileStore()
            val credentialStore = FakeWarpCredentialStore()
            val endpointStore = FakeWarpEndpointStore()
            profileStore.save(
                WarpProfile(
                    id = DefaultWarpProfileId,
                    accountKind = WarpAccountKindConsumerFree,
                    displayName = "Default",
                    setupState = WarpSetupStateProvisioned,
                ),
            )
            profileStore.setActiveProfileId(DefaultWarpProfileId)
            credentialStore.save(
                DefaultWarpProfileId,
                WarpCredentials(
                    profileId = DefaultWarpProfileId,
                    deviceId = "device-1",
                    accessToken = accessValue,
                    privateKey = "private-key",
                    publicKey = "public-key",
                    peerPublicKey = "peer-key",
                ),
            )
            val orchestrator =
                createWarpEnrollmentOrchestrator(
                    appSettingsRepository = appSettingsRepository,
                    profileStore = profileStore,
                    credentialStore = credentialStore,
                    endpointStore = endpointStore,
                    provisioningClient =
                        FakeWarpProvisioningClient(
                            registerResult = sampleProvisioningResult(),
                            refreshError = IOException("HTTP 403"),
                        ),
                )

            val error =
                runCatching {
                    orchestrator.refreshActiveProfile("wifi:home")
                }.exceptionOrNull()

            assertEquals("IOException", error?.javaClass?.simpleName)
            assertEquals("HTTP 403", error?.message)
            assertEquals(WarpSetupStateNeedsAttention, profileStore.load(DefaultWarpProfileId)?.setupState)
            assertEquals(WarpSetupStateNeedsAttention, appSettingsRepository.snapshot().warpSetupState)
            assertEquals(accessValue, credentialStore.load(DefaultWarpProfileId)?.accessToken)
        }

    @Test
    fun `managed bootstrap proxy runner allows deterministic overlap coverage`() =
        runTest {
            val appSettingsRepository = TestAppSettingsRepository()
            val proxyFactory = TestRipDpiProxyFactory()
            val overlapTracker = OverlapTracker()
            val firstEntered = CompletableDeferred<Unit>()
            val secondEntered = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val bootstrapSessionFactory =
                object : BootstrapProxyRuntimeSupervisorSessionFactory {
                    override fun create(scope: kotlinx.coroutines.CoroutineScope): ProxyRuntimeSupervisor =
                        DefaultProxyRuntimeSupervisorFactory(
                            proxyFactory,
                            NoStoreHostAutolearnController,
                            com.poyka.ripdpi.data.network
                                .DiagnosticsNetworkEpochProvider { null },
                        ).create(
                            scope = scope,
                            dispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
                            networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                        )
                }
            val runner =
                ManagedWarpBootstrapProxyRunner(
                    portAllocator = WarpBootstrapLoopbackPortAllocator(),
                    runtimePolicy = WarpBootstrapProxyRuntimePolicy(appSettingsRepository),
                    bootstrapProxyRuntimeSupervisorSessionFactory = bootstrapSessionFactory,
                    scope = backgroundScope,
                )

            val first =
                backgroundScope.async {
                    runner.withBootstrapProxy {
                        overlapTracker.begin()
                        try {
                            firstEntered.complete(Unit)
                            releaseFirst.await()
                            "first"
                        } finally {
                            overlapTracker.end()
                        }
                    }
                }

            firstEntered.await()

            val second =
                backgroundScope.async {
                    runner.withBootstrapProxy {
                        overlapTracker.begin()
                        try {
                            secondEntered.complete(Unit)
                            "second"
                        } finally {
                            overlapTracker.end()
                        }
                    }
                }

            secondEntered.await()
            releaseFirst.complete(Unit)

            assertEquals("first", first.await())
            assertEquals("second", second.await())
            assertEquals(2, overlapTracker.maxConcurrent)
            assertEquals(2, proxyFactory.runtimes.size)
            assertEquals(1, proxyFactory.runtimes[0].stopCount)
            assertEquals(1, proxyFactory.runtimes[1].stopCount)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WarpEndpointScannerTest {
    @Test
    fun `disabled endpoint scanner keeps the saved candidate without probing`() =
        runTest {
            val settings =
                TestAppSettingsRepository(
                    AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setWarpScannerEnabled(false)
                        .build(),
                )
            val cached =
                WarpEndpointCacheEntry(
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:home",
                    host = "192.0.2.10",
                    port = 2408,
                    source = "saved",
                    updatedAtEpochMillis = 1L,
                )
            val endpoints = FakeWarpEndpointStore().apply { save(cached) }
            val scanner =
                DefaultWarpEndpointScanner(
                    settings,
                    endpoints,
                    object : WarpEndpointProbe {
                        override suspend fun probe(
                            candidate: WarpEndpointCacheEntry,
                            timeoutMillis: Int,
                        ): WarpEndpointCacheEntry? =
                            throw AssertionError("Disabled scanning must not start a network probe")
                    },
                )

            val selected =
                scanner.resolveEndpoint(
                    DefaultWarpProfileId,
                    "wifi:home",
                    null,
                    WarpEndpointResolutionOrigin.RuntimeProvisioning,
                )

            assertEquals("192.0.2.10", selected?.host)
            assertEquals(2408, selected?.port)
            assertEquals(1L, selected?.updatedAtEpochMillis)
        }

    @Test
    fun `endpoint scanner clears stale scoped endpoint and falls back to healthy global endpoint`() =
        runTest {
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpScannerEnabled(true)
                            .build(),
                )
            val endpointStore = FakeWarpEndpointStore()
            endpointStore.save(
                WarpEndpointCacheEntry(
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:home",
                    host = "engage.cloudflareclient.com",
                    ipv4 = "162.159.192.1",
                    port = 2408,
                    source = "scanner",
                    updatedAtEpochMillis = 0L,
                ),
            )
            endpointStore.save(
                WarpEndpointCacheEntry(
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = GlobalWarpEndpointScopeKey,
                    host = "engage.cloudflareclient.com",
                    ipv4 = "188.114.96.7",
                    port = 2408,
                    source = "scanner",
                    updatedAtEpochMillis = 0L,
                ),
            )
            val scanner =
                DefaultWarpEndpointScanner(
                    appSettingsRepository = appSettingsRepository,
                    endpointStore = endpointStore,
                    endpointProbe =
                        FakeWarpEndpointProbe(
                            responders =
                                mapOf(
                                    "188.114.96.7" to 18L,
                                ),
                        ),
                )

            val resolved =
                scanner.resolveEndpoint(
                    origin = WarpEndpointResolutionOrigin.UserMutation,
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:home",
                    provisioned = null,
                )

            assertEquals("188.114.96.7", resolved?.ipv4)
            assertEquals("wifi:home", resolved?.networkScopeKey)
            assertEquals("188.114.96.7", endpointStore.load(DefaultWarpProfileId, "wifi:home")?.ipv4)
        }

    @Test
    fun `endpoint scanner reuses fresh scoped endpoint without probing`() =
        runTest {
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpScannerEnabled(true)
                            .build(),
                )
            val endpointStore = FakeWarpEndpointStore()
            endpointStore.save(
                WarpEndpointCacheEntry(
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:home",
                    host = "engage.cloudflareclient.com",
                    ipv4 = "162.159.192.1",
                    port = 2408,
                    source = "scanner_native",
                    updatedAtEpochMillis = System.currentTimeMillis(),
                ),
            )
            val probe = FakeWarpEndpointProbe()
            val scanner =
                DefaultWarpEndpointScanner(
                    appSettingsRepository = appSettingsRepository,
                    endpointStore = endpointStore,
                    endpointProbe = probe,
                )

            val resolved =
                scanner.resolveEndpoint(
                    origin = WarpEndpointResolutionOrigin.UserMutation,
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:home",
                    provisioned = null,
                )

            assertEquals("162.159.192.1", resolved?.ipv4)
            assertEquals(0, probe.calls)
        }

    @Test
    fun `endpoint scanner uses provisioned endpoint before built in fast pool`() =
        runTest {
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpScannerEnabled(true)
                            .build(),
                )
            val endpointStore = FakeWarpEndpointStore()
            val probe =
                FakeWarpEndpointProbe(
                    responders =
                        mapOf(
                            "203.0.113.42:2408" to 27L,
                            "188.114.99.1:2408" to 3L,
                        ),
                )
            val scanner =
                DefaultWarpEndpointScanner(
                    appSettingsRepository = appSettingsRepository,
                    endpointStore = endpointStore,
                    endpointProbe = probe,
                )

            val resolved =
                scanner.resolveEndpoint(
                    origin = WarpEndpointResolutionOrigin.UserMutation,
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:travel",
                    provisioned =
                        WarpEndpointCacheEntry(
                            profileId = DefaultWarpProfileId,
                            networkScopeKey = "",
                            ipv4 = "203.0.113.42",
                            port = 2408,
                            source = "registration",
                        ),
                )

            assertEquals("203.0.113.42", resolved?.ipv4)
            assertEquals("wifi:travel", resolved?.networkScopeKey)
            assertEquals(1, probe.calls)
            assertEquals("203.0.113.42", endpointStore.load(DefaultWarpProfileId, GlobalWarpEndpointScopeKey)?.ipv4)
        }

    @Test
    fun `endpoint scanner uses fast built in warp pool when no cache exists`() =
        runTest {
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpScannerEnabled(true)
                            .build(),
                )
            val endpointStore = FakeWarpEndpointStore()
            val probe =
                FakeWarpEndpointProbe(
                    responders =
                        mapOf(
                            "188.114.99.1:2408" to 11L,
                        ),
                )
            val scanner =
                DefaultWarpEndpointScanner(
                    appSettingsRepository = appSettingsRepository,
                    endpointStore = endpointStore,
                    endpointProbe = probe,
                )

            val resolved =
                scanner.resolveEndpoint(
                    origin = WarpEndpointResolutionOrigin.UserMutation,
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "wifi:travel",
                    provisioned = null,
                )

            assertEquals("wifi:travel", resolved?.networkScopeKey)
            assertEquals("188.114.99.1", resolved?.ipv4)
            assertEquals("188.114.99.1", endpointStore.load(DefaultWarpProfileId, GlobalWarpEndpointScopeKey)?.ipv4)
            assertEquals(fastBuiltInWarpMatrixSize(), probe.calls)
            assertTrue(probe.calls < fullBuiltInWarpMatrixSize())
        }

    @Test
    fun `endpoint scanner falls back to full built in port matrix when fast pool misses`() =
        runTest {
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpScannerEnabled(true)
                            .build(),
                )
            val endpointStore = FakeWarpEndpointStore()
            val probe =
                FakeWarpEndpointProbe(
                    responders =
                        mapOf(
                            "188.114.96.1:8854" to 9L,
                        ),
                )
            val scanner =
                DefaultWarpEndpointScanner(
                    appSettingsRepository = appSettingsRepository,
                    endpointStore = endpointStore,
                    endpointProbe = probe,
                )

            val resolved =
                scanner.resolveEndpoint(
                    origin = WarpEndpointResolutionOrigin.UserMutation,
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "cellular:test",
                    provisioned = null,
                )

            assertEquals("188.114.96.1", resolved?.ipv4)
            assertEquals(8854, resolved?.port)
            assertEquals(fullBuiltInWarpMatrixSize(), probe.calls)
        }

    @Test
    fun `endpoint scanner probes full built in port matrix in manual scanner mode`() =
        runTest {
            val appSettingsRepository =
                TestAppSettingsRepository(
                    initial =
                        com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setWarpScannerEnabled(true)
                            .setWarpLastScannerMode(WarpScannerModeManual)
                            .build(),
                )
            val endpointStore = FakeWarpEndpointStore()
            val probe =
                FakeWarpEndpointProbe(
                    responders =
                        mapOf(
                            "188.114.96.1:8854" to 9L,
                        ),
                )
            val scanner =
                DefaultWarpEndpointScanner(
                    appSettingsRepository = appSettingsRepository,
                    endpointStore = endpointStore,
                    endpointProbe = probe,
                )

            val resolved =
                scanner.resolveEndpoint(
                    origin = WarpEndpointResolutionOrigin.UserMutation,
                    profileId = DefaultWarpProfileId,
                    networkScopeKey = "cellular:test",
                    provisioned = null,
                )

            assertEquals("188.114.96.1", resolved?.ipv4)
            assertEquals(8854, resolved?.port)
            assertEquals(fullBuiltInWarpMatrixSize(), probe.calls)
        }
}

private fun sampleProvisioningResult(): WarpProvisioningResult =
    WarpProvisioningResult(
        credentials =
            WarpCredentials(
                profileId = DefaultWarpProfileId,
                deviceId = "device-123",
                accessToken = fixtureAccessValue("provisioning"),
                privateKey = "private-key",
                publicKey = "public-key",
            ),
        accountId = "account-123",
        accountType = "free",
        warpPlus = false,
        premiumData = 0L,
        quota = 0L,
        license = null,
        interfaceAddressV4 = "172.16.0.2/32",
        interfaceAddressV6 = "2606:4700:110:8a36::2/128",
        peerPublicKey = "peer-public-key",
        endpoint =
            WarpEndpointCacheEntry(
                networkScopeKey = "",
                host = "engage.cloudflareclient.com",
                ipv4 = "162.159.192.1",
                port = 2408,
                source = "registration",
            ),
        reservedBytes = byteArrayOf(1, 2, 3),
    )

private fun fixtureAccessValue(suffix: String): String = listOf("access", "value", suffix).joinToString("-")

class WarpStoreCompensationTest {
    @Test
    fun `failed registration DataStore update removes new WARP profile credentials and endpoint`() =
        runTest {
            val stores = CompensationStores()
            val previousSettings = stores.settings.snapshot()
            stores.settings.failNextUpdateAfterWrite = true

            val error =
                runCatching {
                    stores.orchestrator.registerConsumerFree(
                        displayName = "Home WARP",
                        request = WarpRegisterDeviceRequest(publicKey = "pub", privateKey = "priv"),
                        profileId = "home-warp",
                        networkScopeKey = "wifi:home",
                    )
                }.exceptionOrNull()

            assertNotNull(error)
            assertNull(stores.profiles.load("home-warp"))
            assertNull(stores.credentials.load("home-warp"))
            assertNull(stores.endpoints.load("home-warp", "wifi:home"))
            assertNull(stores.profiles.activeProfileId())
            assertEquals(previousSettings, stores.settings.snapshot())
        }

    @Test
    fun `failed WARP DataStore update restores profile credentials active id and settings`() =
        runTest {
            val stores = CompensationStores()
            val (previousProfile, previousCredentials) = stores.seedActiveProfile()
            stores.settings.update {
                setWarpProfileId(DefaultWarpProfileId)
                setWarpAccountKind(WarpAccountKindConsumerFree)
                setWarpSetupState(WarpSetupStateProvisioned)
            }
            val previousSettings = stores.settings.snapshot()
            stores.settings.failNextUpdateAfterWrite = true

            val error =
                runCatching {
                    stores.orchestrator.attachWarpPlusLicense(DefaultWarpProfileId, "new-license")
                }.exceptionOrNull()

            assertNotNull(error)
            assertEquals(previousProfile, stores.profiles.load(DefaultWarpProfileId))
            assertEquals(previousCredentials, stores.credentials.load(DefaultWarpProfileId))
            assertEquals(DefaultWarpProfileId, stores.profiles.activeProfileId())
            assertEquals(previousSettings, stores.settings.snapshot())
        }

    @Test
    fun `failed WARP credential update restores profile credentials and settings`() =
        runTest {
            val stores = CompensationStores()
            val (previousProfile, previousCredentials) = stores.seedActiveProfile()
            val previousSettings = stores.settings.snapshot()
            stores.credentials.failNextSaveAfterWrite = true

            val error =
                runCatching {
                    stores.orchestrator.attachWarpPlusLicense(DefaultWarpProfileId, "new-license")
                }.exceptionOrNull()

            assertNotNull(error)
            assertEquals(previousProfile, stores.profiles.load(DefaultWarpProfileId))
            assertEquals(previousCredentials, stores.credentials.load(DefaultWarpProfileId))
            assertEquals(previousSettings, stores.settings.snapshot())
        }

    private class CompensationStores {
        val settings = TestAppSettingsRepository()
        val profiles = FakeWarpProfileStore()
        val credentials = FakeWarpCredentialStore()
        val endpoints = FakeWarpEndpointStore()
        val orchestrator =
            createWarpEnrollmentOrchestrator(
                appSettingsRepository = settings,
                profileStore = profiles,
                credentialStore = credentials,
                endpointStore = endpoints,
            )

        suspend fun seedActiveProfile(): Pair<WarpProfile, WarpCredentials> {
            val profile =
                WarpProfile(
                    id = DefaultWarpProfileId,
                    accountKind = WarpAccountKindConsumerFree,
                    displayName = "Consumer",
                    setupState = WarpSetupStateProvisioned,
                )
            val credentials =
                WarpCredentials(
                    profileId = DefaultWarpProfileId,
                    deviceId = "device-1",
                    accessToken = listOf("access", "value", "consumer").joinToString("-"),
                )
            profiles.save(profile)
            profiles.setActiveProfileId(DefaultWarpProfileId)
            this.credentials.save(DefaultWarpProfileId, credentials)
            return profile to credentials
        }
    }
}

private fun fullBuiltInWarpMatrixSize(): Int =
    BuiltInWarpEndpointPoolV4.size * BuiltInWarpEndpointPorts.size + BuiltInWarpEndpointPoolV6.size

private fun fastBuiltInWarpMatrixSize(): Int =
    BuiltInWarpEndpointPoolV4.size * FastWarpEndpointPorts.size + BuiltInWarpEndpointPoolV6.size

private fun createWarpEnrollmentOrchestrator(
    appSettingsRepository: TestAppSettingsRepository,
    profileStore: WarpProfileStore,
    credentialStore: WarpCredentialStore,
    endpointStore: WarpEndpointStore,
    provisioningClient: WarpProvisioningClient =
        FakeWarpProvisioningClient(registerResult = sampleWarpProvisioningResult()),
    bootstrapProxyRunner: WarpBootstrapProxyRunner = PassthroughWarpBootstrapProxyRunner(),
    endpointScanner: WarpEndpointScanner =
        DefaultWarpEndpointScanner(
            appSettingsRepository,
            endpointStore,
            FakeWarpEndpointProbe(),
        ),
): DefaultWarpEnrollmentOrchestrator {
    val mutationLock = WarpStoreMutationLock()
    val profileMutations =
        TestProfileMutationCoordinator(
            settings = appSettingsRepository,
            profiles = profileStore,
            credentials = credentialStore,
            endpoints = endpointStore,
        )
    val activationService =
        DefaultWarpProfileActivationService(
            profileStore = profileStore,
            credentialStore = credentialStore,
            endpointStore = endpointStore,
            profileMutations = profileMutations,
            mutationLock = mutationLock,
        )
    return DefaultWarpEnrollmentOrchestrator(
        enrollmentFlowService =
            DefaultWarpEnrollmentFlowService(
                appSettingsRepository = appSettingsRepository,
                profileStore = profileStore,
                credentialStore = credentialStore,
                endpointStore = endpointStore,
                provisioningClient = provisioningClient,
                bootstrapProxyRunner = bootstrapProxyRunner,
                endpointScanner = endpointScanner,
                profileActivationService = activationService,
                mutationLock = mutationLock,
                profileMutations = profileMutations,
            ),
        credentialProfileMutationService =
            DefaultWarpCredentialProfileMutationService(
                profileStore = profileStore,
                credentialStore = credentialStore,
                endpointStore = endpointStore,
                mutationLock = mutationLock,
                profileMutations = profileMutations,
            ),
    )
}

internal object NoStoreHostAutolearnController : HostAutolearnStoreController {
    override fun hasStore(): Boolean = false

    override fun clearStore(): Boolean = true

    override fun markErasePending(): Boolean = true

    override fun applyPendingErase(): Boolean = true
}
