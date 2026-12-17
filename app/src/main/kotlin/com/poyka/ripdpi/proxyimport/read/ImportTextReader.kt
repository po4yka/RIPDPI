package com.poyka.ripdpi.proxyimport.read

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import com.poyka.ripdpi.data.subscription.MaxSubscriptionPayloadBytes
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.proxyimport.PendingProxyImportStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** U+FEFF, which some editors put at the start of a UTF-8 file or share text. */
internal val ByteOrderMark: String = Char(0xFEFF).toString()

/** Largest shared or picked import file RIPDPI reads; real `.conf` files and keys are a few KiB. */
internal const val MaxImportFileBytes = PendingProxyImportStore.MaxAmneziaWgConfBytes
private const val ImportReadTimeoutMillis = 3_000L
private const val ImportReadConcurrency = 2
private const val ImportWorkerIdleSeconds = 30L

/** A local RIPDPI bundle may be as large as a remote subscription body. */
internal const val MaxLocalBundleBytes = MaxSubscriptionPayloadBytes.toInt()

/** Check the UTF-8 size before parsing and bound the encoding allocation for large strings. */
internal fun isWithinImportTextLimit(
    text: String,
    maxBytes: Int = MaxImportFileBytes,
): Boolean = text.length <= maxBytes && text.toByteArray(Charsets.UTF_8).size <= maxBytes

internal fun isWithinLocalBundleLimit(text: String): Boolean = isWithinImportTextLimit(text, MaxLocalBundleBytes)

/** Returns null for a failed, timed-out, oversized, or binary import. Admission never queues work. */
internal suspend fun readImportText(
    resolver: ContentResolver,
    uri: Uri,
    maxBytes: Int = MaxImportFileBytes,
    nanoTime: () -> Long = SystemAppClock::nanoTime,
): String? =
    withTimeoutOrNull(ImportReadTimeoutMillis) {
        suspendCancellableCoroutine { continuation ->
            val request = ImportReadRequest(resolver, uri, maxBytes, nanoTime) { continuation.resume(it) }
            continuation.invokeOnCancellation { request.cancel() }
            try {
                ImportReaderWorkers.reads.execute(request)
            } catch (_: RejectedExecutionException) {
                request.complete(null)
            }
        }
    }

private object ImportReaderWorkers {
    val reads = boundedExecutor("ripdpi-import-read")
    val cancellations = boundedExecutor("ripdpi-import-cancel")

    private fun boundedExecutor(name: String): ThreadPoolExecutor =
        ThreadPoolExecutor(
            0,
            ImportReadConcurrency,
            ImportWorkerIdleSeconds,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            { runnable -> Thread(runnable, name).apply { isDaemon = true } },
        )
}

private class ImportReadRequest(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val maxBytes: Int,
    private val nanoTime: () -> Long,
    onComplete: (String?) -> Unit,
) : Runnable {
    private val cancelled = AtomicBoolean(false)
    private val cancellationSignal = CancellationSignal()
    private val completion = AtomicReference<((String?) -> Unit)?>(onComplete)
    private val deadlineNanos = nanoTime() + TimeUnit.MILLISECONDS.toNanos(ImportReadTimeoutMillis)

    override fun run() {
        // Provider failures must not crash the process that also hosts the VPN.
        val text =
            runCatching {
                if (cancelled.get() || nanoTime() >= deadlineNanos) return@runCatching null
                resolver.openAssetFileDescriptor(uri, "r", cancellationSignal)?.use { descriptor ->
                    readImportDescriptor(descriptor, deadlineNanos, maxBytes, nanoTime, cancelled::get)
                }
            }.getOrNull()
        complete(text)
    }

    fun complete(text: String?) {
        completion.getAndSet(null)?.invoke(text)
    }

    fun cancel() {
        cancelled.set(true)
        completion.set(null)
        // Cancellation can call an untrusted provider through Binder. Keep it off Main and bounded too.
        try {
            ImportReaderWorkers.cancellations.execute { runCatching { cancellationSignal.cancel() } }
        } catch (_: RejectedExecutionException) {
            // A provider that ignores cancellation may occupy a worker, but cannot grow either pool.
        }
    }
}

/** Decodes a bounded UTF-8 file and strips an optional byte-order mark. */
internal fun decodeImportText(
    bytes: ByteArray,
    maxBytes: Int = MaxImportFileBytes,
): String? = bytes.takeIf { it.size <= maxBytes }?.let(::decodeUtf8OrNull)?.removePrefix(ByteOrderMark)

internal fun decodeUtf8OrNull(bytes: ByteArray): String? =
    try {
        Charsets.UTF_8
            .newDecoder()
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
