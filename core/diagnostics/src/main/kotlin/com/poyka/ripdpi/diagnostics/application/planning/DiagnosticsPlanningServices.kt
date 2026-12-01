package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsProfileCatalog
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkEdgePreferenceStore
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.network.NumericIp
import com.poyka.ripdpi.data.network.PreferredEdgeTransportQuic
import com.poyka.ripdpi.data.network.PreferredEdgeTransportTcp
import com.poyka.ripdpi.data.network.PreferredEdgeTransportThroughput
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.ExecutionPolicy
import com.poyka.ripdpi.diagnostics.domain.ProbeFamily
import com.poyka.ripdpi.diagnostics.domain.ProbeTask
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.domain.ScanPlan
import com.poyka.ripdpi.diagnostics.domain.StrategyProbeTargetCohortSpec
import com.poyka.ripdpi.diagnostics.domain.decodeProfileSpecWire
import com.poyka.ripdpi.diagnostics.domain.normalizedExecutionPolicy
import com.poyka.ripdpi.diagnostics.domain.normalizedProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.domain.toDomainPolicy
import com.poyka.ripdpi.diagnostics.domain.toEngineScanRequestWire
import com.poyka.ripdpi.diagnostics.evidence.context.DiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.RouteProbeConfig
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ThroughputTarget
import com.poyka.ripdpi.diagnostics.model.probe.IpProbeMaxPort
import com.poyka.ripdpi.diagnostics.model.probe.isAsciiDnsHost
import com.poyka.ripdpi.diagnostics.model.strategy.createStoredApproachSnapshot
import com.poyka.ripdpi.diagnostics.strategy.direct.collectConfirmGoodDpiEvidence
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

private fun ProfileSpecWire.hasIndependentProbe(): Boolean =
    listOf(selectiveMatrix, ipFamilyProbe, http3Probe, pmtuProbe, tlsHopComparison, quicVersionMatrix)
        .any { it != null }

private const val DefaultDiagnosticsProxyPort = 1080
private val DefaultRouteProbeConfig =
    RouteProbeConfig()

internal interface DiagnosticsIntentResolver {
    suspend fun resolve(
        profileId: String,
        pathMode: ScanPathMode,
    ): DiagnosticsIntent
}

internal interface ScanContextCollector {
    suspend fun collect(intent: DiagnosticsIntent): ScanContext
}

internal interface DiagnosticsPlanner {
    fun plan(
        intent: DiagnosticsIntent,
        context: ScanContext,
    ): ScanPlan
}

internal interface EngineRequestEncoder {
    fun encode(plan: ScanPlan): EngineScanRequestWire
}

@Singleton
internal class DefaultDiagnosticsIntentResolver
    @Inject
    constructor(
        private val profileCatalog: DiagnosticsProfileCatalog,
        private val appSettingsRepository: AppSettingsRepository,
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) : DiagnosticsIntentResolver {
        override suspend fun resolve(
            profileId: String,
            pathMode: ScanPathMode,
        ): DiagnosticsIntent {
            val profile =
                requireNotNull(profileCatalog.getProfile(profileId)) {
                    "Unknown diagnostics profile: $profileId"
                }
            val settings = appSettingsRepository.snapshot()
            val spec = json.decodeProfileSpecWire(profile.requestJson)
            val executionPolicy = spec.normalizedExecutionPolicy()
            return DiagnosticsIntent(
                profileId = spec.profileId,
                displayName = spec.displayName,
                settings = settings,
                kind = spec.kind,
                family = spec.family,
                intentBucket = spec.intentBucket,
                legalSafety = spec.legalSafety,
                regionTag = spec.regionTag,
                executionPolicy =
                    ExecutionPolicy(
                        manualOnly = executionPolicy.manualOnly,
                        allowBackground = executionPolicy.allowBackground,
                        requiresRawPath = executionPolicy.requiresRawPath,
                        probePersistencePolicy = executionPolicy.normalizedProbePersistencePolicy().toDomainPolicy(),
                    ),
                packRefs = spec.packRefs,
                domainTargets = spec.domainTargets,
                dnsTargets = spec.dnsTargets,
                tcpTargets = spec.tcpTargets,
                quicTargets = spec.quicTargets,
                serviceTargets = spec.serviceTargets,
                circumventionTargets = spec.circumventionTargets,
                throughputTargets = spec.throughputTargets,
                selectiveMatrix = spec.selectiveMatrix,
                ipFamilyProbe = spec.ipFamilyProbe,
                http3Probe = spec.http3Probe,
                pmtuProbe = spec.pmtuProbe,
                tlsHopComparison = spec.tlsHopComparison,
                quicVersionMatrix = spec.quicVersionMatrix,
                whitelistSni = spec.whitelistSni,
                telegramTarget = spec.telegramTarget,
                strategyProbe = spec.strategyProbe,
                strategyProbeTargetCohorts =
                    spec.strategyProbeTargetCohorts.map { cohort ->
                        StrategyProbeTargetCohortSpec(
                            id = cohort.id,
                            label = cohort.label,
                            domainTargets = cohort.domainTargets,
                            quicTargets = cohort.quicTargets,
                        )
                    },
                routeProbe =
                    if (!spec.hasIndependentProbe()) {
                        spec.routeProbe ?: defaultRouteProbeFor(pathMode, spec.kind, spec.family)
                    } else {
                        null
                    },
                requestedPathMode = pathMode,
            )
        }
    }

@Singleton
internal class DefaultScanContextCollector
    @Inject
    constructor(
        private val profileCatalog: DiagnosticsProfileCatalog,
        private val networkFingerprintProvider: NetworkFingerprintProvider,
        private val nativeNetworkSnapshotProvider: NativeNetworkSnapshotProvider,
        private val diagnosticsContextProvider: DiagnosticsContextProvider,
        private val networkDnsPathPreferenceStore: NetworkDnsPathPreferenceStore,
        private val networkEdgePreferenceStore: NetworkEdgePreferenceStore,
        private val serviceStateStore: ServiceStateStore,
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) : ScanContextCollector {
        override suspend fun collect(intent: DiagnosticsIntent): ScanContext {
            val networkFingerprint = networkFingerprintProvider.capture()
            val preferredDnsPath =
                networkFingerprint
                    ?.scopeKey()
                    ?.let { fingerprintHash -> networkDnsPathPreferenceStore.getPreferredPath(fingerprintHash) }
            val preferredEdges =
                networkFingerprint
                    ?.scopeKey()
                    ?.let { fingerprintHash -> networkEdgePreferenceStore.getPreferredEdgesForRuntime(fingerprintHash) }
                    .orEmpty()
            val contextSnapshot = diagnosticsContextProvider.captureContext()
            val confirmGoodDpiEvidence = collectConfirmGoodDpiEvidence(intent, networkFingerprint, serviceStateStore)
            val profile = profileCatalog.getProfile(intent.profileId)
            val pathMode =
                if (intent.executionPolicy.requiresRawPath) {
                    ScanPathMode.RAW_PATH
                } else {
                    intent.requestedPathMode
                }
            val serviceStatus = serviceStateStore.status.value
            val networkSnapshot = nativeNetworkSnapshotProvider.capture().takeUnless { it.transport == "unknown" }
            return ScanContext(
                settings = intent.settings,
                pathMode = pathMode,
                networkFingerprint = networkFingerprint,
                preferredDnsPath = preferredDnsPath,
                preferredEdges = preferredEdges,
                networkSnapshot = networkSnapshot,
                serviceMode = serviceStatus.second.name,
                contextSnapshot = contextSnapshot,
                approachSnapshot = createStoredApproachSnapshot(json, intent.settings, profile, contextSnapshot),
                confirmGoodDpiEvidence = confirmGoodDpiEvidence,
            )
        }
    }

@Singleton
internal class DefaultDiagnosticsPlanner
    @Inject
    constructor() : DiagnosticsPlanner {
        override fun plan(
            intent: DiagnosticsIntent,
            context: ScanContext,
        ): ScanPlan {
            val dnsTargets =
                ConnectivityDnsTargetPlanner.expandTargets(
                    targets = intent.dnsTargets,
                    activeDns = intent.settings.activeDnsSettings(),
                    preferredPath = context.preferredDnsPath,
                    networkSnapshot = context.networkSnapshot,
                    resolverCandidateLimit = defaultDiagnosticsResolverCandidateLimit(intent.profileId),
                )
            val domainTargets =
                intent.domainTargets.map { target ->
                    target.withPreferredEdges(
                        context.preferredEdges[target.host.lowercase()].orEmpty(),
                        PreferredEdgeTransportTcp,
                    )
                }
            val quicTargets = planQuicTargets(intent, context)
            val throughputTargets = intent.throughputTargets.map { it.withPreferredEdges(context) }
            val probeTasks =
                buildList {
                    intent.http3Probe?.let {
                        add(ProbeTask(ProbeFamily.HTTP3, it.host, "HTTP/3"))
                    }
                    intent.pmtuProbe?.let {
                        add(ProbeTask(ProbeFamily.PMTU, it.host, "PMTU"))
                    }
                    intent.tlsHopComparison?.let {
                        val label = if (it.secondIp == null) "TLS hop comparison" else it.targetId
                        add(ProbeTask(ProbeFamily.TLS_HOP_COMPARISON, it.targetId, label))
                    }
                    intent.quicVersionMatrix?.let {
                        add(ProbeTask(ProbeFamily.QUIC_VERSION_MATRIX, it.host, "QUIC version matrix"))
                    }
                    intent.ipFamilyProbe?.let {
                        add(ProbeTask(ProbeFamily.IP_FAMILY, "ip_family", "IPv4, IPv6 and NAT64"))
                    }
                    intent.selectiveMatrix?.targets?.forEach {
                        add(ProbeTask(ProbeFamily.SELECTIVE_AVAILABILITY, it.id, it.label))
                    }
                    dnsTargets.forEach { add(ProbeTask(ProbeFamily.DNS, it.domain, it.domain)) }
                    dnsTargets
                        .distinctBy { it.domain.lowercase() }
                        .forEach { add(ProbeTask(ProbeFamily.DOH_JSON_SURVEY, it.domain, it.domain)) }
                    domainTargets.forEach { add(ProbeTask(ProbeFamily.WEB, it.host, it.host)) }
                    quicTargets.forEach { add(ProbeTask(ProbeFamily.QUIC, it.host, it.host)) }
                    intent.tcpTargets.forEach { add(ProbeTask(ProbeFamily.TCP, it.id, it.provider)) }
                    intent.serviceTargets.forEach { add(ProbeTask(ProbeFamily.SERVICE, it.id, it.service)) }
                    intent.circumventionTargets.forEach { add(ProbeTask(ProbeFamily.CIRCUMVENTION, it.id, it.tool)) }
                    intent.telegramTarget?.let { add(ProbeTask(ProbeFamily.TELEGRAM, "telegram", "Telegram")) }
                    throughputTargets.forEach { add(ProbeTask(ProbeFamily.THROUGHPUT, it.id, it.label)) }
                }
            return ScanPlan(
                intent = intent,
                context = context,
                proxyHost = intent.settings.proxyHostFor(context.pathMode),
                proxyPort = intent.settings.proxyPortFor(context.pathMode),
                dnsTargets = dnsTargets,
                domainTargets = domainTargets,
                quicTargets = quicTargets,
                throughputTargets = throughputTargets,
                routeProbe = intent.routeProbe,
                selectiveMatrix = intent.selectiveMatrix,
                ipFamilyProbe = intent.ipFamilyProbe,
                http3Probe = intent.http3Probe,
                pmtuProbe = intent.pmtuProbe,
                tlsHopComparison = intent.tlsHopComparison,
                quicVersionMatrix = intent.quicVersionMatrix,
                probeTasks = probeTasks,
                confirmGoodDpiEvidence = context.confirmGoodDpiEvidence,
            )
        }
    }

private fun planQuicTargets(
    intent: DiagnosticsIntent,
    context: ScanContext,
): List<QuicTarget> =
    intent.quicTargets.map { target ->
        val planned =
            if (intent.kind == ScanKind.CONNECTIVITY) {
                target.copy(
                    host = target.host.canonicalQuicProbeHostOrNull() ?: target.host,
                    port = target.port.takeIf { it in 1..IpProbeMaxPort } ?: 0,
                )
            } else {
                target
            }
        val edges =
            context.preferredEdges[planned.host.lowercase()]
                ?: context.preferredEdges[target.host.lowercase()]
        planned.withPreferredEdges(edges.orEmpty(), PreferredEdgeTransportQuic)
    }

@Singleton
internal class DefaultEngineRequestEncoder
    @Inject
    constructor() : EngineRequestEncoder {
        override fun encode(plan: ScanPlan): EngineScanRequestWire = plan.toEngineScanRequestWire()
    }

private fun defaultRouteProbeFor(
    pathMode: ScanPathMode,
    kind: com.poyka.ripdpi.diagnostics.model.ScanKind,
    family: com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily,
): com.poyka.ripdpi.diagnostics.model.RouteProbeConfig? =
    when {
        pathMode != ScanPathMode.RAW_PATH -> null
        kind != com.poyka.ripdpi.diagnostics.model.ScanKind.CONNECTIVITY -> null
        family == com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily.AUTOMATIC_PROBING -> null
        else -> DefaultRouteProbeConfig
    }

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DiagnosticsPlanningModule {
    @Binds
    @Singleton
    abstract fun bindDiagnosticsIntentResolver(resolver: DefaultDiagnosticsIntentResolver): DiagnosticsIntentResolver

    @Binds
    @Singleton
    abstract fun bindScanContextCollector(collector: DefaultScanContextCollector): ScanContextCollector

    @Binds
    @Singleton
    abstract fun bindDiagnosticsPlanner(planner: DefaultDiagnosticsPlanner): DiagnosticsPlanner

    @Binds
    @Singleton
    abstract fun bindEngineRequestEncoder(encoder: DefaultEngineRequestEncoder): EngineRequestEncoder
}

internal fun com.poyka.ripdpi.proto.AppSettings.proxyHostFor(pathMode: ScanPathMode): String? =
    if (pathMode == ScanPathMode.IN_PATH) {
        proxyIp.ifEmpty { "127.0.0.1" }
    } else {
        null
    }

internal fun com.poyka.ripdpi.proto.AppSettings.proxyPortFor(pathMode: ScanPathMode): Int? =
    if (pathMode == ScanPathMode.IN_PATH) {
        proxyPort.takeIf { it > 0 } ?: DefaultDiagnosticsProxyPort
    } else {
        null
    }

private fun DomainTarget.withPreferredEdges(
    edges: List<com.poyka.ripdpi.data.network.PreferredEdgeCandidate>,
    transportKind: String,
): DomainTarget {
    val ordered = edges.filter { it.transportKind == transportKind }.map { it.ip }
    return copy(connectIps = ordered, connectIp = ordered.firstOrNull() ?: connectIp)
}

internal fun String.canonicalQuicProbeHostOrNull(): String? =
    when {
        NumericIp.parseAddress(this) != null -> {
            this
        }

        '%' in this || any(Char::isWhitespace) -> {
            null
        }

        else -> {
            try {
                HttpUrl
                    .Builder()
                    .scheme("https")
                    .host(this)
                    .build()
                    .host
                    .takeIf { isAsciiDnsHost(it.removeSuffix(".")) }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

private fun QuicTarget.withPreferredEdges(
    edges: List<com.poyka.ripdpi.data.network.PreferredEdgeCandidate>,
    transportKind: String,
): QuicTarget {
    val ordered = edges.filter { it.transportKind == transportKind }.map { it.ip }
    return copy(connectIps = ordered, connectIp = ordered.firstOrNull() ?: connectIp)
}

private fun ThroughputTarget.withPreferredEdges(context: ScanContext): ThroughputTarget {
    val host = hostFromUrl()?.lowercase()?.takeIf { verification == null && uploadBodyBytes == null } ?: return this
    val ordered =
        context.preferredEdges[host]
            .orEmpty()
            .filter { it.transportKind == PreferredEdgeTransportThroughput }
            .map { it.ip }
    return copy(connectIps = ordered, connectIp = ordered.firstOrNull() ?: connectIp)
}

private fun ThroughputTarget.hostFromUrl(): String? =
    runCatching {
        java.net
            .URI(url)
            .host
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()
