package com.poyka.ripdpi.service.session

import com.poyka.ripdpi.data.TunnelStats
import kotlinx.coroutines.CoroutineScope

internal interface ServiceCoordinatorHost {
    val serviceScope: CoroutineScope

    fun updateNotification(
        tunnelStats: TunnelStats,
        interactive: Boolean,
    )

    fun requestStopSelf(stopSelfStartId: Int?)

    /** A failure stop: the service stops only if no session or pause remains once every queued command has run. */
    fun requestStopAfterQueuedCommands()
}

enum class DirectDnsUnderlayAction {
    Commit,
    Abort,
    FailClosed,
}

internal interface HandoverAwareSession {
    var pendingNetworkHandoverClass: String?
    var networkHandoverState: String?
    var lastSuccessfulHandoverFingerprintHash: String?
    var lastSuccessfulHandoverPhysicalSignature: String?
    var lastSuccessfulHandoverAt: Long
}
