package com.poyka.ripdpi.ui.screens.diagnostics.logs

import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.ui.feature.logs.LogAggregatorUseCase
import com.poyka.ripdpi.ui.feature.logs.LogEntry
import com.poyka.ripdpi.ui.feature.logs.LogEntryMapper
import com.poyka.ripdpi.ui.feature.logs.LogSeverity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

class LogsViewModelDependencies
    @Inject
    constructor(
        val serviceStateStore: ServiceStateStore,
        val diagnosticsTimelineSource: DiagnosticsTimelineSource,
        val logEntryMapper: LogEntryMapper,
        val logAggregatorUseCase: LogAggregatorUseCase,
        val serviceEventObserver: LogsServiceEventObserver,
        val dispatchers: AppCoroutineDispatchers,
        val clock: AppClock,
    )

class LogsServiceEventObserver
    @Inject
    constructor(
        private val logEntryMapper: LogEntryMapper,
        private val clock: AppClock,
    ) {
        fun observe(
            scope: CoroutineScope,
            serviceStateStore: ServiceStateStore,
            appendServiceEntry: (LogEntry) -> Unit,
        ) {
            observeStatusTransitions(scope, serviceStateStore, appendServiceEntry)
            observeFailures(scope, serviceStateStore, appendServiceEntry)
        }

        private fun observeStatusTransitions(
            scope: CoroutineScope,
            serviceStateStore: ServiceStateStore,
            appendServiceEntry: (LogEntry) -> Unit,
        ) {
            scope.launch {
                var previousStatus: Pair<AppStatus, Mode>? = null
                serviceStateStore.status.collect { currentStatus ->
                    val lastStatus = previousStatus
                    previousStatus = currentStatus
                    if (lastStatus == null || lastStatus == currentStatus) return@collect

                    when {
                        currentStatus.first == AppStatus.Running -> {
                            appendServiceEntry(
                                serviceLifecycleEntry(currentStatus.second, started = true, LogSeverity.Info),
                            )
                        }

                        lastStatus.first == AppStatus.Running && currentStatus.first == AppStatus.Halted -> {
                            appendServiceEntry(
                                serviceLifecycleEntry(lastStatus.second, started = false, LogSeverity.Info),
                            )
                        }
                    }
                }
            }
        }

        private fun observeFailures(
            scope: CoroutineScope,
            serviceStateStore: ServiceStateStore,
            appendServiceEntry: (LogEntry) -> Unit,
        ) {
            scope.launch {
                serviceStateStore.events.collect { event ->
                    when (event) {
                        is ServiceEvent.Failed -> appendServiceEntry(failureEntry(event.sender, event.reason))
                        is ServiceEvent.PermissionRevoked -> Unit
                    }
                }
            }
        }

        private fun serviceLifecycleEntry(
            mode: Mode,
            started: Boolean,
            severity: LogSeverity,
        ): LogEntry =
            logEntryMapper.serviceLifecycleEntry(
                mode = mode,
                started = started,
                severity = severity,
                createdAtMs = clock.wallMillis(),
            )

        private fun failureEntry(
            sender: Sender,
            reason: FailureReason,
        ): LogEntry =
            logEntryMapper.failureEntry(
                sender = sender,
                reason = reason,
                createdAtMs = clock.wallMillis(),
            )
    }
