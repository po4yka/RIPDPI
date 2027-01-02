package com.poyka.ripdpi.ui.screens.settings.backup

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.backup.BackupImportPreview
import com.poyka.ripdpi.data.store.backup.BackupSecurityEffects
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone

@Composable
internal fun BackupPreviewWarnings(preview: BackupImportPreview) {
    val summary = preview.preview
    BackupSecurityBanner(
        effects = if (preview.selection.settings) summary.securityEffects else BackupSecurityEffects(),
        bypassRuleCount =
            (if (preview.selection.routes) summary.bypassRuleCount else 0) +
                (if (preview.selection.profilesAndGroups) summary.groupBypassRuleCount else 0),
    )
    if (summary.hasUndecodableProfiles) {
        WarningBanner(
            title = stringResource(R.string.backup_import_shareable_title),
            message =
                pluralStringResource(
                    R.plurals.backup_import_shareable_body,
                    summary.undecodableProfiles.size,
                    summary.undecodableProfiles.size,
                ),
            tone = WarningBannerTone.Restricted,
        )
    }
    if (summary.containsCredentials && !preview.encrypted) {
        WarningBanner(
            title = stringResource(R.string.backup_variant_full_warning_title),
            message = stringResource(R.string.backup_import_legacy_full_warning),
            tone = WarningBannerTone.Restricted,
        )
    }
}

@Composable
private fun BackupSecurityBanner(
    effects: BackupSecurityEffects,
    bypassRuleCount: Int,
) {
    val lines =
        buildList {
            effects.dnsServer?.let { add(stringResource(R.string.backup_import_security_dns, it)) }
            if (effects.trustsPrivateCertificates) add(stringResource(R.string.dns_tls_roots_label))
            if (effects.skipsCertificateCheck) add(stringResource(R.string.ws_tunnel_allow_insecure_sni_label))
            if (effects.allowsStrategyRollback) {
                add(stringResource(R.string.settings_strategy_pack_allow_rollback_override_title))
            }
            if (effects.letsTrafficBypassVpn) add(stringResource(R.string.backup_import_security_bypass))
            if (bypassRuleCount > 0) {
                add(stringResource(R.string.backup_import_security_bypass_rules, bypassRuleCount))
            }
        }
    if (lines.isNotEmpty()) {
        WarningBanner(
            title = stringResource(R.string.backup_import_security_title),
            message = lines.joinToString("\n"),
        )
    }
}
