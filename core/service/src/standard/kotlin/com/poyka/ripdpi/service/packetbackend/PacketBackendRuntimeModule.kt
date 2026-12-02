package com.poyka.ripdpi.service.packetbackend

import com.poyka.ripdpi.utility.shellSplit
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object PacketBackendRuntimeModule {
    @Provides
    @Singleton
    fun providePacketBackendRuntime(): PacketBackendRuntime = StandardPacketBackendRuntime
}

internal object StandardPacketBackendRuntime : PacketBackendRuntime by LocalPacketBackendRuntime {
    override fun acceptsCommandLine(arguments: String): Boolean {
        val first = shellSplit(arguments).firstOrNull() ?: return true
        return isNativeProxyCommand(first)
    }
}
