package com.poyka.ripdpi.ui.components.profiles

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityIssue
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityMode
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityReason
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityStatus

@StringRes
internal fun StrategyCompatibilityMode.label(): Int =
    when (this) {
        StrategyCompatibilityMode.Proxy -> R.string.logs_mode_proxy
        StrategyCompatibilityMode.Vpn -> R.string.logs_mode_vpn
        StrategyCompatibilityMode.ProxyRoot -> R.string.strategy_compat_proxy_root
        StrategyCompatibilityMode.VpnRoot -> R.string.strategy_compat_vpn_root
    }

@StringRes
internal fun StrategyCompatibilityIssue.label(): Int =
    when (this) {
        StrategyCompatibilityIssue.Invalid -> R.string.strategy_config_invalid_title
        StrategyCompatibilityIssue.Unavailable -> R.string.strategy_config_native_unavailable
        StrategyCompatibilityIssue.TooLarge -> R.string.strategy_compat_too_large
        StrategyCompatibilityIssue.ConflictingProfiles -> R.string.strategy_compat_conflict
        StrategyCompatibilityIssue.CommandLineEditor -> R.string.strategy_compat_command_editor
    }

@StringRes
internal fun StrategyCompatibilityStatus.label(): Int =
    when (this) {
        StrategyCompatibilityStatus.Supported -> R.string.strategy_compat_status_supported
        StrategyCompatibilityStatus.Different -> R.string.strategy_compat_status_different
        StrategyCompatibilityStatus.RequiresMode -> R.string.strategy_compat_status_requires_mode
        StrategyCompatibilityStatus.Unverified -> R.string.strategy_compat_status_unverified
        StrategyCompatibilityStatus.Unsupported -> R.string.strategy_compat_status_unsupported
    }

@StringRes
internal fun StrategyCompatibilityReason.label(): Int =
    when (this) {
        StrategyCompatibilityReason.Payload -> R.string.strategy_compat_payload
        StrategyCompatibilityReason.OrderedBytes -> R.string.strategy_compat_ordered_bytes
        StrategyCompatibilityReason.PacketRequired -> R.string.strategy_compat_packet_required
        StrategyCompatibilityReason.PacketConditional -> R.string.strategy_compat_packet_conditional
        StrategyCompatibilityReason.CustomLua -> R.string.strategy_compat_custom_lua
        StrategyCompatibilityReason.UnknownStep -> R.string.strategy_compat_unknown_step
        StrategyCompatibilityReason.SocketConditional -> R.string.strategy_compat_socket_conditional
        StrategyCompatibilityReason.NativeStep -> R.string.strategy_compat_native_step
        StrategyCompatibilityReason.InvalidParameters -> R.string.strategy_compat_invalid_parameters
        StrategyCompatibilityReason.DisabledStep -> R.string.strategy_compat_disabled_step
        StrategyCompatibilityReason.NfqwsNeedsHelper -> R.string.strategy_compat_nfqws_needs_helper
        StrategyCompatibilityReason.NfqwsConditional -> R.string.strategy_compat_nfqws_conditional
        StrategyCompatibilityReason.NfqwsRestricted -> R.string.strategy_compat_nfqws_restricted
        StrategyCompatibilityReason.NoExecutor -> R.string.strategy_compat_no_executor
        StrategyCompatibilityReason.YamlRequired -> R.string.strategy_compat_yaml_required
        StrategyCompatibilityReason.RuleUnavailable -> R.string.strategy_compat_rule_unavailable
        StrategyCompatibilityReason.ProfileUnavailable -> R.string.strategy_compat_profile_unavailable
    }
