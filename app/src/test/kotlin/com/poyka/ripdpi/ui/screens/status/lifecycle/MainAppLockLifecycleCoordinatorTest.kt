package com.poyka.ripdpi.ui.screens.status.lifecycle

import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.security.AppLockLifecycleObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MainAppLockLifecycleCoordinatorTest {
    private val observer = AppLockLifecycleObserver(RuntimeEnvironment.getApplication(), clock = SystemAppClock)
    private val owner =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
    private var elapsedMs = 10_000L

    init {
        observer.elapsedTimeSource = { elapsedMs }
    }

    private fun backgroundFor(durationMs: Long) {
        observer.onStop(owner)
        elapsedMs += durationMs
        observer.onStart(owner)
    }

    @Test
    fun `only an authenticated session with app lock on relocks and it needs a new unlock`() =
        runTest(UnconfinedTestDispatcher()) {
            val coordinator = MainAppLockLifecycleCoordinator(observer)
            var biometricEnabled = true
            var relocks = 0
            coordinator.start(backgroundScope, isBiometricEnabled = { biometricEnabled }) { relocks += 1 }

            backgroundFor(6_000L)
            assertEquals(0, relocks)

            coordinator.onAuthenticated()
            backgroundFor(4_000L)
            assertEquals(0, relocks)

            backgroundFor(6_000L)
            backgroundFor(6_000L)
            assertEquals(1, relocks)

            coordinator.onAuthenticated()
            biometricEnabled = false
            backgroundFor(6_000L)
            assertEquals(1, relocks)
        }

    @Test
    fun `every open window relocks and a closed window does not stop the others`() =
        runTest(UnconfinedTestDispatcher()) {
            val secondWindow = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
            val first = MainAppLockLifecycleCoordinator(observer)
            val second = MainAppLockLifecycleCoordinator(observer)
            val relocked = mutableListOf<String>()
            first.start(backgroundScope, isBiometricEnabled = { true }) { relocked += "first" }
            second.start(secondWindow, isBiometricEnabled = { true }) { relocked += "second" }

            first.onAuthenticated()
            second.onAuthenticated()
            backgroundFor(6_000L)
            assertEquals(listOf("first", "second"), relocked)

            first.onAuthenticated()
            second.onAuthenticated()
            secondWindow.cancel()
            backgroundFor(6_000L)
            assertEquals(listOf("first", "second", "first"), relocked)
        }
}
