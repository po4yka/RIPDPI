package com.poyka.ripdpi.ui.components.inputs

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.foundation.RipDpiControlDensity
import com.poyka.ripdpi.ui.components.foundation.ripDpiClickable
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiStroke
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

private const val DisabledAlpha = 0.38f
private const val dropdownWidthFraction = 0.9f

data class RipDpiDropdownOption<T>(
    val value: T,
    val label: String,
)

@Immutable
data class RipDpiDropdownLabels(
    val label: String? = null,
    val placeholder: String? = null,
    val helperText: String? = null,
    val errorText: String? = null,
    val accessibilityLabel: String? = label,
)

/** Keep the positional legacy API; the labels overload carries the label and supporting text. */
@Composable
fun <T> RipDpiDropdown(
    options: ImmutableList<RipDpiDropdownOption<T>>,
    selectedValue: T?,
    onValueSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    helperText: String? = null,
    errorText: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    density: RipDpiControlDensity = RipDpiControlDensity.Default,
    interactionSource: MutableInteractionSource? = null,
    testTag: String? = null,
    optionTagForValue: ((T) -> String)? = null,
) {
    RipDpiDropdown(
        options = options,
        selectedValue = selectedValue,
        onValueSelected = onValueSelected,
        labels = RipDpiDropdownLabels(label, placeholder, helperText, errorText),
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        density = density,
        interactionSource = interactionSource,
        testTag = testTag,
        optionTagForValue = optionTagForValue,
    )
}

@Composable
fun <T> RipDpiDropdown(
    options: ImmutableList<RipDpiDropdownOption<T>>,
    selectedValue: T?,
    onValueSelected: (T) -> Unit,
    labels: RipDpiDropdownLabels,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    density: RipDpiControlDensity = RipDpiControlDensity.Default,
    interactionSource: MutableInteractionSource? = null,
    testTag: String? = null,
    optionTagForValue: ((T) -> String)? = null,
) {
    val type = RipDpiThemeTokens.type
    val components = RipDpiThemeTokens.components
    val colors = RipDpiThemeTokens.colors
    val isInteractive = enabled && !readOnly
    val (expanded, setExpanded) = remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.value == selectedValue }?.label.orEmpty()
    val supportingColor = if (labels.errorText != null) colors.destructive else colors.mutedForeground
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(components.inputs.textFieldLabelGap),
    ) {
        labels.label?.let {
            Text(text = it, style = type.smallLabel, color = supportingColor)
        }
        DropdownField(
            enabled = enabled,
            density = density,
            interactionSource = interactionSource,
            isInteractive = isInteractive,
            expanded = expanded,
            setExpanded = setExpanded,
            selectedLabel = selectedLabel,
            placeholder = labels.placeholder,
            label = labels.accessibilityLabel,
            errorText = labels.errorText,
            testTag = testTag,
        ) {
            DropdownOptionsMenu(
                options = options,
                expanded = expanded,
                isInteractive = isInteractive,
                onValueSelected = onValueSelected,
                onDismiss = { setExpanded(false) },
                optionTagForValue = optionTagForValue,
            )
        }
        (labels.errorText ?: labels.helperText)?.let {
            Text(
                text = it,
                style = type.caption,
                color = supportingColor,
                modifier = Modifier.alpha(if (enabled) 1f else DisabledAlpha),
            )
        }
    }
}

/**
 * One merged node owns the click, focus, Enter key and semantics. TalkBack reads the label, the selected
 * value as its state, the error and the expanded state; the drawn field and its chevron stay inert.
 */
@Composable
private fun DropdownField(
    enabled: Boolean,
    density: RipDpiControlDensity,
    interactionSource: MutableInteractionSource?,
    isInteractive: Boolean,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    selectedLabel: String,
    placeholder: String?,
    label: String?,
    errorText: String?,
    testTag: String?,
    dropdownContent: @Composable () -> Unit,
) {
    val components = RipDpiThemeTokens.components
    val motion = RipDpiThemeTokens.motion
    val colors = RipDpiThemeTokens.colors
    val animatedChevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.quickTween(),
        label = "dropdownChevronRotation",
    )
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val emphasized = isInteractive && (expanded || focused)
    val borderColor =
        when {
            !enabled -> colors.border
            errorText != null -> colors.destructive
            emphasized -> colors.foreground
            else -> colors.outline
        }
    val borderWidth =
        if (emphasized) {
            OutlinedTextFieldDefaults.FocusedBorderThickness
        } else {
            OutlinedTextFieldDefaults.UnfocusedBorderThickness
        }
    val shape = RipDpiThemeTokens.shapes.xl
    val horizontalPadding =
        if (density == RipDpiControlDensity.Compact) {
            RipDpiThemeTokens.spacing.md
        } else {
            components.inputs.fieldHorizontalPadding
        }
    val contentAlpha = if (enabled) 1f else DisabledAlpha
    val shownText = selectedLabel.ifEmpty { placeholder.orEmpty() }
    Box {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    // The same minimum as RipDpiTextField, so a dropdown lines up with the text fields around it.
                    .heightIn(min = components.inputs.controlHeight)
                    .clip(shape)
                    .background(colors.inputBackground, shape)
                    .border(borderWidth, borderColor, shape)
                    .ripDpiClickable(enabled = isInteractive, interactionSource = source) { setExpanded(true) }
                    .dropdownSemantics(testTag, label, shownText, errorText, isInteractive, expanded, setExpanded)
                    // The same vertical padding as RipDpiTextField, so the two match at every font scale.
                    .padding(horizontal = horizontalPadding, vertical = components.inputs.fieldVerticalPadding),
            horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Options are labels such as "Light" or "TCP", not technical values.
            Text(
                text = shownText,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = if (selectedLabel.isEmpty()) colors.mutedForeground else colors.foreground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).alpha(contentAlpha),
            )
            Icon(
                imageVector = RipDpiIcons.KeyboardArrowDown,
                contentDescription = null,
                tint = if (errorText != null) colors.destructive else colors.mutedForeground,
                modifier = Modifier.alpha(contentAlpha).graphicsLayer { rotationZ = animatedChevronRotation },
            )
        }
        dropdownContent()
    }
}

/**
 * The only semantics source of the field. Compose turns two sources on one layout node (a clickable plus a merged
 * semantics block) into two accessibility nodes, one nameless and one inert, so the tag, name, state, role and actions
 * are all declared here and the clickable above contributes only the pointer and key input.
 */
private fun Modifier.dropdownSemantics(
    testTag: String?,
    label: String?,
    shownText: String,
    errorText: String?,
    isInteractive: Boolean,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
): Modifier =
    clearAndSetSemantics {
        testTag?.let { this.testTag = it }
        role = Role.DropdownList
        // Without a label the value is the name; with one, the label is the name and the value is its state.
        contentDescription = label ?: shownText
        label?.let { stateDescription = shownText }
        errorText?.let { error(it) }
        if (isInteractive) {
            onClick {
                setExpanded(true)
                true
            }
            if (expanded) {
                collapse {
                    setExpanded(false)
                    true
                }
            } else {
                expand {
                    setExpanded(true)
                    true
                }
            }
        } else {
            disabled()
        }
    }

/** Material owns the popup surface and item behavior; the RDS dropdown roles map into its colors and shape. */
@Composable
private fun <T> DropdownOptionsMenu(
    options: ImmutableList<RipDpiDropdownOption<T>>,
    expanded: Boolean,
    isInteractive: Boolean,
    onValueSelected: (T) -> Unit,
    onDismiss: () -> Unit,
    optionTagForValue: ((T) -> String)?,
) {
    val surfaceStyle = RipDpiThemeTokens.surfaces.resolve(RipDpiThemeTokens.surfaceRoles.inputs.dropdownMenu)
    val menuBorder =
        surfaceStyle.border.takeUnless { it == Color.Transparent }?.let { BorderStroke(RipDpiStroke.Thin, it) }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(dropdownWidthFraction),
        shape = RipDpiThemeTokens.shapes.xl,
        containerColor = surfaceStyle.container,
        border = menuBorder,
    ) {
        options.forEach { option ->
            DropdownMenuItem(
                modifier = Modifier.ripDpiTestTag(optionTagForValue?.invoke(option.value)),
                text = { Text(text = option.label, style = RipDpiThemeTokens.type.body) },
                colors = MenuDefaults.itemColors(textColor = surfaceStyle.content),
                onClick = {
                    if (isInteractive) {
                        onValueSelected(option.value)
                        onDismiss()
                    }
                },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiDropdownPreview() {
    val options =
        persistentListOf(
            RipDpiDropdownOption("auto", "Auto"),
            RipDpiDropdownOption("fake", "desync (fake)"),
            RipDpiDropdownOption("proxy", "SOCKS5 proxy"),
        )
    RipDpiComponentPreview {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            RipDpiDropdown(
                options = options,
                selectedValue = "auto",
                onValueSelected = {},
                label = "Mode",
                helperText = "Select how traffic should be handled",
            )
            RipDpiDropdown(
                options = options,
                selectedValue = "fake",
                onValueSelected = {},
                label = "Selected",
            )
            RipDpiDropdown(
                options = options,
                selectedValue = "proxy",
                onValueSelected = {},
                label = "Disabled",
                enabled = false,
            )
        }
    }
}
