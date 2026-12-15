package com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.poyka.ripdpi.service.check.nodecheck.BulkEnd
import com.poyka.ripdpi.service.check.nodecheck.BulkTransfer
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheck
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheckResult
import com.poyka.ripdpi.service.check.nodecheck.NodeIcmpHint
import com.poyka.ripdpi.service.check.nodecheck.NodeNetworkType
import com.poyka.ripdpi.service.check.nodecheck.NodeProbeOutcome
import com.poyka.ripdpi.service.check.nodecheck.NodeProbeStatus
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachMode
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachesUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsShareUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsShareActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsToolsNavActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.ToolsSection
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class NodeAddressCheckScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun attested(bulk: NodeProbeStatus) =
        NodeAddressCheckResult.Attested(
            NodeAddressCheck(
                address = "192.0.2.10",
                port = 443,
                checkedAt = Instant.parse("2026-11-27T09:00:00Z"),
                networkType = NodeNetworkType.Cellular,
                outcome =
                    NodeProbeOutcome(
                        NodeProbeStatus.Pass,
                        NodeProbeStatus.Pass,
                        bulk,
                        NodeIcmpHint.NoReply,
                        BulkTransfer(65_536, 65_536, BulkEnd.Complete, exact = bulk == NodeProbeStatus.Pass),
                    ),
            ),
            document = "{}",
        )

    @Test
    fun `an edit during a check cannot relabel an attestation`() {
        val state = NodeAddressCheckUiState(address = "192.0.2.10", serverName = "a.example", running = true)
        val measured = requireNotNull(state.target)
        val result = attested(NodeProbeStatus.Pass)
        assertEquals(result, state.finished(measured, result).result)
        val edits =
            listOf(state.copy(address = "192.0.2.11"), state.copy(port = "8443"), state.copy(serverName = "b.example"))
        for (edited in edits) {
            val finished = edited.finished(measured, result)
            assertNull(finished.result)
            assertEquals(false, finished.running)
        }
    }

    @Test
    fun `a key store error permits retry`() =
        runTest {
            assertNull(nodeOperation<String> { throw java.security.KeyStoreException() })
            assertEquals("key", nodeOperation { "key" })
        }

    private fun show(
        state: NodeAddressCheckUiState,
        onRun: () -> Unit = {},
        onExport: () -> Unit = {},
    ) = composeRule.setContent {
        RipDpiTheme {
            NodeAddressCheckScreen(
                state = state,
                onAddressChanged = {},
                onPortChanged = {},
                onServerNameChanged = {},
                onRun = onRun,
                onExport = onExport,
                onBack = {},
            )
        }
    }

    @Test
    fun `an invalid address disables the check and a valid one runs it`() {
        val invalid = NodeAddressCheckUiState(address = "example.com")
        show(invalid)
        composeRule.onNodeWithText("Check").assertIsNotEnabled()
        assertNull(invalid.target)

        val valid = NodeAddressCheckUiState(address = "192.0.2.10", port = "443", serverName = " Node.Example.org. ")
        assertEquals(NodeAddressCheckTarget("192.0.2.10", 443, "node.example.org"), valid.target)
        assertNull(valid.copy(port = "70000").target)
        assertNull(valid.copy(port = "0").target)
    }

    @Test
    fun `the check needs a server name to verify the certificate`() {
        val noName = NodeAddressCheckUiState(address = "192.0.2.10")
        show(noName)
        composeRule.onNodeWithText("Check").assertIsNotEnabled()
        assertNull(noName.target)
        assertNull(noName.copy(serverName = "192.0.2.10").target)
        assertNull(noName.copy(serverName = "localhost").target)
    }

    @Test
    fun `a ready form runs the check`() {
        var runs = 0
        show(NodeAddressCheckUiState(address = "192.0.2.10", serverName = "node.example.org"), onRun = { runs++ })
        composeRule.onNodeWithText("Check").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, runs) }
    }

    @Test
    fun `the result lists each stage as signed and offers the export`() {
        var exports = 0
        show(
            NodeAddressCheckUiState(
                address = "192.0.2.10",
                serverName = "a.example",
                publicKey = "iojj3XQJ8ZX9UtstPLpdcspnCb8dlBIb83SIAbQPb1w=",
                result = attested(NodeProbeStatus.Fail),
            ),
            onExport = { exports++ },
        )

        composeRule.onNodeWithText("192.0.2.10 · 443 · SNI a.example").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TCP  Passed").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("TLS  Passed").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Transfer  Failed").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ICMP  No reply").performScrollTo().assertIsDisplayed()
        val export = hasText("Export attestation") and hasClickAction()
        composeRule.onNode(export).performScrollTo().performClick()
        composeRule.onNodeWithText("iojj3XQJ8ZX9UtstPLpdcspnCb8dlBIb83SIAbQPb1w=").performScrollTo()
        composeRule.onNodeWithText("iojj3XQJ8ZX9UtstPLpdcspnCb8dlBIb83SIAbQPb1w=").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, exports) }
    }

    @Test
    fun `a check on a vpn or unknown network shows no result and no export`() {
        show(NodeAddressCheckUiState(address = "192.0.2.10", result = NodeAddressCheckResult.NoVantage))

        composeRule.onNodeWithText("Turn off the VPN and use a mobile, Wi-Fi or wired network.").assertIsDisplayed()
        composeRule.onAllNodesWithTextCount("Export attestation", 0)
    }

    @Test
    fun `the tools section opens the check`() {
        var opened = false
        composeRule.setContent {
            RipDpiTheme {
                ToolsSection(
                    approaches = DiagnosticsApproachesUiModel(selectedMode = DiagnosticsApproachMode.Profiles),
                    share = DiagnosticsShareUiModel(),
                    onSelectApproachMode = {},
                    onSelectApproach = {},
                    shareActions =
                        DiagnosticsShareActions(
                            onShareSummary = {},
                            onShareArchive = {},
                            onSaveArchive = {},
                            onSaveLogs = {},
                        ),
                    navActions = DiagnosticsToolsNavActions(onOpenNodeAddressCheck = { opened = true }),
                )
            }
        }
        val entry = hasText("Node address check") and hasClickAction()
        composeRule.onNode(hasScrollAction()).performScrollToNode(entry)
        composeRule.onNode(entry).performClick()
        composeRule.runOnIdle { assertEquals(true, opened) }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(
        text: String,
        expected: Int,
    ) = assertEquals(expected, onAllNodes(hasText(text)).fetchSemanticsNodes().size)
}
