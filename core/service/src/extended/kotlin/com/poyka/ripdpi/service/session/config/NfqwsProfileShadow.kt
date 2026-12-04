package com.poyka.ripdpi.service.session.config

internal const val MaxRootHelperStrategyArgs = 256

internal data class NfqwsProfileShadow(
    val coveringProfile: Int,
    val lastProfile: Int,
)

internal fun nfqwsProfileShadow(args: List<String>): NfqwsProfileShadow? {
    if (args.size > MaxRootHelperStrategyArgs + 1 || args.firstOrNull() != "nfqws2") return null
    val scan = ProfileScan()
    return if (args.asSequence().drop(1).all(scan::accept)) scan.result() else null
}

private class ProfileScan {
    private var profile = Profile()
    private val templates = mutableMapOf<String, Boolean>()
    private var profileCount = 0
    private var firstUniversal: Int? = null

    fun accept(argument: String): Boolean {
        val option = argument.substringBefore('=')
        val value = argument.substringAfter('=', "").takeIf { '=' in argument }
        return when (option) {
            "--new" -> {
                val valid = finish()
                profile = Profile(name = value)
                valid
            }

            "--skip" -> {
                profile.skipped = true
                value == null
            }

            "--name" -> {
                profile.name = value
                !value.isNullOrEmpty()
            }

            "--template" -> {
                profile.template = true
                if (value != null) profile.name = value
                true
            }

            "--import" -> {
                val filtered = templates[value] ?: return false
                profile.filtered = profile.filtered || filtered
                true
            }

            in MatchOptions -> {
                profile.filtered = true
                !value.isNullOrEmpty()
            }

            in ValueOptions -> {
                !value.isNullOrEmpty()
            }

            in FlagOptions -> {
                value == null
            }

            in OptionalValueOptions -> {
                true
            }

            else -> {
                false
            }
        }
    }

    fun result(): NfqwsProfileShadow? {
        if (!finish()) return null
        return firstUniversal?.takeIf { it < profileCount }?.let { NfqwsProfileShadow(it, profileCount) }
    }

    private fun finish(): Boolean =
        when {
            profile.skipped -> {
                true
            }

            profile.template -> {
                profile.name?.let { templates.put(it, profile.filtered) == null } ?: true
            }

            else -> {
                profileCount++
                if (!profile.filtered && firstUniversal == null) firstUniversal = profileCount
                true
            }
        }

    private class Profile(
        var name: String? = null,
        var filtered: Boolean = false,
        var skipped: Boolean = false,
        var template: Boolean = false,
    )
}

private val MatchOptions =
    setOf(
        "--filter-l3",
        "--filter-l7",
        "--filter-mark",
        "--filter-ssid",
        "--filter-tcp",
        "--filter-udp",
        "--filter-icmp",
        "--filter-ipp",
        "--hostlist",
        "--hostlist-exclude",
        "--hostlist-domains",
        "--hostlist-exclude-domains",
        "--hostlist-auto",
        "--ipset",
        "--ipset-ip",
        "--ipset-exclude",
        "--ipset-exclude-ip",
    )

private val ValueOptions =
    setOf(
        "--ctrack-timeouts",
        "--ipcache-lifetime",
        "--blob",
        "--lua-init",
        "--lua-gc",
        "--cookie",
        "--payload",
        "--in-range",
        "--out-range",
        "--lua-desync",
        "--hostlist-auto-fail-threshold",
        "--hostlist-auto-fail-time",
        "--hostlist-auto-retrans-threshold",
        "--hostlist-auto-retrans-maxseq",
        "--hostlist-auto-incoming-maxseq",
        "--hostlist-auto-udp-in",
        "--hostlist-auto-udp-out",
    )

private val FlagOptions = setOf("--bind-fix4", "--bind-fix6")

private val OptionalValueOptions =
    setOf(
        "--comment",
        "--ctrack-disable",
        "--payload-disable",
        "--server",
        "--ipcache-hostname",
        "--reasm-disable",
        "--hostlist-auto-retrans-reset",
        "--filter-ssid-neg",
    )

private val ProfileOptions = setOf("--new", "--skip", "--name", "--template", "--import")

internal fun nfqwsOptionAllowed(name: String): Boolean =
    name in ProfileOptions || name in MatchOptions || name in ValueOptions || name in FlagOptions ||
        name in OptionalValueOptions

internal fun nfqwsOptionRequiresValue(name: String): Boolean =
    name in MatchOptions || name in ValueOptions || name == "--name" || name == "--import"
