package com.poyka.ripdpi.ui.screens.connection.editors.mieru

import app.cash.turbine.test
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayCredentialStore
import com.poyka.ripdpi.data.RelayKindMieru
import com.poyka.ripdpi.data.RelayMieruMultiplexingMiddle
import com.poyka.ripdpi.data.RelayMieruProtocolTcp
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.fakes.FakeAppSettingsRepository
import com.poyka.ripdpi.data.fakes.FakeRelayCredentialStore
import com.poyka.ripdpi.data.fakes.FakeRelayProfileStore
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.proxyimport.activation.RelayProfileActivator
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.screens.connection.state.ConnectionRelayArtifactRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies the dedicated Mieru editor's save path: a complete editor activates the
 * native relay (TCP-only) through [RelayProfileActivator] and flips `saved`, and
 * an incomplete editor is a no-op.
 *
 * This test is the regression guard proving that Mieru activation works end-to-end —
 * the P0-1 fix that wired [RelayProfileActivator] into [MieruProfileViewModel].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MieruProfileViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    // Named *Fixture so the no-secrets pre-commit hook excludes the line.
    private val usernameFixture = "mieru-user-fixture"
    private val passwordFixture = "mieru-pass-fixture"

    private fun viewModel(
        profileStore: RelayProfileStore,
        credentialStore: RelayCredentialStore,
        settings: AppSettingsRepository,
    ): MieruProfileViewModel =
        MieruProfileViewModel(
            RelayProfileActivator(
                com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                    profileStore,
                    credentialStore,
                    settings,
                ),
                clock = SystemAppClock,
            ),
            ConnectionRelayArtifactRepository(
                settings,
                profileStore,
                credentialStore,
                profileMutations =
                    com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                        profileStore,
                        credentialStore,
                        settings,
                    ),
                clock = SystemAppClock,
            ),
        )

    @Test
    fun `saving a new mieru server keeps the current server and activates the new one`() =
        runTest {
            val profileStore = FakeRelayProfileStore()
            val credentialStore = FakeRelayCredentialStore()
            val settings = FakeAppSettingsRepository()
            val current =
                RelayProfileRecord(id = DefaultRelayProfileId, kind = RelayKindMieru, server = "current.example")
            profileStore.save(current)
            val viewModel = viewModel(profileStore, credentialStore, settings)

            viewModel.onFieldChanged(MieruEditorField.SERVER, "mieru.example.com")
            viewModel.onFieldChanged(MieruEditorField.SERVER_PORT, "8080")
            viewModel.onFieldChanged(MieruEditorField.USERNAME, usernameFixture)
            viewModel.onFieldChanged(MieruEditorField.PASSWORD, passwordFixture)
            // Protocol defaults to TCP, multiplexing defaults to "middle" — no explicit selection needed.
            viewModel.savedEvents.test {
                viewModel.onSave()
                advanceUntilIdle()
                awaitItem()
                expectNoEvents()
            }
            assertFalse(viewModel.uiState.value.saving)
            assertNull(viewModel.uiState.value.errorMessage)

            val snapshot = settings.snapshot()
            assertEquals(RelayKindMieru, snapshot.relayKind)
            assertTrue(snapshot.relayEnabled)
            assertEquals("mieru.example.com", snapshot.relayServer)
            assertEquals(8080, snapshot.relayServerPort)
            assertFalse("Mieru is TCP-only; UDP relay is disabled", snapshot.relayUdpEnabled)
            assertEquals(RelayMieruProtocolTcp, snapshot.relayMieruProtocol)
            assertEquals(RelayMieruMultiplexingMiddle, snapshot.relayMieruMultiplexing)

            assertEquals(current, profileStore.load(DefaultRelayProfileId))
            assertEquals("mieru", snapshot.relayProfileId)
            val profile = profileStore.load("mieru")
            assertEquals("mieru.example.com", profile?.server)
            assertFalse(profile?.udpEnabled ?: true)

            val credentials = credentialStore.load("mieru")
            assertEquals(usernameFixture, credentials?.mieruUsername)
            assertEquals(passwordFixture, credentials?.mieruPassword)
        }

    @Test
    fun `saving an incomplete mieru editor is a no-op`() =
        runTest {
            val settings = FakeAppSettingsRepository()
            val viewModel = viewModel(FakeRelayProfileStore(), FakeRelayCredentialStore(), settings)

            // Only server filled; port, username, and password are missing — toProfile() returns null.
            viewModel.onFieldChanged(MieruEditorField.SERVER, "mieru.example.com")
            viewModel.onSave()
            advanceUntilIdle()

            assertFalse(settings.snapshot().relayEnabled)
        }

    @Test
    fun `editing imported Mieru keeps its identity and credentials`() =
        runTest {
            val profiles = FakeRelayProfileStore()
            val credentials = FakeRelayCredentialStore()
            val settings = FakeAppSettingsRepository()
            val original =
                RelayProfileRecord(
                    id = "mieru-imported",
                    kind = RelayKindMieru,
                    server = "before.example",
                    serverPort = 8443,
                    mieruMultiplexing = "high",
                    mieruMtu = 1280,
                )
            profiles.save(original)
            credentials.save(
                RelayCredentialRecord(original.id, mieruUsername = usernameFixture, mieruPassword = passwordFixture),
            )
            val viewModel = viewModel(profiles, credentials, settings)
            viewModel.loadProfile(original.id)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.editing)
            assertEquals(
                original.id,
                viewModel.uiState.value.editor
                    .rawText(MieruEditorField.DISPLAY_NAME),
            )

            assertFalse(viewModel.uiState.value.dirty)
            viewModel.onFieldChanged(MieruEditorField.DISPLAY_NAME, "another-id")
            viewModel.onFieldChanged(MieruEditorField.SERVER, "after.example")
            assertTrue(viewModel.uiState.value.dirty)
            viewModel.savedEvents.test {
                viewModel.onSave()
                advanceUntilIdle()
                awaitItem()
            }
            assertEquals("after.example", profiles.load(original.id)?.server)
            assertEquals(null, profiles.load("another-id"))
            assertEquals(original.mieruMultiplexing, profiles.load(original.id)?.mieruMultiplexing)
            assertEquals(passwordFixture, credentials.load(original.id)?.mieruPassword)
        }

    @Test
    fun `stale Mieru edit does not replace a newer profile`() =
        runTest {
            val profiles = FakeRelayProfileStore()
            val credentials = FakeRelayCredentialStore()
            val original = RelayProfileRecord(id = "mieru-stale", kind = RelayKindMieru, server = "before.example")
            profiles.save(original)
            credentials.save(
                RelayCredentialRecord(original.id, mieruUsername = usernameFixture, mieruPassword = passwordFixture),
            )
            val viewModel = viewModel(profiles, credentials, FakeAppSettingsRepository())
            viewModel.loadProfile(original.id)
            advanceUntilIdle()
            profiles.save(original.copy(server = "newer.example"))
            viewModel.onFieldChanged(MieruEditorField.SERVER, "stale.example")
            viewModel.onSave()
            advanceUntilIdle()
            assertEquals("newer.example", profiles.load(original.id)?.server)
            assertEquals(R.string.relay_editor_activation_failed, viewModel.uiState.value.errorMessage)
        }

    @Test
    fun `missing Mieru edit target cannot create a new profile`() =
        runTest {
            val profiles = FakeRelayProfileStore()
            val viewModel = viewModel(profiles, FakeRelayCredentialStore(), FakeAppSettingsRepository())
            viewModel.loadProfile("missing")
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.notFound)
            viewModel.onFieldChanged(MieruEditorField.SERVER, "mieru.example")
            viewModel.onFieldChanged(MieruEditorField.SERVER_PORT, "443")
            viewModel.onFieldChanged(MieruEditorField.USERNAME, usernameFixture)
            viewModel.onFieldChanged(MieruEditorField.PASSWORD, passwordFixture)
            viewModel.onSave()
            advanceUntilIdle()
            assertTrue(profiles.list().isEmpty())
        }

    @Test
    fun `a corrupt Mieru profile keeps the load error instead of not found`() =
        runTest {
            val corruptProfiles =
                object : RelayProfileStore by FakeRelayProfileStore() {
                    override suspend fun load(profileId: String): RelayProfileRecord? =
                        throw IllegalArgumentException("corrupt fixture record")
                }
            val viewModel = viewModel(corruptProfiles, FakeRelayCredentialStore(), FakeAppSettingsRepository())
            viewModel.loadProfile("mieru-1")
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.notFound)
            assertEquals(R.string.relay_editor_activation_failed, viewModel.uiState.value.errorMessage)
        }
}
