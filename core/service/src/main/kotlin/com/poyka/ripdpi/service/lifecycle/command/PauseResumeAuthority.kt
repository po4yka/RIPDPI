package com.poyka.ripdpi.service.lifecycle.command

import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.PauseIntent
import kotlinx.coroutines.CancellationException

internal class PauseResumeAuthority(
    private val authority: PauseIntentAuthority,
    val intent: PauseIntent,
) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    fun ensureCurrent() {
        if (!authority.isCurrent(intent)) throw CancellationException("Pause resume superseded")
    }

    fun ensureGeneration() {
        if (authority.reference() !=
            intent.reference
        ) {
            throw CancellationException("Pause resume generation superseded")
        }
    }

    companion object Key : kotlin.coroutines.CoroutineContext.Key<PauseResumeAuthority>
}
