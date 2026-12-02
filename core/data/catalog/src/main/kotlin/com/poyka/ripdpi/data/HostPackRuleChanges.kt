package com.poyka.ripdpi.data

data class HostPackRuleChanges(
    val added: List<String>,
    val removed: List<String>,
    val includeSubdomains: List<String>,
    val exactOnly: List<String>,
    val changed: List<String>,
) {
    val isEmpty: Boolean
        get() =
            added.isEmpty() && removed.isEmpty() && includeSubdomains.isEmpty() && exactOnly.isEmpty() &&
                changed.isEmpty()
}

private val UnchangedRules = HostPackRuleChanges(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

fun previewHostPackChanges(
    currentTargetText: String,
    presetHosts: List<String>,
    applyMode: String,
): HostPackRuleChanges {
    val nextText = updatedHostPackText(currentTargetText, presetHosts, applyMode)
    if (nextText == currentTargetText) return UnchangedRules
    val before = rulesByName(currentTargetText)
    val after = rulesByName(nextText)
    val added = mutableListOf<String>()
    val includeSubdomains = mutableListOf<String>()
    val exactOnly = mutableListOf<String>()
    val changed = mutableListOf<String>()
    for ((name, rule) in after) {
        val previous = before[name]
        when {
            previous == null -> added += rule
            previous == rule -> Unit
            previous == "^$name" && rule == name -> includeSubdomains += name
            previous == name && rule == "^$name" -> exactOnly += name
            else -> changed += "$previous → $rule"
        }
    }
    return HostPackRuleChanges(
        added,
        before
            .filterKeys {
                it !in after
            }.values
            .toList(),
        includeSubdomains,
        exactOnly,
        changed,
    )
}

private fun rulesByName(text: String): Map<String, String> =
    buildMap {
        for (token in hostListTokens(text)) {
            val rule = canonicalHostListRule(token)
            if (rule == null) {
                put(token, token)
            } else {
                putIfAbsent(rule.trimStart('!', '^'), rule)
            }
        }
    }
