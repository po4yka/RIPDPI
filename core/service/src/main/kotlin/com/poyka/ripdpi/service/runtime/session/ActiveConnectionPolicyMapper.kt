package com.poyka.ripdpi.service.runtime.session

import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution

internal fun ConnectionPolicyResolution.toActiveConnectionPolicy(
    mode: Mode,
    restartReason: String,
    appliedAt: Long,
): ActiveConnectionPolicy? {
    val policy = appliedPolicy ?: return null
    return ActiveConnectionPolicy(
        mode = mode,
        policy = policy,
        matchedPolicy = matchedNetworkPolicy,
        usedRememberedPolicy = matchedNetworkPolicy != null,
        rememberedPolicyAppliedByExactMatch = rememberedPolicyAppliedByExactMatch,
        fingerprintHash = fingerprintHash,
        policySignature = policySignature,
        appliedAt = appliedAt,
        restartReason = restartReason,
        handoverClassification = handoverClassification,
    )
}
