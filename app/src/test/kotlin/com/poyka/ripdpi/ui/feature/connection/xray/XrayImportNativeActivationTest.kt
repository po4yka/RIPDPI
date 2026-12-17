package com.poyka.ripdpi.ui.feature.connection.xray

import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMieru
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelaySecurityLayerTls
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.XrayProviderMutationCoordinator
import com.poyka.ripdpi.data.fakes.FakeAppSettingsRepository
import com.poyka.ripdpi.data.fakes.FakeRelayCredentialStore
import com.poyka.ripdpi.data.fakes.FakeRelayProfileStore
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.xray.DefaultXrayProfileId
import com.poyka.ripdpi.data.profile.xray.DurableXrayProfileStore
import com.poyka.ripdpi.data.profile.xray.VpnProviderKind
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.profile.xray.XrayServiceModeOption
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.subscription.format.XrayConfigImportParser
import com.poyka.ripdpi.data.subscription.format.XrayConfigImportResult
import com.poyka.ripdpi.data.xray.XrayProfile
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.proxyimport.activation.RelayProfileActivator
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.testsupport.NoOpProfileMutationCoordinator
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionStore as DurableXrayProviderSelectionStore

/**
 * Integration coverage for the full Xray import path: parse an xray-core config
 * with [XrayConfigImportParser], then activate the translated [ProxyProfile] via
 * [NativeRelayProfileActivator] and assert it lands as the exact native relay
 * configuration the engine consumes (relay enabled, kind, endpoint, secrets).
 *
 * The resulting relay config is the same shape the native relay backend builder
 * is exercised against in `ripdpi-relay-core` (the `vless_reality` / `trojan`
 * `build_backend` tests) — so a translated profile yields a runnable backend
 * rather than a config that fails at connect.
 */
private const val uuid = "550e8400-e29b-41d4-a716-446655440000"
private const val pbk = "q6urq6urq6urq6urq6urq6urq6urq6urq6urq6urq6s="

@OptIn(ExperimentalCoroutinesApi::class)
class XrayImportNativeActivationTest {
    @Test
    fun `Mieru import reaches the native relay with carrier settings and credentials`() =
        runTest {
            val groups = FakeProxyGroupRepository()
            val profiles = FakeRelayProfileStore()
            val credentials = FakeRelayCredentialStore()
            val settings = FakeAppSettingsRepository()
            val activator =
                NativeRelayProfileActivator(
                    groups,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            profiles,
                            credentials,
                            settings,
                        ),
                        clock = SystemAppClock,
                    ),
                )
            val profile =
                ProxyProfile.Mieru(
                    id = "mieru-import",
                    displayName = "Mieru fixture",
                    groupId = "import",
                    server = "relay.example",
                    serverPort = 443,
                    username = "fixture-user",
                    password = "fixture-password",
                    multiplexing = "high",
                    mtu = 1280,
                )

            assertTrue(activator.supports(profile))
            activator.activate(
                activator.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation),
                profile,
            )

            assertEquals(RelayKindMieru, settings.snapshot().relayKind)
            assertEquals("high", profiles.load(DefaultRelayProfileId)?.mieruMultiplexing)
            assertEquals(1280, profiles.load(DefaultRelayProfileId)?.mieruMtu)
            assertEquals(profile.password, credentials.load(DefaultRelayProfileId)?.mieruPassword)
        }

    @Test
    fun `translated vless reality config activates a runnable native relay`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )

            val config =
                """
                { "outbounds": [ {
                  "tag": "tokyo", "protocol": "vless",
                  "settings": { "vnext": [ { "address": "edge.example.com", "port": 443,
                    "users": [ { "id": "$uuid", "flow": "xtls-rprx-vision" } ] } ] },
                  "streamSettings": { "network": "tcp", "security": "reality",
                    "realitySettings": { "publicKey": "$pbk", "serverName": "www.cloudflare.com", "shortId": "ab12" } }
                } ] }
                """.trimIndent()

            activator.activate(
                activator.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation),
                firstProfile(config),
            )

            val settings = settingsRepository.snapshot()
            val relayProfile = relayProfileStore.load(DefaultRelayProfileId)
            val credentials = relayCredentialStore.load(DefaultRelayProfileId)
            assertTrue(settings.relayEnabled)
            assertEquals(RelayKindVlessReality, settings.relayKind)
            assertEquals("edge.example.com", settings.relayServer)
            assertEquals("www.cloudflare.com", settings.relayServerName)
            assertEquals(pbk, settings.relayRealityPublicKey)
            assertEquals(RelayKindVlessReality, relayProfile?.kind)
            assertEquals(RelayVlessTransportRealityTcp, relayProfile?.vlessTransport)
            assertEquals(pbk, relayProfile?.realityPublicKey)
            assertEquals(uuid, credentials?.vlessUuid)
            assertEquals(1, repository.list().size)
            assertEquals(ProxyGroupType.BASIC, repository.list().single().type)
        }

    @Test
    fun `malformed translated vless reality config fails before native relay persistence`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )
            val malformedPublicKey = "not-a-valid-reality-public-key"
            val config =
                """
                { "outbounds": [ {
                  "tag": "bad-reality", "protocol": "vless",
                  "settings": { "vnext": [ { "address": "edge.example.com", "port": 443,
                    "users": [ { "id": "$uuid", "flow": "xtls-rprx-vision" } ] } ] },
                  "streamSettings": { "network": "tcp", "security": "reality",
                    "realitySettings": { "publicKey": "$malformedPublicKey", "serverName": "www.cloudflare.com", "shortId": "ab12" } }
                } ] }
                """.trimIndent()

            val error =
                runCatching {
                    activator.activate(
                        activator.captureMutation(
                            com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                        ),
                        firstProfile(config),
                    )
                }.exceptionOrNull()

            assertTrue(error is IllegalArgumentException)
            assertFalse(error?.message.orEmpty().contains(malformedPublicKey))
            assertEquals(0, repository.list().size)
            assertNull(relayProfileStore.load(DefaultRelayProfileId))
            assertNull(relayCredentialStore.load(DefaultRelayProfileId))
            assertFalse(settingsRepository.snapshot().relayEnabled)
        }

    @Test
    fun `translated vless reality xhttp with unsupported mode fails before native relay persistence`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )
            val unsupportedMode = "stream-down"
            val config =
                """
                { "outbounds": [ {
                  "tag": "bad-xhttp-mode", "protocol": "vless",
                  "settings": { "vnext": [ { "address": "edge.example.com", "port": 443,
                    "users": [ { "id": "$uuid", "flow": "" } ] } ] },
                  "streamSettings": { "network": "xhttp", "security": "reality",
                    "realitySettings": { "publicKey": "$pbk", "serverName": "www.cloudflare.com", "shortId": "ab12" },
                    "xhttpSettings": { "path": "/tunnel", "mode": "$unsupportedMode" } }
                } ] }
                """.trimIndent()

            val rejected = XrayConfigImportParser.parse(config, "preview") as XrayConfigImportResult.Translated
            assertTrue(rejected.profiles.isEmpty())
            val requested =
                (firstProfile(config.replace(unsupportedMode, "stream-one")) as ProxyProfile.VlessReality)
                    .copy(xhttpMode = unsupportedMode)
            val error =
                runCatching {
                    activator.activate(
                        activator.captureMutation(
                            com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                        ),
                        requested,
                    )
                }.exceptionOrNull()

            assertTrue(error is IllegalArgumentException)
            assertFalse(error?.message.orEmpty().contains(unsupportedMode))
            assertEquals(0, repository.list().size)
            assertNull(relayProfileStore.load(DefaultRelayProfileId))
            assertNull(relayCredentialStore.load(DefaultRelayProfileId))
            assertFalse(settingsRepository.snapshot().relayEnabled)
        }

    @Test
    fun `translated vless reality host-only xhttp config keeps xhttp transport`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )

            val config =
                """
                { "outbounds": [ {
                  "tag": "host-only-xhttp", "protocol": "vless",
                  "settings": { "vnext": [ { "address": "edge.example.com", "port": 443,
                    "users": [ { "id": "$uuid", "flow": "" } ] } ] },
                  "streamSettings": { "network": "xhttp", "security": "reality",
                    "realitySettings": { "publicKey": "$pbk", "serverName": "www.cloudflare.com", "shortId": "ab12" },
                    "xhttpSettings": { "host": "carrier.example.com" } }
                } ] }
                """.trimIndent()

            activator.activate(
                activator.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation),
                firstProfile(config),
            )

            val settings = settingsRepository.snapshot()
            val relayProfile = relayProfileStore.load(DefaultRelayProfileId)
            assertTrue(settings.relayEnabled)
            assertEquals(RelayKindVlessReality, settings.relayKind)
            assertEquals(RelayVlessTransportXhttp, settings.relayVlessTransport)
            assertEquals("", settings.relayXhttpPath)
            assertEquals("carrier.example.com", settings.relayXhttpHost)
            assertEquals(RelayVlessTransportXhttp, relayProfile?.vlessTransport)
            assertEquals("", relayProfile?.xhttpPath)
            assertEquals("carrier.example.com", relayProfile?.xhttpHost)
            assertEquals(uuid, relayCredentialStore.load(DefaultRelayProfileId)?.vlessUuid)
        }

    @Test
    fun `translated empty xhttp and flow remain authoritative at activation`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                RelayProfileActivator(
                    com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                        relayProfileStore,
                        relayCredentialStore,
                        settingsRepository,
                    ),
                    clock = SystemAppClock,
                )
            val profile =
                ProxyProfile.VlessReality(
                    id = "id",
                    displayName = "empty-xhttp",
                    groupId = "group",
                    server = "edge.example.com",
                    serverPort = 443,
                    uuid = uuid,
                    realityPublicKey = pbk,
                    realityShortId = "ab12",
                    serverName = "edge.example.com",
                    flow = "",
                    fingerprint = "firefox",
                    xhttpPath = "",
                    xhttpHost = "",
                )

            assertTrue(
                activator.activate(
                    activator.captureMutation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                    ),
                    profile,
                ),
            )

            val stored = relayProfileStore.load(DefaultRelayProfileId)!!
            assertEquals(RelayVlessTransportXhttp, stored.vlessTransport)
            assertEquals("", stored.vlessFlow)
            assertEquals("firefox", stored.vlessFingerprint)
            assertEquals("", stored.xhttpPath)
            assertEquals("", stored.xhttpHost)
        }

    @Test
    fun `hysteria identity and authentication survive activation`() =
        runTest {
            val passwordFixture = "test-value"
            val obfsPasswordFixture = "obfs-test-value"
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                RelayProfileActivator(
                    com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                        relayProfileStore,
                        relayCredentialStore,
                        settingsRepository,
                    ),
                    clock = SystemAppClock,
                )
            val profile =
                ProxyProfile.Hysteria2(
                    id = "id",
                    displayName = "hy2",
                    groupId = "group",
                    server = "203.0.113.9",
                    serverPort = 443,
                    password = passwordFixture,
                    serverName = "hy.example",
                    obfsPassword = obfsPasswordFixture,
                    insecure = true,
                )

            assertTrue(
                activator.activate(
                    activator.captureMutation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                    ),
                    profile,
                ),
            )

            val stored = relayProfileStore.load(DefaultRelayProfileId)!!
            val credentials = relayCredentialStore.load(DefaultRelayProfileId)!!
            assertEquals(RelayKindHysteria2, stored.kind)
            assertEquals("hy.example", stored.serverName)
            assertEquals(passwordFixture, credentials.hysteriaPassword)
            assertEquals(obfsPasswordFixture, credentials.hysteriaSalamanderKey)
            assertEquals(true, credentials.hysteriaInsecure)
        }

    @Test
    fun `plain vless xhttp identity survives activation`() =
        runTest {
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val activator =
                RelayProfileActivator(
                    com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                        relayProfileStore,
                        relayCredentialStore,
                        FakeAppSettingsRepository(),
                    ),
                    clock = SystemAppClock,
                )
            val profile =
                ProxyProfile.Vless(
                    id = "id",
                    displayName = "plain-xhttp",
                    groupId = "group",
                    server = "203.0.113.4",
                    serverPort = 443,
                    uuid = uuid,
                    serverName = "cdn.example",
                    flow = "",
                    fingerprint = "firefox",
                    xhttpPath = "",
                    xhttpHost = "",
                    xhttpMode = "stream-one",
                )

            assertTrue(
                activator.activate(
                    activator.captureMutation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                    ),
                    profile,
                ),
            )

            val stored = relayProfileStore.load(DefaultRelayProfileId)!!
            assertEquals(com.poyka.ripdpi.data.RelayKindVless, stored.kind)
            assertEquals(com.poyka.ripdpi.data.RelaySecurityLayerTls, stored.securityLayer)
            assertEquals(RelayVlessTransportXhttp, stored.vlessTransport)
            assertEquals("cdn.example", stored.serverName)
            assertEquals("", stored.vlessFlow)
            assertEquals("firefox", stored.vlessFingerprint)
            assertEquals(uuid, relayCredentialStore.load(DefaultRelayProfileId)?.vlessUuid)
        }

    @Test
    fun `translated trojan config activates a runnable native relay`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )

            val config =
                """
                { "outbounds": [ { "protocol": "trojan", "streamSettings": { "security": "tls" }, "settings": { "servers": [
                  { "address": "tj.example", "port": 443, "password": "tj-secret" } ] } } ] }
                """.trimIndent()

            activator.activate(
                activator.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation),
                firstProfile(config),
            )

            val settings = settingsRepository.snapshot()
            assertTrue(settings.relayEnabled)
            assertEquals(RelayKindTrojan, settings.relayKind)
            assertEquals("tj.example", settings.relayServer)
            assertEquals("tj-secret", relayCredentialStore.load(DefaultRelayProfileId)?.trojanPassword)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class XrayProviderPersistenceTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `rejected native import preserves profiles credentials and active selection`() =
        runTest {
            val groups = FakeProxyGroupRepository()
            val profiles = FakeRelayProfileStore()
            val credentials = FakeRelayCredentialStore()
            val settings = FakeAppSettingsRepository()
            val savedProfile = xrayProfile()
            val durableProfiles = FakeDurableXrayProfileStore(seed = DefaultXrayProfileId to savedProfile)
            val durableSelection =
                FakeDurableXrayProviderSelectionStore(
                    XrayProviderSelectionRecord(
                        providerKind = XrayProviderSelectionRecord.ProviderKindXray,
                        activeProfileId = DefaultXrayProfileId,
                    ),
                )
            val selection = XrayProviderSelectionStore()
            val mutations =
                FakeXrayProfileMutationCoordinator(
                    settingsRepository = settings,
                    durableProfileStore = durableProfiles,
                    durableSelectionStore = durableSelection,
                    relayProfileStore = profiles,
                    relayCredentialStore = credentials,
                )
            val activator =
                NativeRelayProfileActivator(groups, RelayProfileActivator(mutations, clock = SystemAppClock))
            val initial = firstProfile("trojan://saved-fixture@prior.example:8443#Saved")
            activator.activate(
                activator.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation),
                initial,
            )
            val beforeSettings = settings.snapshot()
            val beforeGroups = groups.list()
            val beforeProfiles = profiles.list()
            val beforeCredentials = credentials.load(DefaultRelayProfileId)
            val beforeSelection = durableSelection.current()
            val vm =
                XrayProfileImportViewModel(
                    persistence(settings, durableProfiles, durableSelection, selection, activator, mutations),
                    AppCoroutineDispatchers(Dispatchers.Main, Dispatchers.Main, Dispatchers.Main),
                )
            advanceUntilIdle()
            vm.selectOption(XrayServiceModeOption.NativeProxy)
            vm.onRawInputChange(
                "vless://$uuid@edge.example:443?security=reality&pbk=$pbk&sni=target.example&type=grpc",
            )
            vm.validate()
            vm.confirm()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.canFinish)
            assertFalse(vm.uiState.value.acceptedConfigReady)
            assertTrue(
                vm.uiState.value.skipped
                    .isNotEmpty(),
            )
            assertEquals(beforeSettings, settings.snapshot())
            assertEquals(beforeGroups, groups.list())
            assertEquals(beforeProfiles, profiles.list())
            assertEquals(beforeCredentials, credentials.load(DefaultRelayProfileId))
            assertEquals(beforeSelection, durableSelection.current())
            assertEquals(savedProfile, durableProfiles.load(DefaultXrayProfileId))
        }

    private fun xrayProfile(): XrayProfile =
        XrayProfile(
            name = "tokyo",
            outbound =
                XrayProfile.Outbound(
                    serverAddress = "edge.example.com",
                    serverPort = 443,
                    uuid = uuid,
                    security = XrayProfile.Security.REALITY,
                    network = XrayProfile.Network.TCP,
                    reality =
                        XrayProfile.Reality(
                            publicKey = pbk,
                            serverName = "www.cloudflare.com",
                            shortId = "ab12",
                        ),
                ),
        )

    private fun persistence(
        settingsRepository: FakeAppSettingsRepository,
        durableProfileStore: FakeDurableXrayProfileStore,
        durableSelectionStore: FakeDurableXrayProviderSelectionStore,
        appSelectionStore: XrayProviderSelectionStore,
        activator: NativeRelayProfileActivator,
        profileMutations: FakeXrayProfileMutationCoordinator =
            FakeXrayProfileMutationCoordinator(
                settingsRepository = settingsRepository,
                durableProfileStore = durableProfileStore,
                durableSelectionStore = durableSelectionStore,
            ),
        xrayProviderMutations: XrayProviderMutationCoordinator = profileMutations,
    ): DefaultXrayProfilePersistence =
        DefaultXrayProfilePersistence(
            appSettingsRepository = settingsRepository,
            selectionStore = appSelectionStore,
            stringResolver = FakeStringResolver(),
            relayActivator = activator,
            durableProfileStore = durableProfileStore,
            durableSelectionStore = durableSelectionStore,
            profileMutations = profileMutations,
            xrayProviderMutations = xrayProviderMutations,
        )

    @Test
    fun `xray option with typed profile persists durably and flips selection without native relay`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val durableProfileStore = FakeDurableXrayProfileStore()
            val durableSelectionStore = FakeDurableXrayProviderSelectionStore()
            val appSelectionStore = XrayProviderSelectionStore()
            val profileMutations =
                FakeXrayProfileMutationCoordinator(
                    settingsRepository = settingsRepository,
                    durableProfileStore = durableProfileStore,
                    durableSelectionStore = durableSelectionStore,
                    relayProfileStore = relayProfileStore,
                    relayCredentialStore = relayCredentialStore,
                )
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(profileMutations, clock = SystemAppClock))
            val persistence =
                persistence(
                    settingsRepository,
                    durableProfileStore,
                    durableSelectionStore,
                    appSelectionStore,
                    activator,
                    profileMutations,
                )

            val profile = xrayProfile()
            persistence.persist(
                XrayServiceModeOption.XrayVpn,
                listOf(
                    ProxyProfile.VlessReality(
                        id = "p1",
                        displayName = "tokyo",
                        groupId = "g",
                        server = "edge.example.com",
                        serverPort = 443,
                        uuid = uuid,
                        realityPublicKey = pbk,
                        realityShortId = "ab12",
                        serverName = "www.cloudflare.com",
                    ),
                ),
                profile,
            )

            // Durable profile saved exactly once under the default id.
            assertEquals(1, durableProfileStore.saves.size)
            assertEquals(DefaultXrayProfileId, durableProfileStore.saves.single().first)
            assertEquals(profile, durableProfileStore.saves.single().second)
            // Durable selection flipped to Xray pointing at the default profile.
            assertEquals(VpnProviderKind.Xray, durableSelectionStore.current().kind)
            assertEquals(DefaultXrayProfileId, durableSelectionStore.current().activeProfileId)
            // libXray owns the connection: NO native relay activated.
            assertFalse(settingsRepository.snapshot().relayEnabled)
            assertEquals(0, repository.list().size)
            // Mode is VPN; in-memory selection carries the real profile.
            assertEquals(Mode.VPN.preferenceValue, settingsRepository.snapshot().ripdpiMode)
            assertEquals(profile, appSelectionStore.selection.first().acceptedProfile)
        }

    @Test
    fun `xray option with null profile fails closed without persisting or selecting`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val durableProfileStore = FakeDurableXrayProfileStore()
            val durableSelectionStore = FakeDurableXrayProviderSelectionStore()
            val appSelectionStore = XrayProviderSelectionStore()
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )
            val persistence =
                persistence(
                    settingsRepository,
                    durableProfileStore,
                    durableSelectionStore,
                    appSelectionStore,
                    activator,
                )

            val error =
                runCatching {
                    persistence.persist(XrayServiceModeOption.XrayVpn, emptyList(), acceptedProfile = null)
                }.exceptionOrNull()
            // Fail-closed: a typed-less Xray selection throws (the VM surfaces this as
            // persistFailedMessage), it does not silently persist or fall back to native.
            assertTrue(error is IllegalArgumentException)
            // The thrown message must not leak any profile/secret material.
            assertFalse(error?.message.orEmpty().contains(uuid))
            assertFalse(error?.message.orEmpty().contains(pbk))
            // No durable save, no xray selection, no native relay, no group.
            assertEquals(0, durableProfileStore.saves.size)
            assertEquals(VpnProviderKind.Native, durableSelectionStore.current().kind)
            assertFalse(settingsRepository.snapshot().relayEnabled)
            assertEquals(0, repository.list().size)
        }

    @Test
    fun `failed xray provider mutation does not publish process selection`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val durableProfileStore = FakeDurableXrayProfileStore()
            val durableSelectionStore = FakeDurableXrayProviderSelectionStore()
            val appSelectionStore = XrayProviderSelectionStore()
            val failure = IllegalStateException("journal failed")
            val activator =
                NativeRelayProfileActivator(
                    repository,
                    RelayProfileActivator(
                        com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                            relayProfileStore,
                            relayCredentialStore,
                            settingsRepository,
                        ),
                        clock = SystemAppClock,
                    ),
                )
            val persistence =
                persistence(
                    settingsRepository = settingsRepository,
                    durableProfileStore = durableProfileStore,
                    durableSelectionStore = durableSelectionStore,
                    appSelectionStore = appSelectionStore,
                    activator = activator,
                    profileMutations =
                        FakeXrayProfileMutationCoordinator(
                            settingsRepository = settingsRepository,
                            durableProfileStore = durableProfileStore,
                            durableSelectionStore = durableSelectionStore,
                            failure = failure,
                        ),
                )

            val result =
                runCatching {
                    persistence.persist(
                        XrayServiceModeOption.XrayVpn,
                        profiles = emptyList(),
                        acceptedProfile = xrayProfile(),
                    )
                }

            assertEquals(failure, result.exceptionOrNull())
            assertEquals(XrayProviderSelection(), appSelectionStore.selection.value)
            assertEquals(XrayProviderSelectionRecord(), durableSelectionStore.current())
            assertTrue(durableProfileStore.saves.isEmpty())
        }

    @Test
    fun `failed native relay switch does not publish provider selection`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val durableProfileStore =
                FakeDurableXrayProfileStore(seed = DefaultXrayProfileId to xrayProfile())
            val durableSelectionStore =
                FakeDurableXrayProviderSelectionStore(
                    XrayProviderSelectionRecord(
                        providerKind = XrayProviderSelectionRecord.ProviderKindXray,
                        activeProfileId = DefaultXrayProfileId,
                    ),
                )
            val appSelectionStore = XrayProviderSelectionStore()
            appSelectionStore.record(XrayServiceModeOption.XrayVpn, xrayProfile())
            val failure = IllegalStateException("relay journal failed")
            val profileMutations =
                FakeXrayProfileMutationCoordinator(
                    settingsRepository = settingsRepository,
                    durableProfileStore = durableProfileStore,
                    durableSelectionStore = durableSelectionStore,
                    relayProfileStore = relayProfileStore,
                    relayCredentialStore = relayCredentialStore,
                    failure = failure,
                )
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(profileMutations, clock = SystemAppClock))
            val persistence =
                persistence(
                    settingsRepository = settingsRepository,
                    durableProfileStore = durableProfileStore,
                    durableSelectionStore = durableSelectionStore,
                    appSelectionStore = appSelectionStore,
                    activator = activator,
                    profileMutations = profileMutations,
                )

            val result =
                runCatching {
                    persistence.persist(
                        XrayServiceModeOption.NativeProxy,
                        listOf(firstProfile("trojan://pw@tj.example:443#n")),
                        acceptedProfile = null,
                    )
                }

            assertEquals(failure, result.exceptionOrNull())
            assertEquals(VpnProviderKind.Xray, durableSelectionStore.current().kind)
            assertEquals(XrayServiceModeOption.XrayVpn, appSelectionStore.selection.first().option)
            assertNull(relayProfileStore.load(DefaultRelayProfileId))
            assertNull(relayCredentialStore.load(DefaultRelayProfileId))
            assertFalse(settingsRepository.snapshot().relayEnabled)
        }

    @Test
    fun `native option preserves stored xray profile while activating native relay`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            // Seed an Xray profile + selection to prove the native path clears only
            // active provider selection and preserves the profile for explicit switch-back.
            val durableProfileStore =
                FakeDurableXrayProfileStore(seed = DefaultXrayProfileId to xrayProfile())
            val durableSelectionStore =
                FakeDurableXrayProviderSelectionStore(
                    XrayProviderSelectionRecord(
                        providerKind = XrayProviderSelectionRecord.ProviderKindXray,
                        activeProfileId = DefaultXrayProfileId,
                    ),
                )
            val appSelectionStore = XrayProviderSelectionStore()
            val profileMutations =
                FakeXrayProfileMutationCoordinator(
                    settingsRepository = settingsRepository,
                    durableProfileStore = durableProfileStore,
                    durableSelectionStore = durableSelectionStore,
                    relayProfileStore = relayProfileStore,
                    relayCredentialStore = relayCredentialStore,
                )
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(profileMutations, clock = SystemAppClock))
            val persistence =
                persistence(
                    settingsRepository,
                    durableProfileStore,
                    durableSelectionStore,
                    appSelectionStore,
                    activator,
                    profileMutations,
                )

            persistence.persist(
                XrayServiceModeOption.NativeProxy,
                listOf(firstProfile("trojan://pw@tj.example:443#n")),
                acceptedProfile = null,
            )

            // Active Xray selection cleared to native; no durable profile rewrite/delete.
            assertEquals(VpnProviderKind.Native, durableSelectionStore.current().kind)
            assertEquals(0, durableProfileStore.saves.size)
            assertNull(durableProfileStore.saves.firstOrNull())
            assertFalse(durableProfileStore.clears.contains(DefaultXrayProfileId))
            assertNotNull(durableProfileStore.load(DefaultXrayProfileId))
            assertNull(appSelectionStore.selection.first().acceptedProfile)
            assertNotNull(appSelectionStore.selection.first().storedXrayProfile)
            // Native relay activated (existing behaviour) and mode is proxy.
            assertTrue(settingsRepository.snapshot().relayEnabled)
            assertEquals(Mode.Proxy.preferenceValue, settingsRepository.snapshot().ripdpiMode)
            assertEquals(1, repository.list().size)
        }

    @Test
    fun `native option activates translated plain tls vless xhttp`() =
        runTest {
            val repository = FakeProxyGroupRepository()
            val relayProfileStore = FakeRelayProfileStore()
            val relayCredentialStore = FakeRelayCredentialStore()
            val settingsRepository = FakeAppSettingsRepository()
            val durableProfileStore = FakeDurableXrayProfileStore()
            val durableSelectionStore = FakeDurableXrayProviderSelectionStore()
            val profileMutations =
                FakeXrayProfileMutationCoordinator(
                    settingsRepository = settingsRepository,
                    durableProfileStore = durableProfileStore,
                    durableSelectionStore = durableSelectionStore,
                    relayProfileStore = relayProfileStore,
                    relayCredentialStore = relayCredentialStore,
                )
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(profileMutations, clock = SystemAppClock))
            val persistence =
                persistence(
                    settingsRepository,
                    durableProfileStore,
                    durableSelectionStore,
                    XrayProviderSelectionStore(),
                    activator,
                    profileMutations,
                )
            val config =
                """
                { "outbounds": [ { "protocol": "vless", "tag": "plain-xhttp",
                  "settings": { "vnext": [ { "address": "203.0.113.4", "port": 443,
                    "users": [ { "id": "$uuid", "flow": "" } ] } ] },
                  "streamSettings": { "network": "xhttp", "security": "tls",
                    "tlsSettings": { "serverName": "cdn.example", "fingerprint": "firefox" },
                    "xhttpSettings": { "path": "", "host": "", "mode": "stream-one" } } } ] }
                """.trimIndent()

            persistence.persist(
                XrayServiceModeOption.NativeProxy,
                listOf(firstProfile(config)),
                acceptedProfile = null,
            )

            val stored = relayProfileStore.load(DefaultRelayProfileId)
            assertTrue(settingsRepository.snapshot().relayEnabled)
            assertEquals(RelayKindVless, stored?.kind)
            assertEquals(RelaySecurityLayerTls, stored?.securityLayer)
            assertEquals(RelayVlessTransportXhttp, stored?.vlessTransport)
            assertEquals(uuid, relayCredentialStore.load(DefaultRelayProfileId)?.vlessUuid)
            assertEquals(1, repository.list().size)
        }
}

private class FakeProxyGroupRepository : ProxyGroupRepository {
    private val state = MutableStateFlow<List<ProxyGroup>>(emptyList())

    override suspend fun add(group: ProxyGroup) {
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

/**
 * In-memory [DurableXrayProfileStore] for host-JVM tests — never classloads the
 * real Keystore-backed implementation. Records every save so the wiring test can
 * assert the profile id and contents written.
 */
private class FakeDurableXrayProfileStore(
    seed: Pair<String, XrayProfile>? = null,
) : DurableXrayProfileStore {
    val saves = mutableListOf<Pair<String, XrayProfile>>()
    val clears = mutableListOf<String>()
    private val profiles = mutableMapOf<String, XrayProfile>()

    init {
        seed?.let { (id, profile) -> profiles[id] = profile }
    }

    override suspend fun load(profileId: String): XrayProfile? = profiles[profileId]

    override suspend fun save(
        profileId: String,
        profile: XrayProfile,
    ) {
        saves += profileId to profile
        profiles[profileId] = profile
    }

    override suspend fun clear(profileId: String) {
        clears += profileId
        profiles.remove(profileId)
    }

    override suspend fun listProfileIds(): List<String> = profiles.keys.toList()
}

private class FakeXrayProfileMutationCoordinator(
    private val settingsRepository: FakeAppSettingsRepository,
    private val durableProfileStore: FakeDurableXrayProfileStore,
    private val durableSelectionStore: FakeDurableXrayProviderSelectionStore,
    private val relayProfileStore: FakeRelayProfileStore? = null,
    private val relayCredentialStore: FakeRelayCredentialStore? = null,
    private val failure: Throwable? = null,
) : ProfileMutationCoordinator by NoOpProfileMutationCoordinator,
    XrayProviderMutationCoordinator {
    override suspend fun <T> readRecovered(block: suspend () -> T): T = block()

    override suspend fun upsertXrayProvider(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profileId: String,
        profile: XrayProfile,
        selection: XrayProviderSelectionRecord,
        modeAfterImage: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        failure?.let { throw it }
        durableProfileStore.save(profileId, profile)
        settingsRepository.update { setRipdpiMode(modeAfterImage) }
        durableSelectionStore.update(selection)

        return com.poyka.ripdpi.testsupport
            .testMutationOutcome(preparation.origin)
    }

    override suspend fun selectNativeProvider(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        selection: XrayProviderSelectionRecord,
        modeAfterImage: String,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        failure?.let { throw it }
        settingsRepository.update { setRipdpiMode(modeAfterImage) }
        durableSelectionStore.update(selection)

        return com.poyka.ripdpi.testsupport
            .testMutationOutcome(preparation.origin)
    }

    override suspend fun upsertRelay(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        profile: RelayProfileRecord,
        credentials: RelayCredentialRecord,
        enabled: Boolean,
        select: Boolean,
        settingsAfterImage: AppSettings?,
        modeAfterImage: String?,
        xraySelectionAfterImage: XrayProviderSelectionRecord?,
        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState?,
        importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
        failure?.let { throw it }
        relayProfileStore?.save(profile)
        relayCredentialStore?.save(credentials)
        if (settingsAfterImage != null) {
            settingsRepository.replace(settingsAfterImage)
        } else if (select || modeAfterImage != null) {
            settingsRepository.update {
                if (select) {
                    setRelayEnabled(enabled)
                    setRelayKind(profile.kind)
                    setRelayProfileId(profile.id)
                    setRelayServer(profile.server)
                    setRelayServerPort(profile.serverPort)
                    setRelayServerName(profile.serverName)
                    setRelayRealityPublicKey(profile.realityPublicKey)
                    setRelayRealityShortId(profile.realityShortId)
                    setRelayVlessTransport(profile.vlessTransport)
                    setRelayXhttpPath(profile.xhttpPath)
                    setRelayXhttpHost(profile.xhttpHost)
                    setRelayXhttpMode(profile.xhttpMode)
                    setRelayUdpEnabled(profile.udpEnabled)
                    setRelayMieruProtocol(profile.mieruProtocol)
                    setRelayMieruMultiplexing(profile.mieruMultiplexing)
                    setRelayMieruMtu(profile.mieruMtu)
                    setRelaySshAuthType(profile.sshAuthType)
                    setRelaySshHostKeyFingerprint(profile.sshHostKeyFingerprint)
                    setRelaySshStrictHostKey(profile.sshStrictHostKey)
                }
                modeAfterImage?.let(::setRipdpiMode)
            }
        }
        xraySelectionAfterImage?.let { durableSelectionStore.update(it) }

        return com.poyka.ripdpi.testsupport
            .testMutationOutcome(preparation.origin)
    }
}

/** In-memory durable selection store; SharedPreferences-free for host-JVM tests. */
private class FakeDurableXrayProviderSelectionStore(
    initial: XrayProviderSelectionRecord = XrayProviderSelectionRecord(),
) : DurableXrayProviderSelectionStore {
    private var record = initial

    override suspend fun current(): XrayProviderSelectionRecord = record

    override suspend fun update(record: XrayProviderSelectionRecord) {
        this.record = record
    }
}

/** Returns the resource id as a stable token; no Android resources on host JVM. */
private class FakeStringResolver : StringResolver {
    override fun getQuantityString(
        resId: Int,
        quantity: Int,
        vararg formatArgs: Any,
    ): String =
        org.robolectric.RuntimeEnvironment
            .getApplication()
            .resources
            .getQuantityString(resId, quantity, *formatArgs)

    override fun getString(
        resId: Int,
        vararg formatArgs: Any,
    ): String = "string:$resId"
}

private fun firstProfile(input: String): ProxyProfile {
    val result = XrayConfigImportParser.parse(input, groupId = "xray-import")
    assertTrue(result is XrayConfigImportResult.Translated)
    return (result as XrayConfigImportResult.Translated).profiles.first()
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class NativeRelayActivationFenceTest {
    @Test
    fun `failed metadata compensation preserves original activation failure`() =
        runTest {
            verifyCompensationFailurePreserves(IllegalStateException("Activation rejected"))
        }

    @Test
    fun `failed metadata compensation preserves exact cancellation`() =
        runTest {
            verifyCompensationFailurePreserves(kotlinx.coroutines.CancellationException("Import cancelled"))
        }

    private suspend fun verifyCompensationFailurePreserves(failure: Throwable) {
        val settings = FakeAppSettingsRepository()
        val profiles = FakeRelayProfileStore()
        val mutations =
            com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                profiles,
                FakeRelayCredentialStore(),
                settings,
            )
        val real =
            com.poyka.ripdpi.data.profile
                .DefaultProxyGroupRepository(
                    com.poyka.ripdpi.data
                        .ProxyGroupCatalog(MemoryGroupBlob()),
                    mutations,
                )
        val cleanup = java.io.IOException("Metadata rollback failed")
        val repository =
            object : ProxyGroupRepository by real {
                override suspend fun delete(
                    preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
                    id: String,
                ) {
                    assertEquals(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.Compensation,
                        preparation.origin,
                    )
                    throw cleanup
                }
            }
        val rejected =
            object : ProfileMutationCoordinator by mutations {
                override suspend fun upsertRelay(
                    preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
                    profile: RelayProfileRecord,
                    credentials: RelayCredentialRecord,
                    enabled: Boolean,
                    select: Boolean,
                    settingsAfterImage: AppSettings?,
                    modeAfterImage: String?,
                    xraySelectionAfterImage: com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord?,
                    expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState?,
                    importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
                ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome = throw failure
            }
        val activator = NativeRelayProfileActivator(repository, RelayProfileActivator(rejected, clock = SystemAppClock))
        val actual =
            runCatching {
                activator.activate(
                    activator.captureMutation(
                        com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                    ),
                    profile(),
                )
            }.exceptionOrNull()
        org.junit.Assert.assertSame(failure, actual)
        assertEquals(listOf(cleanup), checkNotNull(actual).suppressed.toList())
        assertEquals(1, real.list().size)
        assertTrue(profiles.list().isEmpty())
        assertFalse(settings.snapshot().relayEnabled)
    }

    @Test
    fun `empty catalog metadata cannot select index zero before checked native activation`() =
        runTest {
            val settings = FakeAppSettingsRepository()
            val profiles = FakeRelayProfileStore()
            val credentials = FakeRelayCredentialStore()
            val mutations =
                com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                    profiles,
                    credentials,
                    settings,
                )
            val repository =
                com.poyka.ripdpi.data.profile
                    .DefaultProxyGroupRepository(
                        com.poyka.ripdpi.data
                            .ProxyGroupCatalog(MemoryGroupBlob()),
                        mutations,
                    )
            val selectorPersistence =
                com.poyka.ripdpi.data.fakes
                    .InMemorySelectorPersistence()
            val selections =
                com.poyka.ripdpi.data.profile.selector.DefaultSelectorSelectionStore(
                    selectorPersistence,
                    mutations,
                    mutations.testAuthority,
                    com.poyka.ripdpi.data.profile.selector.SelectorActiveGroupStore(
                        selectorPersistence,
                        mutations.testAuthority,
                    ),
                )
            var publications = 0
            val checked =
                object : ProfileMutationCoordinator by mutations {
                    override suspend fun upsertRelay(
                        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
                        profile: RelayProfileRecord,
                        credentials: RelayCredentialRecord,
                        enabled: Boolean,
                        select: Boolean,
                        settingsAfterImage: AppSettings?,
                        modeAfterImage: String?,
                        xraySelectionAfterImage: com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord?,
                        expectedState: com.poyka.ripdpi.data.mutation.ExpectedRelayProfileState?,
                        importedGroup: com.poyka.ripdpi.data.ProxyGroup?,
                    ): com.poyka.ripdpi.data.runtime.state.ProfileMutationOutcome {
                        val metadata = repository.list().single()
                        assertFalse(metadata.isSelector)
                        assertTrue(metadata.members.isEmpty())
                        assertNull(selections.snapshot(metadata.id).profileId)
                        assertFalse(settings.snapshot().relayEnabled)
                        publications++
                        return mutations.upsertRelay(
                            preparation,
                            profile,
                            credentials,
                            enabled,
                            select,
                            settingsAfterImage,
                            modeAfterImage,
                            xraySelectionAfterImage,
                            expectedState,
                        )
                    }
                }
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(checked, clock = SystemAppClock))
            activator.activate(
                activator.captureMutation(com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation),
                profile(),
            )
            assertEquals(1, publications)
            assertEquals(1, repository.list().size)
            assertNull(selections.snapshot(repository.list().single().id).profileId)
            assertTrue(settings.snapshot().relayEnabled)
        }

    @Test
    fun `older activation preserves newer pause and compensates only newly created metadata`() =
        runTest {
            val settings = FakeAppSettingsRepository()
            val mutations =
                com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                    FakeRelayProfileStore(),
                    FakeRelayCredentialStore(),
                    settings,
                )
            val real =
                com.poyka.ripdpi.data.profile
                    .DefaultProxyGroupRepository(
                        com.poyka.ripdpi.data
                            .ProxyGroupCatalog(MemoryGroupBlob()),
                        mutations,
                    )
            val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val release = kotlinx.coroutines.CompletableDeferred<Unit>()
            val repository =
                object : ProxyGroupRepository by real {
                    override suspend fun list(): List<ProxyGroup> {
                        entered.complete(Unit)
                        release.await()
                        return real.list()
                    }
                }
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(mutations, clock = SystemAppClock))
            val preparation =
                activator.captureMutation(
                    com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                )
            val activation = async { runCatching { activator.activate(preparation, profile()) } }
            entered.await()
            val newer = mutations.testAuthority.begin(Mode.Proxy, 900_000, mutations.testAuthority.snapshotAuthority())
            release.complete(Unit)
            assertTrue(activation.await().isFailure)
            assertEquals(newer, mutations.testAuthority.snapshot())
            assertTrue(real.list().isEmpty())
        }

    @Test
    fun `failed metadata transaction keeps the catalog unchanged without activating a profile`() =
        runTest {
            val settings = FakeAppSettingsRepository()
            val profiles = FakeRelayProfileStore()
            val mutations =
                com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                    profiles,
                    FakeRelayCredentialStore(),
                    settings,
                )
            val blob = MemoryGroupBlob().apply { failNextCommit = true }
            val repository =
                com.poyka.ripdpi.data.profile
                    .DefaultProxyGroupRepository(
                        com.poyka.ripdpi.data
                            .ProxyGroupCatalog(blob),
                        mutations,
                    )
            val activator =
                NativeRelayProfileActivator(repository, RelayProfileActivator(mutations, clock = SystemAppClock))
            val pause = mutations.testAuthority.begin(Mode.Proxy, 300_000, mutations.testAuthority.snapshotAuthority())
            assertTrue(
                runCatching {
                    activator.activate(
                        activator.captureMutation(
                            com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin.ExplicitActivation,
                        ),
                        profile(),
                    )
                }.isFailure,
            )
            assertTrue(repository.list().isEmpty())
            assertTrue(profiles.list().isEmpty())
            assertFalse(settings.snapshot().relayEnabled)
            assertEquals(pause, mutations.testAuthority.snapshot())
        }

    private fun profile() =
        ProxyProfile.Mieru(
            id = "native-fence",
            displayName = "Fixture",
            groupId = "import",
            server = "relay.example",
            serverPort = 443,
            username = "fixture",
            password = "fixture",
            multiplexing = "high",
            mtu = 1280,
        )

    private class MemoryGroupBlob : com.poyka.ripdpi.data.ProxyGroupBlobStore {
        private val state = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        var failNextCommit = false

        override suspend fun read() = state.value

        override suspend fun write(json: String) {
            update { json }
        }

        override suspend fun clear() {
            update { null }
        }

        override suspend fun update(transform: (String?) -> String?): String? {
            val next = transform(state.value)
            if (failNextCommit) {
                failNextCommit = false
                error("Metadata commit failed")
            }
            state.value = next
            return next
        }

        override fun observe(): kotlinx.coroutines.flow.Flow<String?> = state
    }
}
