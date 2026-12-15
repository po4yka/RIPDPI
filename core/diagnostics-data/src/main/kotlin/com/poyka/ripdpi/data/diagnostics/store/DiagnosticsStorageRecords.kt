package com.poyka.ripdpi.data.diagnostics.store

import androidx.room.withTransaction
import com.poyka.ripdpi.data.diagnostics.DiagnosticsDatabase
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

class DiagnosticsStorageRecords
    @Inject
    constructor(
        private val db: DiagnosticsDatabase,
    ) {
        private val dao = db.diagnosticsDao()

        suspend fun historyBytes(): Long = dao.historyPayloadBytes()

        suspend fun networkBytes(): Long = dao.networkPayloadBytes()

        suspend fun clear(networks: Boolean) =
            rememberedNetworkPolicyWriteLock.withLock {
                db.withTransaction {
                    check(!dao.hasRunningScan() && dao.countPendingTerminalOutboxes() == 0)
                    check(
                        dao
                            .getDiagnosticsDurableStateByPrefix(RawPathSettlementDurableStatePrefix, limit = 1)
                            .isEmpty(),
                    )
                    if (networks) {
                        dao.clearRememberedNetworkPolicies()
                        dao.clearNetworkDnsPathPreferences()
                        dao.clearBlockedPaths()
                        dao.clearNetworkEdgePreferences()
                    } else {
                        dao.deleteAllProbeResults()
                        dao.deleteAllScanSessions()
                        dao.deleteAllSnapshots()
                        dao.deleteAllContextSnapshots()
                        dao.deleteAllTelemetrySamples()
                        dao.deleteAllNativeEvents()
                        dao.deleteAllBypassUsageSessions()
                        dao.deleteAllHomeDiagnosticsRuns()
                    }
                }
            }
    }
