package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.diagnostics.dpi.DpiAssetLoader
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsAvailabilitySurvey
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityChecker
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsHandshake
import com.poyka.ripdpi.diagnostics.dpi.reach.CidrWhitelistDetector
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.dpi.reach.HttpCompressionProber
import com.poyka.ripdpi.diagnostics.dpi.reach.TlsKeylogRunFinalizer
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknLayeredProbePipeline
import com.poyka.ripdpi.diagnostics.dpi.rkn.SelfInfoFetcher
import com.poyka.ripdpi.diagnostics.dpi.subnet.Ipv4WhitelistedSubnetDiscoverer
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16FatHeaderProbe
import javax.inject.Inject

/**
 * Injected bundle of the standalone DPI probe collaborators shared by the
 * diagnostics tool controllers.
 */
internal class DiagnosticsProbeDependencies
    @Inject
    constructor(
        val dnsIntegrityChecker: DnsIntegrityChecker,
        val dnsAvailabilitySurvey: DnsAvailabilitySurvey,
        val domainReachabilityScanner: DomainReachabilityScanner,
        val tcp16FatHeaderProbe: Tcp16FatHeaderProbe,
        val httpCompressionProber: HttpCompressionProber,
        val cidrWhitelistDetector: CidrWhitelistDetector,
        val ipv4WhitelistedSubnetDiscoverer: Ipv4WhitelistedSubnetDiscoverer,
        val rknLayeredProbePipeline: RknLayeredProbePipeline,
        val selfInfoFetcher: SelfInfoFetcher,
        val assetLoader: DpiAssetLoader,
        val tlsKeylogRunFinalizer: TlsKeylogRunFinalizer,
        val echTlsHandshake: EchTlsHandshake,
        val remoteDeviceAcceptance: DiagnosticsRemoteDeviceAcceptance,
    )
