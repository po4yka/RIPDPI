package com.poyka.ripdpi.diagnostics.presentation

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.diagnostics.schema.ExportRecordEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.diagnostics.store.decodedSource
import com.poyka.ripdpi.data.network.NetworkFingerprintSummary
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.network.VpnDnsPolicyJson
import com.poyka.ripdpi.data.status.RawPathExecutionResult
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticRelayAttemptStage
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.domain.RememberedPolicyApplicationAudit
import com.poyka.ripdpi.diagnostics.domain.decodeProfileSpecWire
import com.poyka.ripdpi.diagnostics.domain.decodeStoredEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toProfileProjection
import com.poyka.ripdpi.diagnostics.domain.toSessionProjection
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.RawPathSettlementContextKind
import com.poyka.ripdpi.diagnostics.model.deriveProbeRetryCount
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixRevisions
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchTrigger
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class DiagnosticsBoundaryMapper
    @Inject
    constructor(
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) {
        fun toDiagnosticProfile(entity: DiagnosticProfileEntity): DiagnosticProfile =
            DiagnosticProfile(
                id = entity.id,
                name = entity.name,
                source = entity.source,
                version = entity.version,
                request = decodeProfileProjection(json, entity.requestJson),
                updatedAt = entity.updatedAt,
            )

        fun toDiagnosticScanSession(entity: ScanSessionEntity): DiagnosticScanSession =
            decodeScanProjection(json, entity.reportJson).let { report ->
                DiagnosticScanSession(
                    id = entity.id,
                    profileId = entity.profileId,
                    approachProfileId = entity.approachProfileId,
                    approachProfileName = entity.approachProfileName,
                    strategyId = entity.strategyId,
                    strategyLabel = entity.strategyLabel,
                    strategySignature = decodeStrategySignature(json, entity.strategyJson),
                    pathMode = entity.pathMode,
                    serviceMode = entity.serviceMode,
                    status = entity.status,
                    summary = entity.displaySummary(report),
                    report = report,
                    startedAt = entity.startedAt,
                    finishedAt = entity.finishedAt,
                    launchOrigin = DiagnosticsScanLaunchOrigin.fromStorageValue(entity.launchOrigin),
                    launchTrigger =
                        DiagnosticsScanLaunchTrigger.fromStorage(
                            type = entity.triggerType,
                            classification = entity.triggerClassification,
                            occurredAt = entity.triggerOccurredAt,
                            previousFingerprintHash = entity.triggerPreviousFingerprintHash,
                            currentFingerprintHash = entity.triggerCurrentFingerprintHash,
                        ),
                    networkScopeKey = entity.networkScopeKey,
                    networkTransport = entity.networkTransport,
                    matrixRevisions =
                        entity.matrixTargetSetRevision?.let { targetSet ->
                            val probe = entity.matrixProbeRevision ?: return@let null
                            val config = entity.matrixConfigRevision ?: return@let null
                            SelectiveMatrixRevisions(targetSet, probe, config)
                        },
                )
            }

        fun toProbeResult(entity: ProbeResultEntity): ProbeResult {
            val details = decodeProbeDetails(json, entity.detailJson)
            return ProbeResult(
                probeType = entity.probeType,
                target = entity.target,
                outcome = entity.outcome,
                details = details,
                probeRetryCount = deriveProbeRetryCount(details),
            )
        }

        fun toDiagnosticNetworkSnapshot(entity: NetworkSnapshotEntity): DiagnosticNetworkSnapshot =
            DiagnosticNetworkSnapshot(
                id = entity.id,
                sessionId = entity.sessionId,
                connectionSessionId = entity.connectionSessionId,
                snapshotKind = entity.snapshotKind,
                snapshot = decodeNetworkSnapshot(json, entity.payloadJson),
                capturedAt = entity.capturedAt,
            )

        fun toDiagnosticContextSnapshot(entity: DiagnosticContextEntity): DiagnosticContextSnapshot {
            val isRawPathSettlement = entity.contextKind == RawPathSettlementContextKind
            return DiagnosticContextSnapshot(
                id = entity.id,
                sessionId = entity.sessionId,
                connectionSessionId = entity.connectionSessionId,
                contextKind = entity.contextKind,
                context = entity.payloadJson.takeUnless { isRawPathSettlement }?.let { decodeContext(json, it) },
                rawPathExecutionResult =
                    entity.payloadJson
                        .takeIf { isRawPathSettlement }
                        ?.let { decodeRawPathExecutionResult(json, it) },
                capturedAt = entity.capturedAt,
            )
        }

        fun toDiagnosticTelemetrySample(entity: TelemetrySampleEntity): DiagnosticTelemetrySample =
            DiagnosticTelemetrySample(
                id = entity.id,
                sessionId = entity.sessionId,
                connectionSessionId = entity.connectionSessionId,
                activeMode = entity.activeMode,
                connectionState = entity.connectionState,
                networkType = entity.networkType,
                publicIp = entity.publicIp,
                failureClass = entity.failureClass,
                telemetryNetworkFingerprintHash = entity.telemetryNetworkFingerprintHash,
                winningTcpStrategyFamily = entity.winningTcpStrategyFamily,
                winningQuicStrategyFamily = entity.winningQuicStrategyFamily,
                proxyRttBand = entity.proxyRttBand,
                resolverRttBand = entity.resolverRttBand,
                proxyRouteRetryCount = entity.proxyRouteRetryCount,
                tunnelRecoveryRetryCount = entity.tunnelRecoveryRetryCount,
                resolverId = entity.resolverId,
                resolverProtocol = entity.resolverProtocol,
                resolverEndpoint = entity.resolverEndpoint,
                resolverLatencyMs = entity.resolverLatencyMs,
                dnsFailuresTotal = entity.dnsFailuresTotal,
                resolverFallbackActive = entity.resolverFallbackActive,
                resolverFallbackReason = entity.resolverFallbackReason,
                networkHandoverClass = entity.networkHandoverClass,
                networkHandoverState = entity.networkHandoverState,
                proxyTelemetryState = entity.proxyTelemetryState,
                proxyTelemetryMessage = entity.proxyTelemetryMessage,
                relayTelemetryState = entity.relayTelemetryState,
                relayTelemetryMessage = entity.relayTelemetryMessage,
                warpTelemetryState = entity.warpTelemetryState,
                warpTelemetryMessage = entity.warpTelemetryMessage,
                tunnelTelemetryState = entity.tunnelTelemetryState,
                tunnelTelemetryMessage = entity.tunnelTelemetryMessage,
                lastFailureClass = entity.lastFailureClass,
                lastFallbackAction = entity.lastFallbackAction,
                txPackets = entity.txPackets,
                txBytes = entity.txBytes,
                rxPackets = entity.rxPackets,
                rxBytes = entity.rxBytes,
                nativeHeapBytes = entity.nativeHeapBytes,
                processRssBytes = entity.processRssBytes,
                relayProtocolKind = entity.relayProtocolKind,
                createdAt = entity.createdAt,
            )

        fun toDiagnosticEvent(entity: NativeSessionEventEntity): DiagnosticEvent =
            DiagnosticEvent(
                id = entity.id,
                sessionId = entity.sessionId,
                connectionSessionId = entity.connectionSessionId,
                source = entity.source,
                level = entity.level,
                message = entity.message,
                createdAt = entity.createdAt,
                runtimeId = entity.runtimeId,
                mode = entity.mode,
                policySignature = entity.policySignature,
                fingerprintHash = entity.fingerprintHash,
                subsystem = entity.subsystem,
                relayAttemptStage = entity.relayAttemptStage(),
                relayProfileToken = entity.relayProfileToken,
            )

        fun toDiagnosticExportRecord(entity: ExportRecordEntity): DiagnosticExportRecord =
            DiagnosticExportRecord(
                id = entity.id,
                sessionId = entity.sessionId,
                uri = entity.uri,
                fileName = entity.fileName,
                createdAt = entity.createdAt,
            )

        fun toDiagnosticConnectionSession(entity: BypassUsageSessionEntity): DiagnosticConnectionSession =
            DiagnosticConnectionSession(
                id = entity.id,
                startedAt = entity.startedAt,
                finishedAt = entity.finishedAt,
                updatedAt = entity.updatedAt,
                serviceMode = entity.serviceMode,
                connectionState = entity.connectionState,
                health = entity.health,
                approachProfileId = entity.approachProfileId,
                approachProfileName = entity.approachProfileName,
                strategyId = entity.strategyId,
                strategyLabel = entity.strategyLabel,
                strategySignature = decodeStrategySignature(json, entity.strategyJson),
                networkType = entity.networkType,
                publicIp = entity.publicIp,
                failureClass = entity.failureClass,
                telemetryNetworkFingerprintHash = entity.telemetryNetworkFingerprintHash,
                winningTcpStrategyFamily = entity.winningTcpStrategyFamily,
                winningQuicStrategyFamily = entity.winningQuicStrategyFamily,
                proxyRttBand = entity.proxyRttBand,
                resolverRttBand = entity.resolverRttBand,
                proxyRouteRetryCount = entity.proxyRouteRetryCount,
                tunnelRecoveryRetryCount = entity.tunnelRecoveryRetryCount,
                txBytes = entity.txBytes,
                rxBytes = entity.rxBytes,
                totalErrors = entity.totalErrors,
                routeChanges = entity.routeChanges,
                restartCount = entity.restartCount,
                endedReason = entity.endedReason,
                failureMessage = entity.failureMessage,
                rememberedPolicyAudit =
                    entity.toRememberedPolicyApplicationAuditOrNull(),
            )

        fun toDiagnosticsRememberedPolicy(entity: RememberedNetworkPolicyEntity): DiagnosticsRememberedPolicy =
            DiagnosticsRememberedPolicy(
                id = entity.id,
                fingerprintHash = entity.fingerprintHash,
                mode = entity.mode,
                summary = decodeNetworkFingerprintSummary(json, entity.summaryJson),
                proxyConfigJson = entity.proxyConfigJson,
                vpnDnsPolicy = decodeVpnDnsPolicy(json, entity.vpnDnsPolicyJson),
                strategySignature = decodeStrategySignature(json, entity.strategySignatureJson),
                winningTcpStrategyFamily = entity.winningTcpStrategyFamily,
                winningQuicStrategyFamily = entity.winningQuicStrategyFamily,
                source = entity.decodedSource(),
                status = entity.status,
                successCount = entity.successCount,
                failureCount = entity.failureCount,
                consecutiveFailureCount = entity.consecutiveFailureCount,
                firstObservedAt = entity.firstObservedAt,
                lastValidatedAt = entity.lastValidatedAt,
                lastAppliedAt = entity.lastAppliedAt,
                suppressedUntil = entity.suppressedUntil,
                updatedAt = entity.updatedAt,
            )

        fun toDiagnosticActiveConnectionPolicy(policy: ActiveConnectionPolicy): DiagnosticActiveConnectionPolicy =
            DiagnosticActiveConnectionPolicy(
                mode = policy.mode,
                policy = policy.policy,
                matchedPolicy = policy.matchedPolicy?.let(::toDiagnosticsRememberedPolicy),
                usedRememberedPolicy = policy.usedRememberedPolicy,
                rememberedPolicyAppliedByExactMatch = policy.rememberedPolicyAppliedByExactMatch,
                fingerprintHash = policy.fingerprintHash,
                policySignature = policy.policySignature,
                appliedAt = policy.appliedAt,
                restartReason = policy.restartReason,
                handoverClassification = policy.handoverClassification,
            )
    }

private fun BypassUsageSessionEntity.toRememberedPolicyApplicationAuditOrNull(): RememberedPolicyApplicationAudit? {
    val hasNoMatchData =
        rememberedPolicyMatchedFingerprintHash == null &&
            rememberedPolicySource == null &&
            rememberedPolicyAppliedByExactMatch == null
    val hasNoCountData =
        rememberedPolicyPreviousSuccessCount == null &&
            rememberedPolicyPreviousFailureCount == null &&
            rememberedPolicyPreviousConsecutiveFailureCount == null
    if (hasNoMatchData && hasNoCountData) return null
    return RememberedPolicyApplicationAudit(
        matchedFingerprintHash = rememberedPolicyMatchedFingerprintHash,
        source = RememberedNetworkPolicySource.fromStorageValue(rememberedPolicySource),
        appliedByExactMatch = rememberedPolicyAppliedByExactMatch == true,
        previousSuccessCount = rememberedPolicyPreviousSuccessCount ?: 0,
        previousFailureCount = rememberedPolicyPreviousFailureCount ?: 0,
        previousConsecutiveFailureCount = rememberedPolicyPreviousConsecutiveFailureCount ?: 0,
    )
}

private fun decodeScanProjection(
    json: Json,
    payload: String?,
): DiagnosticsSessionProjection? =
    payload
        ?.takeIf { it.isNotBlank() }
        ?.let { decodeStoredOrNull("scan report") { json.decodeStoredEngineScanReportWire(it).toSessionProjection() } }

private fun decodeProfileProjection(
    json: Json,
    payload: String?,
): com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection? =
    payload
        ?.takeIf { it.isNotBlank() }
        ?.let { decodeStoredOrNull("profile request") { json.decodeProfileSpecWire(it).toProfileProjection() } }

private inline fun <T> decodeStoredOrNull(
    label: String,
    decode: () -> T,
): T? =
    runCatching(decode)
        .onFailure { e -> Logger.w(e, tag = LogTags.DIAGNOSTICS) { "Failed to decode stored diagnostics $label" } }
        .getOrNull()

private fun decodeStrategySignature(
    json: Json,
    payload: String?,
): BypassStrategySignature? = decodeOrNull(json, BypassStrategySignature.serializer(), payload)

private fun decodeContext(
    json: Json,
    payload: String?,
): DiagnosticContextModel? = decodeOrNull(json, DiagnosticContextModel.serializer(), payload)

private fun decodeRawPathExecutionResult(
    json: Json,
    payload: String?,
): RawPathExecutionResult? = decodeOrNull(json, RawPathExecutionResult.serializer(), payload)

private fun decodeNetworkSnapshot(
    json: Json,
    payload: String?,
): NetworkSnapshotModel? = decodeOrNull(json, NetworkSnapshotModel.serializer(), payload)

private fun NativeSessionEventEntity.relayAttemptStage(): DiagnosticRelayAttemptStage? =
    if (subsystem == "relay" && stage != null && outcome != null) {
        DiagnosticRelayAttemptStage(
            attemptId = attemptId,
            attemptSequence = attemptSequence,
            stage = stage,
            outcome = outcome,
            durationMs = durationMs,
            failureStage = failureStage,
            failureClass = failureClass,
            ioErrorKind = ioErrorKind,
            osErrorCode = osErrorCode,
            peerClosePhase = peerClosePhase,
            carrierDisposition = carrierDisposition,
        )
    } else {
        null
    }

private fun decodeNetworkFingerprintSummary(
    json: Json,
    payload: String?,
): NetworkFingerprintSummary? = decodeOrNull(json, NetworkFingerprintSummary.serializer(), payload)

private fun decodeVpnDnsPolicy(
    json: Json,
    payload: String?,
): VpnDnsPolicyJson? = decodeOrNull(json, VpnDnsPolicyJson.serializer(), payload)

private fun decodeProbeDetails(
    json: Json,
    payload: String,
): List<ProbeDetail> =
    runCatching {
        json.decodeFromString(ListSerializer(ProbeDetail.serializer()), payload)
    }.onFailure {
        Logger.w(
            it,
            tag = LogTags.DIAGNOSTICS,
        ) { "Failed to decode probe details" }
    }.getOrElse { emptyList() }

private fun <T> decodeOrNull(
    json: Json,
    serializer: KSerializer<T>,
    payload: String?,
): T? =
    payload?.takeIf { it.isNotBlank() }?.let {
        runCatching { json.decodeFromString(serializer, it) }
            .onFailure { e ->
                Logger.w(e, tag = LogTags.DIAGNOSTICS) { "Failed to decode ${serializer.descriptor.serialName}" }
            }.getOrNull()
    }
