package com.poyka.ripdpi.service.platform.supervision

/** Native cleanup still owns a resource; a later stop may retry it. */
internal class RuntimeCleanupPendingException(
    cause: Throwable? = null,
) : IllegalStateException("Runtime cleanup is incomplete", cause)
