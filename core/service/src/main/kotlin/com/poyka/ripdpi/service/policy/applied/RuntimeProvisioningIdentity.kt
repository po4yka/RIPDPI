package com.poyka.ripdpi.service.policy.applied

import com.poyka.ripdpi.service.policy.requested.RequestedRuntimeConfiguration
import com.poyka.ripdpi.service.policy.requested.afterRuntimeProvisioning
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentity
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory

/** The runtime provisioning facet of a readiness receipt, using its captured requested configuration. */
internal fun captureProvisionedIdentity(
    requested: RequestedRuntimeConfiguration,
    evidence: RuntimeStartEvidence,
    identities: RuntimeConfigurationIdentityFactory,
): RuntimeConfigurationIdentity? =
    (evidence as? RuntimeStartEvidence.ProxySnapshot)
        ?.requestedWarpPatch
        ?.let { requested.afterRuntimeProvisioning(it, identities) }
