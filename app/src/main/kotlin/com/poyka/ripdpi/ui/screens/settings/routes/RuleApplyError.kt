package com.poyka.ripdpi.ui.screens.settings.routes

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.service.routing.attribution.AppScopes
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompileError
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompileResult
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompiler
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyErrorCode
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyField

internal fun RuleEntity.applyError(): DestinationRoutingPolicyCompileError? =
    (
        DestinationRoutingPolicyCompiler.compile(listOf(this)) { packageName ->
            AppScopes.tag(packageName).takeIf { AppScopes.supported }
        } as? DestinationRoutingPolicyCompileResult.Failure
    )?.error

@Composable
internal fun ruleApplyErrorText(error: DestinationRoutingPolicyCompileError): String =
    when (error.code) {
        DestinationRoutingPolicyErrorCode.UNSUPPORTED_OUTBOUND -> {
            stringResource(R.string.rule_error_server)
        }

        DestinationRoutingPolicyErrorCode.UNSUPPORTED_MATCHER -> {
            stringResource(
                if (error.field == DestinationRoutingPolicyField.PACKAGES) {
                    R.string.rule_error_apps
                } else {
                    R.string.rule_error_unsupported
                },
            )
        }

        DestinationRoutingPolicyErrorCode.MALFORMED_MATCHER,
        DestinationRoutingPolicyErrorCode.MATCHER_TOO_LONG,
        -> {
            stringResource(R.string.rule_error_line, matcherLabel(error.field), (error.entryIndex ?: 0) + 1)
        }

        else -> {
            stringResource(R.string.rule_error_too_many)
        }
    }

@Composable
private fun matcherLabel(field: DestinationRoutingPolicyField?): String =
    stringResource(
        when (field) {
            DestinationRoutingPolicyField.IP_CIDRS -> R.string.rule_editor_ip_label
            DestinationRoutingPolicyField.PORTS -> R.string.rule_editor_ports_label
            else -> R.string.rule_editor_domains_label
        },
    )
