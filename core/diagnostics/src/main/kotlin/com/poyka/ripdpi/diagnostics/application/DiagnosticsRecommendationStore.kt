package com.poyka.ripdpi.diagnostics.application

import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.network.isMeasuredOn
import com.poyka.ripdpi.diagnostics.DiagnosticsSessionQueries
import com.poyka.ripdpi.diagnostics.ResolverRecommendation
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class DiagnosticsRecommendationStore
    @Inject
    constructor(
        private val scanRecordStore: DiagnosticsScanRecordStore,
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) {
        suspend fun loadResolverRecommendation(
            sessionId: String,
            networkScopeKey: String,
        ): ResolverRecommendation? =
            scanRecordStore
                .getScanSession(sessionId)
                ?.takeIf { isMeasuredOn(it.networkScopeKey, networkScopeKey) }
                ?.reportJson
                ?.let { DiagnosticsSessionQueries.decodeScanReport(json, it) }
                ?.resolverRecommendation
    }
