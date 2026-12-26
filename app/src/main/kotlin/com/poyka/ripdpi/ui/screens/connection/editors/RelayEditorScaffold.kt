package com.poyka.ripdpi.ui.screens.connection.editors

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiTopBarAction
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.feedback.unsavedChangesBack
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScaffoldWidth
import com.poyka.ripdpi.ui.feature.connection.relay.RelayEditorHint
import com.poyka.ripdpi.ui.feature.connection.relay.RelayHostField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayNumberField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPasswordField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayPortRange
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.feature.connection.relay.ScrollToTopOnFailedSave
import com.poyka.ripdpi.ui.feature.connection.relay.fieldErrorText
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.security.SecureWindowEffect
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

/** Save-button and body state shared by every relay profile editor. */
internal data class RelayEditorStatus(
    val complete: Boolean,
    val saving: Boolean,
    val dirty: Boolean,
    val loading: Boolean = false,
    val notFound: Boolean = false,
    @StringRes val errorMessage: Int? = null,
    /** Scrolls the form to the top when a save ends in failure; defaults to showing an error card. */
    val failed: Boolean = errorMessage != null,
)

/**
 * The shell of a relay profile editor: secure window, top bar with the primary action ([saveLabel], tagged
 * [actionTag]; Connect for AWG), error card, the reason it is disabled, and the not-found card.
 * [banner] sits above the error card; [content] holds the per-protocol sections.
 */
@Composable
internal fun RelayEditorScaffold(
    actionTag: String,
    route: Route,
    title: String,
    saveLabel: String,
    status: RelayEditorStatus,
    onBack: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = stringResource(R.string.relay_editor_save_incomplete_hint).takeUnless { status.complete },
    hintIsError: Boolean = false,
    banner: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    SecureWindowEffect()
    val scrollState = rememberScrollState()
    ScrollToTopOnFailedSave(scrollState, status.saving, status.failed)
    RipDpiContentScreenScaffold(
        contentWidth = RipDpiScaffoldWidth.Form,
        scrollState = scrollState,
        title = title,
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = unsavedChangesBack(status.dirty, onBack),
        navigationContentDescription = stringResource(R.string.navigation_back),
        actions = {
            RipDpiTopBarAction(
                text = saveLabel,
                modifier = Modifier.ripDpiTestTag(actionTag),
                onClick = onSave,
                enabled = status.complete && !status.saving && !status.loading,
            )
        },
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(route)),
    ) {
        if (status.notFound) {
            RelayProfileNotFoundCard()
            return@RipDpiContentScreenScaffold
        }
        banner()
        status.errorMessage?.let { errorRes ->
            RipDpiCard { RipDpiPanelHeader(title = stringResource(errorRes)) }
        }
        // Above the form: Save is disabled until the form is complete, and the reason must show without scrolling.
        RelayEditorHint(hint, hintIsError)
        content()
    }
}

/**
 * Text and password fields of one protocol's editor, keyed by its field enum [F]. [rawText] and [hasError] read the
 * protocol's editor state; every field uses the protocol's own [invalidRes] message and the tag
 * `relayEditorField(kind, field.name)`.
 */
internal class RelayFieldBinding<F : Enum<F>>(
    private val kind: String,
    @StringRes private val invalidRes: Int,
    private val rawText: (F) -> String,
    private val hasError: (F) -> Boolean,
    private val onChanged: (F, String) -> Unit,
) {
    @Composable
    fun Text(
        field: F,
        @StringRes labelRes: Int,
        placeholder: String? = null,
        helperText: String? = null,
        readOnly: Boolean = false,
    ) {
        RipDpiTextField(
            value = rawText(field),
            onValueChange = { onChanged(field, it) },
            modifier = Modifier.fillMaxWidth(),
            decoration =
                RipDpiTextFieldDecoration(
                    label = stringResource(labelRes),
                    placeholder = placeholder,
                    helperText = helperText,
                    testTag = RipDpiTestTags.relayEditorField(kind, field.name),
                    errorText = fieldErrorText(rawText(field), hasError(field), invalidRes),
                ),
            behavior =
                RipDpiTextFieldBehavior(
                    readOnly = readOnly,
                ),
        )
    }

    /** A host name or address field. */
    @Composable
    fun Host(
        field: F,
        @StringRes labelRes: Int,
    ) {
        RelayHostField(valueField(field, labelRes), rawText(field), onValueChange = { onChanged(field, it) })
    }

    /** A whole-number field; [range] bounds it and shows the bounds. */
    @Composable
    fun Number(
        field: F,
        @StringRes labelRes: Int,
        range: IntRange? = null,
        placeholder: String? = null,
    ) {
        RelayNumberField(valueField(field, labelRes).copy(placeholder = placeholder), rawText(field), {
            onChanged(field, it)
        }, range)
    }

    @Composable
    private fun valueField(
        field: F,
        @StringRes labelRes: Int,
    ): RelayValueField =
        RelayValueField(
            label = stringResource(labelRes),
            errorText = fieldErrorText(rawText(field), hasError(field), invalidRes),
            testTag = RipDpiTestTags.relayEditorField(kind, field.name),
        )

    @Composable
    fun Password(
        field: F,
        @StringRes labelRes: Int,
    ) {
        RelayPasswordField(
            label = stringResource(labelRes),
            value = rawText(field),
            onValueChange = { onChanged(field, it) },
            testTag = RipDpiTestTags.relayEditorField(kind, field.name),
            errorText = fieldErrorText(rawText(field), hasError(field), invalidRes),
        )
    }

    /** The name, server and port card, with the protocol's own [name], [server] and [port] fields. */
    @Composable
    fun EndpointCard(
        name: F,
        server: F,
        port: F,
        @StringRes titleRes: Int,
        @StringRes nameRes: Int,
        @StringRes serverRes: Int,
        @StringRes portRes: Int,
        nameReadOnly: Boolean = false,
    ) {
        RipDpiCard(contentGap = RipDpiThemeTokens.spacing.lg) {
            RipDpiPanelHeader(title = stringResource(titleRes))
            Text(name, nameRes, readOnly = nameReadOnly)
            Host(server, serverRes)
            Number(port, portRes, RelayPortRange)
        }
    }
}
