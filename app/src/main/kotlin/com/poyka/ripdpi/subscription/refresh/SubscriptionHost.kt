package com.poyka.ripdpi.subscription.refresh

internal fun subscriptionHost(url: String): String {
    val authority =
        url
            .substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
    return if (authority.startsWith("[")) {
        authority.substringBefore(']', missingDelimiterValue = "").let { if (it.isEmpty()) "" else "$it]" }
    } else {
        authority.substringBefore(':')
    }
}
