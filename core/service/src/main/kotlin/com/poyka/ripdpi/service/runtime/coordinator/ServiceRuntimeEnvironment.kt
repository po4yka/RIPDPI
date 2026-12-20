package com.poyka.ripdpi.service.runtime.coordinator

import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEventStore
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.platform.network.NetworkHandoverMonitor
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolver
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import javax.inject.Inject

internal class ServiceRuntimeEnvironment
    @Inject
    constructor(
        val connectionPolicyResolver: ConnectionPolicyResolver,
        val serviceRuntimeRegistry: ServiceRuntimeRegistry,
        val rememberedNetworkPolicyStore: RememberedNetworkPolicyStore,
        val networkHandoverMonitor: NetworkHandoverMonitor,
        val policyHandoverEventStore: PolicyHandoverEventStore,
        val permissionWatchdog: PermissionWatchdog,
    )
