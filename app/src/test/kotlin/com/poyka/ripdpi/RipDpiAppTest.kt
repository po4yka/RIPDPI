package com.poyka.ripdpi

import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.WorkManagerTaskExecutor
import com.poyka.ripdpi.data.runtime.ApplicationCoroutineScopeTerminator
import com.poyka.ripdpi.data.testing.LegacyProfileKeyStore
import com.poyka.ripdpi.diagnostics.DiagnosticsRetentionWorker
import com.poyka.ripdpi.subscription.SubscriptionAutoUpdateWorker
import dagger.hilt.android.internal.modules.ApplicationContextModule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.EmptyCoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RipDpiAppTerminationTest {
    @Test
    fun `application termination closes injected process scopes`() {
        val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val applicationIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val childCompleted = CompletableDeferred<Unit>()
        val child =
            applicationIoScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    childCompleted.complete(Unit)
                }
            }
        val application = RipDpiApp()
        application.applicationCoroutineScopeTerminator =
            ApplicationCoroutineScopeTerminator(applicationScope, applicationIoScope)

        application.onTerminate()

        assertTrue(child.isCompleted)
        assertTrue(childCompleted.isCompleted)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppWorkerFactoryTest {
    @Test
    fun `production graph registers app workers with the configured factory`() {
        val context = RuntimeEnvironment.getApplication()
        val app = RipDpiApp()
        DaggerRipDpiApp_HiltComponents_SingletonC
            .builder()
            .applicationContextModule(ApplicationContextModule(context))
            .build()
            .injectRipDpiApp(app)
        try {
            val factory = app.workManagerConfiguration.workerFactory
            val parameters = parameters(factory)
            val subscription = factory.createWorker(context, SubscriptionAutoUpdateWorker::class.java.name, parameters)
            assertTrue(
                "Subscription refresh must have a generated Hilt binding",
                subscription is SubscriptionAutoUpdateWorker,
            )
            val retention = factory.createWorker(context, DiagnosticsRetentionWorker::class.java.name, parameters)
            assertTrue(
                "Diagnostics retention must have a generated Hilt binding",
                retention is DiagnosticsRetentionWorker,
            )
            LegacyProfileKeyStore().use {
                assertEquals(
                    ListenableWorker.Result.success(),
                    runBlocking(Dispatchers.IO) { (retention as DiagnosticsRetentionWorker).doWork() },
                )
            }
        } finally {
            app.applicationCoroutineScopeTerminator.terminate()
        }
    }

    private fun parameters(factory: WorkerFactory): WorkerParameters {
        val executor = Executor(Runnable::run)
        return WorkerParameters(
            UUID.randomUUID(),
            Data.EMPTY,
            emptyList(),
            WorkerParameters.RuntimeExtras(),
            0,
            0,
            executor,
            EmptyCoroutineContext,
            WorkManagerTaskExecutor(executor),
            factory,
            ProgressUpdater { _, _, _ -> error("Factory creation must not execute work") },
            ForegroundUpdater { _, _, _ -> error("Factory creation must not execute work") },
        )
    }
}

class RipDpiAppDeviceEvidenceTest {
    @Test
    fun `records actual trim callback before trimming background caches`() {
        val calls = mutableListOf<String>()

        handleTrimMemoryCallback(
            level = ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            recordEvidence = { calls += "evidence:$it" },
            trimBackgroundCaches = { calls += "trim" },
        )

        assertEquals(listOf("evidence:${ComponentCallbacks2.TRIM_MEMORY_BACKGROUND}", "trim"), calls)
    }

    @Test
    fun `records unsupported callback without trimming caches`() {
        val calls = mutableListOf<String>()

        handleTrimMemoryCallback(
            level = Int.MAX_VALUE,
            recordEvidence = { calls += "evidence" },
            trimBackgroundCaches = { calls += "trim" },
        )

        assertEquals(listOf("evidence"), calls)
    }
}

class RipDpiAppLoggingTest {
    @Test
    fun `debug builds keep WorkManager verbose logging`() {
        assertEquals(Log.VERBOSE, workManagerMinimumLoggingLevel(isDebugBuild = true))
    }

    @Test
    fun `release builds suppress WorkManager info and debug logging`() {
        assertEquals(Log.WARN, workManagerMinimumLoggingLevel(isDebugBuild = false))
    }
}
