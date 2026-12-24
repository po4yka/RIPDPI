package com.poyka.ripdpi.ui.screens.settings.routes

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.canServeRules
import com.poyka.ripdpi.data.rules.ruleTargetId
import com.poyka.ripdpi.platform.StringResolver
import javax.inject.Inject
import javax.inject.Singleton

/** A selectable outbound action shown in the rule editor, paired with a human-readable [label]. */
data class OutboundTarget(
    val tag: OutboundTag,
    val label: String,
)

/**
 * Builds the list of outbound targets the rule editor can route to: the three built-ins
 * ([OutboundTag.Proxy] / [OutboundTag.Bypass] / [OutboundTag.Block]) plus every relay profile that
 * can run beside the main server.
 */
@Singleton
class OutboundTargetCatalog
    @Inject
    constructor(
        private val proxyGroupRepository: ProxyGroupRepository,
        private val relayProfileStore: RelayProfileStore,
        private val stringResolver: StringResolver,
    ) {
        /** Returns the built-in actions, then the servers, then [current] when no other target matches it. */
        suspend fun targets(current: OutboundTag? = null): List<OutboundTarget> {
            val groups = proxyGroupRepository.list()
            val profiles = relayProfileStore.list()
            return buildList {
                add(OutboundTarget(OutboundTag.Proxy, builtInProxyLabel()))
                add(OutboundTarget(OutboundTag.Bypass, builtInBypassLabel()))
                add(OutboundTarget(OutboundTag.Block, builtInBlockLabel()))
                profiles.filter { it.canServeRules() }.forEach { profile ->
                    add(OutboundTarget(OutboundTag.Profile(ruleTargetId(profile.id)), profileLabel(profile)))
                }
                if (current != null && none { it.tag == current }) {
                    add(OutboundTarget(current, labelFor(current, groups, profiles)))
                }
            }
        }

        /**
         * Resolves a display label for an arbitrary [tag] against the live [groups] / [profiles]
         * lists. Built-ins return their fixed label; a profile/group id that no longer resolves
         * falls back to the generic `"Profile #<id>"` / `"Group #<id>"` form.
         */
        fun labelFor(
            tag: OutboundTag,
            groups: List<ProxyGroup>,
            profiles: List<RelayProfileRecord>,
        ): String =
            when (tag) {
                OutboundTag.Proxy -> {
                    builtInProxyLabel()
                }

                OutboundTag.Bypass -> {
                    builtInBypassLabel()
                }

                OutboundTag.Block -> {
                    builtInBlockLabel()
                }

                is OutboundTag.Group -> {
                    groups
                        .firstOrNull { ruleTargetId(it.id) == tag.groupId }
                        ?.name
                        ?: stringResolver.getString(R.string.outbound_group_fallback, tag.groupId)
                }

                is OutboundTag.Profile -> {
                    profiles
                        .firstOrNull { ruleTargetId(it.id) == tag.profileId }
                        ?.let(::profileLabel)
                        ?: stringResolver.getString(R.string.outbound_profile_fallback)
                }
            }

        private fun builtInProxyLabel(): String = stringResolver.getString(R.string.rule_editor_outbound_proxy)

        private fun builtInBypassLabel(): String = stringResolver.getString(R.string.rule_editor_outbound_bypass)

        private fun builtInBlockLabel(): String = stringResolver.getString(R.string.rule_editor_outbound_block)

        private fun profileLabel(profile: RelayProfileRecord): String =
            profile.operatorName.ifBlank { profile.server }.ifBlank { profile.id }
    }
