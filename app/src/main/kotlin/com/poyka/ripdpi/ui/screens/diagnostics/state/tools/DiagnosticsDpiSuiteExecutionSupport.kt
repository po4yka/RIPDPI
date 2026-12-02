package com.poyka.ripdpi.ui.screens.diagnostics.state.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.DpiAssetLoader
import com.poyka.ripdpi.diagnostics.dpi.QuicH3FingerprintProbe
import com.poyka.ripdpi.diagnostics.dpi.QuicProbeResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsAvailabilitySurvey
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityChecker
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchReadinessProbe
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsHandshake
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramSpeedTest
import com.poyka.ripdpi.diagnostics.dpi.reach.TlsKeylogRunFinalizer
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeKind
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeSuiteRunner
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteConfig
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteEchTargetsProvider
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteEvent
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbes
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteTargets
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteTcp16TargetsProvider
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniFinder
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16FatHeaderProbe
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Target
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.feature.diagnostics.displayLabel
import com.poyka.ripdpi.ui.feature.diagnostics.label
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.tools.displayLabel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val SuiteDnsIntegrityPreviewDomainLimit = 5

internal class DiagnosticsDpiSuiteRunnerFactory(
    private val dnsIntegrityChecker: DnsIntegrityChecker,
    private val dnsAvailabilitySurvey: DnsAvailabilitySurvey,
    private val domainReachabilityScanner: DomainReachabilityScanner,
    private val tcp16FatHeaderProbe: Tcp16FatHeaderProbe,
    private val assetLoader: DpiAssetLoader,
    private val echTlsHandshake: EchTlsHandshake,
) {
    fun build(): DpiProbeSuiteRunner =
        DpiProbeSuiteRunner(
            targetsProvider = { withContext(Dispatchers.IO) { assetLoader.loadDpiSuiteTargets() } },
            tcp16TargetsProvider = DpiSuiteTcp16TargetsProvider { loadTcp16Targets() },
            echTargetsProvider = DpiSuiteEchTargetsProvider { loadEchTargets() },
            probes = buildProbes(),
        )

    private fun buildProbes(): DpiSuiteProbes =
        object : DpiSuiteProbes {
            override suspend fun checkDnsIntegrity(domains: List<String>): DnsIntegrityResult =
                dnsIntegrityChecker.check(domains)

            override suspend fun collectStubIps(domains: List<String>): Set<String> =
                dnsIntegrityChecker.collectStubIps(domains.take(SuiteDnsIntegrityPreviewDomainLimit))

            override suspend fun runDnsAvailability(): List<DnsServerResult> = dnsAvailabilitySurvey.run()

            override suspend fun runDomainReachability(
                domains: List<String>,
                stubIps: Set<String>,
                concurrency: Int,
                randomHostname: Boolean,
            ): List<DomainReachabilityResult> =
                if (concurrency == DpiSuiteConfig.DefaultConcurrency) {
                    domainReachabilityScanner.scan(domains, stubIps, randomHostname = randomHostname)
                } else {
                    domainReachabilityScanner.withMaxConcurrent(concurrency).scan(domains, stubIps, randomHostname)
                }

            override suspend fun runTcp16(
                targets: List<Tcp16Target>,
                concurrency: Int,
                randomHostname: Boolean,
            ): List<Tcp16ProbeResult> =
                if (concurrency == DpiSuiteConfig.DefaultConcurrency) {
                    tcp16FatHeaderProbe.run(targets, randomHostname = randomHostname)
                } else {
                    tcp16FatHeaderProbe.withConcurrency(concurrency).run(targets, randomHostname = randomHostname)
                }

            override suspend fun findAllowlistSni(results: List<Tcp16ProbeResult>) =
                AllowlistSniFinder(tcp16FatHeaderProbe, loadWhitelistSni()).find(results)

            override suspend fun runTelegram() = TelegramSpeedTest().run()

            override suspend fun runQuicH3(
                targets: List<String>,
                concurrency: Int,
            ): List<QuicProbeResult> =
                QuicH3FingerprintProbe(
                    concurrency = concurrency,
                ).checkAll(targets)

            override suspend fun runEchReadiness(
                targets: List<String>,
                concurrency: Int,
            ): List<EchProbeResult> =
                EchReadinessProbe(
                    tlsHandshake = echTlsHandshake,
                    concurrency = concurrency,
                ).checkAll(targets)
        }

    private suspend fun loadTcp16Targets(): List<Tcp16Target> =
        withContext(Dispatchers.IO) {
            assetLoader.loadTcp16Targets()
        }

    private suspend fun loadWhitelistSni(): List<String> =
        withContext(Dispatchers.IO) { assetLoader.loadWhitelistSni() }

    private suspend fun loadEchTargets(): List<String> = withContext(Dispatchers.IO) { assetLoader.loadEchTargets() }
}

internal class DiagnosticsDpiSuiteTlsRunFinalizer(
    private val diagnosticsFiles: DiagnosticsFiles,
    private val finalizer: TlsKeylogRunFinalizer,
) {
    suspend fun finish(settings: AppSettings) {
        val path = settings.effectiveDiagnosticTlsKeylogPath(diagnosticsFiles.appFilesDir) ?: return
        withContext(NonCancellable + Dispatchers.IO) { finalizer.finishRun(path) }
    }
}

/** Null selects the bundled targets. An explicit input can yield an empty list for either probe. */
internal fun parseCustomTargets(input: String): DpiSuiteTargets? =
    input.takeIf(String::isNotBlank)?.let { text ->
        val entries =
            text
                .lineSequence()
                .flatMap { line -> line.split(',', ' ', ';').asSequence() }
                .toList()
        DpiSuiteTargets.fromEntries(entries)
    }

internal fun MutableList<DiagnosticsDpiSuiteProbeRowUiModel>.upsert(row: DiagnosticsDpiSuiteProbeRowUiModel) {
    val index = indexOfFirst { existing -> existing.kind == row.kind }
    if (index >= 0) this[index] = row else add(row)
}

internal fun DpiProbeKind.startedRow(stringResolver: StringResolver): DiagnosticsDpiSuiteProbeRowUiModel =
    DiagnosticsDpiSuiteProbeRowUiModel(
        kind = this,
        label = displayLabel(stringResolver),
        status = stringResolver.getString(R.string.diagnostics_status_running),
        detail = stringResolver.getString(R.string.diagnostics_dpi_suite_probe_running),
        tone = DiagnosticsTone.Info,
    )

internal fun DpiSuiteEvent.ProbeProgress.progressRow(
    stringResolver: StringResolver,
): DiagnosticsDpiSuiteProbeRowUiModel =
    DiagnosticsDpiSuiteProbeRowUiModel(
        kind = kind,
        label = kind.displayLabel(stringResolver),
        status = stringResolver.getString(R.string.diagnostics_status_running),
        detail = stringResolver.getString(R.string.diagnostics_dpi_suite_progress_format, completed, total),
        tone = DiagnosticsTone.Info,
    )
