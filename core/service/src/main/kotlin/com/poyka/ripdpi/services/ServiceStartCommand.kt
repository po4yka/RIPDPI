package com.poyka.ripdpi.services

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Handles one start command under [entryMutex]. [completeStart] runs unless [consumeShellStartHandoff], read under the
 * mutex, reports that the shell took the start over; it also runs when the command is cancelled while it waits for the
 * mutex or before it is dispatched. The caller must enter this function before dispatching.
 */
internal suspend fun runStartCommand(
    entryMutex: Mutex,
    consumeShellStartHandoff: () -> Boolean,
    completeStart: () -> Unit,
    dispatcher: CoroutineDispatcher,
    handle: suspend () -> Unit,
) {
    var handedOff = false
    try {
        withContext(dispatcher) {
            entryMutex.withLock {
                try {
                    handle()
                } finally {
                    handedOff = consumeShellStartHandoff()
                }
            }
        }
    } finally {
        if (!handedOff) completeStart()
    }
}
