package com.poyka.ripdpi.diagnostics.queries

import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicyStore
import com.poyka.ripdpi.data.diagnostics.store.BypassUsageHistoryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactReadStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsBlockedPathStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkEdgePreferenceRecordStore
import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.runtime.ApplicationIoScope
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.DiagnosticsActiveConnectionPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsHistorySource
import com.poyka.ripdpi.diagnostics.DiagnosticsRememberedPolicySource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionDetail
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsBoundaryMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultDiagnosticsHistorySource
    @Inject
    constructor(
        private val bypassUsageHistoryStore: BypassUsageHistoryStore,
        private val scanRecordStore: DiagnosticsScanRecordStore,
        private val artifactReadStore: DiagnosticsArtifactReadStore,
        private val mapper: DiagnosticsBoundaryMapper,
    ) : DiagnosticsHistorySource {
        override fun observeConnectionSessions(
            limit: Int,
            beforeTime: Long?,
            beforeId: String?,
        ): Flow<List<DiagnosticConnectionSession>> =
            bypassUsageHistoryStore.observeBypassUsageSessions(limit, beforeTime, beforeId).map { sessions ->
                sessions.map(mapper::toDiagnosticConnectionSession)
            }

        override fun observeDiagnosticsSessions(
            limit: Int,
            beforeTime: Long?,
            beforeId: String?,
        ): Flow<List<DiagnosticScanSession>> =
            scanRecordStore
                .observeRecentScanSessions(limit, beforeTime, beforeId)
                .map { sessions -> sessions.map(mapper::toDiagnosticScanSession) }
                .flowOn(Dispatchers.Default)

        override fun observeLatestStrategyTest(): Flow<DiagnosticScanSession?> =
            scanRecordStore
                .observeLatestStrategyProbeSession()
                .map { session -> session?.let(mapper::toDiagnosticScanSession) }
                .flowOn(Dispatchers.Default)

        override fun observeNativeEvents(
            limit: Int,
            beforeTime: Long?,
            beforeId: String?,
        ): Flow<List<DiagnosticEvent>> =
            artifactReadStore.observeNativeEvents(limit, beforeTime, beforeId).map { events ->
                events.map(mapper::toDiagnosticEvent)
            }

        override suspend fun loadConnectionDetail(sessionId: String): DiagnosticConnectionDetail? =
            withContext(Dispatchers.IO) {
                val session = bypassUsageHistoryStore.getBypassUsageSession(sessionId) ?: return@withContext null
                DiagnosticConnectionDetail(
                    session = mapper.toDiagnosticConnectionSession(session),
                    snapshots =
                        artifactReadStore
                            .observeConnectionSnapshots(sessionId, limit = 40)
                            .first()
                            .map(mapper::toDiagnosticNetworkSnapshot),
                    contexts =
                        artifactReadStore
                            .observeConnectionContexts(sessionId, limit = 20)
                            .first()
                            .map(mapper::toDiagnosticContextSnapshot),
                    telemetry =
                        artifactReadStore
                            .observeConnectionTelemetry(sessionId, limit = 60)
                            .first()
                            .map(mapper::toDiagnosticTelemetrySample),
                    events =
                        artifactReadStore
                            .observeConnectionNativeEvents(sessionId, limit = 80)
                            .first()
                            .map(mapper::toDiagnosticEvent),
                )
            }
    }

@Singleton
class DefaultDiagnosticsRememberedPolicySource
    @Inject
    constructor(
        private val rememberedNetworkPolicyStore: RememberedNetworkPolicyStore,
        private val networkDnsPathPreferenceStore: NetworkDnsPathPreferenceStore,
        private val networkDnsBlockedPathStore: NetworkDnsBlockedPathStore,
        private val networkEdgePreferenceRecordStore: NetworkEdgePreferenceRecordStore,
        private val mapper: DiagnosticsBoundaryMapper,
    ) : DiagnosticsRememberedPolicySource {
        override fun observePolicies(limit: Int): Flow<List<DiagnosticsRememberedPolicy>> =
            rememberedNetworkPolicyStore.observePolicies(limit).map { policies ->
                policies.map(mapper::toDiagnosticsRememberedPolicy)
            }

        override suspend fun deletePolicy(policy: DiagnosticsRememberedPolicy) =
            withContext(Dispatchers.IO) {
                val remainingForFingerprint =
                    rememberedNetworkPolicyStore.deletePolicy(
                        id = policy.id,
                        fingerprintHash = policy.fingerprintHash,
                    )
                if (remainingForFingerprint == 0) {
                    networkDnsPathPreferenceStore.deleteForFingerprint(policy.fingerprintHash)
                    networkDnsBlockedPathStore.clearForFingerprint(policy.fingerprintHash)
                    networkEdgePreferenceRecordStore.deleteNetworkEdgePreferencesForFingerprint(
                        policy.fingerprintHash,
                    )
                }
            }

        override suspend fun clearAll() {
            rememberedNetworkPolicyStore.clearAll()
            networkDnsPathPreferenceStore.clearAll()
            networkDnsBlockedPathStore.clearAll()
            networkEdgePreferenceRecordStore.clearNetworkEdgePreferences()
        }
    }

@Singleton
class DefaultDiagnosticsActiveConnectionPolicySource
    @Inject
    constructor(
        private val activeConnectionPolicyStore: ActiveConnectionPolicyStore,
        private val mapper: DiagnosticsBoundaryMapper,
        @ApplicationIoScope
        scope: CoroutineScope,
    ) : DiagnosticsActiveConnectionPolicySource {
        override val activePolicies: StateFlow<Map<Mode, DiagnosticActiveConnectionPolicy>> =
            activeConnectionPolicyStore.activePolicies
                .map { policies ->
                    policies.mapValues { (_, policy) -> mapper.toDiagnosticActiveConnectionPolicy(policy) }
                }.stateIn(
                    scope = scope,
                    started = SharingStarted.Eagerly,
                    initialValue = emptyMap(),
                )
    }
