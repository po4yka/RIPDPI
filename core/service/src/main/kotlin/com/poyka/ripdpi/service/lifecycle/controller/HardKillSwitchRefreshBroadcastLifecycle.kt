package com.poyka.ripdpi.service.lifecycle.controller

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive

internal interface HardKillSwitchRefreshLifecycle : AutoCloseable {
    fun start()
}

internal class HardKillSwitchRefreshBroadcastLifecycle(
    context: Context,
    private val ownerScope: CoroutineScope,
    private val onRefreshState: () -> Unit,
    private val onRefreshNotification: () -> Unit,
) : HardKillSwitchRefreshLifecycle {
    private val context = context.applicationContext

    @Volatile
    private var receiver: BroadcastReceiver? = null

    @Synchronized
    override fun start() {
        if (receiver != null) {
            return
        }
        val candidate =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    if (!ownerScope.isActive || receiver !== this) return
                    if (
                        intent?.action == hardKillSwitchRefreshBroadcastAction &&
                        intent.`package` == this@HardKillSwitchRefreshBroadcastLifecycle.context.packageName
                    ) {
                        onRefreshState()
                        onRefreshNotification()
                    }
                }
            }
        ContextCompat.registerReceiver(
            context,
            candidate,
            IntentFilter(hardKillSwitchRefreshBroadcastAction),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiver = candidate
    }

    @Synchronized
    override fun close() {
        val registeredReceiver = receiver ?: return
        context.unregisterReceiver(registeredReceiver)
        receiver = null
    }
}
