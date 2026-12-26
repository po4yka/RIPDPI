package com.poyka.ripdpi.ui.components.scaffold

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The scaffold width tiers are a rendered contract, not a data one.
 *
 * [com.poyka.ripdpi.ui.theme.RipDpiLayoutTest] already covers the pure
 * `ripDpiLayoutForWidth` mapping, and it stayed green for months while every
 * scaffold silently ignored the cap it returns: `fillMaxWidth()` ahead of
 * `widthIn(max = ...)` pins `min == max` to the parent width, so `widthIn` has
 * no room left to constrain. Only a measured body catches that.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1040dp-h920dp")
class RipDpiScaffoldWidthTest {
    @get:Rule
    val composeRule = createComposeRule()

    private companion object {
        const val BodyTag = "scaffold-body"
        const val ScaffoldTag = "scaffold"

        /** Absorbs sub-pixel rounding between the dp cap and the measured bounds. */
        val Tolerance = 1.dp
    }

    @Test
    @Config(qualifiers = "w1440dp-h920dp-mdpi")
    fun `dashboard keeps the reading measure and supporting pane centered together`() {
        composeRule.setContent {
            RipDpiTheme {
                RipDpiDashboardScaffold(topBar = {}) { supportingWidth ->
                    RipDpiAdaptiveColumns(
                        supportingWidth = supportingWidth,
                        primary = { Box(Modifier.fillMaxWidth().height(24.dp).testTag(BodyTag)) },
                        supporting = { Box(Modifier.fillMaxWidth().height(24.dp).testTag("supporting")) },
                    )
                }
            }
        }

        val primary = composeRule.onNodeWithTag(BodyTag).getUnclippedBoundsInRoot()
        val supporting = composeRule.onNodeWithTag("supporting").getUnclippedBoundsInRoot()
        assertEquals(656f, primary.width.value, Tolerance.value)
        assertEquals(360f, supporting.width.value, Tolerance.value)
        assertEquals(24f, (supporting.left - primary.right).value, Tolerance.value)
        assertEquals(primary.left.value, 1440f - supporting.right.value, Tolerance.value)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-mdpi")
    fun `phone form leaves matching 16dp margins`() = checkFormWidth(390f, 358f)

    @Test
    @Config(qualifiers = "w768dp-h1024dp-mdpi")
    fun `tablet form stays centered inside its cap`() = checkFormWidth(768f, 512f)

    private fun checkFormWidth(
        viewport: Float,
        width: Float,
    ) {
        composeRule.setContent {
            RipDpiTheme {
                RipDpiSettingsScaffold(title = "Settings") {
                    item { Box(Modifier.fillMaxWidth().height(24.dp).testTag(BodyTag)) }
                }
            }
        }
        val body = composeRule.onNodeWithTag(BodyTag).getUnclippedBoundsInRoot()
        assertEquals(width, body.width.value, Tolerance.value)
        assertEquals(body.left.value, viewport - body.right.value, Tolerance.value)
    }

    @Test
    fun `dashboard body keeps a gap above the bottom edge when scrolled to the end`() {
        var bottomGap: Dp = Dp.Unspecified

        composeRule.setContent {
            RipDpiTheme {
                bottomGap = RipDpiThemeTokens.spacing.xl

                RipDpiDashboardScaffold(modifier = Modifier.testTag(ScaffoldTag), topBar = {}) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(1200.dp)
                                .testTag(BodyTag),
                    )
                }
            }
        }

        repeat(3) { composeRule.onNodeWithTag(ScaffoldTag).performTouchInput { swipeUp() } }
        composeRule.waitForIdle()

        val scaffoldBottom = composeRule.onNodeWithTag(ScaffoldTag).getUnclippedBoundsInRoot().bottom
        val bodyBottom = composeRule.onNodeWithTag(BodyTag).getUnclippedBoundsInRoot().bottom
        assertEquals(bottomGap.value, (scaffoldBottom - bodyBottom).value, Tolerance.value)
    }
}
