package com.poyka.ripdpi.ui.screens.settings.advanced.sections

internal fun isActivationBoundaryValid(
    value: String,
    minValue: Long,
): Boolean = value.isBlank() || value.toLongOrNull()?.let { it >= minValue } == true
