package com.poyka.ripdpi.service.packetbackend

import android.content.Context
import android.os.Build
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

enum class RootHelperState(
    val unavailable: Boolean = false,
) {
    Stopped,
    Starting,
    Ready,
    Failed(unavailable = true),
    OrdinaryConnection(unavailable = true),
}

/**
 * Manages the lifecycle of the root helper binary.
 *
 * When root mode is enabled, extracts the helper binary from APK assets,
 * starts it via `su`, and monitors its Unix socket for readiness.
 */
@Singleton
open class RootHelperManager
    @Inject
    constructor(
        private val activeProtectSocketPathProvider: ActiveProtectSocketPathProvider,
    ) {
        constructor() : this(ActiveProtectSocketPathProvider())

        internal constructor(
            binaryExtractor: (Context) -> File,
            processLaunchAttempts: (File, File, File) -> List<RootHelperLaunchAttempt>,
            readinessProbe: suspend (File, Long, Long) -> Boolean,
            shutdownRequester: ((String, String?) -> Unit)? = null,
            endpointCleanup: ((File, File) -> Unit)? = null,
            nfqwsRequester: ((String, String, String, JsonObject) -> JsonObject)? = null,
            nfqwsExtractor: ((Context) -> File)? = null,
            nfqwsDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ) : this() {
            this.binaryExtractor = binaryExtractor
            this.processLaunchAttempts = processLaunchAttempts
            this.readinessProbe = readinessProbe
            this.shutdownRequester = shutdownRequester ?: RootHelperIpc::shutdown
            endpointCleanup?.let { this.endpointCleanup = it }
            this.nfqwsRequester = nfqwsRequester ?: RootHelperIpc::request
            this.nfqwsExtractor = nfqwsExtractor ?: NfqwsBackendAssets::extract
            this.nfqwsDispatcher = nfqwsDispatcher
        }

        private val retryRequested = AtomicBoolean()
        private val mutableState = MutableStateFlow(RootHelperState.Stopped)
        val state = mutableState.asStateFlow()
        private val mutableAccessResult = MutableStateFlow<RootAccessResult?>(null)
        val lastAccessResult = mutableAccessResult.asStateFlow()

        fun recordAccessResult(result: RootAccessResult?) {
            mutableAccessResult.value = result
        }

        private val backendSession = AtomicReference<NfqwsBackendSession?>(null)
        private var backendMonitor: Job? = null
        private var helperMonitor: Job? = null
        private var authorizationMonitor: Job? = null
        private var nfqwsRequester: (String, String, String, JsonObject) -> JsonObject = RootHelperIpc::request
        private var nfqwsExtractor: (Context) -> File = NfqwsBackendAssets::extract
        private var nfqwsDispatcher: CoroutineDispatcher = Dispatchers.IO
        private var helperProcess: Process? = null
        private var helperOutput: RootHelperOutputDrainer? = null
        private var helperEndpoint: RootHelperEndpoint? = null
        private val activeSocketPath: String?
            get() = helperEndpoint?.takeIf { it.ready }?.socket?.absolutePath
        private val activeNoncePath: String?
            get() = helperEndpoint?.takeIf { it.ready }?.nonceFile?.absolutePath
        private var binaryExtractor: (Context) -> File = { context -> extractBinary(context) }
        private var processLaunchAttempts: (File, File, File) -> List<RootHelperLaunchAttempt> =
            { binary, socket, nonceFile -> buildRootHelperLaunchAttempts(binary, socket, nonceFile) }
        private var readinessProbe: suspend (File, Long, Long) -> Boolean = { socket, timeoutMs, pollIntervalMs ->
            awaitSocketReady(socket, timeoutMs, pollIntervalMs)
        }
        private var shutdownRequester: (String, String?) -> Unit = RootHelperIpc::shutdown
        private var endpointCleanup: (File, File) -> Unit = { socket, nonceFile ->
            shutdownRootHelperEndpoint(socket, nonceFile)
        }

        @Volatile private var predecessorsReaped = false

        /**
         * Mode whose runtime last prepared the helper; set before starting or reusing it. The VPN and
         * proxy services share this singleton, so a late teardown of one mode must not stop the helper
         * the other mode now uses (see [stopFor]).
         */
        @Volatile var claimedBy: com.poyka.ripdpi.data.status.Mode? = null

        private companion object {
            private val log = Logger.withTag("RootHelperManager")
            private const val HELPER_BINARY_NAME = "ripdpi-root-helper"
            private const val SOCKET_NAME = "root_helper.sock"
            private const val NONCE_FILE_NAME = "$SOCKET_NAME.nonce"
            private const val SESSION_NONCE_BYTES = 32
            private const val READY_POLL_INTERVAL_MS = 100L
            private const val READY_TIMEOUT_MS = 3000L
            private const val START_TIMEOUT_MS = 6500L
            private const val STOP_TIMEOUT_MS = 1000L
            private const val BACKEND_POLL_INTERVAL_MS = 1000L
            private val SU_COMMAND_CANDIDATES = listOf("su", "/system/xbin/su", "/system/bin/su")
            private val secureRandom = SecureRandom()
        }

        /** Endpoint still owned by this helper, including when shutdown needs another attempt. */
        open val socketPath: String?
            get() = activeSocketPath

        /** True only after NFQUEUE startup and rule installation succeed. */
        open val nfqwsActive: Boolean
            get() = backendSession.get()?.running == true && isRunning()

        open suspend fun syncNfqws(
            context: Context,
            settings: com.poyka.ripdpi.proto.AppSettings,
        ) {
            val requested = nfqwsArguments(settings)
            val socket = activeSocketPath
            val nonce = activeNoncePath
            if (requested == null) {
                val pending = backendSession.updateAndGet { it?.copy(running = false) }
                backendMonitor?.cancel()
                if (socket != null && nonce != null) {
                    stopNfqwsBackend(socket, nonce)
                }
                backendSession.compareAndSet(pending, null)
                return
            }
            if (socket == null || nonce == null) throw IOException("nfqws2 root helper is unavailable")
            val protectPath = activeProtectSocketPathProvider.current()
            withContext(nfqwsDispatcher) {
                val prior = backendSession.get()
                if (prior?.args == requested && prior.protectPath == protectPath && prior.running) {
                    val status = nfqwsRequester(socket, nonce, "v4/nfqws2_status", buildJsonObject {})
                    if (status["running"]?.jsonPrimitive?.booleanOrNull == true) return@withContext
                }
                backendMonitor?.cancel()
                val pending = NfqwsBackendSession(requested, protectPath, nonce, running = false)
                backendSession.set(pending)
                val directory = nfqwsExtractor(context)
                val params =
                    buildJsonObject {
                        put("binary_path", File(directory, "nfqws2").absolutePath)
                        put("working_directory", directory.absolutePath)
                        put("owner_pid", android.os.Process.myPid())
                        protectPath?.let { put("protect_path", it) }
                        put(
                            "args",
                            buildJsonArray {
                                (NfqwsBackendAssets.initializers() + requested).forEach { add(it) }
                            },
                        )
                    }
                val status = nfqwsRequester(socket, nonce, "v4/start_nfqws2", params)
                if (status["running"]?.jsonPrimitive?.booleanOrNull != true ||
                    status["capability_error"]?.jsonPrimitive?.contentOrNull != null
                ) {
                    throw IOException("nfqws2 did not activate")
                }
                if (!backendSession.compareAndSet(pending, pending.copy(running = true))) {
                    throw RuntimeCleanupPendingException()
                }
            }
        }

        private suspend fun stopNfqwsBackend(
            socket: String,
            nonce: String,
        ) = withContext(nfqwsDispatcher) {
            val status = nfqwsRequester(socket, nonce, "v4/stop_nfqws2", buildJsonObject {})
            if (status["running"] != JsonPrimitive(false) ||
                status["cleanup_pending"] != JsonPrimitive(false)
            ) {
                throw RuntimeCleanupPendingException()
            }
        }

        open fun monitorNfqws(
            scope: CoroutineScope,
            onFailure: suspend (IOException) -> Unit,
        ) {
            backendMonitor?.cancel()
            val observed = backendSession.get()
            val socket = activeSocketPath
            if (observed?.running != true) return
            val nonce = observed.noncePath
            backendMonitor =
                scope.launch(nfqwsDispatcher) {
                    while (isActive && backendSession.get() === observed) {
                        val failure =
                            if (socket == null || !isRunning()) {
                                IOException("nfqws2 root helper exited unexpectedly")
                            } else {
                                delay(BACKEND_POLL_INTERVAL_MS)
                                try {
                                    val status =
                                        nfqwsRequester(
                                            socket,
                                            nonce,
                                            "v4/nfqws2_status",
                                            buildJsonObject {},
                                        )
                                    if (status["running"]?.jsonPrimitive?.booleanOrNull == true) {
                                        null
                                    } else {
                                        IOException("nfqws2 exited unexpectedly")
                                    }
                                } catch (error: IOException) {
                                    error
                                }
                            }
                        if (!isActive) return@launch
                        if (failure != null && backendSession.compareAndSet(observed, observed.copy(running = false))) {
                            mutableState.value = RootHelperState.Failed
                            onFailure(failure)
                            return@launch
                        }
                    }
                }
        }

        /**
         * Reconcile the helper process with the saved opt-in.
         *
         * When [enabled] is false the helper is stopped and
         * `null` is returned — preserving the non-root baseline. When `true`,
         * the helper is started if it is not already running.
         *
         * @return the helper Unix socket path while the helper is running, or
         *   `null` when root mode is off or the helper could not be started. A
         *   `null` result is the signal for the native runtime to fall back to
         *   non-privileged code paths.
         */
        open suspend fun syncRootMode(
            context: Context,
            enabled: Boolean,
        ): String? {
            if (!enabled) {
                retryRequested.set(false)
                stop()
                return null
            }
            if (state.value.unavailable) {
                if (helperEndpoint != null) stopAfterFailure()
                if (!retryRequested.getAndSet(false)) return null
            }
            return ensureStarted(context)
        }

        /**
         * Start the helper if it is not already running, idempotently.
         *
         * @return the live helper socket path, or `null` when the helper could
         *   not be started — callers must then degrade to non-root behavior.
         */
        open suspend fun ensureStarted(context: Context): String? {
            val currentPath = activeSocketPath
            if (currentPath != null && isRunning()) {
                return currentPath
            }
            stop()
            if (activeSocketPath != null) throw IOException("Root-helper cleanup is pending")
            return start(context)
        }

        /**
         * Extract, start, and verify the root helper process.
         *
         * @return the Unix socket path on success, or `null` on failure.
         */
        open suspend fun start(context: Context): String? =
            withContext(Dispatchers.IO) {
                mutableState.value = RootHelperState.Starting
                try {
                    val path = withTimeoutOrNull(START_TIMEOUT_MS) { launchHelper(context) }
                    if (path != null) mutableState.value = RootHelperState.Ready
                    path
                } catch (e: IOException) {
                    log.e(e) { "failed to start root helper" }
                    null
                } finally {
                    if (mutableState.value != RootHelperState.Ready) {
                        withContext(NonCancellable) { stopAfterFailure() }
                    }
                }
            }

        private suspend fun launchHelper(context: Context): String? {
            val binary = binaryExtractor(context)
            val socket = File(context.filesDir, SOCKET_NAME)
            val nonceFile = File(context.filesDir, NONCE_FILE_NAME)

            helperEndpoint = RootHelperEndpoint(socket, nonceFile)
            if (!predecessorsReaped) {
                endpointCleanup(socket, nonceFile)
                predecessorsReaped = true
            }
            removeStaleIpcFiles(socket, nonceFile)
            for (attempt in processLaunchAttempts(binary, socket, nonceFile)) {
                helperEndpoint = RootHelperEndpoint(socket, nonceFile)
                removeStaleSocket(socket)
                writeSessionNonce(nonceFile, generateSessionNonce())

                log.i { "starting root helper: ${attempt.description}" }
                val process =
                    try {
                        attempt.launch()
                    } catch (e: IOException) {
                        log.w(e) { "failed to launch root helper via ${attempt.description}" }
                        continue
                    } catch (e: SecurityException) {
                        log.w(e) { "failed to launch root helper via ${attempt.description}" }
                        continue
                    }
                helperProcess = process
                // Nothing else reads the su pipes; an unread pipe fills and blocks the helper.
                helperOutput = RootHelperOutputDrainer.start(process) { line -> log.d { "helper: $line" } }

                if (readinessProbe(socket, READY_TIMEOUT_MS, READY_POLL_INTERVAL_MS)) {
                    helperEndpoint = RootHelperEndpoint(socket, nonceFile, ready = true)
                    return socket.absolutePath
                }

                log.w { "root helper socket was not connectable via ${attempt.description}" }
                stop()
                mutableState.value = RootHelperState.Starting
            }
            return null
        }

        internal fun supportsRawPackets(
            ipv6: Boolean,
            tcpRepair: Boolean,
        ): Boolean {
            val socket = activeSocketPath ?: return false
            val nonce = activeNoncePath ?: return false
            val capabilities =
                try {
                    RootHelperIpc.request(socket, nonce, "v4/probe_capabilities", buildJsonObject {})
                } catch (error: IOException) {
                    log.w(error) { "root helper capability check failed" }
                    return false
                }
            return capabilities["raw_ipv4"]?.jsonPrimitive?.booleanOrNull == true &&
                (!ipv6 || capabilities["raw_ipv6"]?.jsonPrimitive?.booleanOrNull == true) &&
                (!tcpRepair || capabilities["tcp_repair"]?.jsonPrimitive?.booleanOrNull == true)
        }

        fun allowRetry() {
            if (state.value.unavailable) retryRequested.set(true)
        }

        internal fun stopForOrdinaryStrategy() {
            if (state.value.unavailable) {
                if (helperEndpoint != null) stopAfterFailure()
            } else {
                stop()
            }
        }

        internal fun stopAfterFailure() {
            try {
                stop()
            } finally {
                mutableState.value = RootHelperState.Failed
            }
        }

        internal fun monitorHelper(
            scope: CoroutineScope,
            authorization: Flow<Boolean>,
            onUnavailable: suspend () -> Unit,
        ) {
            helperMonitor?.cancel()
            authorizationMonitor?.cancel()
            mutableState.compareAndSet(RootHelperState.Failed, RootHelperState.OrdinaryConnection)
            val process = helperProcess ?: return
            authorizationMonitor =
                scope.launch {
                    authorization.first { !it }
                    if (helperProcess === process) onUnavailable()
                }
            if (nfqwsActive) return // The backend monitor verifies the process and its installed rules together.
            helperMonitor =
                scope.launch {
                    runInterruptible(Dispatchers.IO) { process.waitFor() }
                    if (helperProcess === process &&
                        mutableState.compareAndSet(RootHelperState.Ready, RootHelperState.Failed)
                    ) {
                        onUnavailable()
                    }
                }
        }

        /** Stop the root helper process and clean up. */
        open fun stop() {
            helperMonitor?.cancel()
            helperMonitor = null
            authorizationMonitor?.cancel()
            authorizationMonitor = null
            val ownedBackend = backendSession.getAndUpdate { it?.copy(running = false) }
            backendMonitor?.cancel()
            backendMonitor = null
            val process = helperProcess
            val endpoint = helperEndpoint
            val socketPath = endpoint?.socket?.absolutePath
            val noncePath = endpoint?.nonceFile?.absolutePath
            // A dead helper cannot answer, so a failed shutdown request must not wedge every later stop.
            var helperDied = false
            if (endpoint != null && (endpoint.ready || endpoint.socket.exists())) {
                val shutdownFailure =
                    runCatching {
                        shutdownRequester(endpoint.socket.absolutePath, endpoint.nonceFile.absolutePath)
                    }.exceptionOrNull()
                if (shutdownFailure != null) {
                    log.w(shutdownFailure) { "failed to request root helper shutdown" }
                    helperDied = !isRunning()
                    // A startup reaper can own cleanup even before the app starts an NFQUEUE session.
                    if (!helperDied) {
                        mutableState.value = RootHelperState.Failed
                        throw RuntimeCleanupPendingException(shutdownFailure)
                    }
                }
            }
            val output = helperOutput
            if (process != null) stopOwnedHelperProcess(process, STOP_TIMEOUT_MS)
            val endpointNeedsCleanup = process == null || ownedBackend == null || helperDied
            if (endpoint != null && endpointNeedsCleanup) {
                endpointCleanup(endpoint.socket, endpoint.nonceFile)
            }
            helperProcess = null
            helperOutput = null
            helperEndpoint = null
            backendSession.set(null)
            output?.close()
            removeIpcFiles(socketPath, noncePath)
            mutableState.value = RootHelperState.Stopped
            // Every policy resolution stops an absent helper on a non-rooted device; log real stops only.
            if (process != null || endpoint != null) log.i { "root helper stopped" }
        }

        /** Returns `true` while the launched helper process is still alive. */
        open fun isRunning(): Boolean {
            val process = helperProcess ?: return false
            return runCatching {
                process.exitValue()
                false
            }.getOrDefault(true)
        }

        private fun extractBinary(context: Context): File {
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
            val assetPath = "bin/$abi/$HELPER_BINARY_NAME"
            val targetFile = File(context.filesDir, HELPER_BINARY_NAME)

            context.assets.open(assetPath).use { input -> installRootHelperBinary(input, targetFile) }
            log.d { "extracted root helper binary: $assetPath -> ${targetFile.absolutePath}" }
            return targetFile
        }

        private fun buildRootHelperLaunchAttempts(
            binary: File,
            socket: File,
            nonceFile: File,
        ): List<RootHelperLaunchAttempt> {
            val helperCommand =
                "${shellQuote(binary.absolutePath)} --socket ${shellQuote(socket.absolutePath)} " +
                    "--session-nonce-file ${shellQuote(nonceFile.absolutePath)}"
            return launchableSuCommands().flatMap { suCommand ->
                listOf(
                    RootHelperLaunchAttempt("$suCommand -c exec $helperCommand") {
                        Runtime
                            .getRuntime()
                            .exec(arrayOf(suCommand, "-c", "exec $helperCommand"))
                    },
                    RootHelperLaunchAttempt("$suCommand 0 sh -c exec $helperCommand") {
                        Runtime
                            .getRuntime()
                            .exec(arrayOf(suCommand, "0", "sh", "-c", "exec $helperCommand"))
                    },
                )
            }
        }

        private fun launchableSuCommands(): List<String> =
            SU_COMMAND_CANDIDATES.filter { suCommand ->
                !suCommand.startsWith(File.separator) || File(suCommand).canExecute()
            }

        private fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

        private fun generateSessionNonce(): String {
            val bytes = ByteArray(SESSION_NONCE_BYTES)
            secureRandom.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        private fun writeSessionNonce(
            nonceFile: File,
            nonce: String,
        ) {
            nonceFile.writeText(nonce, Charsets.US_ASCII)
            nonceFile.setReadable(false, false)
            nonceFile.setWritable(false, false)
            nonceFile.setReadable(true, true)
            nonceFile.setWritable(true, true)
        }

        private fun removeStaleIpcFiles(
            socket: File,
            nonceFile: File,
        ) {
            removeStaleSocket(socket)
            if (nonceFile.exists()) {
                nonceFile.delete()
            }
        }

        private fun removeStaleSocket(socket: File) {
            if (socket.exists()) {
                socket.delete()
            }
        }

        private fun removeIpcFiles(
            socketPath: String?,
            noncePath: String?,
        ) {
            socketPath?.let { runCatching { File(it).delete() } }
            noncePath?.let { runCatching { File(it).delete() } }
        }

        private suspend fun awaitSocketReady(
            socket: File,
            timeoutMs: Long,
            pollIntervalMs: Long,
        ): Boolean {
            var ready = false
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            withTimeoutOrNull<Unit>(timeoutMs) {
                while (!ready) {
                    ready = (socket.exists() && canConnect(socket, deadlineNanos))
                    if (!ready) {
                        delay(pollIntervalMs)
                    }
                }
            }
            return ready || (socket.exists() && canConnect(socket, deadlineNanos))
        }

        private fun canConnect(
            socket: File,
            deadlineNanos: Long,
        ): Boolean =
            try {
                withRootHelperSocket(socket.absolutePath, deadlineNanos) { true }
            } catch (_: IOException) {
                false
            }
    }

private data class RootHelperEndpoint(
    val socket: File,
    val nonceFile: File,
    val ready: Boolean = false,
)

internal class RootHelperLaunchAttempt(
    val description: String,
    val launch: () -> Process,
)

/** Stops the helper unless a runtime of another mode has claimed it since [mode] did. */
internal fun RootHelperManager.stopFor(mode: com.poyka.ripdpi.data.status.Mode) {
    val current = claimedBy
    if (current != null && current != mode) {
        Logger.withTag("RootHelperManager").i { "root helper kept: claimed by $current, stop requested by $mode" }
        return
    }
    stop()
}

/** Finish local service destruction while the helper retains pending cleanup. */
internal fun RootHelperManager.stopOnDestroy(mode: com.poyka.ripdpi.data.status.Mode) {
    try {
        stopFor(mode)
    } catch (error: RuntimeCleanupPendingException) {
        Logger.withTag("RootHelperManager").w(error) { "root helper retains pending cleanup after service destruction" }
    }
}

/**
 * Writes the helper binary to a pending file and renames it over [target]. A helper that is still
 * running keeps executing the old inode; an in-place write would fail with ETXTBSY instead.
 */
internal fun installRootHelperBinary(
    input: InputStream,
    target: File,
) {
    val pending = File(target.parentFile, "${target.name}.pending")
    try {
        pending.outputStream().use(input::copyTo)
        if (!pending.setExecutable(true, true) || !pending.renameTo(target)) {
            throw IOException("Cannot install root helper binary")
        }
    } finally {
        pending.delete()
    }
}

private fun stopOwnedHelperProcess(
    process: Process,
    timeoutMillis: Long,
) {
    val failure =
        try {
            process.destroy()
            val exited =
                process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS) ||
                    run {
                        process.destroyForcibly()
                        process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
                    }
            if (exited) null else IOException("Root-helper launcher did not exit")
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            error
        } catch (error: IOException) {
            error
        } catch (error: SecurityException) {
            error
        }
    if (failure != null) throw RuntimeCleanupPendingException(failure)
}
