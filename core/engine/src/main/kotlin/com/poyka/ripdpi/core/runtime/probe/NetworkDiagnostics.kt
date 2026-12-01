package com.poyka.ripdpi.core.runtime.probe

import com.poyka.ripdpi.core.NetworkDiagnosticsBindings
import com.poyka.ripdpi.core.NetworkDiagnosticsBridge
import com.poyka.ripdpi.core.runtime.lifetime.HandleReservation
import com.poyka.ripdpi.data.status.NativeError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

class NetworkDiagnostics
    @Inject
    constructor(
        private val nativeBindings: NetworkDiagnosticsBindings,
    ) : NetworkDiagnosticsBridge {
        private val reservations = HandleReservation()
        private var handle = 0L

        private fun ensureHandleExclusive(): Long {
            if (handle == 0L) {
                val createdHandle = nativeBindings.create()
                if (createdHandle == 0L) {
                    throw NativeError.SessionCreationFailed("diagnostics")
                }
                handle = createdHandle
            }
            return handle
        }

        private suspend fun ensureHandle() {
            reservations.withExclusive {
                ensureHandleExclusive()
            }
        }

        private suspend fun <T> withLazyHandle(block: suspend (Long) -> T): T {
            while (true) {
                val reservedCall =
                    reservations.withReservationOrNull({ handle }) { currentHandle ->
                        ReservedCall(block(currentHandle))
                    }
                if (reservedCall != null) {
                    return reservedCall.value
                }
                ensureHandle()
            }
        }

        override suspend fun startScan(
            requestJson: String,
            sessionId: String,
        ) {
            withLazyHandle { h ->
                withContext(Dispatchers.IO) { nativeBindings.startScan(h, requestJson, sessionId) }
            }
        }

        override suspend fun cancelScan() {
            reservations.withReservationOrNull({ handle }) { currentHandle ->
                withContext(Dispatchers.IO) { nativeBindings.cancelScan(currentHandle) }
            }
        }

        override suspend fun pollProgressJson(): String? =
            withLazyHandle { h ->
                withContext(Dispatchers.IO) { nativeBindings.pollProgress(h) }
            }

        override suspend fun takeReportJson(): String? =
            withLazyHandle { h ->
                withContext(Dispatchers.IO) { nativeBindings.takeReport(h) }
            }

        override suspend fun pollPassiveEventsJson(): String? =
            withLazyHandle { h ->
                withContext(Dispatchers.IO) { nativeBindings.pollPassiveEvents(h) }
            }

        override suspend fun destroy() {
            reservations.withExclusiveNonCancellable {
                if (handle != 0L) {
                    val currentHandle = handle
                    try {
                        withContext(Dispatchers.IO) { nativeBindings.destroy(currentHandle) }
                    } finally {
                        handle = 0L
                    }
                }
            }
        }
    }

private data class ReservedCall<T>(
    val value: T,
)
