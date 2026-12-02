package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.evidence.context.local.toSafeLocalNetworkContext
import com.poyka.ripdpi.diagnostics.evidence.context.sanitizeVpnRouteEvidenceForArchive
import com.poyka.ripdpi.diagnostics.evidence.redaction.ArchiveCanonicalEvidence
import com.poyka.ripdpi.diagnostics.evidence.redaction.DnsSemanticsObservationFields
import com.poyka.ripdpi.diagnostics.evidence.redaction.UndecodableArchivePayloadMarker
import com.poyka.ripdpi.diagnostics.evidence.redaction.redactDiagnosticsArchiveText
import com.poyka.ripdpi.diagnostics.evidence.redaction.redactPrivateDnsMode
import com.poyka.ripdpi.diagnostics.export.archive.projectStrategyEvidenceForArchive
import com.poyka.ripdpi.diagnostics.export.redaction.redactConnectivityAssessment
import com.poyka.ripdpi.diagnostics.export.runtime.ArchiveRawPathExecutionResultWire
import com.poyka.ripdpi.diagnostics.export.runtime.DiagnosticsArchivePostRuntimeRestoreSelection
import com.poyka.ripdpi.diagnostics.export.runtime.archiveFingerprintProjection
import com.poyka.ripdpi.diagnostics.export.runtime.isPostRuntimeRestoreContext
import com.poyka.ripdpi.diagnostics.export.runtime.toArchiveEvidence
import com.poyka.ripdpi.diagnostics.model.CellularNetworkDetails
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessment
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.HomeReproAction
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.RuntimeComponentSummary
import com.poyka.ripdpi.diagnostics.model.network.SystemPrivateDnsStatus
import com.poyka.ripdpi.diagnostics.model.network.canonicalDnsResponseSemantics
import com.poyka.ripdpi.diagnostics.model.observedPrivateDnsMode
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopLocalKey
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsMatrixLocalKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import javax.inject.Inject
import javax.inject.Named

class DiagnosticsArchiveRedactor
    @Inject
    constructor(
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) {
        fun redactSession(session: ScanSessionEntity?): ScanSessionEntity? =
            session?.copy(
                id = redactDiagnosticsArchiveText(session.id),
                profileId = redactDiagnosticsArchiveText(session.profileId),
                approachProfileId = session.approachProfileId?.let(::redactDiagnosticsArchiveText),
                approachProfileName = session.approachProfileName?.let { "redacted" },
                strategyId = session.strategyId?.let(::redactDiagnosticsArchiveText),
                strategyLabel = session.strategyLabel?.let { "redacted" },
                strategyJson = null,
                summary = redactDiagnosticsArchiveText(session.summary),
                reportJson = null,
                triggerClassification = session.triggerClassification?.let(::redactDiagnosticsArchiveText),
                triggerPreviousFingerprintHash = null,
                triggerCurrentFingerprintHash = null,
                networkScopeKey = null,
                matrixTargetSetRevision = null,
            )

        fun redact(model: NetworkSnapshotModel): NetworkSnapshotModel =
            model.copy(
                publicIp = model.publicIp?.let { "redacted" },
                publicAsn = model.publicAsn?.let { "redacted" },
                privateDnsMode = model.redactPrivateDnsMode(),
                systemPrivateDnsStatus =
                    model.systemPrivateDnsStatus.takeUnless { model.observedPrivateDnsMode == "unknown" }
                        ?: SystemPrivateDnsStatus.UNKNOWN.wireValue,
                dnsServers =
                    if (model.dnsServers.isNotEmpty()) {
                        listOf("redacted(${model.dnsServers.size})")
                    } else {
                        model.dnsServers
                    },
                localAddresses =
                    if (model.localAddresses.isNotEmpty()) {
                        listOf("redacted(${model.localAddresses.size})")
                    } else {
                        model.localAddresses
                    },
                wifiDetails =
                    model.wifiDetails?.let { wifi ->
                        wifi.copy(
                            ssid = if (wifi.ssid != "unknown") "redacted" else wifi.ssid,
                            bssid = if (wifi.bssid != "unknown") "redacted" else wifi.bssid,
                            gateway = wifi.gateway?.let { "redacted" },
                            dhcpServer = wifi.dhcpServer?.let { "redacted" },
                            ipAddress = wifi.ipAddress?.let { "redacted" },
                            subnetMask = wifi.subnetMask?.let { "redacted" },
                        )
                    },
                cellularDetails = model.cellularDetails?.redactForArchive(),
                pathValidation = model.pathValidation?.sanitizeVpnRouteEvidenceForArchive(),
            )

        fun redact(model: DiagnosticContextModel): DiagnosticContextModel =
            model.copy(
                localNetwork = model.localNetwork?.toSafeLocalNetworkContext(),
                device =
                    model.device.copy(
                        manufacturer = "redacted",
                        model = "redacted",
                        locale = "redacted",
                        timezone = "redacted",
                    ),
                service =
                    model.service.copy(
                        proxyEndpoint =
                            if (model.service.proxyEndpoint != "unknown") {
                                "redacted"
                            } else {
                                model.service.proxyEndpoint
                            },
                        selectedProfileName = "redacted",
                        chainSummary = redactDiagnosticsArchiveText(model.service.chainSummary),
                        routeGroup = redactDiagnosticsArchiveText(model.service.routeGroup),
                        lastNativeErrorHeadline =
                            redactDiagnosticsArchiveText(model.service.lastNativeErrorHeadline),
                        lastAutolearnHost = archiveTargetProjection(model.service.lastAutolearnHost) ?: "unknown",
                        lastAutolearnGroup = redactDiagnosticsArchiveText(model.service.lastAutolearnGroup),
                        lastAutolearnAction = redactDiagnosticsArchiveText(model.service.lastAutolearnAction),
                        proxy =
                            model.service.proxy
                                ?.copy(
                                    listenerAddress =
                                        model.service.proxy.listenerAddress
                                            ?.let { "redacted" },
                                    upstreamAddress =
                                        model.service.proxy.upstreamAddress
                                            ?.let { "redacted" },
                                )?.redactForArchive(),
                        tunnel =
                            model.service.tunnel
                                ?.copy(
                                    listenerAddress =
                                        model.service.tunnel.listenerAddress
                                            ?.let { "redacted" },
                                    upstreamAddress =
                                        model.service.tunnel.upstreamAddress
                                            ?.let { "redacted" },
                                )?.redactForArchive(),
                        relay =
                            model.service.relay
                                ?.copy(
                                    listenerAddress =
                                        model.service.relay.listenerAddress
                                            ?.let { "redacted" },
                                    upstreamAddress =
                                        model.service.relay.upstreamAddress
                                            ?.let { "redacted" },
                                )?.redactForArchive(),
                        warp =
                            model.service.warp
                                ?.copy(
                                    listenerAddress =
                                        model.service.warp.listenerAddress
                                            ?.let { "redacted" },
                                    upstreamAddress =
                                        model.service.warp.upstreamAddress
                                            ?.let { "redacted" },
                                )?.redactForArchive(),
                    ),
            )

        fun redact(entity: NetworkSnapshotEntity): NetworkSnapshotEntity {
            val model =
                decodeNetworkSnapshot(entity)
                    ?: return entity.copy(payloadJson = UndecodableArchivePayloadMarker)
            return entity.copy(
                payloadJson = json.encodeToString(NetworkSnapshotModel.serializer(), redact(model)),
            )
        }

        fun redact(entity: DiagnosticContextEntity): DiagnosticContextEntity {
            val model =
                decodeDiagnosticContext(entity)
                    ?: return entity.copy(payloadJson = UndecodableArchivePayloadMarker)
            return entity.copy(
                payloadJson = json.encodeToString(DiagnosticContextModel.serializer(), redact(model)),
            )
        }

        fun redact(entity: NativeSessionEventEntity): NativeSessionEventEntity =
            entity.copy(
                id = if (entity.subsystem == "relay_health_decision") "redacted" else entity.id,
                message = redactDiagnosticsArchiveText(entity.message),
                runtimeId = entity.runtimeId?.let(::redactDiagnosticsArchiveText),
                policySignature = archiveStableCorrelatorProjection(entity.policySignature),
                fingerprintHash = archiveFingerprintProjection(entity.fingerprintHash),
                healthAttemptId = archiveStableCorrelatorProjection(entity.healthAttemptId),
                relayProfileToken = archiveStableCorrelatorProjection(entity.relayProfileToken),
            )

        fun redact(entity: ProbeResultEntity): ProbeResultEntity =
            entity.copy(
                target = archiveTargetProjection(entity.target) ?: "redacted",
                detailJson = redactStructuredText(entity.detailJson),
            )

        fun redact(report: EngineScanReportWire?): EngineScanReportWire? =
            report?.let { value ->
                val projected =
                    projectStructuredArchiveJson(json.encodeToJsonElement(EngineScanReportWire.serializer(), value))
                json
                    .decodeFromJsonElement(EngineScanReportWire.serializer(), projected)
                    .projectStrategyEvidenceForArchive()
            }

        fun redact(assessment: ConnectivityAssessment?): ConnectivityAssessment? =
            redactConnectivityAssessment(assessment)

        fun redact(action: HomeReproAction?): HomeReproAction? =
            action?.copy(
                label = redactDiagnosticsArchiveText(action.label),
                summary = redactDiagnosticsArchiveText(action.summary),
            )

        private fun redactStructuredText(value: String): String =
            runCatching {
                json.encodeToString(
                    JsonElement.serializer(),
                    projectStructuredArchiveJson(json.parseToJsonElement(value)),
                )
            }.getOrElse { redactDiagnosticsArchiveText(value) }

        fun decodeNetworkSnapshot(entity: NetworkSnapshotEntity?): NetworkSnapshotModel? =
            entity?.payloadJson?.let { payloadJson ->
                runCatching {
                    json.decodeFromString(NetworkSnapshotModel.serializer(), payloadJson)
                }.getOrNull()
            }

        fun decodeDiagnosticContext(entity: DiagnosticContextEntity?): DiagnosticContextModel? =
            entity?.payloadJson?.let { payloadJson ->
                runCatching {
                    json.decodeFromString(DiagnosticContextModel.serializer(), payloadJson)
                }.getOrNull()
            }

        internal fun selectPostRuntimeRestoreEvidence(
            contexts: List<DiagnosticContextEntity>,
        ): DiagnosticsArchivePostRuntimeRestoreSelection {
            val receipt =
                contexts
                    .asSequence()
                    .filter(DiagnosticContextEntity::isPostRuntimeRestoreContext)
                    .sortedWith(
                        compareByDescending(DiagnosticContextEntity::capturedAt)
                            .thenBy(DiagnosticContextEntity::id),
                    ).firstOrNull()
                    ?: return DiagnosticsArchivePostRuntimeRestoreSelection()
            val evidence =
                runCatching {
                    json.decodeFromString(ArchiveRawPathExecutionResultWire.serializer(), receipt.payloadJson)
                }.getOrNull()
                    ?.toArchiveEvidence()
            return DiagnosticsArchivePostRuntimeRestoreSelection(
                evidence = evidence,
                malformedCount = if (evidence == null) 1 else 0,
            )
        }
    }

private fun RuntimeComponentSummary.redactForArchive(): RuntimeComponentSummary =
    copy(
        lastError = redactDiagnosticsArchiveText(lastError),
        lastFailureClass = redactDiagnosticsArchiveText(lastFailureClass),
    )

internal fun archiveTargetProjection(value: String?): String? = value?.let { "redacted" }

internal fun archiveTargetListProjection(values: List<String>): List<String> =
    if (values.isEmpty()) emptyList() else listOf("redacted(${values.size})")

internal fun archiveStableCorrelatorProjection(value: String?): String? = value?.let { "redacted" }

internal fun TelemetrySampleEntity.redactForArchive(): TelemetrySampleEntity =
    copy(
        publicIp = archiveTargetProjection(publicIp),
        telemetryNetworkFingerprintHash = archiveFingerprintProjection(telemetryNetworkFingerprintHash),
        proxyTelemetryMessage = proxyTelemetryMessage?.let(::redactDiagnosticsArchiveText),
        relayTelemetryMessage = relayTelemetryMessage?.let(::redactDiagnosticsArchiveText),
        warpTelemetryMessage = warpTelemetryMessage?.let(::redactDiagnosticsArchiveText),
        tunnelTelemetryMessage = tunnelTelemetryMessage?.let(::redactDiagnosticsArchiveText),
        lastFailureClass = lastFailureClass?.let(::redactDiagnosticsArchiveText),
        lastFallbackAction = lastFallbackAction?.let(::redactDiagnosticsArchiveText),
        resolverEndpoint = archiveTargetProjection(resolverEndpoint),
        resolverFallbackReason = resolverFallbackReason?.let(::redactDiagnosticsArchiveText),
        networkHandoverClass = networkHandoverClass?.let(::redactDiagnosticsArchiveText),
        networkHandoverState = networkHandoverState?.let(::redactDiagnosticsArchiveText),
    )

private fun projectStructuredArchiveJson(
    element: JsonElement,
    fieldName: String? = null,
): JsonElement =
    when {
        element is JsonNull -> {
            element
        }

        fieldName in DnsSemanticsObservationFields -> {
            canonicalDnsResponseSemantics(element.toString())?.let(Json::parseToJsonElement) ?: JsonNull
        }

        fieldName?.isArchiveRawWireField == true -> {
            JsonPrimitive("redacted")
        }

        element.isNumericByteArray -> {
            JsonPrimitive("redacted")
        }

        fieldName.isArchiveSensitiveScalarField() && element is JsonPrimitive -> {
            JsonPrimitive("redacted")
        }

        fieldName.isArchiveSensitiveListField() && element is JsonArray -> {
            if (element.isEmpty()) {
                JsonArray(
                    emptyList(),
                )
            } else {
                JsonArray(listOf(JsonPrimitive("redacted(${element.size})")))
            }
        }

        fieldName in ArchiveStableCorrelatorFields -> {
            if (element is JsonPrimitive) JsonPrimitive("redacted") else JsonNull
        }

        element is JsonObject -> {
            projectArchiveObject(element)
        }

        element is JsonArray -> {
            JsonArray(
                element
                    .filterNot { (it as? JsonObject)?.get("key") in ArchiveLocalDetailKeys }
                    .map { projectStructuredArchiveJson(it, fieldName) },
            )
        }

        element is JsonPrimitive && element.isString -> {
            JsonPrimitive(redactDiagnosticsArchiveText(element.content))
        }

        else -> {
            element
        }
    }

private fun projectArchiveObject(element: JsonObject): JsonObject {
    val declaredField = (element["key"] as? JsonPrimitive)?.content
    val canonicalize = declaredField?.let(ArchiveCanonicalEvidence::get)
    return JsonObject(
        element.mapValues { (key, value) ->
            when {
                key == "value" && canonicalize != null -> {
                    JsonPrimitive(canonicalize((value as? JsonPrimitive)?.content) ?: "unavailable")
                }

                key == "value" && declaredField.isArchiveSensitiveField() -> {
                    JsonPrimitive("redacted")
                }

                else -> {
                    projectStructuredArchiveJson(value, key)
                }
            }
        },
    )
}

private fun String?.isArchiveSensitiveField(): Boolean =
    isArchiveSensitiveScalarField() || isArchiveSensitiveListField() || this in ArchiveStableCorrelatorFields

private val String.isArchiveRawWireField: Boolean
    get() {
        val normalized = lowercase()
        return this in ArchiveRawWireFields ||
            ArchiveRawWireSuffixes.any(normalized::endsWith) ||
            (
                ArchiveRawWirePrefixes.any(normalized::startsWith) &&
                    ArchiveRawWireEncodingSuffixes.any(normalized::endsWith)
            )
    }

private val JsonElement.isNumericByteArray: Boolean
    get() =
        this is JsonArray &&
            isNotEmpty() &&
            all { item ->
                val value = (item as? JsonPrimitive)?.intOrNull
                value != null && value in 0..UByte.MAX_VALUE.toInt()
            }

private fun String?.isArchiveSensitiveScalarField(): Boolean {
    val normalized = this?.lowercase() ?: return false
    return this !in ArchiveNonSensitiveScalarFields &&
        (this in ArchiveSensitiveScalarFields || ArchiveSensitiveScalarSuffixes.any(normalized::endsWith))
}

private fun String?.isArchiveSensitiveListField(): Boolean {
    val normalized = this?.lowercase() ?: return false
    return this in ArchiveSensitiveListFields ||
        ArchiveSensitiveListSuffixes.any(normalized::endsWith)
}

private val ArchiveSensitiveScalarFields =
    setOf(
        "address",
        "addr",
        "authToken",
        "authority",
        "bodyBytes",
        "bssid",
        "dhcpServer",
        "domain",
        "encodedPayload",
        "endpoint",
        "gateway",
        "host",
        "hostname",
        "ipAddress",
        "listenerAddress",
        "operatorOrSsid",
        "packet",
        "packetBytes",
        "password",
        "payload",
        "payloadBytes",
        "proxyConfigJson",
        "proxyEndpoint",
        "recommendedProxyConfigJson",
        "rawBytes",
        "rawPacket",
        "rawPayload",
        "requestBytes",
        "resolverEndpoint",
        "responseBytes",
        "server",
        "secret",
        "sni",
        "ssid",
        "subnetMask",
        "socksRequestBytes",
        "target",
        "token",
        "upstreamAddress",
        "url",
        "uri",
        "wireBytes",
        "wireData",
        "selectedDnscryptPublicKey",
    )

private val ArchiveRawWireFields =
    setOf(
        "bodyBytes",
        "encodedPayload",
        "packet",
        "packetBytes",
        "payload",
        "payloadBytes",
        "rawBytes",
        "rawPacket",
        "rawPayload",
        "requestBytes",
        "responseBytes",
        "socksRequestBytes",
        "wireBytes",
        "wireData",
    )

private val ArchiveRawWireSuffixes =
    setOf("packetbytes", "payloadbytes", "rawbytes", "requestbytes", "responsebytes", "wirebytes", "wiredata")

private val ArchiveRawWirePrefixes =
    setOf("body", "packet", "payload", "raw", "request", "response", "socksrequest", "wire")

private val ArchiveRawWireEncodingSuffixes =
    setOf("b64", "base64", "hex")

private val ArchiveNonSensitiveScalarFields =
    setOf(
        "activePathAuthority",
    )

private val ArchiveSensitiveListFields =
    setOf(
        "affectedTargets",
        "controls",
        "dnsServers",
        "domainHosts",
        "localAddresses",
        "mismatchTargets",
        "quicHosts",
        "targets",
    )

private val ArchiveSensitiveScalarSuffixes =
    setOf(
        "address",
        "authority",
        "domain",
        "endpoint",
        "host",
        "ip",
        "path",
        "packetbytes",
        "payloadbytes",
        "publickey",
        "rawbytes",
        "requestbytes",
        "responsebytes",
        "server",
        "servername",
        "sni",
        "url",
        "uri",
        "wirebytes",
        "wiredata",
    )

private val ArchiveSensitiveListSuffixes =
    setOf("addresses", "domains", "endpoints", "hosts", "ips", "servers", "targets", "urls", "uris")

private val ArchiveStableCorrelatorFields =
    setOf(
        "commandLineArgsHash",
        "effectiveStrategySignature",
        "fingerprintHash",
        "networkScope",
        "policySignature",
        "strategySignature",
        "telemetryNetworkFingerprintHash",
    )

private fun CellularNetworkDetails.redactForArchive(): CellularNetworkDetails =
    copy(
        carrierName = carrierName.redactCellularIdentity(),
        simOperatorName = simOperatorName.redactCellularIdentity(),
        networkOperatorName = networkOperatorName.redactCellularIdentity(),
        operatorCode = operatorCode.redactCellularIdentity(),
        simOperatorCode = simOperatorCode.redactCellularIdentity(),
        carrierId = null,
        simCarrierId = null,
    )

private fun String.redactCellularIdentity(): String = if (equals("unknown", ignoreCase = true)) this else "redacted"

private val ArchiveLocalDetailKeys = setOf(JsonPrimitive(TlsHopLocalKey), JsonPrimitive(TlsMatrixLocalKey))
