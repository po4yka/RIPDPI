package com.poyka.ripdpi.ui.screens.diagnostics.evidence

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.subnet.WhitelistedSubnetResult
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionCodecUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionProbeState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionProbeToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsIpv4WhitelistState
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsIpv4WhitelistToolUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.cards.Ipv4WhitelistSubnetDiscoveryCard
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h839dp-mdpi", application = Application::class)
class DiagnosticsToolChineseCaptionsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun `compression byte caption is Chinese and keeps measured counts`() {
        composeRule.setContent {
            RipDpiTheme {
                HttpCompressionProbeCard(
                    tool =
                        DiagnosticsCompressionProbeToolUiModel(
                            state = DiagnosticsCompressionProbeState.Complete,
                            rows =
                                persistentListOf(
                                    DiagnosticsCompressionCodecUiModel(
                                        "gzip",
                                        "正常",
                                        "1024",
                                        "8192",
                                        DiagnosticsTone.Positive,
                                    ),
                                ),
                        ),
                    onRun = {},
                    onZstdEnabledChange = {},
                )
            }
        }
        composeRule.onNodeWithText("压缩后 1024 B · 解码后 8192 B").assertIsDisplayed()
        composeRule.onNodeWithText("1024 B compressed · 8192 B decoded").assertDoesNotExist()
    }

    @Test
    fun `expanded subnet caption shows transport and HTTPS observations in Chinese`() {
        composeRule.setContent {
            RipDpiTheme {
                Ipv4WhitelistSubnetDiscoveryCard(
                    tool =
                        DiagnosticsIpv4WhitelistToolUiModel(
                            state = DiagnosticsIpv4WhitelistState.Complete,
                            rows =
                                persistentListOf(
                                    WhitelistedSubnetResult(
                                        provider = "Example",
                                        cidr = "192.0.2.0/24",
                                        asn = 64500,
                                        aliveSampled = 25,
                                        tcpReachableCount = 3,
                                        httpsResponseCount = 0,
                                        httpsSuccessCount = 0,
                                        tlsFailureCount = 3,
                                    ),
                                ),
                        ),
                    onCache = {},
                    onCheck = {},
                    onSaveCsv = {},
                )
            }
        }
        val showResults =
            RuntimeEnvironment
                .getApplication()
                .getString(R.string.diagnostics_ipv4_whitelist_show_results)
        composeRule.onNodeWithText(showResults).performClick()
        composeRule.onNodeWithText("Example · AS64500 · 192.0.2.0/24").assertIsDisplayed()
        composeRule.onNodeWithText("已测试 IP 25 · TCP 连接成功 3\nHTTPS 响应 0 · HTTP 2xx 0 · TLS 失败 3").assertIsDisplayed()
    }
}
