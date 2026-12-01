package com.poyka.ripdpi.service.lifecycle.controller

import com.poyka.ripdpi.data.status.Mode
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Authority for one accepted user start; mutations must be synchronous under [runIfCurrent]. */
class ExplicitUserStartGuard internal constructor(
    private val arbiter: ServiceIntentArbiter,
    private val generation: Long,
    private val durable: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
) : com.poyka.ripdpi.data.profile.ProfileTransactionGuard {
    internal val durableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef get() = durable

    fun isCurrent(): Boolean =
        arbiter.runIfExplicitUserIntentCurrent(generation) { arbiter.isDurableCurrent(durable) } == true

    override fun runIfCurrent(action: () -> Unit): Boolean =
        arbiter.runIfExplicitUserIntentCurrent(generation) {
            if (!arbiter.isDurableCurrent(durable)) {
                false
            } else {
                action()
                true
            }
        } == true
}

/** Flavor-specific preparation that must complete before an explicit user runtime start. */
interface ExplicitUserStartPreparer {
    suspend fun prepare(
        mode: Mode,
        guard: ExplicitUserStartGuard,
    )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ExplicitUserStartPreparerOptionalBindingsModule {
    @BindsOptionalOf
    abstract fun bindExplicitUserStartPreparer(): ExplicitUserStartPreparer
}
