package com.poyka.ripdpi.ui.screens.settings.advanced.sections

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.poyka.ripdpi.data.strategy.NumericRangeModel
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.screens.settings.options.ActivationWindowDimension
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.activationSave
import com.poyka.ripdpi.ui.screens.settings.options.activationStart
import com.poyka.ripdpi.ui.screens.settings.options.advancedInput
import com.poyka.ripdpi.ui.screens.settings.options.advancedOption
import com.poyka.ripdpi.ui.screens.settings.options.advancedReset
import com.poyka.ripdpi.ui.screens.settings.options.advancedSave
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AdvancedSettingsComponentsTest {
    @get:Rule
    val composeRule = createComposeRule()

    // -- AdvancedTextSetting --

    @Test
    fun `a changed setting resets to the stored default and an unchanged one offers no reset`() {
        val confirmed = mutableListOf<Pair<AdvancedTextSetting, String>>()
        composeRule.setContent {
            RipDpiTheme {
                androidx.compose.foundation.layout.Column {
                    AdvancedTextSetting(
                        title = "Port",
                        value = "9000",
                        setting = AdvancedTextSetting.ProxyPort,
                        onConfirm = { setting, value -> confirmed += setting to value },
                    )
                    AdvancedTextSetting(
                        title = "Buffer",
                        value = "16384",
                        setting = AdvancedTextSetting.BufferSize,
                        onConfirm = { _, _ -> },
                    )
                }
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.advancedReset(AdvancedTextSetting.ProxyPort)).performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedReset(AdvancedTextSetting.BufferSize)).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(listOf(AdvancedTextSetting.ProxyPort to "1080"), confirmed) }
    }

    @Test
    fun `text setting shows no save button when value unchanged`() {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedTextSetting(
                    title = "TTL",
                    value = "128",
                    setting = AdvancedTextSetting.FakeTtl,
                    onConfirm = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSave(AdvancedTextSetting.FakeTtl)).assertDoesNotExist()
    }

    @Test
    fun `text setting save button enabled when value changed`() {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedTextSetting(
                    title = "TTL",
                    value = "128",
                    setting = AdvancedTextSetting.FakeTtl,
                    onConfirm = { _, _ -> },
                )
            }
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.FakeTtl))
            .performTextReplacement("64")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSave(AdvancedTextSetting.FakeTtl)).assertIsEnabled()
    }

    @Test
    fun `text setting save button disabled when validation fails`() {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedTextSetting(
                    title = "TTL",
                    value = "128",
                    setting = AdvancedTextSetting.FakeTtl,
                    onConfirm = { _, _ -> },
                    validator = { it.toLongOrNull() != null && it.toLong() in 1..255 },
                    invalidMessage = "Out of range",
                )
            }
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.FakeTtl))
            .performTextReplacement("999")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSave(AdvancedTextSetting.FakeTtl)).assertIsNotEnabled()
    }

    @Test
    fun `text setting marks an edited value as not saved`() {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedTextSetting(
                    title = "TTL",
                    value = "128",
                    setting = AdvancedTextSetting.FakeTtl,
                    onConfirm = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithText("Not saved").assertDoesNotExist()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.FakeTtl))
            .performTextReplacement("64")
        composeRule.onNodeWithText("Not saved").assertExists()
    }

    @Test
    fun `text setting shows no save button when control is disabled`() {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedTextSetting(
                    title = "TTL",
                    value = "128",
                    setting = AdvancedTextSetting.FakeTtl,
                    onConfirm = { _, _ -> },
                    enabled = false,
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSave(AdvancedTextSetting.FakeTtl)).assertDoesNotExist()
    }

    @Test
    fun `text setting fires callback with trimmed value on save`() {
        var captured: Pair<AdvancedTextSetting, String>? = null

        composeRule.setContent {
            RipDpiTheme {
                AdvancedTextSetting(
                    title = "TTL",
                    value = "128",
                    setting = AdvancedTextSetting.FakeTtl,
                    onConfirm = { s, v -> captured = s to v },
                )
            }
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.FakeTtl))
            .performTextReplacement("  64  ")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSave(AdvancedTextSetting.FakeTtl)).performClick()

        assertEquals(AdvancedTextSetting.FakeTtl to "64", captured)
    }

    // -- AdvancedDropdownSetting --

    @Test
    fun `dropdown setting renders title and description`() {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedDropdownSetting(
                    title = "Bypass strategy",
                    value = "fake",
                    options =
                        persistentListOf(
                            RipDpiDropdownOption(value = "fake", label = "Fake"),
                            RipDpiDropdownOption(value = "split", label = "Split"),
                        ),
                    setting = AdvancedOptionSetting.DesyncMethod,
                    onSelected = { _, _ -> },
                    description = "Choose method",
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.advancedTitle(AdvancedOptionSetting.DesyncMethod.name)).assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedDescription(AdvancedOptionSetting.DesyncMethod.name))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedOption(AdvancedOptionSetting.DesyncMethod))
            .assert(
                androidx.compose.ui.test
                    .hasContentDescription("Bypass strategy"),
            )
    }

    // -- ProfileSummaryLine --

    @Test
    fun `profile summary line renders label and value`() {
        composeRule.setContent {
            RipDpiTheme {
                ProfileSummaryLine(
                    label = "Current range",
                    value = "100 - 500",
                    summaryKey = "current-range",
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSummaryLabel("current-range")).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSummaryValue("current-range")).assertExists()
    }

    // -- ActivationRangeEditorCard --

    @Test
    fun `activation range editor save disabled with empty inputs`() {
        composeRule.setContent {
            RipDpiTheme {
                ActivationRangeEditorCard(
                    title = "Round range",
                    description = "Activation round range",
                    currentRange = NumericRangeModel(start = null, end = null),
                    emptySummary = "No range",
                    effectSummary = "All rounds",
                    enabled = true,
                    minValue = 0,
                    dimension = ActivationWindowDimension.Round,
                    onSave = { _, _ -> },
                )
            }
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.activationSave(ActivationWindowDimension.Round))
            .assertIsNotEnabled()
    }

    @Test
    fun `activation range editor save enabled after changing from values`() {
        var saved = false

        composeRule.setContent {
            RipDpiTheme {
                ActivationRangeEditorCard(
                    title = "Round range",
                    description = "Activation round range",
                    currentRange = NumericRangeModel(start = 10, end = 100),
                    emptySummary = "No range",
                    effectSummary = "Rounds 10-100",
                    enabled = true,
                    minValue = 0,
                    dimension = ActivationWindowDimension.Round,
                    onSave = { _, _ -> saved = true },
                )
            }
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.activationStart(ActivationWindowDimension.Round))
            .performTextReplacement("20")
        composeRule
            .onNodeWithTag(RipDpiTestTags.activationSave(ActivationWindowDimension.Round))
            .assertIsEnabled()
        composeRule
            .onNodeWithTag(RipDpiTestTags.activationSave(ActivationWindowDimension.Round))
            .performClick()
        assertTrue(saved)
    }

    // -- SummaryCapsuleFlow --

    @Test
    fun `capsule flow renders all items`() {
        composeRule.setContent {
            RipDpiTheme {
                SummaryCapsuleFlow(
                    items =
                        listOf(
                            "Desync" to SummaryCapsuleTone.Active,
                            "HTTP" to SummaryCapsuleTone.Neutral,
                            "Warning" to SummaryCapsuleTone.Warning,
                        ),
                    testTagPrefix = "capsule-flow",
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.advancedCapsule("capsule-flow-Desync")).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedCapsule("capsule-flow-HTTP")).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedCapsule("capsule-flow-Warning")).assertExists()
    }
}
