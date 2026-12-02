package com.poyka.ripdpi.platform.launcher

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.profile.selector.SelectorSelectionStore
import com.poyka.ripdpi.data.runtime.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

const val ExtraSelectGroupId = "com.poyka.ripdpi.extra.SELECT_GROUP_ID"
const val ExtraSelectProfileId = "com.poyka.ripdpi.extra.SELECT_PROFILE_ID"

private const val MaxDynamicShortcuts = 4
private const val ShortcutShortLabelLength = 10

private data class DynamicProfileEntry(
    val groupId: String,
    val groupName: String,
    val profileId: String,
)

@Singleton
class AppShortcutsPublisher
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val proxyGroupRepository: ProxyGroupRepository,
        private val selectorSelectionStore: SelectorSelectionStore,
        private val selectorShortcutCapability: SelectorShortcutCapability,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
    ) {
        private val started = AtomicBoolean(false)

        @OptIn(ExperimentalCoroutinesApi::class)
        fun start() {
            if (!started.compareAndSet(false, true)) return

            applicationScope.launch {
                proxyGroupRepository
                    .groups()
                    .flatMapLatest { groups ->
                        val selectorGroups = groups.filter { it.isSelector }
                        if (selectorGroups.isEmpty()) {
                            flowOf(emptyList<DynamicProfileEntry>())
                        } else {
                            val perGroupFlows: List<kotlinx.coroutines.flow.Flow<DynamicProfileEntry?>> =
                                selectorGroups.map { group ->
                                    selectorSelectionStore.selectedProfileId(group.id).map { profileId ->
                                        profileId?.let {
                                            DynamicProfileEntry(
                                                groupId = group.id,
                                                groupName = group.name,
                                                profileId = it,
                                            )
                                        }
                                    }
                                }
                            combine(perGroupFlows) { entries -> entries.filterNotNull().toList() }
                        }
                    }.distinctUntilChanged()
                    .collect { entries ->
                        publishDynamicShortcuts(entries)
                    }
            }
        }

        private fun publishDynamicShortcuts(entries: List<DynamicProfileEntry>) {
            runCatching {
                val platformLimit =
                    ShortcutManagerCompat
                        .getMaxShortcutCountPerActivity(context)
                        .takeIf { it > 0 }
                        ?: MaxDynamicShortcuts
                val limit = min(MaxDynamicShortcuts, platformLimit)
                val infos = entries.take(limit).map { buildShortcut(it) }
                ShortcutManagerCompat.setDynamicShortcuts(context, infos)
            }.onFailure { err ->
                Logger.w(err, tag = LogTags.UI) { "AppShortcutsPublisher: failed to publish dynamic shortcuts" }
            }
        }

        private fun buildShortcut(entry: DynamicProfileEntry): ShortcutInfoCompat =
            ShortcutInfoCompat
                .Builder(context, "profile_${entry.groupId}")
                .setShortLabel(entry.groupName.take(ShortcutShortLabelLength))
                .setLongLabel(entry.groupName)
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_vpn_key_outline))
                .setIntent(buildSelectGroupIntent(entry))
                .build()

        private fun buildSelectGroupIntent(entry: DynamicProfileEntry): Intent =
            Intent(Intent.ACTION_VIEW, "ripdpi://connect".toUri()).apply {
                setPackage(context.packageName)
                putExtra(ExtraSelectGroupId, entry.groupId)
                putExtra(ExtraSelectProfileId, entry.profileId)
                putExtra(ExtraSelectorCapability, selectorShortcutCapability.sign(entry.groupId, entry.profileId))
            }
    }
