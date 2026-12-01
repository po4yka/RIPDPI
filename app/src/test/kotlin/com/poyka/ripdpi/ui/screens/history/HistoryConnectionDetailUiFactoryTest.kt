package com.poyka.ripdpi.ui.screens.history

import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionDetail
import com.poyka.ripdpi.diagnostics.domain.RememberedPolicyApplicationAudit
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsTone
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsUiFormatter
import com.poyka.ripdpi.ui.screens.diagnostics.state.label
import com.poyka.ripdpi.ui.screens.diagnostics.state.summary
import com.poyka.ripdpi.ui.screens.diagnostics.state.testDiagnosticsUiCoreSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot as DiagnosticContextEntity
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot as NetworkSnapshotEntity

@RunWith(RobolectricTestRunner::class)
class HistoryConnectionDetailUiFactoryTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val factory =
        HistoryConnectionDetailUiFactory(
            stringResolver = AndroidStringResolver(ApplicationProvider.getApplicationContext()),
            coreSupport = testDiagnosticsUiCoreSupport(),
        )

    @Test
    fun `Chinese history titles translate known states and preserve stored keys`() {
        val factory = localizedFactory(Locale.SIMPLIFIED_CHINESE)
        mapOf(
            "Running" to "运行中",
            "FAILED" to "失败",
            "Stopped" to "已停止",
            "Halted" to "已停止",
            "Reconnecting" to "重新连接中",
        ).forEach { (state, label) ->
            val session = historyConnectionSession(state = state)
            val row = factory.toConnectionRowUiModel(session)
            assertEquals("VPN $label", row.title)
            assertEquals(state, row.connectionState)
            assertEquals(state, session.connectionState)
            assertEquals(
                row.title,
                factory
                    .toConnectionDetail(
                        DiagnosticConnectionDetail(session, emptyList(), emptyList(), emptyList(), emptyList()),
                    ).session.title,
            )
        }
    }

    @Test
    fun `unknown history state retains its exact spelling in every language`() {
        val state = "CustomStage_v2"
        listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE).forEach { locale ->
            val row = localizedFactory(locale).toConnectionRowUiModel(historyConnectionSession(state = state))
            assertEquals("VPN $state", row.title)
            assertEquals(state, row.connectionState)
        }
    }

    @Test
    fun `English history state keeps its familiar wording`() {
        val factory = localizedFactory(Locale.ENGLISH)
        listOf("Running", "Failed", "Stopped", "Halted", "Reconnecting").forEach { state ->
            assertEquals(
                "VPN ${state.lowercase(Locale.ROOT)}",
                factory.toConnectionRowUiModel(historyConnectionSession(state = state)).title,
            )
        }
    }

    private fun localizedFactory(locale: Locale): HistoryConnectionDetailUiFactory {
        val localizedContext =
            context.createConfigurationContext(
                Configuration(context.resources.configuration).apply {
                    setLocale(locale)
                },
            )
        val strings = AndroidStringResolver(localizedContext)
        return HistoryConnectionDetailUiFactory(
            strings,
            DiagnosticsUiCoreSupport(DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()), strings),
        )
    }

    @Test
    fun `connection history conceals legacy network addresses without a details toggle`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = AndroidStringResolver(context)
        val realFactory =
            HistoryConnectionDetailUiFactory(
                stringResolver = strings,
                coreSupport =
                    DiagnosticsUiCoreSupport(
                        DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()),
                        strings,
                    ),
            )
        val original = historySnapshot(connectionSessionId = "connection-1")
        val legacy =
            original.copy(
                snapshot =
                    requireNotNull(original.snapshot).copy(
                        privateDnsMode = "resolver.private.example",
                        dnsServers = listOf("192.0.2.53", "198.51.100.53"),
                        publicIp = "203.0.113.7",
                    ),
            )
        val detail =
            realFactory.toConnectionDetail(
                DiagnosticConnectionDetail(
                    session = historyConnectionSession(),
                    snapshots = listOf(legacy),
                    contexts = emptyList(),
                    telemetry = emptyList(),
                    events = emptyList(),
                ),
            )
        val fields =
            detail.snapshots
                .single()
                .fields
                .associate { it.label to it.value }

        assertEquals("Hidden (2)", fields["DNS"])
        assertEquals("Hidden", fields["Private DNS"])
        assertEquals("Hidden", fields["Public IP"])
        assertEquals("Unknown", fields["Validated"])
        assertEquals("Unknown", fields["Captive portal"])
        assertTrue(fields.values.none { it.contains("192.0.2.53") || it.contains("resolver.private.example") })
    }

    @Test
    fun `connection history distinguishes legacy Private DNS placeholder from observed off`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = AndroidStringResolver(context)
        val realFactory =
            HistoryConnectionDetailUiFactory(
                stringResolver = strings,
                coreSupport = DiagnosticsUiCoreSupport(DiagnosticsUiFormatter(context), strings),
            )
        val original = historySnapshot(connectionSessionId = "connection-1")
        val snapshot = requireNotNull(original.snapshot)
        val detail =
            realFactory.toConnectionDetail(
                DiagnosticConnectionDetail(
                    session = historyConnectionSession(),
                    snapshots =
                        listOf("system", "off").map { mode ->
                            original.copy(snapshot = snapshot.copy(privateDnsMode = mode))
                        },
                    contexts = emptyList(),
                    telemetry = emptyList(),
                    events = emptyList(),
                ),
            )

        assertEquals(
            listOf("Unknown", "off"),
            detail.snapshots.map { it.fields.single { field -> field.label == "Private DNS" }.value },
        )
    }

    @Test
    fun `connection history explains values redacted before storage`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val strings = AndroidStringResolver(context)
        val realFactory =
            HistoryConnectionDetailUiFactory(
                stringResolver = strings,
                coreSupport =
                    DiagnosticsUiCoreSupport(
                        DiagnosticsUiFormatter(RuntimeEnvironment.getApplication()),
                        strings,
                    ),
            )
        val original = historySnapshot(connectionSessionId = "connection-1")
        val stored =
            original.copy(
                snapshot =
                    requireNotNull(original.snapshot).copy(
                        dnsServers = listOf("redacted", "redacted"),
                        privateDnsMode = "redacted",
                        publicIp = "redacted",
                    ),
            )
        val detail =
            realFactory.toConnectionDetail(
                DiagnosticConnectionDetail(
                    session = historyConnectionSession(),
                    snapshots = listOf(stored),
                    contexts = emptyList(),
                    telemetry = emptyList(),
                    events = emptyList(),
                ),
            )
        val fields =
            detail.snapshots
                .single()
                .fields
                .associate { it.label to it.value }

        assertEquals("Redacted (not stored) · Hidden (2)", fields["DNS"])
        assertEquals("Redacted (not stored)", fields["Private DNS"])
        assertEquals("Redacted (not stored)", fields["Public IP"])
    }

    @Test
    fun `connection detail maps highlights dedupes contexts and ignores malformed payloads`() {
        val detail =
            factory.toConnectionDetail(
                DiagnosticConnectionDetail(
                    session = historyConnectionSession(finishedAt = null, health = "degraded"),
                    snapshots =
                        listOf(
                            historySnapshot(connectionSessionId = "connection-1"),
                            NetworkSnapshotEntity(
                                id = "broken",
                                sessionId = null,
                                connectionSessionId = "connection-1",
                                snapshotKind = "passive",
                                payloadJson = "{broken",
                                capturedAt = 1L,
                            ),
                        ),
                    contexts =
                        listOf(
                            historyContext(id = "context-1", connectionSessionId = "connection-1"),
                            historyContext(id = "context-2", connectionSessionId = "connection-1"),
                            DiagnosticContextEntity(
                                id = "broken",
                                sessionId = null,
                                connectionSessionId = "connection-1",
                                contextKind = "post_scan",
                                payloadJson = "{broken",
                                capturedAt = 1L,
                            ),
                        ),
                    telemetry = listOf(historyTelemetry(connectionSessionId = "connection-1", createdAt = 999L)),
                    events = listOf(historyEvent(connectionSessionId = "connection-1")),
                ),
            )

        assertEquals("connection-1", detail.session.id)
        assertEquals(DiagnosticsTone.Warning, detail.session.tone)
        assertTrue(detail.highlights.any { it.label == "Failure class" && it.value == "dns_tampering" })
        assertTrue(detail.highlights.any { it.label == "Strategy" && it.value == "Hostfake · QUIC burst" })
        assertTrue(detail.highlights.any { it.label == "Retries" && it.value == "3" })
        val rtt = detail.highlights.single { it.label == context.getString(R.string.diagnostics_metric_rtt_band) }
        assertEquals(context.getString(R.string.measurement_rtt_band), rtt.explanation)
        val tx = detail.highlights.single { it.label == context.getString(R.string.diagnostics_metric_tx) }
        assertEquals(context.getString(R.string.measurement_byte_total), tx.explanation)
        assertEquals(context.getString(R.string.measurement_session_total), tx.scopeLabel)
        val errors = detail.highlights.single { it.label == context.getString(R.string.diagnostics_metric_errors) }
        assertEquals(context.getString(R.string.measurement_session_total), errors.scopeLabel)

        assertEquals(1, detail.snapshots.size)
        assertEquals(5, detail.contextGroups.size)
        assertTrue(
            detail.contextGroups.any { group ->
                group.fields.any { it.value == context.getString(R.string.diagnostics_local_not_collected) }
            },
        )
        assertEquals("Field telemetry", detail.contextGroups.last().title)
        assertTrue(
            detail.contextGroups
                .last()
                .fields
                .any { it.label == "Network fingerprint" },
        )
        assertEquals(1, detail.events.size)
    }

    @Test
    fun `connection row derives summary and duration metrics`() {
        val row =
            factory.toConnectionRowUiModel(
                historyConnectionSession(
                    state = "Failed",
                    mode = "Proxy",
                    health = "healthy",
                    failureMessage = "Socket closed",
                    startedAt = 0L,
                    finishedAt = 125_000L,
                    updatedAt = 125_000L,
                ),
            )

        assertEquals("Proxy failed", row.title)
        assertEquals("Socket closed", row.summary)
        assertTrue(row.metrics.any { it.label == "Duration" && it.value == "2m 5s" })
        assertEquals(DiagnosticsTone.Negative, row.tone)
    }

    @Test
    fun `connection row shows readable end reason and network instead of stored codes`() {
        val session = historyConnectionSession(state = "Stopped").copy(endedReason = "process_exit:stopped")

        val row = factory.toConnectionRowUiModel(session)
        val plainStop = factory.toConnectionRowUiModel(session.copy(endedReason = "stopped"))

        assertEquals("Stopped when the app process ended", row.summary)
        assertTrue(row.subtitle.startsWith("Wi-Fi · "))
        // A plain stop has nothing to add to the title and subtitle.
        assertEquals(null, plainStop.summary)
        // An unrecognized code keeps its exact text.
        assertEquals("legacy_code", factory.toConnectionRowUiModel(session.copy(endedReason = "legacy_code")).summary)
    }

    @Test
    fun `running connection row shows duration in progress and no repeated summary`() {
        val row =
            factory.toConnectionRowUiModel(
                historyConnectionSession(
                    state = "Running",
                    startedAt = 0L,
                    finishedAt = null,
                    updatedAt = 0L,
                    endedReason = null,
                ),
            )

        assertEquals(null, row.summary)
        assertEquals("In progress", row.metrics.single { it.label == "Duration" }.value)
    }

    @Test
    fun `connection detail adds remembered policy audit section and row badge`() {
        val row =
            factory.toConnectionRowUiModel(
                historyConnectionSession(
                    rememberedPolicyAudit =
                        RememberedPolicyApplicationAudit(
                            matchedFingerprintHash = "abcdef0123456789fedcba9876543210",
                            source = RememberedNetworkPolicySource.AUTOMATIC_PROBING_BACKGROUND,
                            appliedByExactMatch = true,
                            previousSuccessCount = 4,
                            previousFailureCount = 1,
                            previousConsecutiveFailureCount = 0,
                        ),
                ),
            )
        val detail =
            factory.toConnectionDetail(
                DiagnosticConnectionDetail(
                    session =
                        historyConnectionSession(
                            rememberedPolicyAudit =
                                RememberedPolicyApplicationAudit(
                                    matchedFingerprintHash = "abcdef0123456789fedcba9876543210",
                                    source = RememberedNetworkPolicySource.AUTOMATIC_PROBING_BACKGROUND,
                                    appliedByExactMatch = true,
                                    previousSuccessCount = 4,
                                    previousFailureCount = 1,
                                    previousConsecutiveFailureCount = 0,
                                ),
                        ),
                    snapshots = emptyList(),
                    contexts = emptyList(),
                    telemetry = emptyList(),
                    events = emptyList(),
                ),
            )

        assertEquals("Remembered policy", row.rememberedPolicyBadge)
        assertTrue(detail.contextGroups.any { it.title == "Remembered policy" })
        val rememberedGroup = detail.contextGroups.first { it.title == "Remembered policy" }
        assertTrue(rememberedGroup.fields.any { it.label == "Source" && it.value == "Automatic probing (background)" })
        assertTrue(rememberedGroup.fields.any { it.label == "Match reason" && it.value == "Exact network match" })
        assertTrue(rememberedGroup.fields.any { it.label == "Matched fingerprint" && it.value == "abcdef...3210" })
        assertTrue(rememberedGroup.fields.any { it.label == "Previous successes" && it.value == "4" })
        assertTrue(rememberedGroup.fields.any { it.label == "Previous failures" && it.value == "1" })
    }
}
