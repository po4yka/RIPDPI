package com.poyka.ripdpi.ui.feature.home

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind

internal fun ServiceStartRejectionReason.validationRecoveryKind(): OnboardingValidationRecoveryKind =
    when (this) {
        ServiceStartRejectionReason.NotificationsPermissionMissing -> {
            OnboardingValidationRecoveryKind.REQUEST_NOTIFICATIONS
        }

        ServiceStartRejectionReason.VpnConsentMissing -> {
            OnboardingValidationRecoveryKind.REQUEST_VPN_PERMISSION
        }

        ServiceStartRejectionReason.PausePending, ServiceStartRejectionReason.Superseded -> {
            OnboardingValidationRecoveryKind.RETRY
        }

        ServiceStartRejectionReason.DnsSettingsUpdatePending -> {
            OnboardingValidationRecoveryKind.RETRY
        }

        is ServiceStartRejectionReason.ForegroundServiceBlocked -> {
            OnboardingValidationRecoveryKind.RETRY
        }
    }

internal fun ServiceStartRejectionReason.suggestedModeFor(mode: Mode): Mode? =
    when {
        this == ServiceStartRejectionReason.VpnConsentMissing && mode == Mode.VPN -> Mode.Proxy
        else -> null
    }

internal fun ServiceStartRejectionReason.displayMessage(stringResolver: StringResolver): String =
    when (this) {
        ServiceStartRejectionReason.NotificationsPermissionMissing -> {
            stringResolver.getString(R.string.permissions_notifications_denied)
        }

        ServiceStartRejectionReason.VpnConsentMissing -> {
            stringResolver.getString(R.string.permissions_vpn_error_body)
        }

        ServiceStartRejectionReason.PausePending, ServiceStartRejectionReason.Superseded -> {
            stringResolver.getString(R.string.pause_deferred)
        }

        ServiceStartRejectionReason.DnsSettingsUpdatePending -> {
            stringResolver.getString(R.string.dns_save_in_progress)
        }

        is ServiceStartRejectionReason.ForegroundServiceBlocked -> {
            message?.takeIf { it.isNotBlank() }
                ?: stringResolver.getString(R.string.onboarding_validation_failed_generic)
        }
    }
