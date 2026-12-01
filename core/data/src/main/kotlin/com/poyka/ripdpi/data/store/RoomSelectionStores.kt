package com.poyka.ripdpi.data.store

import com.poyka.ripdpi.data.database.ProfileDatabase
import com.poyka.ripdpi.data.persistence.ProfileSelectionRows
import com.poyka.ripdpi.data.persistence.ProxyGroupRows
import com.poyka.ripdpi.data.profile.ProfileSelectionStore
import com.poyka.ripdpi.data.profile.selector.SelectorPersistence
import com.poyka.ripdpi.data.profile.selector.SelectorRecords
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionStore
import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class RoomProfileSelectionStore
    @Inject
    constructor(
        private val database: ProfileDatabase,
    ) : ProfileSelectionStore {
        override suspend fun snapshot() = database.read { it.selection.snapshot() }

        override fun observe() =
            database
                .observe(ProfileSelectionRows.Namespace)
                .map { snapshot() }
                .distinctUntilChanged()
    }

@Singleton
internal class RoomXraySelectionStore
    @Inject
    constructor(
        private val database: ProfileDatabase,
    ) : XrayProviderSelectionStore {
        override suspend fun current() = database.read { it.selection.xray() }

        override suspend fun update(record: XrayProviderSelectionRecord) =
            database.write { it.selection.setXray(record) }
    }

@Singleton
internal class RoomSelectorPersistence
    @Inject
    constructor(
        private val database: ProfileDatabase,
        private val authority: PauseIntentAuthority,
    ) : SelectorPersistence {
        override suspend fun <T> transaction(
            afterCommit: (T) -> Unit,
            block: (SelectorRecords) -> T,
        ): T = database.withAuthority(authority, afterCommit) { block(it.selection) }

        override fun observeChoice(groupId: String) =
            combine(
                database.observe(ProfileSelectionRows.ChoiceNamespace),
                database.observe(ProxyGroupRows.Namespace),
            ) { _, _ -> database.read { rows -> rows.selection.choice(groupId) } }
                .distinctUntilChanged()

        override fun observeActiveGroup() =
            database
                .observe(ProfileSelectionRows.Namespace)
                .map { database.read { rows -> rows.selection.activeGroup() } }
                .distinctUntilChanged()
    }
