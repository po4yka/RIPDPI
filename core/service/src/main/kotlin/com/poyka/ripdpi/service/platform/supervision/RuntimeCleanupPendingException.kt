package com.poyka.ripdpi.service.platform.supervision

internal class RuntimeCleanupPendingException(
    cause: Throwable? = null,
) : IllegalStateException("Runtime cleanup is incomplete", cause)
