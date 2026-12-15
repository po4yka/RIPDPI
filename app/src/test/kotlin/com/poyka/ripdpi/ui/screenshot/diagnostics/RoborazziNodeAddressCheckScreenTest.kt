package com.poyka.ripdpi.ui.screenshot.diagnostics

import com.poyka.ripdpi.service.check.nodecheck.BulkEnd
import com.poyka.ripdpi.service.check.nodecheck.BulkTransfer
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheck
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheckResult
import com.poyka.ripdpi.service.check.nodecheck.NodeIcmpHint
import com.poyka.ripdpi.service.check.nodecheck.NodeNetworkType
import com.poyka.ripdpi.service.check.nodecheck.NodeProbeOutcome
import com.poyka.ripdpi.service.check.nodecheck.NodeProbeStatus
import com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck.NodeAddressCheckScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.nodecheck.NodeAddressCheckUiState
import com.poyka.ripdpi.ui.screenshot.captureRipDpiScreenshot
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RoborazziNodeAddressCheckScreenTest {
    @Test
    fun nodeAddressCheckIdle() {
        captureNodeAddressCheckScreen(NodeAddressCheckUiState(publicKey = PublicKey))
    }

    @Test
    fun nodeAddressCheckAttested() {
        val outcome =
            NodeProbeOutcome(
                NodeProbeStatus.Pass,
                NodeProbeStatus.Pass,
                NodeProbeStatus.Pass,
                NodeIcmpHint.NoReply,
                BulkTransfer(65_536, 65_536, BulkEnd.Complete, exact = true),
            )
        val check =
            NodeAddressCheck(
                "192.0.2.10",
                443,
                Instant.parse("2026-11-27T09:00:00Z"),
                NodeNetworkType.Cellular,
                outcome,
            )
        captureNodeAddressCheckScreen(
            NodeAddressCheckUiState(
                address = "192.0.2.10",
                serverName = "node.example.org",
                publicKey = PublicKey,
                result = NodeAddressCheckResult.Attested(check, "{}", signedContext = "{}"),
            ),
        )
    }
}

private const val PublicKey = "iojj3XQJ8ZX9UtstPLpdcspnCb8dlBIb83SIAbQPb1w="

private fun captureNodeAddressCheckScreen(state: NodeAddressCheckUiState) {
    captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
        RipDpiTheme(themePreference = "light") {
            NodeAddressCheckScreen(
                state = state,
                onAddressChanged = {},
                onPortChanged = {},
                onServerNameChanged = {},
                onRun = {},
                onExport = {},
                onBack = {},
            )
        }
    }
}
