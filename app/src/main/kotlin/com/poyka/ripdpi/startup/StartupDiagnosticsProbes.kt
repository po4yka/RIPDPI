package com.poyka.ripdpi.startup

import com.poyka.ripdpi.backup.ResetEventRecorder
import com.poyka.ripdpi.core.detection.pipeline.DetectionObservationStarter
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.LastExitInspector
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.MemoryProfilingRegistrar
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceStartupReconciler
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Groups the startup-diagnostics singletons so they can be injected as a
 * single constructor parameter in [AppStartupInitializer], keeping the
 * constructor below the detekt LongParameterList threshold.
 */
@Singleton
class StartupDiagnosticsProbes
    @Inject
    constructor(
        val settingsRepository: AppSettingsRepository,
        val detectionObservationStarter: DetectionObservationStarter,
        val lastExitInspector: LastExitInspector,
        val memoryProfilingRegistrar: MemoryProfilingRegistrar,
        val remoteDeviceAcceptanceStartupReconciler: RemoteDeviceAcceptanceStartupReconciler,
        val resetEventRecorder: ResetEventRecorder,
    )
