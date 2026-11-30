package com.poyka.ripdpi.service.lifecycle.command

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

internal fun CoroutineScope.launchStartCommand(
    dispatcher: CoroutineDispatcher,
    completeIfUnstarted: () -> Unit,
    handle: suspend () -> Unit,
): Job {
    val started = AtomicBoolean()
    val command =
        launch(dispatcher) {
            started.set(true)
            handle()
        }
    command.invokeOnCompletion {
        if (!started.get()) completeIfUnstarted()
    }
    return command
}

/**
 * Handles one start command under [entryMutex]. [completeStart] runs unless [consumeShellStartHandoff], read under the
 * mutex, reports that the shell took the start over; it also runs when the command is cancelled while it waits for the
 * mutex. The launch completion handler covers cancellation before the command starts.
 */
internal suspend fun runStartCommand(
    entryMutex: Mutex,
    consumeShellStartHandoff: () -> Boolean,
    completeStart: () -> Unit,
    handle: suspend () -> Unit,
) {
    var handedOff = false
    try {
        entryMutex.withLock {
            try {
                handle()
            } finally {
                handedOff = consumeShellStartHandoff()
            }
        }
    } finally {
        if (!handedOff) completeStart()
    }
}
