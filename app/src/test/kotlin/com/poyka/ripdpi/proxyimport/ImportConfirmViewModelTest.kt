package com.poyka.ripdpi.proxyimport

import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindSsh
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelaySshAuthTypePassword
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.data.fakes.FakeAppSettingsRepository
import com.poyka.ripdpi.data.fakes.FakeRelayCredentialStore
import com.poyka.ripdpi.data.fakes.FakeRelayProfileStore
import com.poyka.ripdpi.data.subscription.delivery.BootstrapConsumer
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingAction
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.proxyimport.activation.RelayProfileActivator
import com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator
import com.poyka.ripdpi.subscription.refresh.SubscriptionRefreshResult
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.screens.connection.imports.ImportedServerSelectionResult
import com.poyka.ripdpi.ui.screens.connection.imports.ProfileImportConfirmViewModel
import com.poyka.ripdpi.ui.screens.connection.imports.SubscriptionImportConfirmViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Tests for the minimal import-confirmation destinations. Each confirmation screen shows
 * the parsed profile or subscription and an Add action that saves it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImportConfirmViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `preview refuses plain VLESS before saving`() =
        runTest {
            val profiles = FakeRelayProfileStore()
            val profile =
                ProxyProfile.Vless(
                    id = "p1",
                    displayName = "Tokyo",
                    groupId = "",
                    server = "example.com",
                    serverPort = 443,
                    uuid = "uuid",
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                profiles,
                                FakeRelayCredentialStore(),
                                FakeAppSettingsRepository(),
                            ),
                            clock = SystemAppClock,
                        ),
                )

            val pending = PendingProxyImportStore(nanoTime = SystemAppClock::nanoTime)
            assertTrue(viewModel.loadProfile(pending.stage(profile), pending))
            assertEquals(R.string.import_error_unsupported, viewModel.uiState.value.admissionErrorRes)
            viewModel.confirm()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.importing)
            assertNull(state.errorRes)
            assertTrue(profiles.list().isEmpty())
        }

    @Test
    fun `preview refuses TUIC raw config before saving`() =
        runTest {
            val profiles = FakeRelayProfileStore()
            val profile =
                ProxyProfile.RawConfig(
                    id = "tuic-node",
                    displayName = "TUIC Tokyo",
                    groupId = "",
                    config = "tuic://uuid:pass@tuic.example:443?sni=tuic.example#TUIC%20Tokyo",
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                profiles,
                                FakeRelayCredentialStore(),
                                FakeAppSettingsRepository(),
                            ),
                            clock = SystemAppClock,
                        ),
                )

            val pending = PendingProxyImportStore(nanoTime = SystemAppClock::nanoTime)
            assertTrue(viewModel.loadProfile(pending.stage(profile), pending))
            assertEquals(R.string.import_error_unsupported, viewModel.uiState.value.admissionErrorRes)
            viewModel.confirm()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNull(state.errorRes)
            assertTrue(profiles.list().isEmpty())
        }

    @Test
    fun `preview reports invalid REALITY material before saving`() =
        runTest {
            val profiles = FakeRelayProfileStore()
            val profile =
                ProxyProfile.VlessReality(
                    id = "bad-node",
                    displayName = "Broken",
                    groupId = "",
                    server = "edge.example.com",
                    serverPort = 443,
                    uuid = "11111111-2222-3333-4444-555555555555",
                    // Not base64 32-byte key material -> validation fails.
                    realityPublicKey = "tooshort",
                    realityShortId = "",
                    serverName = "target.example.com",
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                profiles,
                                FakeRelayCredentialStore(),
                                FakeAppSettingsRepository(),
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            assertEquals(R.string.import_profile_confirm_error, viewModel.uiState.value.admissionErrorRes)
            viewModel.confirm()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.importing)
            assertNull(state.errorRes)
            assertTrue(profiles.list().isEmpty())
        }

    @Test
    fun `saved profile is selected by its import id and Connect asks to start`() =
        runTest {
            val selected = mutableListOf<String>()
            val viewModel =
                ProfileImportConfirmViewModel(
                    trojanActivator(),
                    serverSelection = { id ->
                        selected.add(id)
                        ImportedServerSelectionResult.Selected
                    },
                )
            viewModel.setProfile(selectableTrojan)
            viewModel.select(connect = true)
            advanceUntilIdle()
            assertTrue(selected.isEmpty())

            viewModel.confirm()
            advanceUntilIdle()
            viewModel.selectedEvents.test {
                viewModel.select(connect = true)
                assertEquals(true, awaitItem())
            }
            assertEquals(listOf(selectableTrojan.id), selected)
            viewModel.select(connect = true)
            advanceUntilIdle()
            assertEquals(1, selected.size)
        }

    @Test
    fun `Connect does not ask to start a service that already follows the selection`() =
        runTest {
            val viewModel =
                ProfileImportConfirmViewModel(
                    trojanActivator(),
                    serverSelection = { ImportedServerSelectionResult.AppliedToRunningService },
                )
            viewModel.setProfile(selectableTrojan)
            viewModel.confirm()
            advanceUntilIdle()
            viewModel.selectedEvents.test {
                viewModel.select(connect = true)
                assertEquals(false, awaitItem())
            }
        }

    @Test
    fun `a selection that does not apply shows an error and stays on screen`() =
        runTest {
            val viewModel =
                ProfileImportConfirmViewModel(
                    trojanActivator(),
                    serverSelection = { ImportedServerSelectionResult.Failed },
                )
            viewModel.setProfile(selectableTrojan)
            viewModel.confirm()
            advanceUntilIdle()
            viewModel.selectedEvents.test {
                viewModel.select(connect = false)
                advanceUntilIdle()
                expectNoEvents()
            }
            assertEquals(R.string.relay_editor_activation_failed, viewModel.uiState.value.errorRes)
            assertFalse(viewModel.uiState.value.selecting)
        }

    private val selectableTrojan =
        ProxyProfile.Trojan("selectable-trojan", "Tokyo", "", "trojan.example", 443, "fixture-password")

    private fun trojanActivator() =
        RelayProfileActivator(
            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                FakeRelayProfileStore(),
                FakeRelayCredentialStore(),
                FakeAppSettingsRepository(),
            ),
            clock = SystemAppClock,
        )

    @Test
    fun `confirming a trojan profile saves it once under its import id`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val trojanCredential = relayImportCredentialFixture("trojan")
            val profile =
                ProxyProfile.Trojan(
                    id = "trojan-node",
                    displayName = "Trojan",
                    groupId = "",
                    server = "trojan.example",
                    serverPort = 443,
                    password = trojanCredential,
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            assertNull(viewModel.uiState.value.admissionErrorRes)
            viewModel.confirm()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.saved)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            val relayCredentials = relayCredentialStore.load(profile.id)
            assertEquals(listOf(profile.id), relayProfileStore.list().map { it.id })
            assertEquals(profile.displayName, relayProfile?.operatorName)
            assertEquals(RelayKindTrojan, relayProfile?.kind)
            assertEquals("trojan.example", relayProfile?.server)
            assertEquals("trojan.example", relayProfile?.serverName)
            assertEquals(trojanCredential, relayCredentials?.trojanPassword)
        }

    @Test
    fun `confirming a shadowsocks profile import saves the relay profile`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val shadowsocksCredential = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
            val profile =
                ProxyProfile.Shadowsocks(
                    id = "ss-node",
                    displayName = "Shadowsocks",
                    groupId = "",
                    server = "ss.example",
                    serverPort = 8388,
                    method = "2022-blake3-aes-256-gcm",
                    password = shadowsocksCredential,
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            val relayCredentials = relayCredentialStore.load(profile.id)
            assertEquals(RelayKindShadowsocks, relayProfile?.kind)
            assertEquals("ss.example", relayProfile?.server)
            assertEquals("ss.example", relayProfile?.serverName)
            assertEquals("2022-blake3-aes-256-gcm", relayCredentials?.shadowsocksMethod)
            assertEquals(shadowsocksCredential, relayCredentials?.shadowsocksPassword)
        }

    @Test
    fun `confirming an anytls profile import saves the relay profile`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val anyTlsCredential = relayImportCredentialFixture("anytls")
            val profile =
                ProxyProfile.AnyTls(
                    id = "anytls-node",
                    displayName = "AnyTLS",
                    groupId = "",
                    server = "anytls.example",
                    serverPort = 443,
                    serverName = "front.example",
                    password = anyTlsCredential,
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            val relayCredentials = relayCredentialStore.load(profile.id)
            assertEquals(RelayKindAnyTls, relayProfile?.kind)
            assertEquals("anytls.example", relayProfile?.server)
            assertEquals("front.example", relayProfile?.serverName)
            assertEquals(anyTlsCredential, relayCredentials?.anyTlsPassword)
        }

    @Test
    fun `confirming a vless-reality profile import saves the reality_tcp transport`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val profile =
                ProxyProfile.VlessReality(
                    id = "reality-node",
                    displayName = "Reality TCP",
                    groupId = "",
                    server = "edge.example.com",
                    serverPort = 443,
                    uuid = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                    realityPublicKey = ValidRealityPublicKey,
                    realityShortId = "abcd1234",
                    serverName = "target.example.com",
                    flow = "xtls-rprx-vision-udp443",
                    fingerprint = "chrome",
                    xhttpPath = null,
                    xhttpHost = null,
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            val relayCredentials = relayCredentialStore.load(profile.id)
            assertEquals(RelayKindVlessReality, relayProfile?.kind)
            assertEquals("edge.example.com", relayProfile?.server)
            assertEquals(443, relayProfile?.serverPort)
            assertEquals("target.example.com", relayProfile?.serverName)
            assertEquals(ValidRealityPublicKey, relayProfile?.realityPublicKey)
            assertEquals("abcd1234", relayProfile?.realityShortId)
            assertEquals(RelayVlessTransportRealityTcp, relayProfile?.vlessTransport)
            assertTrue(relayProfile?.udpEnabled == true)
            assertEquals("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", relayCredentials?.vlessUuid)
        }

    @Test
    fun `confirming a vless-reality profile import with xhttp transport sets xhttp transport and path`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val profile =
                ProxyProfile.VlessReality(
                    id = "xhttp-node",
                    displayName = "Reality xHTTP",
                    groupId = "",
                    server = "cdn.example.com",
                    serverPort = 443,
                    uuid = "dddddddd-dddd-dddd-dddd-dddddddddddd",
                    realityPublicKey = ValidRealityPublicKey,
                    realityShortId = "cafe0001",
                    serverName = "cdn.example.com",
                    flow = "",
                    fingerprint = null,
                    xhttpPath = "/tunnel",
                    xhttpHost = "cdn.example.com",
                    xhttpMode = "stream-one",
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            val relayCredentials = relayCredentialStore.load(profile.id)
            assertEquals(RelayKindVlessReality, relayProfile?.kind)
            assertEquals("", relayProfile?.vlessFlow)
            assertEquals(RelayVlessTransportXhttp, relayProfile?.vlessTransport)
            assertEquals("/tunnel", relayProfile?.xhttpPath)
            assertEquals("cdn.example.com", relayProfile?.xhttpHost)
            assertEquals("stream-one", relayProfile?.xhttpMode)
            assertTrue(relayProfile?.udpEnabled == true)
            assertEquals("dddddddd-dddd-dddd-dddd-dddddddddddd", relayCredentials?.vlessUuid)
        }

    @Test
    fun `confirming a vless-reality profile import with host-only xhttp keeps xhttp transport`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val profile =
                ProxyProfile.VlessReality(
                    id = "xhttp-host-node",
                    displayName = "Reality xHTTP host",
                    groupId = "",
                    server = "edge.example.com",
                    serverPort = 443,
                    uuid = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
                    realityPublicKey = ValidRealityPublicKey,
                    realityShortId = "cafe0002",
                    serverName = "decoy.example.com",
                    flow = "",
                    fingerprint = null,
                    xhttpPath = null,
                    xhttpHost = "carrier.example.com",
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            assertEquals(RelayVlessTransportXhttp, relayProfile?.vlessTransport)
            assertEquals("", relayProfile?.xhttpPath)
            assertEquals("carrier.example.com", relayProfile?.xhttpHost)
            assertTrue(relayProfile?.udpEnabled == true)
            assertEquals(
                "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
                relayCredentialStore.load(profile.id)?.vlessUuid,
            )
        }

    @Test
    fun `confirming an ssh password profile import saves the relay with udp disabled`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val sshPassword = relayImportCredentialFixture("ssh")
            val profile =
                ProxyProfile.Ssh(
                    id = "ssh-node",
                    displayName = "SSH",
                    groupId = "",
                    server = "ssh.example",
                    serverPort = 22,
                    username = "alice",
                    authType = RelaySshAuthTypePassword,
                    password = sshPassword,
                    hostKeyFingerprint = "SHA256:n4bQgYhMfWWaL+qgxVrQFaO/TxsrC4Is0V1sFbDwCgg",
                    strictHostKey = true,
                )
            val viewModel =
                ProfileImportConfirmViewModel(
                    relayActivator =
                        RelayProfileActivator(
                            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                relayProfileStore,
                                relayCredentialStore,
                                settingsRepository,
                            ),
                            clock = SystemAppClock,
                        ),
                )

            viewModel.setProfile(profile)
            viewModel.confirm()
            advanceUntilIdle()

            val relayProfile = relayProfileStore.load(profile.id)
            val relayCredentials = relayCredentialStore.load(profile.id)
            // SSH carries only a direct-tcpip TCP channel.
            assertEquals(profile.hostKeyFingerprint, relayProfile?.sshHostKeyFingerprint)
            assertEquals(RelayKindSsh, relayProfile?.kind)
            assertEquals("ssh.example", relayProfile?.server)
            assertEquals(false, relayProfile?.udpEnabled)
            assertEquals(RelaySshAuthTypePassword, relayProfile?.sshAuthType)
            assertTrue(relayProfile?.sshStrictHostKey == true)
            assertEquals("alice", relayCredentials?.sshUsername)
            assertEquals(sshPassword, relayCredentials?.sshPassword)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionImportConfirmViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `confirming a subscription import persists a subscription group`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val viewModel = subscriptionViewModel(repository)

            viewModel.setRequest(url = "https://sub.example.com/c", name = "Fleet", bootstrap = false)
            viewModel.importedEvents.test {
                viewModel.confirm()
                advanceUntilIdle()
                awaitItem()
                expectNoEvents()
            }

            val groups = repository.list()
            assertEquals(1, groups.size)
            val group = groups.single()
            assertEquals(ProxyGroupType.SUBSCRIPTION, group.type)
            assertEquals("Fleet", group.name)
            assertEquals("https://sub.example.com/c", group.subscription?.link)
        }

    @Test
    fun `subscription import without a name falls back to the host as the group name`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val viewModel = subscriptionViewModel(repository)

            viewModel.setRequest(url = "https://sub.example.com/c", name = "", bootstrap = false)
            viewModel.confirm()
            advanceUntilIdle()

            assertEquals("sub.example.com", repository.list().single().name)
        }

    @Test
    fun `bootstrap subscription import is surfaced in ui state`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val viewModel = subscriptionViewModel(repository)

            viewModel.setRequest(
                url = "https://sub.example.com/bootstrap/tok",
                name = "Boot",
                bootstrap = true,
            )

            assertTrue(viewModel.uiState.value.bootstrap)
        }

    @Test
    fun `confirming a bootstrap import consumes and persists members before success`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body("trojan://secret@example.com:443#bootstrap")
                        .build(),
                )
                server.start()
                val repository = FakeProxyGroupRepository()
                var scheduleCalls = 0
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository = repository,
                        bootstrapConsumer = BootstrapConsumer(clockMillis = { 42L }),
                        groupIdFactory = { "bootstrap-group" },
                        scheduleAutoUpdate = { scheduleCalls++ },
                    )

                viewModel.setRequest(
                    url = server.url("/bootstrap/tok").toString(),
                    name = "Boot",
                    bootstrap = true,
                )
                viewModel.importedEvents.test {
                    viewModel.confirm()
                    advanceUntilIdle()
                    awaitItem()
                }

                val group = repository.list().single()
                assertEquals(SubscriptionKind.BOOTSTRAP, group.subscription?.kind)
                assertFalse(group.subscription!!.autoUpdate)
                assertEquals(0, scheduleCalls)
                assertEquals(42L, group.subscription?.consumedAt)
                assertEquals(1, group.members.size)
                assertEquals(1, server.requestCount)
            }
        }

    @Test
    fun `a failed bootstrap save is retried without spending the token again`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body("trojan://secret@example.com:443#bootstrap")
                        .build(),
                )
                server.enqueue(MockResponse.Builder().code(410).build())
                server.start()
                val repository = FakeProxyGroupRepository().apply { nextAddFailure = IllegalStateException("disk") }
                var nextGroup = 0
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository = repository,
                        bootstrapConsumer = BootstrapConsumer(clockMillis = { 42L }),
                        groupIdFactory = { "bootstrap-group-${nextGroup++}" },
                    )
                viewModel.setRequest(url = server.url("/bootstrap/tok").toString(), name = "Boot", bootstrap = true)

                viewModel.confirm()
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { viewModel.uiState.first { it.importFailed && !it.importing } }
                }
                viewModel.importedEvents.test {
                    viewModel.confirm()
                    advanceUntilIdle()
                    awaitItem()
                }

                val group = repository.list().single()
                assertEquals("bootstrap-group-0", group.id)
                assertEquals(1, group.members.size)
                assertEquals(1, server.requestCount)
            }
        }

    @Test
    fun `a consumed bootstrap payload is saved even when the screen closes during the save`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body("trojan://secret@example.com:443#bootstrap")
                        .build(),
                )
                server.start()
                val repository = FakeProxyGroupRepository()
                val saveEntered = CompletableDeferred<Unit>()
                val saveRelease = CompletableDeferred<Unit>()
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository = repository,
                        bootstrapConsumer = BootstrapConsumer(clockMillis = { 42L }),
                        groupIdFactory = { "bootstrap-group" },
                        saveAwgProfiles = { _, _ ->
                            saveEntered.complete(Unit)
                            saveRelease.await()
                            emptyList()
                        },
                    )
                viewModel.setRequest(url = server.url("/bootstrap/tok").toString(), name = "Boot", bootstrap = true)

                viewModel.confirm()
                withContext(Dispatchers.Default) { withTimeout(5_000) { saveEntered.await() } }
                viewModel.viewModelScope.cancel()
                saveRelease.complete(Unit)
                advanceUntilIdle()

                val groups =
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000) { repository.groups().first { it.isNotEmpty() } }
                    }
                assertEquals(SubscriptionKind.BOOTSTRAP, groups.single().subscription?.kind)
            }
        }

    private fun bootstrapMetadataPayload() =
        """{"outbounds":[
              {"type":"selector","tag":"select","outbounds":["edge","origin","auto"],"default":"edge"},
              {"type":"urltest","tag":"auto","url":"https://probe.example","interval":"10s"},
              {"type":"trojan","tls":{"enabled":true},"tag":"edge","server":"edge.example","server_port":443,"password":"fixture"},
              {"type":"trojan","tls":{"enabled":true},"tag":"origin","server":"origin.example","server_port":443,"password":"fixture"}
              ],"ripdpi":{"schema_version":3,"cloudflare_outbound_tags":["edge"],
              "migration":{"schema_version":1,"migration_id":"11111111-1111-1111-1111-111111111111",
                "delivery_id":"22222222-2222-2222-2222-222222222222","target_tags":["edge"],
                "receipt_key":"${"a".repeat(64)}","awg_previous_tags":{}},
              "subscription_mirrors":[{"id":"origin","url":"https://origin.example/sub/device",
                "token":"fixture-scoped","transport":"direct"}]}}"""

    @Test
    fun `bootstrap import and reconfirm retain explicit delivery and selector metadata`() =
        runTest {
            MockWebServer().use { server ->
                val payload = bootstrapMetadataPayload()
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body(payload)
                        .build(),
                )
                server.start()
                val repository = FakeProxyGroupRepository()
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository,
                        BootstrapConsumer(clockMillis = { 42L }),
                        groupIdFactory = { "bootstrap-metadata" },
                    )
                val url = server.url("/bootstrap/tok").toString()
                viewModel.setRequest(url, "Boot", bootstrap = true)
                viewModel.importedEvents.test {
                    viewModel.confirm()
                    advanceUntilIdle()
                    awaitItem()
                }
                val first = repository.list().single()
                assertEquals(
                    com.poyka.ripdpi.data.subscription
                        .migrationSha256(payload.toByteArray()),
                    first.subscription?.migration?.payloadSha256,
                )
                assertEquals(
                    listOf("edge"),
                    first.subscription
                        ?.migration
                        ?.metadata
                        ?.targetTags,
                )
                assertNull(first.subscription?.migration?.pathTest)
                assertTrue(first.isSelector)
                assertEquals(setOf(first.members.single { it.displayName == "edge" }.id), first.cloudflareMemberIds)
                assertEquals(
                    "fixture-scoped",
                    first.subscription
                        ?.mirrors
                        ?.mirrors
                        ?.single()
                        ?.token,
                )
                assertEquals(10, first.failover?.intervalSeconds)

                viewModel.setRequest(url, "Renamed", bootstrap = false)
                viewModel.confirm()
                advanceUntilIdle()
                val renamed = repository.list().single()
                assertEquals(first.subscription, renamed.subscription)
                assertEquals(first.cloudflareMemberIds, renamed.cloudflareMemberIds)
                // A new screen/consumer must respect the durably consumed token too.
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body(payload)
                        .build(),
                )
                val reopened = SubscriptionImportConfirmViewModel(repository, BootstrapConsumer())
                reopened.setRequest(url, "Again", bootstrap = true)
                reopened.confirm()
                reopened.uiState.first { !it.importing }
                assertEquals(1, server.requestCount)
            }
        }

    @Test
    fun `bootstrap import persists package routes on the subscription group`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body(
                            """
                            {
                              "outbounds":[{"type":"trojan","tls":{"enabled":true},"tag":"n","server":"n.example",
                                "server_port":443,"password":"p"}],
                              "route":{"rules":[{"package_name":["com.imported.app"],"outbound":"select"}]}
                            }
                            """.trimIndent(),
                        ).build(),
                )
                server.start()
                val repository = FakeProxyGroupRepository()
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository = repository,
                        bootstrapConsumer = BootstrapConsumer(clockMillis = { 42L }),
                        groupIdFactory = { "bootstrap-routes" },
                    )
                viewModel.setRequest(server.url("/bootstrap/routes").toString(), "Boot", bootstrap = true)

                viewModel.importedEvents.test {
                    viewModel.confirm()
                    advanceUntilIdle()
                    awaitItem()
                }

                val rule =
                    repository
                        .list()
                        .single()
                        .packageRoutingRules
                        .single()
                assertEquals("com.imported.app", rule.packageName)
                assertEquals(PackageRoutingAction.VIA_TUN, rule.action)
            }
        }

    @Test
    fun `AWG-only bootstrap persists the profile before reporting import success`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(200)
                        .body(
                            """
                            {
                              "outbounds": [],
                              "ripdpi": {
                                "schema_version": 3,
                                "amneziawg": [{
                                  "tag": "bootstrap-awg","wire_profile":"awg-3.1-ranges-v1","jc":0,"jmin":0,"jmax":0,"s1":0,"s2":0,"h1":"1","h2":"2","h3":"3","h4":"4",
                                  "private_key": "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
                                  "address": ["10.8.0.2/32", "fd77::2/128"],"mtu":1330,
                                  "peer": {
                                    "public_key": "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=",
                                    "endpoint": "192.0.2.10:51820",
                                    "allowed_ips": ["0.0.0.0/0"]
                                  }
                                }],
                                "hysteria_extras": {}
                              }
                            }
                            """.trimIndent(),
                        ).build(),
                )
                server.start()
                val repository = FakeProxyGroupRepository()
                val savedAwgNames = mutableListOf<String>()
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository = repository,
                        bootstrapConsumer = BootstrapConsumer(clockMillis = { 42L }),
                        groupIdFactory = { "bootstrap-awg" },
                        saveAwgProfiles = { profiles, _ ->
                            savedAwgNames += profiles.map { it.displayName }
                            emptyList()
                        },
                    )
                viewModel.setRequest(server.url("/bootstrap/awg").toString(), "Boot", bootstrap = true)

                viewModel.importedEvents.test {
                    viewModel.confirm()
                    advanceUntilIdle()
                    awaitItem()
                }

                assertEquals(listOf("bootstrap-awg"), savedAwgNames)
                assertTrue(
                    repository
                        .list()
                        .single()
                        .members
                        .isEmpty(),
                )
            }
        }

    @Test
    fun `failed bootstrap consume does not persist an empty group`() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(MockResponse.Builder().code(410).build())
                server.start()
                val repository = FakeProxyGroupRepository()
                val viewModel =
                    SubscriptionImportConfirmViewModel(
                        repository = repository,
                        bootstrapConsumer = BootstrapConsumer(),
                    )

                viewModel.setRequest(server.url("/bootstrap/spent").toString(), "Boot", bootstrap = true)
                viewModel.confirm()
                viewModel.uiState.first { it.importFailed }

                assertTrue(repository.list().isEmpty())
                assertTrue(viewModel.uiState.value.importFailed)
            }
        }

    @Test
    fun `confirming a non-bootstrap import persists a long-lived subscription`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val viewModel = subscriptionViewModel(repository)

            viewModel.setRequest(url = "https://sub.example.com/sub/x", name = "Fleet", bootstrap = false)
            viewModel.confirm()
            advanceUntilIdle()

            assertEquals(
                SubscriptionKind.LONG_LIVED,
                repository
                    .list()
                    .single()
                    .subscription
                    ?.kind,
            )
        }

    private fun subscriptionViewModel(repository: FakeProxyGroupRepository) =
        SubscriptionImportConfirmViewModel(
            repository = repository,
            refreshSubscription = { groupId ->
                val group = repository.list().single { it.id == groupId }
                repository.update(
                    group.copy(
                        members =
                            listOf(
                                ProxyProfile.Trojan("member", groupId, "Node", "relay.example", 443, "fixture"),
                            ),
                    ),
                )
                SubscriptionRefreshResult.Updated(1)
            },
        )
}

internal class FakeProxyGroupRepository : ProxyGroupRepository {
    private val state = MutableStateFlow<List<ProxyGroup>>(emptyList())
    var nextAddFailure: Exception? = null

    override suspend fun add(group: ProxyGroup) {
        nextAddFailure?.let { failure ->
            nextAddFailure = null
            throw failure
        }
        state.value = state.value.filterNot { it.id == group.id } + group
    }

    override suspend fun update(group: ProxyGroup) {
        state.value = state.value.map { if (it.id == group.id) group else it }
    }

    override suspend fun replaceAll(
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
        groups: List<ProxyGroup>,
    ) {
        val preparation =
            com.poyka.ripdpi.data.profile.ProfileMutationPreparation(
                com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.Compensation,
                receipt.authority,
            )
        list().forEach { delete(preparation, it.id) }
        groups.forEach { add(it) }
    }

    override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
        replaceAll(
            com.poyka.ripdpi.testsupport
                .testPauseAuthority()
                .reserveStop(),
            groups,
        )
    }

    override suspend fun delete(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        id: String,
    ) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun list(): List<ProxyGroup> = state.value

    override fun groups(): Flow<List<ProxyGroup>> = state.asStateFlow()
}

private fun relayImportCredentialFixture(label: String): String =
    listOf("relay", "import", "credential", label).joinToString("-")

private const val ValidRealityPublicKey = "q6urq6urq6urq6urq6urq6urq6urq6urq6urq6urq6s="
