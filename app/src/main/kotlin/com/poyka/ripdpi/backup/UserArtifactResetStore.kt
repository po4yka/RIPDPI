package com.poyka.ripdpi.backup

import android.content.Context
import com.poyka.ripdpi.diagnostics.dpich.diagnosticTlsKeylogDirectory
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

fun interface UserArtifactResetStore {
    fun clearAll()
}

@Singleton
class DefaultUserArtifactResetStore
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : UserArtifactResetStore {
        @OptIn(ExperimentalPathApi::class)
        override fun clearAll() {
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
                File(context.filesDir, relativePath).deleteRecursively()
            }
            diagnosticTlsKeylogDirectory(context.filesDir).toPath().deleteRecursively()
        }

        private companion object {
            val PreferenceStores =
                listOf("pin_lockout", "app_lock", "detection_check_prefs", "backup_share_prefs", "preset_state")
            val RelativeArtifacts = listOf("probe_result_cache.json", "crash-reports", "logs", "native_panics")
        }
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class UserArtifactResetStoreModule {
    @Binds
    @Singleton
    abstract fun bindUserArtifactResetStore(store: DefaultUserArtifactResetStore): UserArtifactResetStore
}
