package com.poyka.ripdpi.ui.screens.detection.check

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.poyka.ripdpi.core.detection.BypassResult
import com.poyka.ripdpi.core.detection.CallTransportResult
import com.poyka.ripdpi.core.detection.CategoryResult
import com.poyka.ripdpi.core.detection.CheckExecutionStatus
import com.poyka.ripdpi.core.detection.DetectionCheckResult
import com.poyka.ripdpi.core.detection.DetectionHistoryEntry
import com.poyka.ripdpi.core.detection.EvidenceConfidence
import com.poyka.ripdpi.core.detection.EvidenceItem
import com.poyka.ripdpi.core.detection.EvidenceSource
import com.poyka.ripdpi.core.detection.IcmpSpoofingResult
import com.poyka.ripdpi.core.detection.IcmpSpoofingState
import com.poyka.ripdpi.core.detection.RttTriangulationResult
import com.poyka.ripdpi.core.detection.RttTriangulationState
import com.poyka.ripdpi.core.detection.Verdict
import com.poyka.ripdpi.core.detection.presentation.DetectionColorVisionMode
import com.poyka.ripdpi.core.detection.verdict.StealthScore
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.detection.DetectionCategoryCards
import com.poyka.ripdpi.ui.screens.detection.VerdictScoreCard
import com.poyka.ripdpi.ui.screens.detection.settings.DetectionSettingsScreen
import com.poyka.ripdpi.ui.screens.detection.settings.DetectionSettingsUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DetectionScreenSemanticsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w480dp-h1200dp")
    fun incompleteStunChecksUseTheSharedExecutionStatus() {
        val missing = emptyCategory("STUN").copy(executionStatus = CheckExecutionStatus.INCONCLUSIVE)
        val result = cleanDetectionResult().copy(webRtcLeak = missing, callTransport = CallTransportResult(missing))
        composeRule.setContent {
            RipDpiTheme {
                Column {
                    DetectionCategoryCards(
                        result = result,
                        privacyModeEnabled = false,
                        colorVisionMode = DetectionColorVisionMode.OFF,
                    )
                }
            }
        }

        composeRule.onAllNodesWithText("Insufficient evidence").assertCountEquals(2)
        composeRule.onNodeWithText("Skipped").fetchSemanticsNode()
        composeRule.onAllNodesWithText("OK").assertCountEquals(4)
    }

    @Test
    fun incompleteStunChecksDoNotCountAsCompletedOrShowACleanHeadline() {
        val missing = emptyCategory("STUN").copy(executionStatus = CheckExecutionStatus.INCONCLUSIVE)
        val result = cleanDetectionResult().copy(webRtcLeak = missing, callTransport = CallTransportResult(missing))
        composeRule.setContent {
            RipDpiTheme {
                DetectionCheckScreen(
                    uiState = DetectionCheckUiState(result = result, stealthScore = 100, stealthLabel = "Excellent"),
                    onStart = {},
                    onStop = {},
                    onBack = {},
                    onDismissOnboarding = {},
                    onReloadCommunityStats = {},
                    onRequestPermissions = {},
                )
            }
        }

        composeRule.onAllNodesWithText("You look like ordinary HTTPS traffic").assertCountEquals(0)
        composeRule.onNodeWithText("Probe outcome: 0/4 signals exposed").fetchSemanticsNode()
        composeRule.onAllNodesWithText("100/100").assertCountEquals(0)
        composeRule.onAllNodesWithText("Excellent").assertCountEquals(0)
    }

    @Test
    fun incompleteChecksDoNotShowCleanHeadlineOrPerfectScore() {
        val result =
            cleanDetectionResult().let {
                it.copy(
                    geoIp = it.geoIp.copy(executionStatus = CheckExecutionStatus.ERROR),
                )
            }
        composeRule.setContent {
            RipDpiTheme {
                VerdictScoreCard(result = result, score = 100, label = "Excellent")
            }
        }

        composeRule.onNodeWithText("Insufficient evidence").fetchSemanticsNode()
        composeRule.onAllNodesWithText("You look like ordinary HTTPS traffic").assertCountEquals(0)
        composeRule.onAllNodesWithText("100/100").assertCountEquals(0)
        val image = File("build/compose-previews/renders/dia18-incomplete.png")
        checkNotNull(image.parentFile).mkdirs()
        image.outputStream().use { output ->
            assertTrue(
                composeRule
                    .onNodeWithTag(RipDpiTestTags.DetectionVerdict)
                    .captureToImage()
                    .asAndroidBitmap()
                    .compress(Bitmap.CompressFormat.PNG, 100, output),
            )
        }
    }

    @Test
    fun partialCategoryKeepsConfirmedPositiveInProbeSummary() {
        val result =
            cleanDetectionResult().let {
                it.copy(geoIp = it.geoIp.copy(detected = true, executionStatus = CheckExecutionStatus.INCONCLUSIVE))
            }
        composeRule.setContent {
            RipDpiTheme {
                VerdictScoreCard(result = result, score = 100, label = "Excellent")
            }
        }

        composeRule.onNodeWithText("Probe outcome: 1/4 signals exposed").fetchSemanticsNode()
        composeRule.onAllNodesWithText("100/100").assertCountEquals(0)
    }

    @Test
    fun detectionCheckScreenExposesRouteTag() {
        composeRule.setContent {
            RipDpiTheme {
                DetectionCheckScreen(
                    uiState = DetectionCheckUiState(),
                    onStart = {},
                    onStop = {},
                    onBack = {},
                    onDismissOnboarding = {},
                    onReloadCommunityStats = {},
                    onRequestPermissions = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.screen(Route.DetectionCheck)).fetchSemanticsNode()
    }

    @Test
    fun communitySectionWithoutReportsShowsAnEmptyState() {
        composeRule.setContent {
            RipDpiTheme {
                DetectionCheckScreen(
                    uiState = DetectionCheckUiState(),
                    onStart = {},
                    onStop = {},
                    onBack = {},
                    onDismissOnboarding = {},
                    onReloadCommunityStats = {},
                    onRequestPermissions = {},
                )
            }
        }

        composeRule
            .onNodeWithText("No checks recorded yet. Run a check to add the first one.")
            .fetchSemanticsNode()
    }

    @Test
    fun detectionCheckScreenShowsConditionalStealthMetric() {
        val result = cleanDetectionResult()
        composeRule.setContent {
            RipDpiTheme {
                DetectionCheckScreen(
                    uiState =
                        DetectionCheckUiState(
                            result = result,
                            stealthScore = StealthScore.compute(result),
                            stealthLabel = "Low visibility",
                        ),
                    onStart = {},
                    onStop = {},
                    onBack = {},
                    onDismissOnboarding = {},
                    onReloadCommunityStats = {},
                    onRequestPermissions = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DetectionVisibilityScale, useUnmergedTree = true).fetchSemanticsNode()
        composeRule.onNodeWithText("You look like ordinary HTTPS traffic").fetchSemanticsNode()
        val cleanReason =
            "Reason: Detection probes did not expose bypass, VPN, IP, DNS, TLS, " +
                "timing, or native observability signals."
        val cleanHint = "What to adjust: Keep the current profile and rerun after changing networks or profiles."
        composeRule
            .onNodeWithText(cleanReason)
            .fetchSemanticsNode()
        composeRule
            .onNodeWithText(cleanHint)
            .fetchSemanticsNode()
        composeRule.onNodeWithText("Where masking applied, stealth").fetchSemanticsNode()
        composeRule.onAllNodesWithText("Stealth Score").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w480dp-h1200dp")
    fun incompleteNetworkChecksKeepTheirRenderedStatus() {
        val result =
            cleanDetectionResult().copy(
                geoIp =
                    emptyCategory(
                        "GeoIP",
                    ).copy(detected = true, executionStatus = CheckExecutionStatus.INCONCLUSIVE),
                dnsLeak = emptyCategory("DNS settings").copy(executionStatus = CheckExecutionStatus.OBSERVATION_ONLY),
                timingAnalysis = emptyCategory("Timing").copy(executionStatus = CheckExecutionStatus.ERROR),
                icmpSpoofing =
                    IcmpSpoofingResult(
                        IcmpSpoofingState.SKIPPED,
                        emptyCategory("ICMP").copy(executionStatus = CheckExecutionStatus.SKIPPED),
                    ),
                rttTriangulation =
                    RttTriangulationResult(
                        RttTriangulationState.INCONCLUSIVE,
                        emptyCategory("RTT").copy(executionStatus = CheckExecutionStatus.INCONCLUSIVE),
                    ),
            )
        composeRule.setContent {
            RipDpiTheme {
                Column {
                    DetectionCategoryCards(
                        result = result,
                        privacyModeEnabled = false,
                        colorVisionMode = DetectionColorVisionMode.OFF,
                    )
                }
            }
        }

        composeRule.onAllNodesWithText("Skipped").assertCountEquals(2)
        composeRule.onNodeWithText("Insufficient evidence").fetchSemanticsNode()
        composeRule.onNodeWithText("Error").fetchSemanticsNode()
        composeRule.onNodeWithText("Detected").fetchSemanticsNode()
        composeRule.onNodeWithText("Observation recorded").fetchSemanticsNode()
        composeRule.onAllNodesWithText("OK").assertCountEquals(3)
        captureStatus("dia17-category-states")
    }

    @Test
    fun missingMeasurementsDoNotShowOrdinaryHttpsHeadline() {
        val result =
            cleanDetectionResult().copy(
                timingAnalysis = emptyCategory("Timing").copy(executionStatus = CheckExecutionStatus.INCONCLUSIVE),
            )
        composeRule.setContent {
            RipDpiTheme {
                DetectionCheckScreen(
                    uiState = DetectionCheckUiState(result = result, stealthScore = 100, stealthLabel = "Excellent"),
                    onStart = {},
                    onStop = {},
                    onBack = {},
                    onDismissOnboarding = {},
                    onReloadCommunityStats = {},
                    onRequestPermissions = {},
                )
            }
        }

        composeRule.onAllNodesWithText("You look like ordinary HTTPS traffic").assertCountEquals(0)
        composeRule.onAllNodesWithText("Insufficient evidence").assertCountEquals(2)
        composeRule.onAllNodesWithText("100/100").assertCountEquals(0)
        composeRule.onAllNodesWithText("Excellent").assertCountEquals(0)
        composeRule.onAllNodesWithText("Not detected").assertCountEquals(0)
        composeRule.onNodeWithText("Inconclusive").fetchSemanticsNode()
        captureStatus("dia17-incomplete-summary")
    }

    @Test
    fun incompleteHistoryHidesScoresAndKeepsStrongVerdicts() {
        val complete =
            DetectionHistoryEntry(
                networkFingerprint = "unknown",
                networkSummary = "Unknown",
                timestamp = 0,
                verdict = Verdict.NOT_DETECTED.name,
                stealthScore = 80,
                evidenceCount = 0,
            )
        val incomplete = complete.copy(stealthScore = 100, measurementsComplete = false)
        val detected = incomplete.copy(verdict = Verdict.DETECTED.name, stealthScore = 99)
        composeRule.setContent {
            RipDpiTheme {
                HistoryCard(listOf(complete, incomplete, detected))
            }
        }

        composeRule.onNodeWithText("80").fetchSemanticsNode()
        composeRule.onAllNodesWithText("100").assertCountEquals(0)
        composeRule.onAllNodesWithText("99").assertCountEquals(0)
        composeRule.onAllNodesWithText("Insufficient evidence").assertCountEquals(2)
        composeRule.onNodeWithText("Detected").fetchSemanticsNode()
    }

    @Test
    fun detectionCheckScreenShowsDetectionOutcomeBeforeStealthScore() {
        val result = detectedResult()
        composeRule.setContent {
            RipDpiTheme {
                DetectionCheckScreen(
                    uiState =
                        DetectionCheckUiState(
                            result = result,
                            stealthScore = 77,
                            stealthLabel = "Good",
                        ),
                    onStart = {},
                    onStop = {},
                    onBack = {},
                    onDismissOnboarding = {},
                    onReloadCommunityStats = {},
                    onRequestPermissions = {},
                )
            }
        }

        composeRule.onNodeWithText("Your traffic is distinguishable by Android VPN binding").fetchSemanticsNode()
        val vpnReason = "Reason: Android network capabilities expose VPN routing to local observers."
        val vpnHint = "What to adjust: Review VPN mode, per-app routing, and active VPN ownership before retesting."
        composeRule
            .onNodeWithText(vpnReason)
            .fetchSemanticsNode()
        composeRule
            .onNodeWithText(vpnHint)
            .fetchSemanticsNode()
        composeRule.onNodeWithText("77/100").fetchSemanticsNode()
        composeRule.onNodeWithText("Probe outcome: 1/4 signals exposed").fetchSemanticsNode()
        composeRule.onAllNodesWithText("100% detected").assertCountEquals(0)
        composeRule.onAllNodesWithText("Detected by 5/5 probes").assertCountEquals(0)
    }

    @Test
    fun detectionSettingsScreenExposesRouteTag() {
        composeRule.setContent {
            RipDpiTheme {
                DetectionSettingsScreen(
                    state = DetectionSettingsUiState(),
                    onBack = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.screen(Route.DetectionSettings)).fetchSemanticsNode()
    }

    @Test
    fun disabledMeduzaCohortNamesTheSettingItWaitsFor() {
        composeRule.setContent {
            RipDpiTheme {
                DetectionSettingsScreen(
                    state =
                        DetectionSettingsUiState(
                            networkRequestsEnabled = true,
                            cdnPullingEnabled = false,
                            cdnPullingMeduzaEnabled = true,
                        ),
                    onBack = {},
                )
            }
        }

        composeRule
            .onNodeWithText("Include the Meduza target set. Turn on CDN pulling to change this.")
            .fetchSemanticsNode()
    }

    private fun cleanDetectionResult(): DetectionCheckResult =
        DetectionCheckResult(
            geoIp = emptyCategory("GeoIP"),
            directSigns = emptyCategory("Direct"),
            indirectSigns = emptyCategory("Indirect"),
            locationSignals = emptyCategory("Location"),
            bypassResult =
                BypassResult(
                    proxyEndpoint = null,
                    directIp = null,
                    proxyIp = null,
                    xrayApiScanResult = null,
                    findings = emptyList(),
                    detected = false,
                ),
            verdict = Verdict.NOT_DETECTED,
        )

    private fun detectedResult(): DetectionCheckResult =
        DetectionCheckResult(
            geoIp = emptyCategory("GeoIP"),
            directSigns = detectedCategory("Direct"),
            indirectSigns = emptyCategory("Indirect"),
            locationSignals = emptyCategory("Location"),
            bypassResult =
                BypassResult(
                    proxyEndpoint = null,
                    directIp = null,
                    proxyIp = null,
                    xrayApiScanResult = null,
                    findings = emptyList(),
                    detected = false,
                ),
            verdict = Verdict.DETECTED,
        )

    private fun emptyCategory(name: String): CategoryResult =
        CategoryResult(
            name = name,
            detected = false,
            findings = emptyList(),
        )

    private fun detectedCategory(name: String): CategoryResult =
        CategoryResult(
            name = name,
            detected = true,
            findings = emptyList(),
            evidence =
                if (name == "Direct") {
                    listOf(
                        EvidenceItem(
                            source = EvidenceSource.NETWORK_CAPABILITIES,
                            detected = true,
                            confidence = EvidenceConfidence.HIGH,
                            description = "TRANSPORT_VPN",
                        ),
                    )
                } else {
                    emptyList()
                },
        )

    private fun captureStatus(name: String) {
        val file = File("build/compose-previews/renders/$name.png")
        checkNotNull(file.parentFile).mkdirs()
        file.outputStream().use { output ->
            assertTrue(
                composeRule
                    .onRoot()
                    .captureToImage()
                    .asAndroidBitmap()
                    .compress(Bitmap.CompressFormat.PNG, 100, output),
            )
        }
    }
}
