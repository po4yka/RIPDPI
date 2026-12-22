package com.poyka.ripdpi.platform.locale

internal fun bracketedHost(host: String): String = if (':' in host && !host.startsWith('[')) "[$host]" else host

internal fun endpointLabel(
    host: String,
    port: Int,
): String = "${bracketedHost(host)}:$port"
