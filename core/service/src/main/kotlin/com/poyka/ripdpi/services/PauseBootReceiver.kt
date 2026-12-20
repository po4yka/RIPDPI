package com.poyka.ripdpi.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.poyka.ripdpi.data.runtime.ApplicationIoScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Enabled for a pending pause independently from the user's standing start-on-boot preference. */
@AndroidEntryPoint
class PauseBootReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: TimedPauseController

    @Inject
    @ApplicationIoScope
    lateinit var applicationScope: CoroutineScope

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        // Exported for system broadcasts: ignore any other action an app sends.
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        launchBoundedBootResume(
            scope = applicationScope,
            resume = { controller.restoreAfterBoot(intent.action) },
            onFailure = { failure ->
                co.touchlab.kermit.Logger
                    .e { "Pause boot reconstruction failed: ${failure::class.java.simpleName}" }
            },
            finish = pending::finish,
        )
    }
}

@AndroidEntryPoint
class PauseDeadlineReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: TimedPauseController

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { controller.receive(intent) }.onFailure { failure ->
                    if (failure !is Exception || failure is CancellationException) throw failure
                    co.touchlab.kermit.Logger
                        .e { "Pause deadline handling failed: ${failure::class.java.simpleName}" }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
