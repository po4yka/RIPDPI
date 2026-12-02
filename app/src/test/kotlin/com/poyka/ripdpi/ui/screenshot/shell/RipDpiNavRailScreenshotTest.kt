package com.poyka.ripdpi.ui.screenshot.shell

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStatus
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorUiState
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.previews.RipDpiHomeExpandedPreviewScene
import com.poyka.ripdpi.ui.previews.statusPreviewActuatorState
import com.poyka.ripdpi.ui.screenshot.captureNamedRipDpiScreenshot
import com.poyka.ripdpi.ui.shell.TopLevelNavigationScaffold
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RipDpiNavRailScreenshotTest {
    @Test
    fun navRailAt600DpAndDefaultFont() {
        captureNavigationShell(name = "navRailAt600DpAndDefaultFont", widthDp = 600, fontScale = 1f)
    }

    @Test
    fun navRailAt650DpAndLargeFont() {
        captureNavigationShell(name = "navRailAt650DpAndLargeFont", widthDp = 650, fontScale = 1.3f)
    }

    @Test
    fun navRailAt700DpAndMaximumAccessibilityFont() {
        captureNavigationShell(
            name = "navRailAt700DpAndMaximumAccessibilityFont",
            widthDp = 700,
            fontScale = 2f,
            connectionActuator =
                statusPreviewActuatorState(StatusConnectionActuatorStatus.Locked).copy(
                    trailingLabel = "Direct",
                    routeLabel = "Local bypass",
                ),
        )
    }

    private fun captureNavigationShell(
        name: String,
        widthDp: Int,
        fontScale: Float,
        connectionActuator: StatusConnectionActuatorUiState =
            statusPreviewActuatorState(StatusConnectionActuatorStatus.Locked),
    ) {
        captureNamedRipDpiScreenshot(
            name = name,
            testClassFqn = FQN,
            widthDp = widthDp,
            heightDp = 400,
            fontScale = fontScale,
        ) {
            RipDpiTheme(themePreference = "light") {
                TopLevelNavigationScaffold(
                    selectedRoute = Route.Status,
                    onNavigate = {},
                    modifier = Modifier.fillMaxSize(),
                ) {
                    RipDpiHomeExpandedPreviewScene(connectionActuator = connectionActuator)
                }
            }
        }
    }

    private companion object {
        const val FQN = "com.poyka.ripdpi.ui.screenshot.shell.RipDpiNavRailScreenshotTest"
    }
}
