package com.poyka.ripdpi.diagnostics.application.execution

import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent

enum class AutomaticProbeLaunchOutcome {
    LAUNCHED,

    SETTLED,

    RETRY,
}

interface AutomaticProbeLauncher {
    fun hasActiveScan(): Boolean

    suspend fun launchAutomaticProbe(
        settings: com.poyka.ripdpi.proto.AppSettings,
        event: PolicyHandoverEvent,
    ): AutomaticProbeLaunchOutcome
}
