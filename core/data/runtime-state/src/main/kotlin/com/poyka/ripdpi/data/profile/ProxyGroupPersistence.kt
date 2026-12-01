package com.poyka.ripdpi.data.profile

import android.content.Context
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupBlobStore
import com.poyka.ripdpi.data.ProxyGroupCatalog
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ProxyGroupSchema
import com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt
import com.poyka.ripdpi.data.runtime.state.ProfileMutationOrigin
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultProxyGroupRepository
    @Inject
    constructor(
        private val catalog: ProxyGroupCatalog,
        private val intentPreparation: PauseMutationPreparationSource,
    ) : ProxyGroupRepository {
        override suspend fun add(group: ProxyGroup) {
            val preparation = intentPreparation.captureMutation(ProfileMutationOrigin.ImportOnly)
            intentPreparation.mutateCatalog(preparation) {
                catalog.add(group)
            }
        }

        override suspend fun update(group: ProxyGroup) {
            val preparation = intentPreparation.captureMutation(ProfileMutationOrigin.SavedEdit)
            intentPreparation.mutateCatalog(preparation) {
                catalog.update { groups -> groups.map { if (it.id == group.id) group else it } }
            }
        }

        override suspend fun updateGroup(
            id: String,
            transform: (ProxyGroup) -> ProxyGroup,
        ): ProxyGroup? {
            val preparation = intentPreparation.captureMutation(ProfileMutationOrigin.SavedEdit)
            return intentPreparation.mutateCatalog(preparation) { catalog.updateGroup(id, transform) }
        }

        override suspend fun delete(
            preparation: ProfileMutationPreparation,
            id: String,
        ) {
            intentPreparation.mutateCatalog(preparation) { catalog.update { it.filterNot { group -> group.id == id } } }
        }

        override suspend fun list(): List<ProxyGroup> = catalog.load()

        override suspend fun replaceAll(
            receipt: DurableCommandReceipt,
            groups: List<ProxyGroup>,
        ) {
            intentPreparation.mutateReservedCatalog(receipt) { catalog.replace(groups) }
        }

        override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
            val preparation = intentPreparation.captureMutation(ProfileMutationOrigin.Compensation)
            intentPreparation.mutateCatalog(preparation) { catalog.replace(groups) }
        }

        override fun groups(): Flow<List<ProxyGroup>> = catalog.groups()
    }

@Singleton
class KeystoreProxyGroupBlobStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : ProxyGroupBlobStore {
        private val preferences = context.getSharedPreferences(GroupsPrefsName, Context.MODE_PRIVATE)
        private val secure =
            KeystoreEncryptedPreferences(
                preferences = preferences,
                keyAlias = GroupsKeyAlias,
                durableReads = true,
            )

        override suspend fun read(): String? =
            secure.withDurableState {
                val version = preferences.getInt(SchemaVersionKey, 1)
                val raw =
                    secure.getStringStrict(SealedGroupsKey) ?: preferences.getString(GroupsKey, null)
                        ?: return@withDurableState null
                ProxyGroupSchema.read(raw, version) {}
            }

        override suspend fun write(json: String) = writeLegacy(json)

        private fun writeLegacy(json: String) {
            secure.putString(SealedGroupsKey, json) {
                remove(GroupsKey)
                putInt(SchemaVersionKey, ProxyGroupSchema.SCHEMA_VERSION)
            }
        }

        override suspend fun clear() = secure.clear()

        override suspend fun update(transform: (String?) -> String?): String? =
            transform(read()).also { if (it == null) clear() else write(it) }

        override fun observe(): Flow<String?> = kotlinx.coroutines.flow.flow { emit(read()) }

        private companion object {
            const val GroupsPrefsName = "proxy_group_cache"

            const val GroupsKey = "proxy-groups"

            const val SealedGroupsKey = "proxy-groups-sealed"
            const val GroupsKeyAlias = "ripdpi_proxy_groups"
            const val SchemaVersionKey = "proxy-groups-schema-version"
        }
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class ProxyGroupStoreModule {
    @Binds
    @Singleton
    abstract fun bindProxyGroupRepository(repository: DefaultProxyGroupRepository): ProxyGroupRepository
}
