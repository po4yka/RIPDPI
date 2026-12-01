package com.poyka.ripdpi.data.diagnostics.store

import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.status.Mode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

data class ActiveConnectionPolicy(
    val mode: Mode,
    val policy: RememberedNetworkPolicyJson,
    val matchedPolicy: RememberedNetworkPolicyEntity? = null,
    val usedRememberedPolicy: Boolean = false,
    val rememberedPolicyAppliedByExactMatch: Boolean? = null,
    val fingerprintHash: String? = null,
    val policySignature: String,
    val appliedAt: Long,
    val restartReason: String = "initial_start",
    val handoverClassification: String? = null,
)

interface ActiveConnectionPolicyStore {
    val activePolicies: StateFlow<Map<Mode, ActiveConnectionPolicy>>

    fun current(mode: Mode): ActiveConnectionPolicy? = activePolicies.value[mode]

    fun observe(mode: Mode): Flow<ActiveConnectionPolicy?> = activePolicies.map { policies -> policies[mode] }
}
