package com.poyka.ripdpi.subscription

import android.content.Context
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.SelectorFailover
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.serialization.RipDpiJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

data class SubscriptionOptions(
    val update: SubscriptionUpdateOptions? = null,
    val check: SubscriptionCheckOptions? = null,
    val checkSetByUser: Boolean = false,
)

data class SubscriptionUpdateOptions(
    val automatic: Boolean,
    val intervalMinutes: Long,
    val userAgent: String,
)

@Serializable
data class SubscriptionCheckOptions(
    val url: String,
    val intervalSeconds: Int,
    val toleranceMs: Int,
)

@Singleton
class SubscriptionOptionsStore
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val repository: ProxyGroupRepository,
    ) {
        private val preferences = context.getSharedPreferences(PreferencesName, Context.MODE_PRIVATE)

        fun optionsOf(group: ProxyGroup): SubscriptionOptions =
            group.subscriptionOptions(checkSetByUser = userCheckOf(group) != null)

        fun withUserCheck(
            current: ProxyGroup,
            refreshed: ProxyGroup,
        ): ProxyGroup {
            val saved = userCheckOf(current) ?: return refreshed
            refreshed.check()?.let { put(current.id, saved.copy(declared = it)) }
            return refreshed.withCheck(saved.user)
        }

        suspend fun save(
            groupId: String,
            options: SubscriptionOptions,
        ) {
            val current = repository.list().firstOrNull { it.id == groupId } ?: return
            val currentCheck = current.check()
            val check = options.check?.takeIf { it != currentCheck }
            if (check != null && currentCheck != null) {
                put(groupId, SavedCheck(user = check, declared = userCheckOf(current)?.declared ?: currentCheck))
            }
            repository.updateGroup(groupId) { group ->
                val updated =
                    group.copy(
                        subscription =
                            group.subscription?.let { subscription ->
                                options.update?.let {
                                    subscription.copy(
                                        autoUpdate = it.automatic,
                                        autoUpdateDelay = it.intervalMinutes,
                                        customUserAgent = it.userAgent,
                                    )
                                } ?: subscription
                            },
                    )
                if (check == null) updated else updated.withCheck(check)
            }
        }

        suspend fun useDeclaredCheck(groupId: String) {
            val current = repository.list().firstOrNull { it.id == groupId } ?: return
            val declared = userCheckOf(current)?.declared ?: return
            repository.updateGroup(groupId) { it.withCheck(declared) }
            forget(groupId)
        }

        fun forget(groupId: String) {
            preferences.edit().remove(groupId).apply()
        }

        private fun userCheckOf(group: ProxyGroup): SavedCheck? =
            preferences
                .getString(group.id, null)
                ?.let { runCatching { RipDpiJson.decodeFromString<SavedCheck>(it) }.getOrNull() }
                ?.takeIf { it.user != it.declared && it.user == group.check() }

        private fun put(
            groupId: String,
            check: SavedCheck,
        ) {
            preferences.edit().putString(groupId, RipDpiJson.encodeToString(check)).apply()
        }
    }

@Serializable
private data class SavedCheck(
    val user: SubscriptionCheckOptions,
    val declared: SubscriptionCheckOptions,
)

private fun ProxyGroup.check(): SubscriptionCheckOptions? =
    failover
        ?.takeIf { isSelector && it.payloadPolicy == null }
        ?.let { SubscriptionCheckOptions(it.probeUrl, it.intervalSeconds, it.toleranceMs) }

internal fun ProxyGroup.subscriptionOptions(checkSetByUser: Boolean = false): SubscriptionOptions =
    SubscriptionOptions(
        update =
            subscription
                ?.takeIf { it.kind != SubscriptionKind.BOOTSTRAP && it.link.isNotBlank() }
                ?.let {
                    SubscriptionUpdateOptions(
                        automatic = it.autoUpdate,
                        intervalMinutes = maxOf(it.autoUpdateDelay, WorkManagerMinIntervalMinutes),
                        userAgent = it.customUserAgent,
                    )
                },
        check = check(),
        checkSetByUser = checkSetByUser,
    )

private fun ProxyGroup.withCheck(check: SubscriptionCheckOptions): ProxyGroup =
    if (failover == null || failover?.payloadPolicy != null) {
        this
    } else {
        copy(failover = SelectorFailover(check.url, check.intervalSeconds, check.toleranceMs))
    }

private const val PreferencesName = "subscription_user_checks"
