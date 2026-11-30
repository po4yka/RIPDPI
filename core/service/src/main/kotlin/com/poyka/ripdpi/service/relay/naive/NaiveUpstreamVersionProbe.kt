package com.poyka.ripdpi.service.relay.naive

import com.poyka.ripdpi.data.AppCoroutineDispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val NaiveUpstreamBinaryName = "ripdpi-naive-chromium"

internal const val NaiveRustHelperBinaryName = "ripdpi-naiveproxy"

internal const val NaiveUpstreamVersionPrefix = "naive 154.0.8037.49"

private const val NaiveUpstreamVersionTimeoutMillis = 5_000L

/** Prints the first line of `<exe> --version`, or null when it cannot run. */
internal fun interface NaiveUpstreamVersionProbe {
    suspend fun versionLine(binary: NaiveProxyBinaryRef): String?
}

@Singleton
internal class DefaultNaiveUpstreamVersionProbe
    internal constructor(
        private val ioDispatcher: CoroutineDispatcher,
        private val timeoutMillis: Long,
    ) : NaiveUpstreamVersionProbe {
        @Inject
        constructor(dispatchers: AppCoroutineDispatchers) : this(dispatchers.io, NaiveUpstreamVersionTimeoutMillis)

        override suspend fun versionLine(binary: NaiveProxyBinaryRef): String? =
            runInterruptible(ioDispatcher) {
                try {
                    val process = ProcessBuilder(binary.absolutePath, "--version").redirectErrorStream(true).start()
                    try {
                        process.outputStream.close()
                        if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                            null
                        } else {
                            process.inputStream
                                .bufferedReader()
                                .use { it.readLine() }
                                ?.trim()
                        }
                    } finally {
                        process.destroyForcibly()
                    }
                } catch (_: IOException) {
                    null
                }
            }
    }

/** A DNS hostname (letters, digits, `-`, `.`) or an IP literal; anything else could inject config text. */
internal fun isValidProxyHost(host: String): Boolean =
    isIpLiteralHost(host) ||
        (host.isNotEmpty() && host.split('.').all { label -> label.isNotEmpty() && label.all(::isHostnameChar) })

private fun isHostnameChar(char: Char): Boolean =
    char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char == '-'

internal fun isPinnedUpstreamVersion(line: String?): Boolean {
    val rest = line?.takeIf { it.startsWith(NaiveUpstreamVersionPrefix) }?.removePrefix(NaiveUpstreamVersionPrefix)
    // "naive 154.0.8037.491" is another release, not the pinned one.
    return rest != null && (rest.isEmpty() || !(rest[0].isDigit() || rest[0] == '.'))
}
