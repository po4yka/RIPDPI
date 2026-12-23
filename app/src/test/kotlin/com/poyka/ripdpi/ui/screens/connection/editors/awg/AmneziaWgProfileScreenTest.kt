package com.poyka.ripdpi.ui.screens.connection.editors.awg

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.poyka.ripdpi.R
import com.poyka.ripdpi.activities.FakePermissionPlatformBridge
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.awg.AwgCohortCatalogData
import com.poyka.ripdpi.data.awg.AwgCohortPreset
import com.poyka.ripdpi.data.awg.AwgCredentialStore
import com.poyka.ripdpi.data.awg.AwgProfileDao
import com.poyka.ripdpi.data.awg.AwgProfileEntity
import com.poyka.ripdpi.data.awg.AwgProfileForm
import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.data.awg.testAwgProfileRepository
import com.poyka.ripdpi.proxyimport.read.ClipboardReader
import com.poyka.ripdpi.service.runtime.activation.StandaloneAmneziaWgActivator
import com.poyka.ripdpi.ui.testing.AwgTestTags
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager

/**
 * Robolectric Compose UI tests for [AmneziaWgProfileScreen].
 *
 * Asserts the editor surfaces every standard WireGuard field and all legacy/v3 obfuscation
 * fields inline, and that picking a cohort preset locks the obfuscation inputs while the
 * "Custom" sentinel frees them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AmneziaWgProfileScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val rtkSouth =
        AwgCohortPreset(
            id = "rtk_south",
            displayNameKey = "awg_cohort_rtk_south_name",
            descriptionKey = "awg_cohort_rtk_south_desc",
            jc = 4,
            jmin = 40,
            jmax = 70,
            s1 = 50,
            s2 = 100,
            h1 = "1000000001",
            h2 = "1000000002",
            h3 = "1000000003",
            h4 = "1000000004",
            randomizeHeaders = false,
        )

    private val permissionBridge = FakePermissionPlatformBridge(vpnPermissionIntent = null)
    private val clipboard = FakeAwgClipboardReader()
    private var activationCount = 0

    private fun viewModel() =
        AmneziaWgProfileViewModel(
            object : AwgCohortCatalogProvider {
                override fun catalog() = AwgCohortCatalogData(presets = listOf(rtkSouth))
            },
            object : StandaloneAmneziaWgActivator {
                override suspend fun activate(request: AwgActivationRequest) {
                    activationCount += 1
                }

                override suspend fun deactivate() = Unit
            },
            testAwgProfileRepository(
                InMemoryAwgProfileDao(),
                InMemoryAwgCredentialStore(),
                com.poyka.ripdpi.testsupport.TestDirectAwgProfileMutationCoordinator(
                    InMemoryAwgProfileDao(),
                    InMemoryAwgCredentialStore(),
                ),
            ),
            permissionBridge,
            clipboard,
            com.poyka.ripdpi.activities
                .FakeAppliedRuntimeConfigurationSource(),
            FakeTunnelKeyPairGenerator(),
        )

    @Test
    fun `every obfuscation field explains itself`() {
        val context = RuntimeEnvironment.getApplication()
        val viewModel = viewModel()
        composeRule.setContent {
            RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
        }
        openAdvanced()

        AwgEditorField.entries.filter { it.isObfuscation }.forEach { field ->
            val name = context.getString(R.string.param_help_action, context.getString(field.label))
            composeRule.onNodeWithContentDescription(name).assertExists()
        }
    }

    @Test
    fun `route hides revealed secrets when the app goes to the background`() {
        val owner = TestLifecycleOwner()
        val viewModel = viewModel()
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
            }
        }
        composeRule.runOnIdle {
            AwgSecret.entries.forEach(viewModel::onSecretRevealAuthorized)
        }

        composeRule.runOnIdle { owner.moveTo(Lifecycle.State.CREATED) }

        composeRule.runOnIdle {
            assertFalse(viewModel.uiState.value.privateKeyRevealed)
            assertFalse(viewModel.uiState.value.presharedKeyRevealed)
            assertFalse(viewModel.uiState.value.headerProtectionKeyRevealed)
        }
    }

    @Test
    fun `route reveal asks for authentication when the device has a screen lock`() {
        // Robolectric reports strong biometrics as available; a screen lock is set as well.
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        val viewModel = viewModel()
        composeRule.setContent {
            RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
        }

        composeRule
            .onAllNodesWithContentDescription(context.getString(R.string.ssh_reveal_secret_action))[0]
            .performScrollTo()
            .performClick()

        // The test host is not a FragmentActivity, so no prompt can show and the key stays hidden.
        composeRule.runOnIdle { assertFalse(viewModel.uiState.value.privateKeyRevealed) }
    }

    @Test
    fun `route reveal needs no prompt on a device without a screen lock`() {
        val context = RuntimeEnvironment.getApplication()
        Shadow
            .extract<ShadowBiometricManager>(
                context.getSystemService(BiometricManager::class.java),
            ).setCanAuthenticate(false)
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
        val viewModel = viewModel()
        composeRule.setContent {
            RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
        }

        composeRule
            .onAllNodesWithContentDescription(context.getString(R.string.ssh_reveal_secret_action))[0]
            .performScrollTo()
            .performClick()

        composeRule.runOnIdle { assertTrue(viewModel.uiState.value.privateKeyRevealed) }
    }

    private class TestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }

        override val lifecycle: Lifecycle = registry

        fun moveTo(state: Lifecycle.State) {
            registry.currentState = state
        }
    }

    @Test
    fun `route reads and imports the clipboard only when Paste is tapped`() {
        clipboard.text =
            """
            [Interface]
            PrivateKey = test-private-key
            Address = 10.8.0.2/32
            Jc = 4
            Jmin = 40
            Jmax = 70
            S1 = 50
            S2 = 100
            H1 = 1000000001
            H2 = 1000000002
            H3 = 1000000003
            H4 = 1000000004
            [Peer]
            PublicKey = test-peer-key
            Endpoint = imported.example.com:51820
            """.trimIndent()
        val viewModel = viewModel()
        composeRule.setContent {
            RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
        }
        composeRule.runOnIdle { assertEquals(0, clipboard.readCount) }

        composeRule
            .onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.awg_paste_conf_action))
            .performScrollTo()
            .performClick()

        composeRule.runOnIdle {
            assertEquals(1, clipboard.readCount)
            assertEquals("imported.example.com", viewModel.uiState.value.editor.form.server)
        }
    }

    @Test
    fun `conf preview identifies ignored options without showing their values`() {
        val viewModel = viewModel()
        viewModel.onConfPasted(
            """
            [Interface]
            PrivateKey = test-private-key
            Address = 10.8.0.2/32
            Table = off
            PostUp = ignored-hook-value
            [Peer]
            PublicKey = test-peer-key
            Endpoint = imported.example.com:51820
            AllowedIPs = 192.0.2.0/24
            """.trimIndent(),
        )
        composeRule.setContent {
            RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
        }

        val title = RuntimeEnvironment.getApplication().getString(R.string.awg_conf_ignored_options_title)
        composeRule.onNodeWithText(title).assertExists()
        composeRule.onNodeWithText("Table", substring = true).assertExists()
        composeRule.onNodeWithText("PostUp", substring = true).assertExists()
        composeRule.onNodeWithText("ignored-hook-value", substring = true).assertDoesNotExist()
    }

    @Test
    fun `route launches VPN consent and activates only after its result`() {
        permissionBridge.vpnPermissionIntent = Intent("test.awg.vpn.consent")
        val viewModel = viewModel()
        viewModel.onFieldChanged(AwgEditorField.SERVER, "vpn.example.com")
        viewModel.onFieldChanged(AwgEditorField.SERVER_PORT, "51820")
        viewModel.onFieldChanged(AwgEditorField.INTERFACE_PRIVATE_KEY, AwgPrivateTestKey)
        viewModel.onFieldChanged(AwgEditorField.PEER_PUBLIC_KEY, AwgPeerTestKey)
        viewModel.onFieldChanged(AwgEditorField.ADDRESS, "10.8.0.2/32")
        val registry = FakeAwgConsentRegistry()
        val owner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry = registry
            }
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                RipDpiTheme { AmneziaWgProfileRoute(onBack = {}, viewModel = viewModel, appPin = null) }
            }
        }
        composeRule.runOnIdle { assertNull(registry.launchedIntent) }

        composeRule.onNodeWithTag(AwgTestTags.AwgConnectAction).performClick()

        composeRule.runOnIdle {
            assertEquals("test.awg.vpn.consent", registry.launchedIntent?.action)
            assertEquals(0, activationCount)
            permissionBridge.vpnPermissionIntent = null
            registry.dispatchResult(requireNotNull(registry.launchedRequestCode), Activity.RESULT_OK, null)
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { activationCount == 1 }
    }

    /** In-memory DAO so the screen test drives the real repository without Room. */
    private class InMemoryAwgProfileDao : AwgProfileDao {
        private val rows = MutableStateFlow<List<AwgProfileEntity>>(emptyList())

        override fun observeProfiles(): Flow<List<AwgProfileEntity>> = rows.asStateFlow()

        override fun allProfiles(): List<AwgProfileEntity> = rows.value

        override fun getProfile(id: String): AwgProfileEntity? = rows.value.firstOrNull { it.id == id }

        override fun upsertProfile(profile: AwgProfileEntity) {
            rows.value = rows.value.filterNot { it.id == profile.id } + profile
        }

        override fun deleteProfile(profile: AwgProfileEntity) {
            rows.value = rows.value.filterNot { it.id == profile.id }
        }

        override fun deleteAll() {
            rows.value = emptyList()
        }
    }

    /** In-memory credential store so the screen test drives the real repository without keystore. */
    private class InMemoryAwgCredentialStore : AwgCredentialStore {
        private val secrets = mutableMapOf<String, AwgSecrets>()

        override suspend fun load(profileId: String): AwgSecrets? = secrets[profileId]

        override suspend fun save(
            profileId: String,
            secrets: AwgSecrets,
        ) {
            this.secrets[profileId] = secrets
        }

        override suspend fun clear(profileId: String) {
            secrets.remove(profileId)
        }
    }

    @Test
    fun `v3 switches and preset confirmation apply only the chosen action`() {
        val vm = viewModel()
        val context = RuntimeEnvironment.getApplication()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(vm) } }
        openAdvanced()
        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.RANDOM_TRAILERS.name))
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle {
            assertTrue(vm.uiState.value.editor.form.v3.randomTrailers)
            vm.onCohortSelected("rtk_south")
        }
        composeRule.onNodeWithText(context.getString(R.string.awg_cohort_replace_title)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.config_cancel)).performClick()
        composeRule.runOnIdle {
            assertTrue(vm.uiState.value.editor.form.v3.randomTrailers)
            assertNull(vm.uiState.value.pendingCohortId)
            vm.onCohortSelected("rtk_south")
        }
        composeRule.onNodeWithText(context.getString(R.string.awg_cohort_replace_action)).performClick()
        composeRule.runOnIdle {
            assertFalse(vm.uiState.value.editor.form.v3.isSet)
            assertTrue(vm.uiState.value.editor.obfuscationLocked)
        }
    }

    @Test
    fun `the editor renders the standard wireguard fields`() {
        val viewModel = viewModel()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(viewModel) } }
        openAdvanced()

        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.INTERFACE_PRIVATE_KEY.name))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.SERVER.name))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.PEER_PUBLIC_KEY.name))
            .performScrollTo()
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.PRESHARED_KEY.name))
            .performScrollTo()
            .assertExists()
    }

    @Test
    fun `the editor renders every obfuscation field inline`() {
        val viewModel = viewModel()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(viewModel) } }
        openAdvanced()

        listOf(
            AwgEditorField.JC,
            AwgEditorField.JMAX,
            AwgEditorField.S4,
            AwgEditorField.H1,
            AwgEditorField.I5,
            AwgEditorField.HEADER_PROTECTION_KEY,
            AwgEditorField.CONTENT_PADDING_ADDITION,
            AwgEditorField.REKEY_AFTER_TIME,
            AwgEditorField.REKEY_TIMEOUT,
            AwgEditorField.REJECT_AFTER_TIME,
            AwgEditorField.KEEPALIVE_TIMEOUT,
            AwgEditorField.MAX_HANDSHAKE_ATTEMPTS,
            AwgEditorField.RANDOM_TRAILERS,
            AwgEditorField.DISABLE_COOKIES,
        ).forEach { field ->
            composeRule
                .onNodeWithTag(RipDpiTestTags.awgField(field.name))
                .performScrollTo()
                .assertExists()
        }
    }

    @Test
    fun `obfuscation fields show while custom and collapse behind a preset`() {
        val viewModel = viewModel()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(viewModel) } }
        openAdvanced()

        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.JC.name))
            .performScrollTo()
            .assertIsEnabled()

        composeRule.runOnUiThread { viewModel.onCohortSelected("rtk_south") }

        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.JC.name))
            .assertDoesNotExist()
        composeRule
            .onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.awg_obfuscation_show_values))
            .performScrollTo()
            .performClick()
        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.JC.name))
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.runOnUiThread {
            viewModel.onCohortSelected(AwgProfileForm.CUSTOM_COHORT_ID)
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.JC.name))
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun `fields show their format and range`() {
        val viewModel = viewModel()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(viewModel) } }
        openAdvanced()
        val app = RuntimeEnvironment.getApplication()

        listOf(
            app.getString(R.string.relay_editor_range_helper, 1, 65_535),
            app.getString(R.string.awg_example_helper, "10.8.0.2/32"),
            app.getString(R.string.awg_example_helper, "1.1.1.1, 1.0.0.1"),
            "0.0.0.0/0, ::/0",
            app.getString(R.string.awg_keepalive_helper),
        ).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertExists()
        }
    }

    @Test
    fun `the connect action is disabled until the identity fields are present`() {
        val viewModel = viewModel()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(viewModel) } }

        composeRule
            .onNodeWithTag(AwgTestTags.AwgConnectAction)
            .assertIsNotEnabled()
        val app = RuntimeEnvironment.getApplication()
        val identityLabels =
            listOf(
                R.string.awg_field_server,
                R.string.awg_field_server_port,
                R.string.awg_field_private_key,
                R.string.awg_field_address,
                R.string.awg_field_peer_public_key,
            ).joinToString { app.getString(it) }
        composeRule.onNodeWithText(app.getString(R.string.awg_connect_blocked_hint, identityLabels)).assertExists()

        composeRule.runOnUiThread {
            viewModel.onFieldChanged(AwgEditorField.SERVER, "vpn.example.com")
            viewModel.onFieldChanged(AwgEditorField.SERVER_PORT, "base64base64base64base64base64base64base64base64==")
            viewModel.onFieldChanged(AwgEditorField.INTERFACE_PRIVATE_KEY, AwgPrivateTestKey)
            viewModel.onFieldChanged(AwgEditorField.PEER_PUBLIC_KEY, AwgPeerTestKey)
            viewModel.onFieldChanged(AwgEditorField.ADDRESS, "10.8.0.2/32")
        }

        composeRule
            .onNodeWithText(
                app.getString(R.string.awg_connect_blocked_hint, app.getString(R.string.awg_field_server_port)),
            ).assertExists()
        composeRule.onNodeWithTag(AwgTestTags.AwgConnectAction).assertIsNotEnabled()

        composeRule.runOnUiThread { viewModel.onFieldChanged(AwgEditorField.SERVER_PORT, "51820") }

        composeRule
            .onNodeWithTag(AwgTestTags.AwgConnectAction)
            .assertIsEnabled()
    }

    @Test
    fun `editing the server field flows into the view model`() {
        val viewModel = viewModel()
        composeRule.setContent { RipDpiTheme { ScreenUnderTest(viewModel) } }

        composeRule
            .onNodeWithTag(RipDpiTestTags.awgField(AwgEditorField.SERVER.name))
            .performScrollTo()
            .performTextInput("vpn.example.com")

        composeRule.runOnIdle {
            org.junit.Assert.assertEquals(
                "vpn.example.com",
                viewModel.uiState.value.editor.form.server,
            )
        }
    }

    private fun openAdvanced() {
        composeRule.onNodeWithTag(RipDpiTestTags.RelayEditorAdvanced).performScrollTo().performClick()
        composeRule.waitForIdle()
    }
}

@Composable
private fun ScreenUnderTest(viewModel: AmneziaWgProfileViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    AmneziaWgProfileScreen(
        uiState = uiState,
        onBack = {},
        onFieldChanged = viewModel::onFieldChanged,
        onNameChanged = viewModel::onNameChanged,
        onGenerateKeyPair = viewModel::onGenerateKeyPair,
        onCohortSelected = viewModel::onCohortSelected,
        onCarrierSelected = viewModel::onCarrierSelected,
        onPasteConf = {},
        onRevealSecret = viewModel::onSecretRevealAuthorized,
        onConnect = viewModel::onConnect,
        onSave = viewModel::onSave,
        onResolveCohortReplacement = viewModel::onCohortReplacementResolved,
        onDelete = viewModel::onDelete,
    )
}

private class FakeAwgConsentRegistry : ActivityResultRegistry() {
    var launchedIntent: Intent? = null
    var launchedRequestCode: Int? = null

    override fun <I, O> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: ActivityOptionsCompat?,
    ) {
        launchedIntent = input as Intent
        launchedRequestCode = requestCode
    }
}

internal class FakeAwgClipboardReader : ClipboardReader {
    var text: String? = null
    var readCount = 0
        private set

    override fun readPrimaryClipText(): String? {
        readCount += 1
        return text
    }

    override fun clearPrimaryClip() {
        text = null
    }
}
