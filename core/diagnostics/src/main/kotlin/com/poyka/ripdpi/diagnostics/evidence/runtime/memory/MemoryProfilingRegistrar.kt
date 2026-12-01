package com.poyka.ripdpi.diagnostics.evidence.runtime.memory

import android.content.Context
import android.os.Build
import android.os.ProfilingManager
import android.os.ProfilingResult
import android.os.ProfilingTrigger
import androidx.annotation.RequiresApi
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactWriteStore
import com.poyka.ripdpi.data.runtime.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

interface MemoryProfilingRegistrar {
    fun register()
}

@Singleton
class DefaultMemoryProfilingRegistrar
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val artifactWriteStore: DiagnosticsArtifactWriteStore,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
    ) : MemoryProfilingRegistrar {
        override fun register() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
            val profilingManager = context.getSystemService(ProfilingManager::class.java) ?: return
            runCatching {
                val executor =
                    Executors.newSingleThreadExecutor { runnable ->
                        Thread(runnable, "ripdpi-profiling")
                    }
                profilingManager.registerForAllProfilingResults(executor, ::onProfilingResult)
                profilingManager.addProfilingTriggers(
                    listOf(
                        ProfilingTrigger
                            .Builder(ProfilingTrigger.TRIGGER_TYPE_OOM)
                            .setRateLimitingPeriodHours(RateLimitHours)
                            .build(),
                        ProfilingTrigger
                            .Builder(ProfilingTrigger.TRIGGER_TYPE_ANOMALY)
                            .setRateLimitingPeriodHours(RateLimitHours)
                            .build(),
                    ),
                )
            }.onFailure { error ->
                Logger.w(error, tag = LogTags.DIAGNOSTICS) { "Failed to register memory profiling triggers" }
            }
        }

        @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
        private fun onProfilingResult(result: ProfilingResult) {
            val event =
                profilingEvent(
                    timestampMs = System.currentTimeMillis(),
                    triggerType = result.triggerType,
                    success = result.errorCode == ProfilingResult.ERROR_NONE,
                    filePath = result.resultFilePath,
                    errorMessage = result.errorMessage,
                )
            applicationScope.launch {
                runCatching { artifactWriteStore.insertNativeSessionEvent(event) }
                    .onFailure { error ->
                        Logger.w(error, tag = LogTags.DIAGNOSTICS) { "Failed to persist profiling result event" }
                    }
            }
        }

        companion object {
            const val Source: String = "memory_profiling"

            private const val RateLimitHours: Int = 1

            fun profilingEvent(
                timestampMs: Long,
                triggerType: Int,
                success: Boolean,
                filePath: String?,
                errorMessage: String?,
            ): NativeSessionEventEntity =
                NativeSessionEventEntity(
                    id = "memory_profiling:$timestampMs:$triggerType",
                    sessionId = null,
                    source = Source,
                    level = if (success) "info" else "warn",
                    message =
                        if (success) {
                            "Captured memory profile (trigger=$triggerType) at ${filePath ?: "unknown"}"
                        } else {
                            "Memory profiling failed (trigger=$triggerType): ${errorMessage ?: "unknown error"}"
                        },
                    createdAt = timestampMs,
                    subsystem = "memory",
                )
        }
    }
