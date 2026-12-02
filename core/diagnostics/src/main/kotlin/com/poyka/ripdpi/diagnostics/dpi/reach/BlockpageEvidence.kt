package com.poyka.ripdpi.diagnostics.dpi.reach

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull

internal object BlockpageEvidence {
    const val MaxBodyBytes = 8192

    private data class Fingerprint(
        val id: String,
        val pattern: String,
        val scope: String,
        val confidence: String,
    )

    private val catalog by lazy {
        BlockpageEvidence::class.java
            .getResourceAsStream("/ripdpi/blockpage_fingerprints.csv")
            ?.bufferedReader()
            ?.useLines { lines ->
                lines
                    .drop(1)
                    .map { it.split(',') }
                    .filter { it.size == 6 && it[1] == "body" && it[2] == "contains" }
                    .map { Fingerprint(it[0], it[3], it[4], it[5]) }
                    .toList()
            }.orEmpty()
    }

    private data class Destination(
        val id: String,
        val url: HttpUrl,
        val isp: Boolean,
        val bodyPattern: Regex,
    )

    private val destinations by lazy {
        catalog
            .filter { it.confidence == "high" && (it.scope == "isp" || it.scope == "nat") }
            .mapNotNull { fingerprint ->
                val url = "https://${fingerprint.pattern}".toHttpUrlOrNull() ?: return@mapNotNull null
                Destination(
                    fingerprint.id,
                    url,
                    fingerprint.scope == "isp",
                    Regex(
                        "(?<![a-z0-9_.-])${Regex.escape(fingerprint.pattern)}(?![a-z0-9_.-])",
                        RegexOption.IGNORE_CASE,
                    ),
                )
            }
    }

    private val noticeHeadings by lazy {
        val ids =
            setOf("rkn_blocked_ru", "rkn_blocked_en", "generic_restricted", "generic_isp_block", "generic_govblock")
        catalog.filter { it.id in ids }.mapTo(mutableSetOf()) { it.pattern.lowercase() }
    }

    private val heading = Regex("""<(title|h1)\b[^>]*>\s*([^<>]{1,160}?)\s*</\1\s*>""", RegexOption.IGNORE_CASE)

    private val inertHtml =
        Regex("""(?is)<!--.*?(?:-->|$)|<(script|style|template|textarea|pre|code)\b[^>]*>.*?(?:</\1\s*>|$)""")

    fun redirect(url: HttpUrl?): String? {
        if (url == null) return null
        val standardAuthority =
            url.port == HttpUrl.defaultPort(url.scheme) && url.username.isEmpty() && url.password.isEmpty()
        return destinations
            .firstOrNull { entry ->
                val path = entry.url.encodedPath
                standardAuthority && entry.isp && url.host == entry.url.host &&
                    (path == "/" || url.encodedPath == path || url.encodedPath.startsWith("$path/"))
            }?.id
    }

    fun body(
        bytes: ByteArray,
        contentType: String?,
    ): String? {
        val mediaType = contentType?.toMediaTypeOrNull()
        val isHtml = mediaType?.let { "${it.type}/${it.subtype}" } in setOf("text/html", "application/xhtml+xml")
        if (bytes.size !in 1..MaxBodyBytes || (contentType != null && !isHtml)) return null
        val html = bytes.toString(mediaType?.charset() ?: Charsets.UTF_8)
        val activeHtml = inertHtml.replace(html, " ")
        val hasNotice = heading.findAll(activeHtml).any { it.groupValues[2].trim().lowercase() in noticeHeadings }
        return if (hasNotice && (isHtml || html.trimStart().startsWith('<'))) {
            destinations.firstOrNull { it.bodyPattern.containsMatchIn(activeHtml) }?.id
        } else {
            null
        }
    }
}
