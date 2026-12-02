package com.poyka.ripdpi.core

import android.util.Base64
import androidx.annotation.Keep
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import java.io.IOException
import javax.inject.Inject

internal object RipDpiNativeLoader {
    init {
        System.loadLibrary("ripdpi")
    }

    fun ensureLoaded() {
        // Accessing this object triggers the init block (library load).
    }
}

@Keep
object LearnedHostNativeBindings {
    init {
        RipDpiNativeLoader.ensureLoaded()
    }

    external fun jniManage(
        storePath: String,
        requestJson: String,
    ): String
}

interface NativeOwnedTlsHttpFetcherBindings {
    fun createRequest(): Long

    fun execute(
        requestHandle: Long,
        requestJson: String,
    ): String

    fun cancelRequest(requestHandle: Long)

    fun releaseRequest(requestHandle: Long)
}

class NativeOwnedTlsHttpFetcherNativeBindings
    @Inject
    constructor() : NativeOwnedTlsHttpFetcherBindings {
        override fun createRequest(): Long {
            val payload =
                dispatch(NativeOwnedTlsHttpCommand(operation = "create"))
                    ?: throw IOException("native TLS fetch bridge returned no request handle")
            return RipDpiJson.decodeFromString(NativeOwnedTlsHttpReservation.serializer(), payload).requestHandle
        }

        override fun execute(
            requestHandle: Long,
            requestJson: String,
        ): String =
            dispatch(NativeOwnedTlsHttpCommand("execute", requestHandle, requestJson))
                ?: throw IOException("native TLS fetch bridge returned no response")

        override fun cancelRequest(requestHandle: Long) {
            dispatch(NativeOwnedTlsHttpCommand("cancel", requestHandle))
        }

        override fun releaseRequest(requestHandle: Long) {
            dispatch(NativeOwnedTlsHttpCommand("release", requestHandle))
        }

        private fun dispatch(command: NativeOwnedTlsHttpCommand): String? {
            RipDpiNativeLoader.ensureLoaded()
            return jniExecute(RipDpiJson.encodeToString(command))
        }

        private external fun jniExecute(requestJson: String): String?
    }

@Serializable
private data class NativeOwnedTlsHttpCommand(
    val operation: String,
    val requestHandle: Long? = null,
    val requestJson: String? = null,
)

@Serializable
private data class NativeOwnedTlsHttpReservation(
    val requestHandle: Long,
)

fun interface NativeDnsMorphFetcherBindings {
    fun fetch(requestJson: String): String?
}

class NativeDnsMorphFetcherNativeBindings
    @Inject
    constructor() : NativeDnsMorphFetcherBindings {
        override fun fetch(requestJson: String): String? {
            RipDpiNativeLoader.ensureLoaded()
            return jniFetch(requestJson)
        }

        private external fun jniFetch(requestJson: String): String?
    }

@Serializable
data class StrategyProbeResultDto(
    @SerialName("strategy_id")
    val strategyId: String,
    val domain: String,
    val success: Boolean,
    @SerialName("latency_ms")
    val latencyMs: Long,
)

interface StrategyEngineBindings {
    fun luaLoadScript(
        baseDir: String,
        path: String,
    ): String?

    fun luaReloadConfig(): String?

    fun luaListStrategies(): Array<String>?

    fun luaLoadedScriptPaths(): Array<String>?

    fun luaValidateScript(path: String): String?

    fun validateStrategyConfigText(configText: String): String?

    fun injectProbeResults(results: Array<StrategyProbeResultDto>): String?
}

class StrategyEngineNativeBindings internal constructor() : StrategyEngineBindings {
    init {
        RipDpiNativeLoader.ensureLoaded()
    }

    external override fun luaLoadScript(
        baseDir: String,
        path: String,
    ): String?

    external override fun luaReloadConfig(): String?

    external override fun luaListStrategies(): Array<String>?

    external override fun luaLoadedScriptPaths(): Array<String>?

    external override fun luaValidateScript(path: String): String?

    external override fun validateStrategyConfigText(configText: String): String?

    override fun injectProbeResults(results: Array<StrategyProbeResultDto>): String? =
        injectProbeResultsJson(StrategyProbeResultJson.encodeToString(results.toList()))

    private external fun injectProbeResultsJson(resultsJson: String): String?
}

private val StrategyProbeResultJson =
    RipDpiEncodeDefaultsJson

fun interface GeoDatabaseValidator {
    fun validate(
        path: String,
        isGeosite: Boolean,
    )
}

class NativeGeoDatabaseValidator
    @Inject
    constructor() : GeoDatabaseValidator {
        init {
            RipDpiNativeLoader.ensureLoaded()
        }

        override fun validate(
            path: String,
            isGeosite: Boolean,
        ) {
            require(jniValidateGeoDatabase(path, isGeosite)) { "Geo database validation failed" }
        }

        private external fun jniValidateGeoDatabase(
            path: String,
            isGeosite: Boolean,
        ): Boolean
    }

object RipDpiCdnEchNativeBindings {
    init {
        RipDpiNativeLoader.ensureLoaded()
    }

    fun refresh(): String = jniRefreshCdnEch() ?: "{\"ok\":false,\"error\":\"native_returned_null\"}"

    data class Snapshot(
        val configBytes: ByteArray,
        val fetchedAtUnixMs: Long,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Snapshot) return false
            return fetchedAtUnixMs == other.fetchedAtUnixMs && configBytes.contentEquals(other.configBytes)
        }

        override fun hashCode(): Int = 31 * configBytes.contentHashCode() + fetchedAtUnixMs.hashCode()
    }

    fun snapshot(): Snapshot? {
        val payload = jniSnapshotCdnEch()?.toCdnEchSnapshotPayloadOrNull()
        val bytes = payload?.configBase64?.decodeBase64OrNull()
        return if (payload?.hasPersistedSnapshot == true && bytes != null) {
            Snapshot(configBytes = bytes, fetchedAtUnixMs = payload.fetchedAtUnixMs)
        } else {
            null
        }
    }

    private fun String.toCdnEchSnapshotPayloadOrNull(): CdnEchSnapshotPayload? =
        try {
            nativeBridgeJson.decodeFromString(CdnEchSnapshotPayload.serializer(), this)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun String.decodeBase64OrNull(): ByteArray? =
        try {
            Base64.decode(this, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            null
        }

    fun seed(snapshot: Snapshot): String {
        val configBase64 = Base64.encodeToString(snapshot.configBytes, Base64.NO_WRAP)
        return jniSeedCdnEch(configBase64, snapshot.fetchedAtUnixMs)
            ?: "{\"ok\":false,\"error\":\"native_returned_null\"}"
    }

    @JvmStatic
    private external fun jniRefreshCdnEch(): String?

    @JvmStatic
    private external fun jniSnapshotCdnEch(): String?

    @JvmStatic
    private external fun jniSeedCdnEch(
        configBase64: String,
        fetchedAtUnixMs: Long,
    ): String?
}

@Serializable
private data class CdnEchSnapshotPayload(
    val ok: Boolean = false,
    val empty: Boolean = false,
    @SerialName("fetchedAtUnixMs")
    val fetchedAtUnixMs: Long = 0L,
    @SerialName("configBase64")
    val configBase64: String? = null,
) {
    val hasPersistedSnapshot: Boolean
        get() = ok && !empty && fetchedAtUnixMs > 0L && !configBase64.isNullOrBlank()
}

private val nativeBridgeJson = RipDpiJson

object RipDpiSharedPriorsNativeBindings {
    init {
        RipDpiNativeLoader.ensureLoaded()
    }

    fun applySharedPriors(
        manifestJson: String,
        priorsBytes: ByteArray,
        watermarkPath: String,
    ): String {
        val priorsBase64 = Base64.encodeToString(priorsBytes, Base64.NO_WRAP)
        return jniApplySharedPriors(manifestJson, priorsBase64, watermarkPath)
            ?: "{\"ok\":false,\"error\":\"native_returned_null\"}"
    }

    @Suppress("LongParameterList")
    @JvmStatic
    private external fun jniApplySharedPriors(
        manifestJson: String,
        priorsBase64: String,
        watermarkPath: String,
    ): String?
}

object RipDpiPlatformCapabilities {
    @Volatile private var cachedSeqOverlapSupported: Boolean? = null

    fun seqovlSupported(): Boolean {
        cachedSeqOverlapSupported?.let { return it }
        return synchronized(this) {
            cachedSeqOverlapSupported ?: querySeqovlSupported().also { cachedSeqOverlapSupported = it }
        }
    }

    private fun querySeqovlSupported(): Boolean =
        try {
            RipDpiNativeLoader.ensureLoaded()
            jniSeqovlSupported()
        } catch (_: LinkageError) {
            false
        }

    private external fun jniSeqovlSupported(): Boolean
}

object NativeEchTlsHandshakeBridge {
    fun createRequest(): Long {
        RipDpiNativeLoader.ensureLoaded()
        return jniCreateRequest()
    }

    fun connect(
        requestHandle: Long,
        requestJson: String,
    ): String? {
        RipDpiNativeLoader.ensureLoaded()
        return jniConnect(requestHandle, requestJson)
    }

    fun cancelRequest(requestHandle: Long) {
        RipDpiNativeLoader.ensureLoaded()
        jniCancelRequest(requestHandle)
    }

    fun releaseRequest(requestHandle: Long) {
        RipDpiNativeLoader.ensureLoaded()
        jniReleaseRequest(requestHandle)
    }

    @JvmStatic
    private external fun jniCreateRequest(): Long

    @JvmStatic
    private external fun jniConnect(
        requestHandle: Long,
        requestJson: String,
    ): String?

    @JvmStatic
    private external fun jniCancelRequest(requestHandle: Long)

    @JvmStatic
    private external fun jniReleaseRequest(requestHandle: Long)
}

fun interface RuntimeReadinessListener {
    fun onRuntimeReady()
}
