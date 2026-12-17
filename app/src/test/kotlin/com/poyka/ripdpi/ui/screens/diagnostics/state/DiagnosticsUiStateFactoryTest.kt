package com.poyka.ripdpi.ui.screens.diagnostics.state

import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.ResolverRecommendation
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchTrigger
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanTriggerType
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.ArchiveActionState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachMode
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.toProfileOptionUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.history.historyScanSession
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsApproachesUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsEventsUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsLiveUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsOverviewUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsScanUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsSessionsUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsShareUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsPerformanceUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsUiStateFactoryTest {
    private val support = DiagnosticsUiFactorySupport(ApplicationProvider.getApplicationContext())
    private val factory =
        DiagnosticsUiStateFactory(
            support = support,
            sessionDetailUiMapper = DiagnosticsSessionDetailUiFactory(support),
            resolver = DiagnosticsUiInputResolver(support),
            overviewFactory = DiagnosticsOverviewUiStateFactory(support),
            scanFactory = DiagnosticsScanUiStateFactory(support),
            liveFactory = DiagnosticsLiveUiStateFactory(support),
            sessionsFactory = DiagnosticsSessionsUiStateFactory(support),
            approachesFactory = DiagnosticsApproachesUiStateFactory(support),
            eventsFactory = DiagnosticsEventsUiStateFactory(support),
            shareFactory = DiagnosticsShareUiStateFactory(support),
            performanceFactory = DiagnosticsPerformanceUiStateFactory(com.poyka.ripdpi.platform.SystemAppClock),
        )

    @Test
    fun `bundled default profile uses localized title and custom names stay intact`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val bundled = DiagnosticProfile("default", "Default diagnostics", "bundled", 1, updatedAt = 0L)
        assertEquals(
            context.getString(com.poyka.ripdpi.R.string.diagnostics_profile_connectivity_title),
            support.toProfileOptionUiModel(bundled).name,
        )
        assertEquals(
            "My profile",
            support.toProfileOptionUiModel(bundled.copy(name = "My profile", source = "user")).name,
        )
        assertEquals(
            "My renamed bundled profile",
            support.toProfileOptionUiModel(bundled.copy(name = "My renamed bundled profile")).name,
        )
        assertEquals(
            "Other profile",
            support.toProfileOptionUiModel(bundled.copy(id = "other", name = "Other profile")).name,
        )
    }

    @Test
    fun `saved persona controls diagnostics disclosure after projection`() {
        val input = diagnosticsUiStateInput(emptyList())
        val guided =
            factory.buildUiState(
                input.copy(
                    settings =
                        input.settings
                            .toBuilder()
                            .setUiPersona("simple")
                            .build(),
                ),
            )
        val advanced =
            factory.buildUiState(
                input.copy(
                    settings =
                        input.settings
                            .toBuilder()
                            .setUiPersona("advanced")
                            .build(),
                ),
            )
        assertEquals("simple", guided.toScreenUiState().uiPersona)
        assertEquals("advanced", advanced.toScreenUiState().uiPersona)
    }

    @Test
    fun `scan has no results from another profile while overview retains the latest session`() {
        val latest = historyScanSession().copy(profileId = "profile-a")
        val input =
            diagnosticsUiStateInput(listOf(latest)).copy(
                profiles =
                    listOf(
                        readableProfile("profile-a", "Profile A"),
                        readableProfile("profile-b", "Profile B"),
                    ),
                selectedProfileId = "profile-b",
            )

        val state = factory.buildUiState(input)

        assertEquals(latest.id, state.overview.latestSession?.id)
        assertNull(state.scan.latestSession)
        assertEquals(emptyList<DiagnosticsProbeResultUiModel>(), state.scan.latestResults)
        assertNull(state.scan.resolverRecommendation)
        assertNull(state.scan.strategyProbeReport)
    }

    @Test
    fun `resolver recommendation is offered only for a session measured on the current network`() {
        val session =
            historyScanSession(
                report =
                    DiagnosticsSessionProjection(
                        resolverRecommendation =
                            ResolverRecommendation(
                                triggerOutcome = "dns_sinkhole_substitution",
                                selectedResolverId = "cloudflare",
                                selectedProtocol = "doh",
                                selectedEndpoint = "https://cloudflare-dns.com/dns-query",
                                rationale = "Use encrypted DNS",
                                persistable = true,
                            ),
                    ),
            ).copy(networkScopeKey = "network-a")
        val input =
            diagnosticsUiStateInput(listOf(session)).copy(
                profiles = listOf(readableProfile("default", "Default")),
                selectedProfileId = "default",
            )

        assertNotNull(
            factory.buildUiState(input.copy(currentNetworkScopeKey = "network-a")).scan.resolverRecommendation,
        )
        assertNull(factory.buildUiState(input.copy(currentNetworkScopeKey = "network-b")).scan.resolverRecommendation)
        assertNull(factory.buildUiState(input.copy(currentNetworkScopeKey = null)).scan.resolverRecommendation)
    }

    @Test
    fun `profile whose request did not decode is hidden and never becomes the default`() {
        val input =
            diagnosticsUiStateInput(emptyList()).copy(
                profiles =
                    listOf(
                        DiagnosticProfile("legacy", "Legacy", "bundled", 1, request = null, updatedAt = 0L),
                        readableProfile("profile-b", "Profile B"),
                    ),
            )

        val resolved = DiagnosticsUiInputResolver(support).resolve(input, emptyList())

        assertEquals(listOf("profile-b"), resolved.visibleProfiles.map { it.id })
        assertEquals("profile-b", resolved.activeProfile?.id)
        assertEquals(1, resolved.omittedProfileCount)
    }

    @Test
    fun `scan without an available profile does not borrow history results`() {
        val state = factory.buildUiState(diagnosticsUiStateInput(listOf(historyScanSession())))

        assertNotNull(state.overview.latestSession)
        assertNull(state.scan.latestSession)
        assertEquals(emptyList<DiagnosticsProbeResultUiModel>(), state.scan.latestResults)
    }

    @Test
    fun `scan selects matching history even when a different profile is newer`() {
        val matching = historyScanSession(id = "matching").copy(profileId = "profile-b")
        val latest = historyScanSession(id = "newer").copy(profileId = "profile-a")
        val state =
            factory.buildUiState(
                diagnosticsUiStateInput(listOf(latest, matching)).copy(
                    profiles = listOf(readableProfile("profile-b", "Profile B")),
                    selectedProfileId = "profile-b",
                ),
            )

        assertEquals(matching.id, state.scan.latestSession?.id)
        assertEquals(1, state.scan.latestResults.size)
        assertEquals(latest.id, state.overview.latestSession?.id)
    }

    @Test
    fun `overview exposes recent background automatic probe when newer than manual sessions`() {
        val uiState =
            factory.buildUiState(
                input =
                    diagnosticsUiStateInput(
                        sessions =
                            listOf(
                                historyScanSession(
                                    id = "scan-auto",
                                    summary = "Automatic probe summary",
                                    startedAt = 10L,
                                    finishedAt = 20L,
                                    launchOrigin = DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND,
                                    launchTrigger =
                                        DiagnosticsScanLaunchTrigger(
                                            type = DiagnosticsScanTriggerType.POLICY_HANDOVER,
                                            classification = "transport_switch",
                                            occurredAt = 9L,
                                            currentFingerprintHash = "fingerprint-b",
                                        ),
                                ),
                            ),
                    ),
            )

        val callout = requireNotNull(uiState.overview.recentAutomaticProbe)
        assertEquals("Automatic probe summary", callout.summary)
        assertNotNull(callout.detail)
    }

    @Test
    fun `overview omits recent automatic probe callout for manual only history`() {
        val uiState =
            factory.buildUiState(
                input =
                    diagnosticsUiStateInput(
                        sessions =
                            listOf(
                                historyScanSession(
                                    id = "scan-manual",
                                    summary = "Manual scan",
                                    launchOrigin = DiagnosticsScanLaunchOrigin.USER_INITIATED,
                                ),
                            ),
                    ),
            )

        assertNull(uiState.overview.recentAutomaticProbe)
    }

    @Test
    fun `overview suppresses background automatic probe callout when newer manual session exists`() {
        val uiState =
            factory.buildUiState(
                input =
                    diagnosticsUiStateInput(
                        sessions =
                            listOf(
                                historyScanSession(
                                    id = "scan-manual",
                                    summary = "Manual scan",
                                    startedAt = 30L,
                                    finishedAt = 40L,
                                    launchOrigin = DiagnosticsScanLaunchOrigin.USER_INITIATED,
                                ),
                                historyScanSession(
                                    id = "scan-auto",
                                    summary = "Automatic probe summary",
                                    startedAt = 10L,
                                    finishedAt = 20L,
                                    launchOrigin = DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND,
                                    launchTrigger =
                                        DiagnosticsScanLaunchTrigger(
                                            type = DiagnosticsScanTriggerType.POLICY_HANDOVER,
                                            classification = "transport_switch",
                                        ),
                                ),
                            ),
                    ),
            )

        assertNull(uiState.overview.recentAutomaticProbe)
    }
}

private fun diagnosticsUiStateInput(sessions: List<com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession>) =
    DiagnosticsUiStateInput(
        profiles = emptyList(),
        settings = AppSettingsSerializer.defaultValue,
        progress = null,
        sessions = sessions,
        approachStats = emptyList(),
        snapshots = emptyList(),
        contexts = emptyList(),
        currentTelemetry = null,
        telemetry = emptyList(),
        nativeEvents = emptyList(),
        activeConnectionSession = null,
        liveSnapshots = emptyList(),
        liveContexts = emptyList(),
        liveTelemetry = emptyList(),
        liveNativeEvents = emptyList(),
        exports = emptyList(),
        rememberedPolicies = emptyList(),
        activeConnectionPolicy = null,
        serviceStatus = com.poyka.ripdpi.data.status.AppStatus.Halted,
        selectedSectionRequest = DiagnosticsSection.Dashboard,
        selectedProfileId = null,
        selectedApproachMode = DiagnosticsApproachMode.Profiles,
        selectedProbe = null,
        selectedEventId = null,
        sessionSearch = "",
        eventSource = null,
        eventSeverity = null,
        eventSearch = "",
        eventAutoScroll = true,
        selectedSessionDetail = null,
        selectedStrategyProbeCandidate = null,
        selectedApproachDetail = null,
        sensitiveSessionDetailsVisible = false,
        archiveActionState = ArchiveActionState(),
        scanStartedAt = null,
        activeScanPathMode = null,
    )

private fun readableProfile(
    id: String,
    name: String,
) = DiagnosticProfile(
    id = id,
    name = name,
    source = "bundled",
    version = 1,
    request = DiagnosticsProfileProjection(kind = ScanKind.CONNECTIVITY, family = DiagnosticProfileFamily.GENERAL),
    updatedAt = 0L,
)
