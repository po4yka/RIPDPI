package com.poyka.ripdpi.diagnostics.dpi

import android.content.Context
import com.poyka.ripdpi.core.RipDpiProxyBindings
import com.poyka.ripdpi.core.storage.resolveGeoDatabasePaths
import com.poyka.ripdpi.data.diagnostics.network.DiagnosticsHttpClientFactory
import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsNetworkScope
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsAvailabilitySurvey
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityChecker
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapSpoofingDetector
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqIntegrityProbe
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqQuicClient
import com.poyka.ripdpi.diagnostics.dpi.dns.loadDohProviderFilters
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsHandshake
import com.poyka.ripdpi.diagnostics.dpi.ech.NativeEchTlsHandshake
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.dpi.reach.HttpCompressionProber
import com.poyka.ripdpi.diagnostics.dpi.reach.OkHttpDomainReachabilityAttemptRunner
import com.poyka.ripdpi.diagnostics.dpi.reach.TlsKeylogRunFinalizer
import com.poyka.ripdpi.diagnostics.dpi.rkn.HttpClientRknTlsProbe
import com.poyka.ripdpi.diagnostics.dpi.rkn.OkHttpRknHttpProbe
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknLayeredProbePipeline
import com.poyka.ripdpi.diagnostics.dpi.rkn.SelfInfoFetcher
import com.poyka.ripdpi.diagnostics.dpi.subnet.CompositeSubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.EngineGeoIpSubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.Ipv4WhitelistedSubnetDiscoverer
import com.poyka.ripdpi.diagnostics.dpi.subnet.KnownDohProviderSubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.OkHttpSubnetAliveProbe
import com.poyka.ripdpi.diagnostics.dpi.subnet.OkHttpWebhostProbe
import com.poyka.ripdpi.diagnostics.dpi.subnet.RipeStatClient
import com.poyka.ripdpi.diagnostics.dpi.subnet.RuntimeSubnetMetadataLookup
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetsCache
import com.poyka.ripdpi.diagnostics.dpi.subnet.WebhostFarm
import com.poyka.ripdpi.diagnostics.dpi.tcp16.OkHttpTcp16RequestRunner
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ConfirmationRunner
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ControlDownload
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16FatHeaderProbe
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File

@Module
@InstallIn(ViewModelComponent::class)
object DpiDiagnosticsToolModule {
    @Provides
    fun provideDnsIntegrityChecker(
        @ApplicationContext context: Context,
        client: DoqQuicClient,
        assetLoader: DpiAssetLoader,
        proxyBindings: RipDpiProxyBindings,
    ): DnsIntegrityChecker =
        DnsIntegrityChecker(
            doqProbe = if (DpiDiagnosticsRuntimeFlags.includeQuic) DoqIntegrityProbe(client) else null,
            dohBootstrapDetector =
                DohBootstrapSpoofingDetector(
                    metadata =
                        CompositeSubnetMetadataLookup(
                            listOf(
                                EngineGeoIpSubnetMetadataLookup(
                                    bindings = proxyBindings,
                                    paths = resolveGeoDatabasePaths(context),
                                ),
                                RuntimeSubnetMetadataLookup(assetLoader.loadDohBootstrapSubnetMetadata()),
                                KnownDohProviderSubnetMetadataLookup(),
                            ),
                        ),
                    providers = assetLoader.loadDohProviderFilters(),
                ),
        )

    @Provides
    fun provideDoqQuicClient(bindings: NativeDoqQuicClientBindings): DoqQuicClient = NativeDoqQuicClient(bindings)

    @Provides
    fun provideNativeDoqQuicClientBindings(): NativeDoqQuicClientBindings = NativeDoqQuicClientNativeBindings()

    @Provides
    fun provideDnsAvailabilitySurvey(): DnsAvailabilitySurvey = DnsAvailabilitySurvey()

    @Provides
    fun provideTcp16ConfirmationRunner(
        tlsClientFactory: DiagnosticsHttpClientFactory,
        epochs: DiagnosticsNetworkEpochProvider,
        fingerprints: NetworkFingerprintProvider,
    ): Tcp16ConfirmationRunner =
        Tcp16ConfirmationRunner(
            scopeFactory = { DiagnosticsNetworkScope(epochs, fingerprints)::isCurrent },
            controlDownload = { Tcp16ControlDownload(tlsClientFactory.createClient()).measure() },
        )

    @Provides
    fun provideDomainReachabilityScanner(
        tlsClientFactory: DiagnosticsHttpClientFactory,
        confirmationRunner: Tcp16ConfirmationRunner,
    ): DomainReachabilityScanner =
        DomainReachabilityScanner(
            tlsClientStateProvider = tlsClientFactory::tlsClientState,
            attemptRunner =
                OkHttpDomainReachabilityAttemptRunner(
                    confirmationRunner = confirmationRunner,
                    clientBuilder = tlsClientFactory::createClient,
                )::invoke,
        )

    @Provides
    fun provideTcp16FatHeaderProbe(
        tlsClientFactory: DiagnosticsHttpClientFactory,
        confirmationRunner: Tcp16ConfirmationRunner,
    ): Tcp16FatHeaderProbe =
        Tcp16FatHeaderProbe(
            confirmationRunner = confirmationRunner,
            requestRunner = OkHttpTcp16RequestRunner.withClientBuilder(tlsClientFactory::createClient),
            tlsClientStateProvider = tlsClientFactory::tlsClientState,
        )

    @Provides
    fun provideRknLayeredProbePipeline(tlsClientFactory: DiagnosticsHttpClientFactory): RknLayeredProbePipeline =
        RknLayeredProbePipeline(
            tlsProbe = HttpClientRknTlsProbe(clientBuilder = tlsClientFactory::createClient),
            httpProbe = OkHttpRknHttpProbe(baseClient = tlsClientFactory.createClient()),
            tlsClientStateProvider = tlsClientFactory::tlsClientState,
        )

    @Provides
    fun provideHttpCompressionProber(tlsClientFactory: DiagnosticsHttpClientFactory): HttpCompressionProber =
        HttpCompressionProber(clientBuilder = tlsClientFactory::createClient)
}

@Module
@InstallIn(ViewModelComponent::class)
object DpichDiagnosticsToolModule {
    @Provides
    fun provideIpv4WhitelistedSubnetDiscoverer(
        @ApplicationContext context: Context,
        assetLoader: DpiAssetLoader,
        tlsClientFactory: DiagnosticsHttpClientFactory,
    ): Ipv4WhitelistedSubnetDiscoverer =
        Ipv4WhitelistedSubnetDiscoverer(
            asns = assetLoader.loadIpv4WhitelistAsns(),
            ripeStat = RipeStatClient(httpClient = tlsClientFactory.createClient()),
            cache = SubnetsCache(File(context.filesDir, "dpich/whitelisted_subnets_cache.json")),
            aliveProbe = OkHttpSubnetAliveProbe(httpClient = tlsClientFactory.createClient()),
        )

    @Provides
    fun provideWebhostFarm(tlsClientFactory: DiagnosticsHttpClientFactory): WebhostFarm =
        WebhostFarm(probe = OkHttpWebhostProbe(clientBuilder = tlsClientFactory::createClient))

    @Provides
    fun provideSelfInfoFetcher(tlsClientFactory: DiagnosticsHttpClientFactory): SelfInfoFetcher =
        SelfInfoFetcher(clientBuilder = tlsClientFactory::createClient)

    @Provides
    fun provideTlsKeylogRunFinalizer(): TlsKeylogRunFinalizer = TlsKeylogRunFinalizer()

    @Provides
    fun provideEchTlsHandshake(): EchTlsHandshake = NativeEchTlsHandshake()
}
