package com.poyka.ripdpi.service.testsupport

import com.poyka.ripdpi.data.relay.wstunnel.WsTunnelWorkerCredentialStore

internal object EmptyWsTunnelWorkerCredentialStore : WsTunnelWorkerCredentialStore {
    override suspend fun load(credentialRef: String): String? = null

    override suspend fun save(
        credentialRef: String,
        bearer: String,
    ) = Unit

    override suspend fun clear(credentialRef: String) = Unit

    override suspend fun clearAll() = Unit
}
