package com.poyka.ripdpi.ui.feature.home

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.status.FailureReason

@StringRes
internal fun FailureReason.userMessageRes(): Int =
    when (this) {
        is FailureReason.NativeError, is FailureReason.Unexpected -> {
            R.string.failure_unexpected
        }

        FailureReason.TunnelEstablishmentFailed -> {
            R.string.failure_tunnel_not_established
        }

        is FailureReason.WarpProvisioningFailed -> {
            R.string.failure_warp_provisioning
        }

        is FailureReason.WarpEndpointUnavailable -> {
            R.string.failure_warp_endpoint
        }

        is FailureReason.WarpRuntimeFailed -> {
            R.string.failure_warp_stopped
        }

        is FailureReason.RelayFingerprintPolicyRejected -> {
            R.string.failure_fingerprint_rejected
        }

        is FailureReason.RelayConfigRejected -> {
            R.string.failure_server_settings_rejected
        }

        is FailureReason.InitialTransportSelectionFailed -> {
            R.string.failure_no_working_server
        }

        FailureReason.AmneziaWgUnreachable -> {
            R.string.failure_awg_unreachable
        }

        is FailureReason.PermissionLost -> {
            if (permission == LocalNetworkPermission) {
                R.string.permissions_local_network_needed
            } else {
                R.string.failure_vpn_permission_lost
            }
        }
    }
