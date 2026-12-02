package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.serialization.Serializable

@Serializable
internal data class LearnedHostRequest(
    val action: String,
    val scopeKey: String? = null,
    val host: String? = null,
    val revision: String? = null,
    val confirmation: String? = null,
    val afterScopeKey: String? = null,
    val afterHost: String? = null,
    val query: String = "",
) {
    fun encode(): String = RipDpiJson.encodeToString(this)

    companion object {
        fun list(
            after: LearnedHostCursor?,
            query: String,
        ): LearnedHostRequest =
            LearnedHostRequest("list", afterScopeKey = after?.scope, afterHost = after?.host, query = query)

        fun forget(entry: LearnedHostEntry): LearnedHostRequest =
            LearnedHostRequest("forget", entry.scope, entry.host, entry.revision)

        fun recheck(entry: LearnedHostEntry): LearnedHostRequest =
            LearnedHostRequest("recheck", entry.scope, entry.host, entry.revision)

        fun confirm(
            entry: LearnedHostEntry,
            confirmation: String,
        ): LearnedHostRequest = LearnedHostRequest("confirm", entry.scope, entry.host, entry.revision, confirmation)
    }
}

@Serializable
internal data class LearnedHostResponse(
    val status: String,
    val confirmation: String? = null,
    val activeScopeKey: String? = null,
    val entries: List<LearnedHostWireEntry>? = null,
    val nextScopeKey: String? = null,
    val nextHost: String? = null,
) {
    fun page(
        after: LearnedHostCursor?,
        currentScope: String?,
    ): LearnedHostList {
        if (status != "ok" || entries == null) return LearnedHostList.Failed
        val recheckScope = activeScopeKey?.takeIf { it == currentScope }
        val last = entries.lastOrNull()
        val next = last?.let { LearnedHostCursor(it.scopeKey, it.host) }
        return when {
            nextScopeKey == null && nextHost == null -> {
                LearnedHostList.Available(entries.map { it.toEntry(recheckScope) })
            }

            next != null && next != after && next.scope == nextScopeKey && next.host == nextHost -> {
                LearnedHostList.Available(entries.map { it.toEntry(recheckScope) }, next)
            }

            else -> {
                LearnedHostList.Failed
            }
        }
    }

    fun actionResult(success: LearnedHostActionResult): LearnedHostActionResult =
        when (status) {
            "ok" -> success
            "stale" -> LearnedHostActionResult.Stale
            "busy" -> LearnedHostActionResult.Busy
            "unavailable" -> LearnedHostActionResult.Unavailable
            "inconclusive" -> LearnedHostActionResult.NoReply
            else -> LearnedHostActionResult.Failed
        }

    companion object {
        fun decode(json: String): LearnedHostResponse = RipDpiJson.decodeFromString(json)
    }
}

@Serializable
internal data class LearnedHostWireEntry(
    val scopeKey: String,
    val host: String,
    val revision: String,
    val preferredGroups: List<Int>,
    val groupStats: List<LearnedHostGroupStats>,
    val updatedAtMs: Long,
    val blockedUntilMs: Long? = null,
    val lastBlockSignal: String? = null,
    val lastBlockProvider: String? = null,
) {
    fun toEntry(activeScopeKey: String?): LearnedHostEntry =
        LearnedHostEntry(
            scope = scopeKey,
            host = host,
            revision = revision,
            canRecheck = scopeKey == activeScopeKey,
            preferredGroups = preferredGroups,
            groupStats = groupStats.associateBy { it.groupIndex },
            updatedAtMs = updatedAtMs,
            blockedUntilMs = blockedUntilMs,
            lastBlockSignal = lastBlockSignal,
            lastBlockProvider = lastBlockProvider,
        )
}

internal fun recheckLearnedHost(
    host: LearnedHostEntry,
    currentScope: () -> String?,
    epochs: DiagnosticsNetworkEpochProvider,
    request: (LearnedHostRequest) -> LearnedHostResponse?,
): LearnedHostActionResult {
    val epoch = epochs.capture() ?: return LearnedHostActionResult.Unavailable
    if (currentScope() != host.scope) return LearnedHostActionResult.Unavailable
    val response = request(LearnedHostRequest.recheck(host))
    val confirmation = response?.confirmation
    return when {
        response?.status != "ready" -> {
            response?.actionResult(LearnedHostActionResult.Failed)
                ?: LearnedHostActionResult.Failed
        }

        confirmation.isNullOrEmpty() -> {
            LearnedHostActionResult.Failed
        }

        currentScope() != host.scope || epochs.capture() != epoch -> {
            LearnedHostActionResult.Unavailable
        }

        else -> {
            request(LearnedHostRequest.confirm(host, confirmation))?.actionResult(LearnedHostActionResult.Answered)
                ?: LearnedHostActionResult.Failed
        }
    }
}
