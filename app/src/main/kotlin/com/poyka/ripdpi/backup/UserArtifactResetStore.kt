package com.poyka.ripdpi.backup

import android.content.Context
import com.poyka.ripdpi.diagnostics.dpi.reach.diagnosticTlsKeylogDirectory
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.service.session.config.HostAutolearnStoreController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

internal const val StrategyConfigDraftDirectoryName = "strategy-config-drafts"

fun interface UserArtifactResetStore {
    suspend fun clearAll()
}

@Singleton
class DefaultUserArtifactResetStore
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val captureRuntime: PcapCaptureRuntimeController,
        private val learnedHosts: HostAutolearnStoreController,
    ) : UserArtifactResetStore {
        @OptIn(ExperimentalPathApi::class)
        override suspend fun clearAll() {
            captureRuntime.stopForDataReset()
            PreferenceStores.forEach { name ->
                check(
                    context
                        .getSharedPreferences(name, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit(),
                )
            }
            RelativeArtifacts.forEach { relativePath ->
                context.filesDir
                    .resolve(relativePath)
                    .toPath()
                    .deleteRecursively()
            }
            diagnosticTlsKeylogDirectory(context.filesDir).toPath().deleteRecursively()
            context.noBackupFilesDir
                .resolve(StrategyConfigDraftDirectoryName)
                .toPath()
                .deleteRecursively()
            check(learnedHosts.markErasePending() && learnedHosts.clearStore())
        }

        private companion object {
            val PreferenceStores =
                listOf(
                    "pin_lockout",
                    "app_lock",
                    "detection_check_prefs",
                    "backup_share_prefs",
                    "preset_state",
                    "detection_history",
                    "community_comparison",
                    "config_editor_recovery_secure",
                    "selector_shortcut_capability",
                    "server_capability_cache",
                    "subscription_user_checks",
                    "local_network_dns",
                )
            val RelativeArtifacts =
                listOf(
                    "probe_result_cache.json",
                    "crash-reports",
                    "logs",
                    "native_panics",
                    "pcap",
                    "diagnostics-prepared",
                )
        }
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class UserArtifactResetStoreModule {
    @Binds
    @Singleton
    abstract fun bindUserArtifactResetStore(store: DefaultUserArtifactResetStore): UserArtifactResetStore
}
