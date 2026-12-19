package com.poyka.ripdpi.core.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal suspend fun runNativeSession(
    start: () -> Int,
    stop: suspend () -> Unit,
): Int =
    coroutineScope {
        val running = async(Dispatchers.IO) { start() }
        try {
            running.await()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                if (!running.isCompleted) stop()
            }
            throw cancelled
        }
    }
