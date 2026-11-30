package com.poyka.ripdpi.service.runtime.policy

import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Holds packet preparation until the reload's policy and session are accepted. */
internal class DeferredPacketBackend : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DeferredPacketBackend>

    var prepare: suspend (ConnectionPolicyResolution) -> ConnectionPolicyResolution = { it }
}
