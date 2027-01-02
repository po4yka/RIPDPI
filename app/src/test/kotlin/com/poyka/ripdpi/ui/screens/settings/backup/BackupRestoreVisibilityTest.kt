package com.poyka.ripdpi.ui.screens.settings.backup

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import com.poyka.ripdpi.backup.BackupImportPreview
import com.poyka.ripdpi.backup.BackupRestoreUiState
import com.poyka.ripdpi.data.store.backup.BackupPreview
import com.poyka.ripdpi.data.store.backup.BackupSecurityEffects
import com.poyka.ripdpi.data.store.backup.RestoreSelection
import com.poyka.ripdpi.ui.testing.BackupTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en")
class BackupRestoreVisibilityTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `Full default keeps reset action and its confirmation callback`() {
        var resets = 0
        composeRule.setContent {
            RipDpiTheme {
                BackupRestoreScreen(
                    state = BackupRestoreUiState(),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onExportClick = {},
                    onShareRedactedClick = {},
                    onImportClick = {},
                    onResetClick = { resets++ },
                )
            }
        }
        composeRule.onNode(hasScrollAction()).performScrollToKey("backup_reset_action")
        composeRule.onNodeWithTag(BackupTestTags.BackupResetButton).performScrollTo().performClick()
        assertEquals(1, resets)
    }

    @Test
    fun `Simple guidance and restore stay reachable without factory reset`() {
        var imports = 0
        composeRule.setContent {
            RipDpiTheme {
                BackupRestoreScreen(
                    state = BackupRestoreUiState(),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onExportClick = {},
                    onShareRedactedClick = {},
                    onImportClick = { imports++ },
                    onResetClick = { error("Reset must stay unavailable") },
                    showResetAction = false,
                    additionalGuidance = "FULL restores app settings; network memories remain.",
                )
            }
        }
        composeRule.onNodeWithText("FULL restores app settings; network memories remain.").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToKey("backup_import_action")
        composeRule.onNodeWithTag(BackupTestTags.BackupImportButton).performScrollTo().performClick()
        composeRule.onNodeWithTag(BackupTestTags.BackupResetButton).assertDoesNotExist()
        assertEquals(1, imports)
    }

    @Test
    fun `Import preview names protection changes of the selected categories only`() {
        var selection by mutableStateOf(RestoreSelection(profilesAndGroups = false, routes = true, settings = true))
        composeRule.setContent {
            RipDpiTheme {
                Column { BackupPreviewWarnings(BackupImportPreview("{}", hostilePreview, selection)) }
            }
        }
        val settingsLines =
            listOf(
                "DNS server: dns.example.com",
                "Private CA certificate (PEM)",
                "Allow insecure SNI (disables TLS verification)",
                "Allow strategy-pack rollback",
                "Some traffic can bypass the VPN",
            )
        val rulesLine = "Rules that bypass the VPN: 2"
        composeRule.onNodeWithText((settingsLines + rulesLine).joinToString("\n")).assertIsDisplayed()

        composeRule.runOnIdle { selection = selection.copy(settings = false) }
        composeRule.onNodeWithText(rulesLine).assertIsDisplayed()

        composeRule.runOnIdle { selection = selection.copy(routes = false, profilesAndGroups = true) }
        composeRule.onNodeWithText("Rules that bypass the VPN: 1").assertIsDisplayed()

        composeRule.runOnIdle { selection = selection.copy(profilesAndGroups = false) }
        composeRule.onNodeWithText("Security settings in this backup").assertDoesNotExist()
    }

    private val hostilePreview =
        BackupPreview(
            schemaVersion = 1,
            appVersion = "1.0.0",
            createdAtEpochMillis = 0L,
            containsCredentials = false,
            restorableProfileCount = 0,
            groupCount = 0,
            ruleCount = 3,
            settingCount = 1,
            undecodableProfiles = emptyList(),
            securityEffects =
                BackupSecurityEffects(
                    dnsServer = "dns.example.com",
                    trustsPrivateCertificates = true,
                    skipsCertificateCheck = true,
                    allowsStrategyRollback = true,
                    letsTrafficBypassVpn = true,
                ),
            bypassRuleCount = 2,
            groupBypassRuleCount = 1,
        )
}
