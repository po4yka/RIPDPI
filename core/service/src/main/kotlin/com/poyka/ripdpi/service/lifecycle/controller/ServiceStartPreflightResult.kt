package com.poyka.ripdpi.service.lifecycle.controller

sealed interface ServiceStartPreflightResult {
    data object Allowed : ServiceStartPreflightResult

    data class Rejected(
        val reason: ServiceStartRejectionReason,
    ) : ServiceStartPreflightResult
}
