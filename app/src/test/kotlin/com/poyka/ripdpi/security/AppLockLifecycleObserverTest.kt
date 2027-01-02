package com.poyka.ripdpi.security

import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.poyka.ripdpi.platform.SystemAppClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AppLockLifecycleObserverTest {
    @Test
    fun `moving wall clock backward does not defer relock`() =
        runTest(UnconfinedTestDispatcher()) {
            val observer = AppLockLifecycleObserver(RuntimeEnvironment.getApplication(), clock = SystemAppClock)
            val owner =
                object : LifecycleOwner {
                    override val lifecycle = LifecycleRegistry(this)
                }
            var wallTimeMs = 10_000L
            var elapsedTimeMs = 10_000L
            observer.timeSource = { wallTimeMs }
            observer.elapsedTimeSource = { elapsedTimeMs }
            val relocks = collectRelocks(observer)

            observer.onStop(owner)
            wallTimeMs = 1_000L
            elapsedTimeMs += 6_000L
            observer.onStart(owner)

            assertEquals(1, relocks.size)
        }

    @Test
    fun `wall clock at epoch zero does not disable relock`() =
        runTest(UnconfinedTestDispatcher()) {
            val observer = AppLockLifecycleObserver(RuntimeEnvironment.getApplication(), clock = SystemAppClock)
            val owner =
                object : LifecycleOwner {
                    override val lifecycle = LifecycleRegistry(this)
                }
            var elapsedTimeMs = 10_000L
            observer.timeSource = { 0L }
            observer.elapsedTimeSource = { elapsedTimeMs }
            val relocks = collectRelocks(observer)

            observer.onStop(owner)
            elapsedTimeMs += 6_000L
            observer.onStart(owner)

            assertEquals(1, relocks.size)
        }

    private fun TestScope.collectRelocks(observer: AppLockLifecycleObserver): List<Unit> =
        mutableListOf<Unit>().also { relocks ->
            backgroundScope.launch { observer.graceExpirations.toList(relocks) }
        }
}
