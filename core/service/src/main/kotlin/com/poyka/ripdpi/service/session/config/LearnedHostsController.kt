package com.poyka.ripdpi.service.session.config

import android.content.Context
import com.poyka.ripdpi.core.LearnedHostNativeBindings
import com.poyka.ripdpi.core.storage.resolveHostAutolearnStorePath
import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import java.io.IOException
import javax.inject.Inject

data class LearnedHostCursor(
    val scope: String,
    val host: String,
)

data class LearnedHostEntry(
    val scope: String,
    val host: String,
    val canRecheck: Boolean,
    val preferredGroups: List<Int>,
    val groupStats: Map<Int, LearnedHostGroupStats>,
    val updatedAtMs: Long,
    val blockedUntilMs: Long?,
    val lastBlockSignal: String?,
    val lastBlockProvider: String?,
    val revision: String = "",
)

@Serializable
data class LearnedHostGroupStats(
    val successCount: Long,
    val failureCount: Long,
    val penaltyUntilMs: Long,
    val lastSuccessAtMs: Long,
    val lastFailureAtMs: Long,
    @Required val groupIndex: Int = 0,
)

sealed interface LearnedHostList {
    data class Available(
        val hosts: List<LearnedHostEntry>,
        val next: LearnedHostCursor? = null,
    ) : LearnedHostList

    data object Failed : LearnedHostList
}

enum class LearnedHostActionResult {
    Forgotten,
    Answered,
    NoReply,
    Unavailable,
    Stale,
    Busy,
    Failed,
}

interface LearnedHostsController {
    suspend fun list(
        after: LearnedHostCursor? = null,
        query: String = "",
    ): LearnedHostList

    suspend fun forget(host: LearnedHostEntry): LearnedHostActionResult

    suspend fun recheck(host: LearnedHostEntry): LearnedHostActionResult
}

internal class NativeLearnedHostsController
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val dispatchers: AppCoroutineDispatchers,
        private val networks: NetworkFingerprintProvider,
        private val epochs: DiagnosticsNetworkEpochProvider,
    ) : LearnedHostsController {
        override suspend fun list(
            after: LearnedHostCursor?,
            query: String,
        ): LearnedHostList =
            withContext(dispatchers.io) {
                val response = request(LearnedHostRequest.list(after, query))
                val currentScope =
                    if (response?.activeScopeKey != null &&
                        epochs.capture() != null
                    ) {
                        networks.capture()?.scopeKey()
                    } else {
                        null
                    }
                response?.page(after, currentScope) ?: LearnedHostList.Failed
            }

        override suspend fun forget(host: LearnedHostEntry): LearnedHostActionResult =
            withContext(dispatchers.io) {
                request(LearnedHostRequest.forget(host))?.actionResult(LearnedHostActionResult.Forgotten)
                    ?: LearnedHostActionResult.Failed
            }

        override suspend fun recheck(host: LearnedHostEntry): LearnedHostActionResult =
            withContext(dispatchers.io) {
                recheckLearnedHost(host, { networks.capture()?.scopeKey() }, epochs, ::request)
            }

        private fun request(command: LearnedHostRequest): LearnedHostResponse? =
            try {
                val result =
                    LearnedHostNativeBindings.jniManage(
                        resolveHostAutolearnStorePath(context),
                        command.encode(),
                    )
                LearnedHostResponse.decode(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                null
            } catch (_: IOException) {
                null
            } catch (_: LinkageError) {
                null
            }
    }

@Module
@InstallIn(SingletonComponent::class)
internal abstract class LearnedHostsModule {
    @Binds
    abstract fun bindLearnedHostsController(controller: NativeLearnedHostsController): LearnedHostsController
}
