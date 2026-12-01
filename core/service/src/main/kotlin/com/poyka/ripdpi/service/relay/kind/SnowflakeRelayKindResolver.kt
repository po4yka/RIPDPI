package com.poyka.ripdpi.service.relay.kind

import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.service.relay.config.RelayKindResolver
import com.poyka.ripdpi.service.relay.config.RelayResolverRequest
import com.poyka.ripdpi.service.relay.config.RelayResolverResult
import javax.inject.Inject

internal class SnowflakeRelayKindResolver
    @Inject
    constructor() : RelayKindResolver {
        override fun supports(kind: String): Boolean = kind == RelayKindSnowflake

        override suspend fun resolve(request: RelayResolverRequest): RelayResolverResult =
            throw ServiceStartupRejectedException(
                FailureReason.RelayConfigRejected(
                    "Standalone Snowflake cannot relay application traffic. Use Tor with a Snowflake bridge.",
                ),
            )
    }
