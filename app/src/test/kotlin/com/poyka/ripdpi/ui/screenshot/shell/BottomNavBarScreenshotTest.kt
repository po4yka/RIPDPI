package com.poyka.ripdpi.ui.screenshot.shell

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screenshot.captureScreenBothThemes
import com.poyka.ripdpi.ui.shell.TopLevelNavigationScaffold
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BottomNavBarScreenshotTest {
    @Test
    fun maximumAccessibilityFont() {
        captureScreenBothThemes(
            name = "maximumAccessibilityFont",
            widthDp = 411,
            heightDp = 360,
            fontScale = 2f,
            testClassFqn = javaClass.name,
        ) {
            TopLevelNavigationScaffold(
                selectedRoute = Route.Status,
                onNavigate = {},
            ) {}
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "es-rES")
class SpanishBottomNavBarScreenshotTest {
    @Test
    fun maximumAccessibilityFont() {
        captureMaximumFontBottomBar(javaClass.name)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-rSA")
class ArabicBottomNavBarScreenshotTest {
    @Test
    fun maximumAccessibilityFont() {
        captureMaximumFontBottomBar(javaClass.name, LayoutDirection.Rtl)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-rFR")
class FrenchBottomNavBarScreenshotTest {
    @Test
    fun maximumAccessibilityFont() {
        captureMaximumFontBottomBar(javaClass.name)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-rIN")
class HindiBottomNavBarScreenshotTest {
    @Test
    fun maximumAccessibilityFont() {
        captureMaximumFontBottomBar(javaClass.name)
    }
}

private fun captureMaximumFontBottomBar(
    testClassFqn: String,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
) {
    captureScreenBothThemes(
        name = "maximumAccessibilityFont",
        widthDp = 411,
        heightDp = 360,
        fontScale = 2f,
        testClassFqn = testClassFqn,
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            TopLevelNavigationScaffold(
                selectedRoute = Route.Status,
                onNavigate = {},
            ) {}
        }
    }
}
