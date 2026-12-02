package com.poyka.ripdpi.diagnostics.dpi.http

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val HttpFullResponse = 200
internal val HttpSuccessStatusRange = HttpFullResponse..299

internal suspend fun Call.readTransferResponse(read: (Response) -> Unit) {
    withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try {
                execute().use(read)
                continuation.resume(Unit)
            } catch (error: IOException) {
                continuation.resumeWithException(error)
            } catch (error: SecurityException) {
                continuation.resumeWithException(error)
            }
        }
    }
}
