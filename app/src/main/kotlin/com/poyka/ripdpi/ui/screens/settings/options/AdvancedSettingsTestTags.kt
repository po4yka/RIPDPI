package com.poyka.ripdpi.ui.screens.settings.options

import com.poyka.ripdpi.ui.testing.RipDpiTestTags

internal val RipDpiTestTags.advancedToggle: (AdvancedToggleSetting) -> String
    get() = { setting -> "advanced-toggle-${sanitize(setting.name)}" }

internal val RipDpiTestTags.advancedInput: (AdvancedTextSetting) -> String
    get() = { setting -> "advanced-input-${sanitize(setting.name)}" }

internal val RipDpiTestTags.advancedSave: (AdvancedTextSetting) -> String
    get() = { setting -> "advanced-save-${sanitize(setting.name)}" }

internal val RipDpiTestTags.advancedReset: (AdvancedTextSetting) -> String
    get() = { setting -> "advanced-reset-${sanitize(setting.name)}" }

internal val RipDpiTestTags.advancedOption: (AdvancedOptionSetting) -> String
    get() = { setting -> "advanced-option-${sanitize(setting.name)}" }

internal val RipDpiTestTags.activationStart: (ActivationWindowDimension) -> String
    get() = { dimension -> "advanced-${sanitize(dimension.name)}-from" }

internal val RipDpiTestTags.activationEnd: (ActivationWindowDimension) -> String
    get() = { dimension -> "advanced-${sanitize(dimension.name)}-to" }

internal val RipDpiTestTags.activationSave: (ActivationWindowDimension) -> String
    get() = { dimension -> "advanced-${sanitize(dimension.name)}-save" }
