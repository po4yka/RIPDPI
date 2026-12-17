package com.poyka.ripdpi.startup

import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import javax.inject.Inject
import javax.inject.Singleton

/** Startup-only recovery dependencies that must complete before other subsystems read durable state. */
@Singleton
class StartupDataRecovery
    @Inject
    constructor(
        val appCompatibilityResetter: AppCompatibilityResetter,
        val profileMutations: ProfileMutationCoordinator,
        val proxyGroupRepository: ProxyGroupRepository,
    )
