package com.poyka.ripdpi.benchmark

import android.os.Build
import android.os.Bundle
import android.os.Trace
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.connection.profiles.ProfileUtilityActions
import com.poyka.ripdpi.ui.screens.connection.profiles.ProfileUtilityScreen
import com.poyka.ripdpi.ui.screens.diagnostics.logs.LogsRoute
import com.poyka.ripdpi.ui.screens.diagnostics.logs.LogsViewModel
import com.poyka.ripdpi.ui.screens.status.MainViewModel
import com.poyka.ripdpi.ui.screens.status.pause.StatusPauseViewModel
import com.poyka.ripdpi.ui.shell.RipDpiNavHost
import com.poyka.ripdpi.ui.shell.RipDpiNavHostLaunchRequests
import com.poyka.ripdpi.ui.testing.ripDpiAutomationTreeRoot
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/** A deterministic driver around production screens. It never starts a service or a probe. */
@AndroidEntryPoint
class ResponsivenessActivity : ComponentActivity() {
    @Inject lateinit var serviceStateStore: ServiceStateStore

    private val eventReads = AtomicLong()
    private val catalogReads = AtomicLong()
    private val eventValues = List(RuntimeEventCount, ::runtimeEvent)
    private val events = CountingEvents(eventValues, eventReads)
    private var tick by mutableIntStateOf(0)
    private var phase by mutableStateOf("preparing")
    private var catalog by mutableStateOf(catalogInput(100, catalogReads))
    private lateinit var logsViewModel: LogsViewModel
    private lateinit var workload: String
    private lateinit var sourceToken: String
    private val isLogs: Boolean get() = workload == "logs" || workload == "logs_fresh"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        workload = requireNotNull(intent.getStringExtra("workload"))
        require(workload in setOf("logs", "logs_fresh", "catalog", "telemetry"))
        sourceToken = requireNotNull(intent.getStringExtra("source"))
        require(sourceToken.matches(Regex("[0-9a-f]{40}")) && sourceToken.startsWith(BuildConfig.GIT_COMMIT)) {
            "The requested source must match the installed benchmark APK"
        }
        val size = intent.getIntExtra("size", 100)
        require(size in setOf(100, 1000, 5000))
        catalog = catalogInput(size, catalogReads)
        logsViewModel = ViewModelProvider(this)[LogsViewModel::class.java]
        serviceStateStore.updateTelemetry(snapshot(0))
        setContent {
            RipDpiTheme {
                Column(Modifier.fillMaxSize().safeDrawingPadding().ripDpiAutomationTreeRoot()) {
                    DriverControls()
                    Workload(Modifier.weight(1f))
                }
            }
        }
        lifecycleScope.launch {
            // Telemetry becomes ready only after Settings navigation and the Home stop timeout.
            if (workload == "telemetry") return@launch
            withTimeout(10_000) {
                if (isLogs) logsViewModel.uiState.first { it.logs.size == RuntimeEventCount }
            }
            phase = "ready"
        }
    }

    @Composable
    private fun DriverControls() {
        // Fixed test labels are driver metadata, outside the product's locale resources.
        Text(
            text = "$workload/$phase/tick=$tick/size=${catalog.profiles.size}",
            modifier = Modifier.ripDpiTestTag("responsiveness-status"),
        )
        Button(
            onClick = ::runBurst,
            enabled = phase == "ready",
            modifier = Modifier.ripDpiTestTag("responsiveness-run"),
        ) { Text("Run deterministic burst") }
    }

    @Composable
    private fun Workload(modifier: Modifier) {
        when (workload) {
            "logs", "logs_fresh" -> {
                LogsRoute(
                    onBack = {},
                    onSaveLogs = {},
                    onShareSupportBundle = {},
                    modifier = modifier,
                    viewModel = logsViewModel,
                )
            }

            "catalog" -> {
                ProfileUtilityScreen(
                    state = catalog,
                    onBack = {},
                    actions = ProfileUtilityActions({ _, _, _ -> }, {}, {}, {}, {}, {}, {}),
                    modifier = modifier,
                )
            }

            "telemetry" -> {
                var pendingRoute by remember { mutableStateOf<String?>(Route.Settings.stableRoute) }
                RipDpiNavHost(
                    mainViewModel = ViewModelProvider(this)[MainViewModel::class.java],
                    pauseViewModel = ViewModelProvider(this)[StatusPauseViewModel::class.java],
                    modifier = modifier,
                    launchRequests =
                        RipDpiNavHostLaunchRequests(
                            launchRouteRequested = pendingRoute,
                            onLaunchRouteHandled = {
                                pendingRoute = null
                                lifecycleScope.launch {
                                    // Home streams use WhileSubscribed(5_000); expire them before measurement.
                                    delay(6_500)
                                    phase = "ready"
                                }
                            },
                        ),
                )
            }
        }
    }

    private fun runBurst() {
        check(phase == "ready")
        phase = "running"
        eventReads.set(0)
        catalogReads.set(0)
        lifecycleScope.launch {
            val observedTicks = mutableSetOf<Int>()
            // This acknowledges store delivery, not completion of downstream log/UI processing.
            val observer =
                if (workload != "catalog") {
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        serviceStateStore.telemetry.collect { snapshot ->
                            snapshot.proxyTelemetry.totalSessions.toInt().takeIf { it in 1..CounterTicks }?.let(
                                observedTicks::add,
                            )
                        }
                    }
                } else {
                    null
                }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Trace.beginAsyncSection("RIPDPI:counterBurst", 1)
            }
            try {
                repeat(CounterTicks) { index ->
                    tick = index + 1
                    Trace.beginSection("RIPDPI:counterDispatch")
                    try {
                        if (workload == "catalog") {
                            // Change an independent input while retaining the exact catalog instance.
                            catalog = catalog.copy(probeUrl = "https://benchmark.invalid/check?tick=$tick")
                        } else {
                            serviceStateStore.updateTelemetry(snapshot(tick))
                        }
                    } finally {
                        Trace.endSection()
                    }
                    delay(CounterTickMillis)
                }
                if (workload !=
                    "catalog"
                ) {
                    check(observedTicks.size == CounterTicks) { "Store missed counter ticks: $observedTicks" }
                }
                val counterReads = eventReads.get()
                if (isLogs) {
                    serviceStateStore.updateTelemetry(snapshot(tick, terminal = true))
                    withTimeout(10_000) {
                        logsViewModel.uiState.first { state ->
                            state.logs.size == RuntimeEventCount &&
                                state.logs.any { it.message.contains("Benchmark event $RuntimeEventCount") }
                        }
                    }
                }
                if (workload == "telemetry") {
                    withTimeout(10_000) {
                        ViewModelProvider(this@ResponsivenessActivity)[MainViewModel::class.java].uiState.first {
                            it.xrayProviderSnapshot?.lastPingRttMs == CounterTicks.toLong()
                        }
                    }
                }
                Log.i(
                    "RipDpiResponsiveness",
                    "source=$sourceToken workload=$workload size=${catalog.profiles.size} " +
                        "ticks=$tick storeObservedTicks=${observedTicks.size} " +
                        "catalogElementReads=${catalogReads.get()} " +
                        "counterEventReads=$counterReads finalEventReads=${eventReads.get()} " +
                        "outputRows=${logsViewModel.uiState.value.logs.size}",
                )
                phase = "done"
            } finally {
                observer?.cancel()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Trace.endAsyncSection("RIPDPI:counterBurst", 1)
                }
            }
        }
    }

    private fun snapshot(
        counter: Int,
        terminal: Boolean = false,
    ): ServiceTelemetrySnapshot =
        ServiceTelemetrySnapshot(
            proxyTelemetry =
                NativeRuntimeSnapshot(
                    source = "proxy",
                    totalSessions = counter.toLong(),
                    capturedAt = FixtureEpochMillis + counter,
                    nativeEvents =
                        if (terminal) {
                            CountingEvents(List(RuntimeEventCount + 1, ::runtimeEvent), eventReads)
                        } else if (workload == "logs_fresh") {
                            // Fresh equal lists reproduce decoded polling snapshots. Reads include equality work.
                            CountingEvents(eventValues.map { it.copy() }, eventReads)
                        } else {
                            events
                        },
                ),
            xrayProviderSnapshot =
                if (workload == "telemetry") {
                    XrayProviderSnapshot(lastPingRttMs = counter.toLong(), capturedAt = FixtureEpochMillis + counter)
                } else {
                    null
                },
            updatedAt = FixtureEpochMillis + counter,
        )
}
