package com.poyka.ripdpi.service.runtime.coordinator

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.core.withProxyLogContext
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeSession

internal fun ServiceRuntimeSession.buildLogContext(
    activePolicy: ActiveConnectionPolicy?,
    diagnosticsSessionId: String? = null,
): RipDpiLogContext =
    RipDpiLogContext(
        runtimeId = runtimeId,
        mode = mode.preferenceValue,
        policySignature = activePolicy?.policySignature,
        fingerprintHash = activePolicy?.fingerprintHash,
        diagnosticsSessionId = diagnosticsSessionId,
    )

internal fun RipDpiProxyPreferences.withLogContext(logContext: RipDpiLogContext?): RipDpiProxyPreferences =
    withProxyLogContext(logContext)
