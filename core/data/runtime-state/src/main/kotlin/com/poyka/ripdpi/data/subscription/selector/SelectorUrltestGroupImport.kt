package com.poyka.ripdpi.data.subscription.selector

import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.SelectorFailover
import com.poyka.ripdpi.data.profile.quality.PayloadFailoverPolicy
import com.poyka.ripdpi.data.subscription.EndpointHealth
import com.poyka.ripdpi.data.subscription.EndpointHealthOrder
import com.poyka.ripdpi.data.subscription.RipdpiFieldReport
import com.poyka.ripdpi.data.subscription.SingBoxParseResult
import com.poyka.ripdpi.data.subscription.SingBoxSkipReason
import com.poyka.ripdpi.data.subscription.SingBoxSkippedNode
import com.poyka.ripdpi.data.subscription.SingBoxSubscriptionParser
import com.poyka.ripdpi.data.subscription.orderByEndpointHealth
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.data.subscription.splitNativeProfiles
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Failover policy attached to a selector [ProxyGroup] imported from a sing-box
 * bundle.
 */
sealed interface FailoverPolicy {
    /** No `urltest` was present: the group switches manually only. */
    data object Manual : FailoverPolicy

    /**
     * Latency-driven failover ported from a sing-box `urltest` outbound.
     *
     * @param probeUrl the URL probed for reachability / latency.
     * @param intervalSeconds probe cadence, in seconds.
     * @param toleranceMs latency tolerance band, in milliseconds.
     */
    data class Urltest(
        val probeUrl: String,
        val intervalSeconds: Int,
        val toleranceMs: Int,
    ) : FailoverPolicy

    data class Payload(
        val policy: PayloadFailoverPolicy,
    ) : FailoverPolicy
}

/**
 * Maps an import-layer [FailoverPolicy] onto the persisted [SelectorFailover]
 * mirror stored on a [ProxyGroup]. [FailoverPolicy.Manual] has no probe policy and
 * maps to `null`.
 */
fun FailoverPolicy.toSelectorFailover(): SelectorFailover? =
    when (this) {
        FailoverPolicy.Manual -> {
            null
        }

        is FailoverPolicy.Urltest -> {
            SelectorFailover(
                probeUrl = probeUrl,
                intervalSeconds = intervalSeconds,
                toleranceMs = toleranceMs,
            )
        }

        is FailoverPolicy.Payload -> {
            SelectorFailover(
                probeUrl = policy.probes.first().url,
                intervalSeconds = policy.intervalSeconds,
                toleranceMs = 0,
                payloadPolicy = policy,
            )
        }
    }

/** Outcome of a [SelectorUrltestGroupImport] run. */
sealed interface SelectorUrltestImportResult {
    /**
     * Import succeeded.
     *
     * @param profiles the concrete outbound profiles (selector/urltest excluded).
     * @param group the selector group, or `null` when the bundle had no selector.
     * @param memberOrder the selector member tags in declared order, urltest tag removed.
     * @param defaultMemberTag the selector `default`, or `null`.
     * @param failoverPolicy [FailoverPolicy.Urltest] when a urltest was present, else [FailoverPolicy.Manual].
     * @param endpointHealth the selector members ranked by health at import time, or `null` without a selector;
     *   [EndpointHealthOrder.AllDownFailOpen] tells the caller every member was reported down.
     */
    data class Success(
        val profiles: List<ProxyProfile>,
        val group: ProxyGroup?,
        val memberOrder: List<String>,
        val defaultMemberTag: String?,
        val failoverPolicy: FailoverPolicy,
        val skipped: List<SingBoxSkippedNode> = emptyList(),
        /** Every outbound `tag` in the bundle: the names that are safe to show for an entry. */
        val outboundTags: Set<String> = emptySet(),
        val cloudflareMemberIds: Set<String>? = null,
        val endpointHealth: EndpointHealthOrder? = null,
        /** Bundle health of the imported relay members by server_ref, with or without a selector. */
        val memberHealth: Map<String, EndpointHealth> = emptyMap(),
        /** The bundle `field_report` target, with or without a selector. */
        val fieldReport: RipdpiFieldReport? = null,
    ) : SelectorUrltestImportResult

    /** Import was rejected as a unit (e.g. a selector named a missing tag, or the JSON was malformed). */
    data class Error(
        val message: String,
        val reason: SingBoxSkipReason? = null,
        val detail: String? = null,
        /** The refused entry when no selector member is usable. */
        val node: SingBoxSkippedNode? = null,
    ) : SelectorUrltestImportResult
}

/**
 * Promotes the `selector` + `urltest` outbound pair the ripdpi-vpn-deploy
 * deployer emits into a RIPDPI selector [ProxyGroup] with a failover policy.
 *
 * Concrete outbounds are mapped by [SingBoxSubscriptionParser]. A `selector`
 * entry becomes a [ProxyGroup] with `isSelector=true`, member order taken from
 * its `outbounds[]` (minus the urltest tag), and `default` carried through as
 * [SelectorUrltestImportResult.defaultMemberTag]. A `urltest` entry becomes the
 * group's [FailoverPolicy.Urltest]. Tag → profile resolution is order
 * independent (a forward-referencing selector resolves); a selector naming a
 * tag absent from the bundle rejects the whole import. A selector member the
 * parser refused or that has no native backend is left out and reported in
 * `skipped`, so the other members still import; a selector with no usable
 * member, or whose `default` is such a member, is rejected. A single concrete
 * outbound with no selector produces one profile and no group; an orphaned
 * urltest with no selector is skipped.
 */
object SelectorUrltestGroupImport {
    /**
     * Imports [payload] into a [SelectorUrltestImportResult]. Concrete profiles
     * and the generated group are stamped with [groupId]. Every selector member is
     * stored with its `ripdpi.endpoints` health; [nowEpochMillis] only picks the initial member.
     */
    @Suppress("ReturnCount", "LongMethod")
    fun import(
        payload: String,
        groupId: String,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): SelectorUrltestImportResult {
        val outbounds =
            when (val extracted = SingBoxSubscriptionParser.extractOutbounds(payload)) {
                is SingBoxSubscriptionParser.OutboundExtraction.Failure -> {
                    return SelectorUrltestImportResult.Error(extracted.message)
                }

                is SingBoxSubscriptionParser.OutboundExtraction.Outbounds -> {
                    extracted.entries
                }
            }

        // First pass: collect the concrete outbound profiles by tag, and the
        // selector / urltest metadata entries.
        val parsed = SingBoxSubscriptionParser.parse(payload, groupId)
        if (parsed !is SingBoxParseResult.Success) {
            return SelectorUrltestImportResult.Error((parsed as SingBoxParseResult.Error).message)
        }
        val profiles = parsed.profiles
        val tags = outbounds.mapNotNullTo(mutableSetOf()) { (it as? JsonObject)?.string("tag") }
        val profileTags = profiles.mapTo(mutableSetOf()) { it.displayName }

        val topology =
            try {
                SelectorTopology(payload, outbounds)
            } catch (_: IllegalArgumentException) {
                return SelectorUrltestImportResult.Error("invalid selector topology")
            }
        val selectorEntry = topology.selector
        val payloadPolicy =
            try {
                PayloadFailoverImport.parse(payload, selectorEntry?.string("tag"))
            } catch (_: IllegalArgumentException) {
                return SelectorUrltestImportResult.Error("Invalid payload failover policy")
            }
        val awgOnly = isDeviceOnlyAwg(parsed, topology)
        if (awgOnly && payloadPolicy != null) {
            return SelectorUrltestImportResult.Error("Payload failover requires remote relay candidates")
        }
        if (selectorEntry == null || awgOnly) {
            // The deployer uses select -> direct for a device-only AWG bundle.
            // It is not a remote relay group; AWG owns the device tunnel.
            return SelectorUrltestImportResult.Success(
                profiles = profiles,
                group = null,
                memberOrder = emptyList(),
                defaultMemberTag = null,
                failoverPolicy = FailoverPolicy.Manual,
                skipped = parsed.skipped,
                outboundTags = tags,
                cloudflareMemberIds = parsed.cloudflareMemberIds,
                memberHealth = parsed.endpointHealth.filterKeys { it in profileTags },
                fieldReport = parsed.fieldReport,
            )
        }

        val memberOrder = topology.memberTags
        // A member with no native backend (RawConfig) is reported with the parser's refused entries.
        val skipped =
            parsed.skipped +
                splitNativeProfiles(
                    profiles.filter { it is ProxyProfile.RawConfig && it.displayName in memberOrder },
                    tags,
                ).second
        val skippedTags = skipped.mapTo(mutableSetOf()) { it.label }
        val absent = memberOrder.filterNot { it in profileTags || it in skippedTags }
        if (absent.isNotEmpty()) {
            return SelectorUrltestImportResult.Error(
                "selector references tag(s) absent from the bundle: ${absent.joinToString(", ")}",
            )
        }
        val legacyPolicy =
            try {
                failoverPolicy(topology.urltest())
            } catch (_: IllegalArgumentException) {
                return SelectorUrltestImportResult.Error("unsupported selector probe topology")
            }
        val failoverPolicy = payloadPolicy?.let { FailoverPolicy.Payload(it) } ?: legacyPolicy

        // Resolve the member tags back to their concrete profiles, in declared
        // selector order, so the group durably carries its candidate set. A
        // non-activatable node (RawConfig: tuic/vmess/wireguard or a
        // blank-credential node) must not become a selectable member that can
        // never connect (audit P1-3).
        val membersByTag = profiles.associateBy { it.displayName }
        val memberProfiles =
            memberOrder
                .mapNotNull(membersByTag::get)
                .filterNot { it is ProxyProfile.RawConfig }

        unusableSelection(memberProfiles, topology, skipped)?.let { return it }
        // Every member is stored with its health; failover re-evaluates it at selection time, so an expired
        // down observation becomes neutral again without a refresh. Only the initial preference uses it now.
        val endpointHealth = orderByEndpointHealth(memberProfiles, parsed.endpointHealth, nowEpochMillis)
        val candidateTags = endpointHealth.members.mapTo(mutableSetOf()) { it.displayName }

        return importedSelector(
            parsed,
            groupId,
            selectorEntry,
            memberProfiles,
            failoverPolicy,
            topology.defaultTags.firstOrNull { it in candidateTags },
        ).copy(endpointHealth = endpointHealth, skipped = skipped, outboundTags = tags)
    }

    // The selection itself must be usable: an unsupported default is never replaced by another member.
    private fun unusableSelection(
        memberProfiles: List<ProxyProfile>,
        topology: SelectorTopology,
        skipped: List<SingBoxSkippedNode>,
    ): SelectorUrltestImportResult.Error? {
        val supportedTags = memberProfiles.mapTo(mutableSetOf()) { it.displayName }
        val unusable =
            memberProfiles.isEmpty() ||
                (topology.defaultTags.isNotEmpty() && topology.defaultTags.none { it in supportedTags })
        if (!unusable) return null
        val refused =
            skipped.firstOrNull { it.label in topology.defaultTags }
                ?: skipped.firstOrNull { it.label in topology.memberTags }
        return SelectorUrltestImportResult.Error(
            message = "selector has no supported candidate for its selection",
            reason = refused?.reason,
            detail = refused?.detail,
            node = refused,
        )
    }

    private fun isDeviceOnlyAwg(
        parsed: SingBoxParseResult.Success,
        topology: SelectorTopology,
    ): Boolean =
        parsed.amneziaWgProfiles.isNotEmpty() && parsed.profiles.isEmpty() &&
            parsed.skipped.isEmpty() && topology.selectsOnlyDirect()

    private fun importedSelector(
        parsed: SingBoxParseResult.Success,
        groupId: String,
        selectorEntry: JsonObject,
        memberProfiles: List<ProxyProfile>,
        failoverPolicy: FailoverPolicy,
        initialMemberTag: String?,
    ): SelectorUrltestImportResult.Success {
        val memberHealth = parsed.endpointHealth.filterKeys { tag -> memberProfiles.any { it.displayName == tag } }
        return SelectorUrltestImportResult.Success(
            profiles = parsed.profiles,
            group =
                selectorGroup(groupId, selectorEntry, memberProfiles, failoverPolicy, parsed.packageRoutingRules)
                    .copy(
                        initialMemberId = memberProfiles.firstOrNull { it.displayName == initialMemberTag }?.id,
                        cloudflareMemberIds =
                            parsed.cloudflareMemberIds.orEmpty().intersect(
                                memberProfiles.map { it.id }.toSet(),
                            ),
                        memberHealth = memberHealth,
                        fieldReport = parsed.fieldReport,
                    ),
            memberOrder = memberProfiles.map { it.displayName },
            defaultMemberTag = selectorEntry.string("default"),
            failoverPolicy = failoverPolicy,
            skipped = parsed.skipped,
            cloudflareMemberIds = parsed.cloudflareMemberIds,
            memberHealth = memberHealth,
            fieldReport = parsed.fieldReport,
        )
    }

    private fun failoverPolicy(urltest: JsonObject?): FailoverPolicy =
        urltest?.let(::importUrltestPolicy) ?: FailoverPolicy.Manual

    private fun selectorGroup(
        groupId: String,
        selector: JsonObject,
        members: List<ProxyProfile>,
        failoverPolicy: FailoverPolicy,
        packageRoutingRules: List<PackageRoutingRule>,
    ): ProxyGroup =
        ProxyGroup(
            id = groupId,
            name = selector.string("tag") ?: groupId,
            type = ProxyGroupType.SUBSCRIPTION,
            order = 0,
            isSelector = true,
            members = members,
            failover = failoverPolicy.toSelectorFailover(),
            packageRoutingRules = packageRoutingRules,
        )

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
