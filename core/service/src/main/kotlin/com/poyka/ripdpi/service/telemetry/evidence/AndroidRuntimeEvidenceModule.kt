package com.poyka.ripdpi.service.telemetry.evidence

import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.service.platform.network.PhysicalNetworkObserver
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class AndroidRuntimeEvidenceModule {
    @Binds
    @Singleton
    abstract fun bindDiagnosticsNetworkEpochProvider(epoch: PhysicalNetworkObserver): DiagnosticsNetworkEpochProvider

    @Binds
    @Singleton
    abstract fun bindAndroidRuntimeEvidenceClock(clock: SystemAndroidRuntimeEvidenceClock): AndroidRuntimeEvidenceClock
}
