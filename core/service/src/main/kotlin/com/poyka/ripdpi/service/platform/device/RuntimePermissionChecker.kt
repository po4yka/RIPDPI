package com.poyka.ripdpi.service.platform.device

data class RuntimePermissionState(
    val notificationsGranted: Boolean,
    val vpnConsentGranted: Boolean,
    val localNetworkGranted: Boolean,
)

interface RuntimePermissionChecker {
    fun check(): RuntimePermissionState
}
