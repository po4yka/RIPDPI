package com.poyka.ripdpi.ui.screenshot.status

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStatus
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorUiState
import com.poyka.ripdpi.ui.feature.home.StatusMode
import com.poyka.ripdpi.ui.feature.home.StatusModeCardUiState
import com.poyka.ripdpi.ui.feature.home.StatusModeSummaryFacet
import com.poyka.ripdpi.ui.screens.status.StatusScreen
import com.poyka.ripdpi.ui.screenshot.captureNamedRipDpiScreenshot
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class HomeDisclosureScreenshotTest {
    @Test
    fun expandedCompact() {
        captureHomeDisclosure(name = "expandedCompact", widthDp = 390, heightDp = 1280)
    }

    @Test
    fun expandedDefault() {
        captureHomeDisclosure(name = "expandedDefault", widthDp = 411, heightDp = 1400)
    }

    @Test
    fun expandedLargeFont() {
        captureHomeDisclosure(name = "expandedLargeFont", widthDp = 411, heightDp = 1800, fontScale = 1.5f)
    }

    @Test
    fun expandedMaximumFont() {
        captureHomeDisclosure(name = "expandedMaximumFont", widthDp = 411, heightDp = 2400, fontScale = 2f)
    }

    private fun captureHomeDisclosure(
        name: String,
        widthDp: Int,
        heightDp: Int,
        fontScale: Float = 1f,
    ) {
        captureNamedRipDpiScreenshot(
            name = name,
            testClassFqn = FQN,
            widthDp = widthDp,
            heightDp = heightDp,
            fontScale = fontScale,
        ) {
            RipDpiTheme { HomeDisclosureScene() }
        }
    }

    private companion object {
        const val FQN = "com.poyka.ripdpi.ui.screenshot.status.HomeDisclosureScreenshotTest"
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU")
class RussianHomeDisclosureScreenshotTest {
    @Test
    fun expandedLargeFont() {
        captureLocalizedHomeDisclosure(
            testClassFqn = "com.poyka.ripdpi.ui.screenshot.status.RussianHomeDisclosureScreenshotTest",
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es-rES")
class SpanishHomeDisclosureScreenshotTest {
    @Test
    fun expandedLargeFont() {
        captureLocalizedHomeDisclosure(
            testClassFqn = "com.poyka.ripdpi.ui.screenshot.status.SpanishHomeDisclosureScreenshotTest",
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-rSA")
class ArabicHomeDisclosureScreenshotTest {
    @Test
    fun expandedLargeFont() {
        captureLocalizedHomeDisclosure(
            testClassFqn = "com.poyka.ripdpi.ui.screenshot.status.ArabicHomeDisclosureScreenshotTest",
            layoutDirection = LayoutDirection.Rtl,
        )
    }
}

private fun captureLocalizedHomeDisclosure(
    testClassFqn: String,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
) {
    captureNamedRipDpiScreenshot(
        name = "expandedLargeFont",
        testClassFqn = testClassFqn,
        widthDp = 411,
        heightDp = 1800,
        fontScale = 1.5f,
    ) {
        RipDpiTheme {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                HomeDisclosureScene()
            }
        }
    }
}

@Composable
private fun HomeDisclosureScene() {
    val inactive = stringResource(R.string.status_mode_card_status_inactive)
    val configure = stringResource(R.string.status_mode_card_configure)
    val cards =
        persistentListOf(
            StatusModeCardUiState(
                mode = StatusMode.LocalDpiBypass,
                title = stringResource(R.string.status_mode_local_dpi_bypass),
                primaryLabel = "",
                summaryFacets =
                    persistentListOf(
                        StatusModeSummaryFacet(
                            label = stringResource(R.string.config_local_bypass_strategy_title),
                            value = stringResource(R.string.config_local_bypass_strategy_auto),
                        ),
                        StatusModeSummaryFacet(
                            label = stringResource(R.string.title_dns_settings),
                            value = "${stringResource(R.string.dns_mode_doh)} · AdGuard DNS (DoH)",
                        ),
                    ),
                statusLine = inactive,
                configureLabel = configure,
            ),
            StatusModeCardUiState(
                mode = StatusMode.RemoteVpn,
                title = stringResource(R.string.status_mode_remote_vpn),
                primaryLabel = "VLESS Reality · relay.example",
                statusLine = inactive,
                configureLabel = configure,
            ),
            StatusModeCardUiState(
                mode = StatusMode.Diagnostic,
                title = stringResource(R.string.status_mode_diagnostic_scan),
                primaryLabel = stringResource(R.string.status_mode_card_diagnostic_empty),
                statusLine = inactive,
                primaryActionLabel = stringResource(R.string.status_mode_card_run_scan),
                configureLabel = configure,
            ),
        )
    StatusScreen(
        uiState =
            MainUiState(
                connectionActuator =
                    StatusConnectionActuatorUiState(
                        status = StatusConnectionActuatorStatus.Locked,
                        trailingLabel = stringResource(R.string.status_connection_actuator_relay),
                        routeLabel = stringResource(R.string.status_mode_local_dpi_bypass),
                        statusDescription = stringResource(R.string.status_connection_actuator_state_locked),
                        actionLabel = stringResource(R.string.status_connection_actuator_action_deactivate),
                    ),
                modeCards = cards,
            ),
        onToggleConnection = {},
        onOpenDiagnostics = {},
        onOpenHistory = {},
        onRepairPermission = {},
        onOpenVpnPermissionDialog = {},
        initialModesExpanded = true,
    )
}
