package com.poyka.ripdpi.diagnostics.strategy.replay

import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.diagnostics.domain.decodeScanReport
import kotlinx.serialization.json.Json

fun interface ScanCandidateConfigSource {
    suspend fun proxyConfigJson(
        sessionId: String,
        candidateId: String,
    ): String?
}

class StoredScanCandidateConfigSource(
    private val scanRecordStore: DiagnosticsScanRecordStore,
    private val json: Json,
) : ScanCandidateConfigSource {
    override suspend fun proxyConfigJson(
        sessionId: String,
        candidateId: String,
    ): String? {
        val report =
            scanRecordStore
                .getScanSession(sessionId)
                ?.let { decodeScanReport(json, it.reportJson) }
                ?.strategyProbeReport ?: return null
        return (report.tcpCandidates + report.quicCandidates)
            .firstOrNull { it.id == candidateId }
            ?.proxyConfigJson
    }
}
