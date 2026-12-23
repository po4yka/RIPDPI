package com.poyka.ripdpi.ui.screens.connection.subscription

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.proxyimport.link.SubscriptionLinkClassifier
import com.poyka.ripdpi.subscription.refresh.subscriptionHost
import com.poyka.ripdpi.subscription.subscriptionOptions
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.security.SecureWindowEffect
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

data class SubscriptionSourceEdit(
    val groupId: String,
    val name: String,
    val link: String?,
    val savedLink: String? = link,
    val savedName: String = name,
    val saving: Boolean = false,
    val linkTaken: Boolean = false,
    val failed: Boolean = false,
) {
    private val requestedLink: String? =
        link?.trim()?.let { typed ->
            if (typed == savedLink) {
                typed
            } else {
                SubscriptionLinkClassifier.classify(typed)?.takeUnless { it.bootstrap }?.url
            }
        }

    val linkValid: Boolean get() = link == null || requestedLink != null
    val valid: Boolean get() = name.isNotBlank() && linkValid
    val newLink: String? get() = requestedLink?.takeIf { it != savedLink }
}

internal fun ProxyGroup.sourceEdit(): SubscriptionSourceEdit? =
    SubscriptionSourceEdit(
        groupId = id,
        name = name,
        link = subscription?.link?.takeIf { subscriptionOptions().update != null },
    ).takeUnless { subscription?.awaitsBootstrap() == true }

private fun Subscription.awaitsBootstrap(): Boolean = kind == SubscriptionKind.BOOTSTRAP && consumedAt == null

internal fun ProxyGroup.withSource(edit: SubscriptionSourceEdit): ProxyGroup {
    val renamed = edit.name != edit.savedName
    val newName = if (renamed) edit.name.trim() else name
    val current = subscription
    val newLink = edit.newLink
    if (current == null || newLink == null) return copy(name = newName)
    val namedAfterAddress = name == current.link || name == subscriptionHost(current.link)
    return copy(
        name = if (!renamed && namedAfterAddress) subscriptionHost(newLink) else newName,
        subscription =
            Subscription(
                link = newLink,
                customUserAgent = current.customUserAgent,
                autoUpdate = current.autoUpdate,
                autoUpdateDelay = current.autoUpdateDelay,
                updateWhenConnectedOnly = current.updateWhenConnectedOnly,
                forceResolve = current.forceResolve,
                deduplication = current.deduplication,
            ),
    )
}

@Composable
internal fun SubscriptionSourceDialog(
    edit: SubscriptionSourceEdit,
    onChange: (SubscriptionSourceEdit?) -> Unit,
    onSave: () -> Unit,
) {
    SecureWindowEffect()
    RipDpiDialog(
        onDismissRequest = { onChange(null) },
        title = stringResource(R.string.subscription_edit_title),
        dismissAction = RipDpiDialogAction(stringResource(R.string.config_cancel), { onChange(null) }),
        confirmAction =
            RipDpiDialogAction(
                label = stringResource(R.string.config_save),
                onClick = onSave,
                testTag = RipDpiTestTags.SubscriptionEditSave,
            ),
    ) {
        RipDpiTextField(
            value = edit.name,
            onValueChange = { onChange(edit.copy(name = it, failed = false)) },
            decoration =
                RipDpiTextFieldDecoration(
                    label = stringResource(R.string.server_rename_label),
                    errorText = stringResource(R.string.field_error_invalid).takeIf { edit.name.isBlank() },
                    testTag = RipDpiTestTags.SubscriptionEditName,
                ),
        )
        edit.link?.let { link ->
            RipDpiTextField(
                value = link,
                onValueChange = { onChange(edit.copy(link = it, linkTaken = false, failed = false)) },
                decoration =
                    RipDpiTextFieldDecoration(
                        label = stringResource(R.string.subscription_add_url_label),
                        errorText =
                            when {
                                !edit.linkValid -> stringResource(R.string.subscription_add_url_invalid)
                                edit.linkTaken -> stringResource(R.string.subscription_edit_link_taken)
                                else -> null
                            },
                        testTag = RipDpiTestTags.SubscriptionEditLink,
                    ),
                behavior =
                    RipDpiTextFieldBehavior(
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    ),
            )
        }
        if (edit.failed) SubscriptionSaveFailure()
    }
}

@Composable
internal fun SubscriptionSaveFailure() {
    val failure = stringResource(R.string.subscription_options_save_failed)
    Text(
        failure,
        style = RipDpiThemeTokens.type.body,
        color = RipDpiThemeTokens.colors.destructive,
        modifier =
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                error(failure)
            },
    )
}
