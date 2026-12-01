package com.poyka.ripdpi.service.runtime.coordinator

import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.lifecycle.permission.PermissionChangeEvent
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeSession
import com.poyka.ripdpi.service.session.HandoverAwareSession
import kotlinx.coroutines.CoroutineScope

internal typealias TelemetryJobReplacer = (suspend CoroutineScope.() -> Unit) -> Unit

internal class ServiceRuntimeModeHooks<TSession>(
    val serviceLabel: String,
    val startHooks: ServiceRuntimeStartHooks<TSession>,
    val stopHooks: ServiceRuntimeStopHooks<TSession>,
    val handoverHooks: ServiceRuntimeHandoverHooks<TSession>,
    val statusHooks: ServiceRuntimeStatusHooks,
    val permissionHooks: ServiceRuntimePermissionHooks = ServiceRuntimePermissionHooks(),
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession

internal class ServiceRuntimeStartHooks<TSession>(
    val createRuntimeSession: () -> TSession,
    val resolveInitialConnectionPolicy: suspend () -> ConnectionPolicyResolution,
    val applyActiveConnectionPolicy: suspend (TSession, ConnectionPolicyResolution, String, Long) -> Unit,
    val startResolvedRuntime: suspend (TSession, ConnectionPolicyResolution) -> RuntimeStartEvidence,
    val evidencePublication: RuntimeStartEvidencePublication<TSession>,
    val startModeTelemetryUpdates: (TelemetryJobReplacer) -> Unit,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession

internal class ServiceRuntimeStopHooks<TSession>(
    val stopModeRuntime: suspend (Boolean) -> Unit,
    val captureFinalTelemetry: suspend () -> Unit = {},
    val onAfterStopCleanup: (TSession?) -> Unit = {},
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession

internal class ServiceRuntimeHandoverHooks<TSession>(
    val resolveConnectionPolicy: suspend (NetworkFingerprint, String) -> ConnectionPolicyResolution,
    val restartAfterHandover: suspend (TSession, ConnectionPolicyResolution, Long) -> Unit,
    val classifyFailure: (Exception) -> FailureReason,
    val retainFailClosedAfterExhaustion: suspend () -> Boolean = { false },
    val reportRetainedHandoverFailure: ((FailureReason) -> Unit)? = null,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession

internal class ServiceRuntimeStatusHooks(
    val publishConnected: () -> Unit,
    val reportConnected: () -> Unit,
    val updateStatus: (ServiceStatus, FailureReason?) -> Unit,
    val classifyStartupFailure: (Exception) -> FailureReason,
    // Publishes an out-of-lock callback failure to status observers before the guarded stop runs.
    val reportCallbackFailure: (FailureReason) -> Unit,
)

internal class ServiceRuntimePermissionHooks(
    val onPermissionRevoked: suspend (runtimeId: String, PermissionChangeEvent) -> Unit = { _, _ -> },
)

internal class ServiceRuntimeSharedState<TSession>(
    val currentSession: () -> TSession?,
    val setRuntimeSession: (TSession?) -> Unit,
    val currentStatus: () -> ServiceStatus,
    val isStopping: () -> Boolean,
    val setStopping: (Boolean) -> Unit,
    val setHandoverRestarting: (Boolean) -> Unit,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession
