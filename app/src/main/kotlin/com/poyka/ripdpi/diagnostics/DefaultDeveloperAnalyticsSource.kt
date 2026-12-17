package com.poyka.ripdpi.diagnostics

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsContext
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsPayload
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperAnalyticsSource
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperBaselineDelta
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperBaselineMetric
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperBreadcrumb
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperConfigDiffEntry
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperDeviceState
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperFailureEnvelopeEntry
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperNativeRuntimeSnapshot
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperNetworkSnapshot
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperPcapFileEntry
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperReproductionContext
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperStageProbeEvidence
import com.poyka.ripdpi.diagnostics.export.redaction.DeveloperStageTimingEntry
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.proto.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

private const val BreadcrumbRingCapacity = 60
private const val BytesPerMb = 1_048_576L
private const val DeveloperMessagePreviewLimit = 240
private const val NativeDigestBufferBytes = 16 * 1024
private const val BatteryPercentMax = 100
private const val DeveloperBaselineRate = 0.85
private const val DeveloperAboveBaselineDelta = 0.05
private const val DeveloperBelowBaselineDelta = 0.15
private const val DeveloperBaselineVersion = "2026-04-14"
private const val StageSuccessRateMetric = "stage_success_rate"
private const val BaselineClassDefaultV1 = "default-v1"
private const val BaselineAbove = "above_baseline"
private const val BaselineSignificantlyBelow = "significantly_below_baseline"
private const val BaselineBelow = "below_baseline"
private const val BaselineWithin = "within_baseline"
private const val TcpErrorPreviewLimit = 5
private const val TlsErrorPreviewLimit = 5
private const val DnsErrorPreviewLimit = 5
private const val HttpErrorPreviewLimit = 5
private const val DeveloperFailureTokenLimit = 64
private val FailureTokenSeparators = Regex("[^a-z0-9_-]+")
private val RepeatedFailureTokenSeparators = Regex("_+")
private val HttpFailureOutcome = Regex("http_status_[45][0-9]{2}")

/**
 * Lightweight in-memory ring buffer for breadcrumbs surfaced into
 * `developer-analytics.json`. Add breadcrumbs from any layer that wants them
 * bundled into the archive (navigation, connection state, permissions, etc.).
 */
@Singleton
class DeveloperBreadcrumbBuffer
    @Inject
    constructor() {
        private val entries = ArrayDeque<DeveloperBreadcrumb>(BreadcrumbRingCapacity)

        @Synchronized
        fun record(
            category: String,
            message: String,
            timestampMs: Long,
        ) {
            if (entries.size >= BreadcrumbRingCapacity) entries.removeFirst()
            entries.addLast(
                DeveloperBreadcrumb(
                    timestampMs = timestampMs,
                    category = category,
                    message = message.take(DeveloperMessagePreviewLimit),
                ),
            )
        }

        @Synchronized
        fun snapshot(): List<DeveloperBreadcrumb> = entries.toList()
    }

@Singleton
class DefaultDeveloperAnalyticsSource
    @Inject
    constructor(
        @param:ApplicationContext private val appContext: Context,
        private val appSettingsRepository: AppSettingsRepository,
        private val breadcrumbBuffer: DeveloperBreadcrumbBuffer,
        @param:Named("gitCommit") private val gitCommit: String,
        @param:Named("nativeLibVersion") private val nativeLibVersion: String,
        private val clock: AppClock,
    ) : DeveloperAnalyticsSource {
        override suspend fun collect(context: DeveloperAnalyticsContext): DeveloperAnalyticsPayload =
            withContext(Dispatchers.IO) {
                val settings = runCatching { appSettingsRepository.settings.first() }.getOrNull()
                DeveloperAnalyticsPayload(
                    schemaVersion = 1,
                    generatedAtIsoUtc = isoNowUtc(),
                    stageTimings = buildStageTimings(context),
                    failureEnvelopes = buildFailureEnvelopes(context),
                    reproductionContext = buildReproductionContext(),
                    nativeRuntime = buildNativeRuntime(),
                    effectiveConfigDiff = settings?.let(::buildConfigDiff).orEmpty(),
                    pcapManifest = buildPcapManifest(context),
                    networkSnapshots = buildNetworkSnapshots(),
                    deviceState = buildDeviceState(),
                    breadcrumbs = breadcrumbBuffer.snapshot(),
                    baselineDelta = buildBaselineDelta(context),
                    notes = buildNotes(),
                )
            }

        private fun buildStageTimings(context: DeveloperAnalyticsContext): List<DeveloperStageTimingEntry> {
            val composite = context.homeCompositeOutcome ?: return emptyList()
            return composite.stageSummaries.map { stage ->
                DeveloperStageTimingEntry(
                    stageKey = stage.stageKey,
                    wallClockMs = stage.wallClockMs,
                    cpuMs = null,
                    notes =
                        buildList {
                            if (stage.status == DiagnosticsHomeCompositeStageStatus.SKIPPED) add("skipped")
                            if (stage.status == DiagnosticsHomeCompositeStageStatus.FAILED) add("failed")
                            stage.sessionId?.let { add("session=$it") }
                        },
                )
            }
        }

        private fun buildFailureEnvelopes(context: DeveloperAnalyticsContext): List<DeveloperFailureEnvelopeEntry> {
            val composite = context.homeCompositeOutcome ?: return emptyList()
            return composite.stageSummaries
                .filter { it.status == DiagnosticsHomeCompositeStageStatus.FAILED }
                .map { stage ->
                    val summary = stage.summary
                    val structuredEvidence =
                        context.stageProbeEvidence.filter { evidence -> evidence.stageKey == stage.stageKey }
                    DeveloperFailureEnvelopeEntry(
                        stageKey = stage.stageKey,
                        stageLabel = stage.stageLabel,
                        headline = stage.headline,
                        summary = summary,
                        tcpErrors =
                            failureCategories(structuredEvidence, DeveloperFailureKind.TCP)
                                .plus(extractHints(summary, listOf("RST", "reset", "refused", "timed out")))
                                .distinct()
                                .take(TcpErrorPreviewLimit),
                        tlsErrors =
                            failureCategories(structuredEvidence, DeveloperFailureKind.TLS)
                                .plus(extractHints(summary, listOf("TLS", "certificate", "handshake", "SNI")))
                                .distinct()
                                .take(TlsErrorPreviewLimit),
                        dnsErrors =
                            failureCategories(structuredEvidence, DeveloperFailureKind.DNS)
                                .plus(extractHints(summary, listOf("NXDOMAIN", "SERVFAIL", "resolve", "dns")))
                                .distinct()
                                .take(DnsErrorPreviewLimit),
                        httpErrors =
                            failureCategories(structuredEvidence, DeveloperFailureKind.HTTP)
                                .plus(extractHints(summary, listOf("HTTP", "status=", "4", "5")))
                                .distinct()
                                .take(HttpErrorPreviewLimit),
                    )
                }
        }

        private fun buildReproductionContext(): DeveloperReproductionContext {
            val digests = computeNativeLibDigests()
            return DeveloperReproductionContext(
                appVersionName = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE.toLong(),
                buildCommit = gitCommit.takeIf { it.isNotBlank() },
                buildFlavor = BuildConfig.BUILD_TYPE,
                buildType = BuildConfig.BUILD_TYPE,
                buildTimestampIsoUtc = null,
                nativeLibVersion = nativeLibVersion.takeIf { it.isNotBlank() },
                nativeLibDigests = digests,
                kotlinVersion = KotlinVersion.CURRENT.toString(),
                rustToolchain = null,
                ndkVersion = null,
                cargoProfile = null,
                runRandomSeed = null,
                featureFlags = emptyMap(),
            )
        }

        private fun computeNativeLibDigests(): Map<String, String> {
            val nativeDir = appContext.applicationInfo.nativeLibraryDir?.let(::File) ?: return emptyMap()
            val nativeFiles =
                nativeDir
                    .takeIf { it.exists() && it.isDirectory }
                    ?.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".so") }
                    .orEmpty()
            val digest = MessageDigest.getInstance("SHA-256")
            return nativeFiles.associate { file ->
                digest.reset()
                file.inputStream().use { stream ->
                    val buffer = ByteArray(NativeDigestBufferBytes)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                file.name to digest.digest().joinToString(separator = "") { b -> "%02x".format(b) }
            }
        }

        private fun buildNativeRuntime(): DeveloperNativeRuntimeSnapshot {
            val fdDir = File("/proc/self/fd")
            val taskDir = File("/proc/self/task")
            val statusFile = File("/proc/self/status")
            val vmSize = parseProcStatusKb(statusFile, "VmSize")
            val vmRss = parseProcStatusKb(statusFile, "VmRSS")
            return DeveloperNativeRuntimeSnapshot(
                openFileDescriptors = fdDir.takeIf { it.isDirectory }?.listFiles()?.size,
                threadCount = taskDir.takeIf { it.isDirectory }?.listFiles()?.size,
                virtualMemoryKb = vmSize,
                residentSetKb = vmRss,
            )
        }

        private fun parseProcStatusKb(
            statusFile: File,
            key: String,
        ): Long? {
            if (!statusFile.exists()) return null
            return runCatching {
                statusFile.useLines { lines ->
                    val match = lines.firstOrNull { it.startsWith("$key:") }
                    match
                        ?.substringAfter(":")
                        ?.trim()
                        ?.removeSuffix(" kB")
                        ?.trim()
                        ?.toLongOrNull()
                }
            }.getOrNull()
        }

        private fun buildConfigDiff(settings: AppSettings): List<DeveloperConfigDiffEntry> {
            val defaults = AppSettings.getDefaultInstance()
            if (settings == defaults) return emptyList()
            val entries = mutableListOf<DeveloperConfigDiffEntry>()

            fun <T> add(
                key: String,
                actual: T,
                default: T,
            ) {
                if (actual != default) {
                    entries +=
                        DeveloperConfigDiffEntry(
                            key = key,
                            defaultValue = default?.toString(),
                            actualValue = actual?.toString(),
                        )
                }
            }
            add("dnsMode", settings.dnsMode, defaults.dnsMode)
            add("fullTunnelMode", settings.fullTunnelMode, defaults.fullTunnelMode)
            add("entropyMode", settings.entropyMode, defaults.entropyMode)
            add("tlsFingerprintProfile", settings.tlsFingerprintProfile, defaults.tlsFingerprintProfile)
            add("webrtcProtectionEnabled", settings.webrtcProtectionEnabled, defaults.webrtcProtectionEnabled)
            add("strategyEvolution", settings.strategyEvolution, defaults.strategyEvolution)
            distributionDeveloperConfigDiff(settings, defaults)?.let { entries += it }
            add("enableCmdSettings", settings.enableCmdSettings, defaults.enableCmdSettings)
            add("proxyPort", settings.proxyPort, defaults.proxyPort)
            return entries
        }

        private fun buildPcapManifest(context: DeveloperAnalyticsContext): List<DeveloperPcapFileEntry> =
            context.pcapFiles.map { file ->
                DeveloperPcapFileEntry(
                    name = file.name,
                    sizeBytes = file.length(),
                    capturedAtIsoUtc = Instant.ofEpochMilli(file.lastModified()).toString(),
                )
            }

        private fun buildNetworkSnapshots(): List<DeveloperNetworkSnapshot> {
            val cm = appContext.getSystemService(ConnectivityManager::class.java)
            val activeNetwork = cm?.activeNetwork
            val caps = activeNetwork?.let(cm::getNetworkCapabilities)
            val linkProps = activeNetwork?.let(cm::getLinkProperties)
            return caps
                ?.let { capabilities ->
                    listOf(
                        DeveloperNetworkSnapshot(
                            stageKey = null,
                            capturedAtIsoUtc = isoNowUtc(),
                            transport =
                                when {
                                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                                    else -> null
                                },
                            operatorOrSsid = null,
                            dnsServers = linkProps?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty(),
                            signalStrengthDbm =
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    capabilities.signalStrength
                                } else {
                                    null
                                },
                            cellularLevel = null,
                            linkDownstreamKbps = capabilities.linkDownstreamBandwidthKbps,
                            linkUpstreamKbps = capabilities.linkUpstreamBandwidthKbps,
                            captivePortalDetected =
                                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                            meteredNetwork =
                                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                            vpnActive = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                            mtu = linkPropertiesMtuOrNull(linkProps),
                            handoverEvents = emptyList(),
                        ),
                    )
                }.orEmpty()
        }

        private fun buildDeviceState(): DeveloperDeviceState {
            val powerManager = appContext.getSystemService(PowerManager::class.java)
            val batteryManager = appContext.getSystemService(BatteryManager::class.java)
            val activityManager = appContext.getSystemService(ActivityManager::class.java)
            val memoryInfo = ActivityManager.MemoryInfo().also { activityManager?.getMemoryInfo(it) }
            val batteryPercent =
                batteryManager
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    ?.takeIf { it in 0..BatteryPercentMax }
            val charging = batteryManager?.isCharging
            val standbyBucket =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    appContext.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket?.toString()
                } else {
                    null
                }
            val securityPatch =
                if (Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.M
                ) {
                    Build.VERSION.SECURITY_PATCH
                } else {
                    null
                }
            return DeveloperDeviceState(
                deviceManufacturer = Build.MANUFACTURER,
                deviceModel = Build.MODEL,
                androidSdk = Build.VERSION.SDK_INT,
                androidSecurityPatch = securityPatch,
                abi = Build.SUPPORTED_ABIS.firstOrNull(),
                locale = Locale.getDefault().toLanguageTag(),
                timeZone = TimeZone.getDefault().id,
                batteryPercent = batteryPercent,
                batteryCharging = charging,
                thermalStatus =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        powerManager?.currentThermalStatus?.toString()
                    } else {
                        null
                    },
                dozeModeActive =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        powerManager?.isDeviceIdleMode
                    } else {
                        null
                    },
                powerSaveActive = powerManager?.isPowerSaveMode,
                appStandbyBucket = standbyBucket,
                availableMemoryMb = memoryInfo.availMem / BytesPerMb,
                totalMemoryMb = memoryInfo.totalMem / BytesPerMb,
                lowMemory = memoryInfo.lowMemory,
            )
        }

        private fun buildBaselineDelta(context: DeveloperAnalyticsContext): DeveloperBaselineDelta? {
            val composite = context.homeCompositeOutcome ?: return null
            val total = composite.stageSummaries.size
            return total.takeIf { it > 0 }?.let {
                val successRate = composite.completedStageCount.toDouble() / it
                val verdict =
                    when {
                        successRate >= DeveloperBaselineRate + DeveloperAboveBaselineDelta -> BaselineAbove
                        successRate <= DeveloperBaselineRate - DeveloperBelowBaselineDelta -> BaselineSignificantlyBelow
                        successRate < DeveloperBaselineRate -> BaselineBelow
                        else -> BaselineWithin
                    }
                DeveloperBaselineDelta(
                    baselineClass = BaselineClassDefaultV1,
                    baselineVersion = DeveloperBaselineVersion,
                    comparisons =
                        listOf(
                            DeveloperBaselineMetric(
                                metric = StageSuccessRateMetric,
                                userValue = "%.2f".format(successRate),
                                baselineMedian = "%.2f".format(DeveloperBaselineRate),
                                verdict = verdict,
                            ),
                        ),
                )
            }
        }

        private fun buildNotes(): List<String> {
            val notes = mutableListOf<String>()
            notes +=
                "Stage wallClockMs reflects the scan session duration (finishedAt - startedAt); cpuMs is not captured."
            notes += "Failure envelopes use structured stage probe outcomes with summary hints as fallback."
            return notes
        }

        private fun extractHints(
            summary: String,
            keywords: List<String>,
        ): List<String> =
            keywords
                .filter { keyword -> summary.contains(keyword, ignoreCase = true) }
                .map { keyword -> "hint: summary mentions '$keyword'" }

        private fun isoNowUtc(): String =
            DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(clock.wallMillis()).atOffset(ZoneOffset.UTC))
    }

private enum class DeveloperFailureKind {
    TCP,
    TLS,
    DNS,
    HTTP,
}

private fun failureCategories(
    evidence: List<DeveloperStageProbeEvidence>,
    kind: DeveloperFailureKind,
): List<String> =
    evidence
        .mapNotNull { probe ->
            val probeType = probe.probeType.toFailureToken()
            val outcome = probe.outcome.toFailureToken()
            val classifiedKind = classifyFailureKind(probeType, outcome) ?: return@mapNotNull null
            if (classifiedKind == kind) "$probeType:$outcome" else null
        }.distinct()

private fun classifyFailureKind(
    probeType: String,
    outcome: String,
): DeveloperFailureKind? {
    if (!outcome.isFailureOutcome()) return null
    val evidence = "$probeType $outcome"
    return when {
        evidence.containsAny("dns", "nxdomain", "servfail", "resolve") -> DeveloperFailureKind.DNS
        evidence.containsAny("tls", "certificate", "handshake", "sni", "ech") -> DeveloperFailureKind.TLS
        evidence.containsAny("tcp", "connection_reset", "connection_refused") -> DeveloperFailureKind.TCP
        evidence.containsAny("http", "status_") -> DeveloperFailureKind.HTTP
        else -> null
    }
}

private fun String.isFailureOutcome(): Boolean =
    containsAny(
        "fail",
        "error",
        "timeout",
        "timed_out",
        "unreachable",
        "refused",
        "reset",
        "nxdomain",
        "servfail",
        "blocked",
        "split",
        "alert",
    ) || matches(HttpFailureOutcome)

private fun String.containsAny(vararg tokens: String): Boolean = tokens.any(::contains)

private fun String.toFailureToken(): String =
    lowercase(Locale.ROOT)
        .replace(FailureTokenSeparators, "_")
        .replace(RepeatedFailureTokenSeparators, "_")
        .trim('_')
        .take(DeveloperFailureTokenLimit)
        .ifBlank { "unknown" }
