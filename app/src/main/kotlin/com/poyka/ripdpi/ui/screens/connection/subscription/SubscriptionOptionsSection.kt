package com.poyka.ripdpi.ui.screens.connection.subscription

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.subscription.SubscriptionCheckOptions
import com.poyka.ripdpi.subscription.SubscriptionOptions
import com.poyka.ripdpi.subscription.SubscriptionUpdateOptions
import com.poyka.ripdpi.subscription.WorkManagerMinIntervalMinutes
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.connection.relay.RelayNumberField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayUrlField
import com.poyka.ripdpi.ui.feature.connection.relay.RelayValueField
import com.poyka.ripdpi.ui.screens.connection.editors.RelayAdvancedSection
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val MaxUpdateIntervalMinutes = 43_200
private const val MaxToleranceMs = 65_535
private const val MaxCheckUrlLength = 2_048
private val UpdateIntervalRange = WorkManagerMinIntervalMinutes.toInt()..MaxUpdateIntervalMinutes
private val CheckIntervalRange = 1..Int.MAX_VALUE
private val ToleranceRange = 0..MaxToleranceMs

@Composable
internal fun SubscriptionOptionsSection(
    options: SubscriptionOptions,
    saveFailed: Boolean,
    onSave: (SubscriptionOptions) -> Unit,
    onUseDeclaredCheck: () -> Unit,
    editEnabled: Boolean,
    onEdit: (() -> Unit)?,
) {
    val update = options.update
    val check = options.check
    if (update == null && check == null && onEdit == null) return
    var automatic by rememberSaveable(update) { mutableStateOf(update?.automatic ?: false) }
    var updateInterval by rememberSaveable(update) { mutableStateOf(update?.intervalMinutes?.toString().orEmpty()) }
    var userAgent by rememberSaveable(update) { mutableStateOf(update?.userAgent.orEmpty()) }
    var checkUrl by rememberSaveable(check) { mutableStateOf(check?.url.orEmpty()) }
    var checkInterval by rememberSaveable(check) { mutableStateOf(check?.intervalSeconds?.toString().orEmpty()) }
    var tolerance by rememberSaveable(check) { mutableStateOf(check?.toleranceMs?.toString().orEmpty()) }
    val editedUpdate = updateOptions(update, automatic, updateInterval, userAgent)
    val editedCheck = checkOptions(checkUrl, checkInterval, tolerance)
    val edited = SubscriptionOptions(editedUpdate, editedCheck, options.checkSetByUser)
    val valid = (update == null || editedUpdate != null) && (check == null || editedCheck != null)

    RelayAdvancedSection(hasError = saveFailed) {
        onEdit?.let {
            RipDpiButton(
                text = stringResource(R.string.subscription_edit_title),
                onClick = it,
                variant = RipDpiButtonVariant.Outline,
                enabled = editEnabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (update != null) {
            SettingsRow(
                title = stringResource(R.string.subscription_options_auto_update),
                checked = automatic,
                onCheckedChange = { automatic = it },
            )
            if (automatic) {
                RelayNumberField(
                    field = RelayValueField(label = stringResource(R.string.subscription_options_update_interval)),
                    value = updateInterval,
                    onValueChange = { updateInterval = it },
                    range = UpdateIntervalRange,
                )
            }
            UserAgentField(value = userAgent, onValueChange = { userAgent = it })
        }
        if (check != null) {
            CheckUrlField(value = checkUrl, onValueChange = { checkUrl = it })
            RelayNumberField(
                field = RelayValueField(label = stringResource(R.string.subscription_options_check_interval)),
                value = checkInterval,
                onValueChange = { checkInterval = it },
                range = CheckIntervalRange,
            )
            RelayNumberField(
                field = RelayValueField(label = stringResource(R.string.subscription_options_check_tolerance)),
                value = tolerance,
                onValueChange = { tolerance = it },
                range = ToleranceRange,
            )
        }
        if (saveFailed) SubscriptionSaveFailure()
        if (update != null || check != null) {
            RipDpiButton(
                text = stringResource(R.string.config_save),
                onClick = { onSave(edited) },
                enabled = valid && edited != options,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (options.checkSetByUser) {
            RipDpiButton(
                text = stringResource(R.string.subscription_options_use_declared_check),
                onClick = onUseDeclaredCheck,
                variant = RipDpiButtonVariant.Ghost,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun updateOptions(
    current: SubscriptionUpdateOptions?,
    automatic: Boolean,
    interval: String,
    userAgent: String,
): SubscriptionUpdateOptions? =
    (if (automatic) interval.toLongOrNull() else current?.intervalMinutes)
        ?.takeIf { (!automatic || it in UpdateIntervalRange) && isValidUserAgent(userAgent) }
        ?.let { SubscriptionUpdateOptions(automatic, it, userAgent.trim()) }

@Composable
private fun UserAgentField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    RipDpiTextField(
        value = value,
        onValueChange = onValueChange,
        decoration =
            RipDpiTextFieldDecoration(
                label = stringResource(R.string.subscription_options_user_agent),
                errorText = stringResource(R.string.field_error_invalid).takeUnless { isValidUserAgent(value) },
            ),
    )
}

@Composable
private fun CheckUrlField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    RelayUrlField(
        field =
            RelayValueField(
                label = stringResource(R.string.subscription_options_check_url),
                errorText = stringResource(R.string.field_error_invalid).takeUnless { isValidCheckUrl(value) },
            ),
        value = value,
        onValueChange = onValueChange,
    )
}

private fun isValidUserAgent(value: String): Boolean = value.all { it in ' '..'~' }

private fun checkOptions(
    url: String,
    interval: String,
    tolerance: String,
): SubscriptionCheckOptions? {
    val intervalSeconds = interval.toIntOrNull()?.takeIf { it in CheckIntervalRange }
    val toleranceMs = tolerance.toIntOrNull()?.takeIf { it in ToleranceRange }
    return if (!isValidCheckUrl(url) || intervalSeconds == null || toleranceMs == null) {
        null
    } else {
        SubscriptionCheckOptions(url, intervalSeconds, toleranceMs)
    }
}

private fun isValidCheckUrl(value: String): Boolean {
    val url = value.toHttpUrlOrNull()
    return url != null && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        value.length <= MaxCheckUrlLength
}
