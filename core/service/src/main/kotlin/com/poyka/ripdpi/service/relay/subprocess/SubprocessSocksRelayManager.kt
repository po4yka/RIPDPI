@file:Suppress("ComplexCondition", "ReturnCount", "MagicNumber")

package com.poyka.ripdpi.service.relay.subprocess

import android.content.Context
import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.relay.helper.HelperExecutableLocator
import com.poyka.ripdpi.service.relay.helper.ManagedClientSocksBridgeSpec
import com.poyka.ripdpi.service.relay.helper.SubprocessRelayOutputEvent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class SubprocessSocketProtectionCapability {
    ProtectSocketPath,

    /** The helper cannot call protect(); the VPN excludes the app's own UID from the TUN instead. */
    OwnUidExcluded,
    Unsupported,
}

/** How the build packages a subprocess helper; see [HelperExecutableLocator]. */
enum class SubprocessBinaryPackaging {
    /** The helper ships as `lib<binaryName>.so`. */
    Direct,

    /** The helper is a pluggable transport; `pluggable-transports.json` names its upstream binary. */
    PluggableTransport,
}

data class SubprocessSocksRelayLaunchSpec(
    val binaryName: String,
    val commandArguments: List<String>,
    val versionArguments: List<String> = emptyList(),
    val runtimeKind: String,
    val upstreamAddress: String? = null,
    val environment: Map<String, String> = emptyMap(),
    val standardInput: ByteArray? = null,
    val managedClientBridge: ManagedClientSocksBridgeSpec? = null,
    val redactedValues: List<String> = emptyList(),
    val protectionCapability: SubprocessSocketProtectionCapability = SubprocessSocketProtectionCapability.Unsupported,
    val binaryPackaging: SubprocessBinaryPackaging = SubprocessBinaryPackaging.Direct,
)

internal fun resolveSubprocessProtectPath(
    config: ResolvedRipDpiRelayConfig,
    spec: SubprocessSocksRelayLaunchSpec,
    activeProtectPath: String?,
): String? {
    if (config.socketProtection == RelaySocketProtection.Inactive) {
        return null
    }
    if (spec.protectionCapability == SubprocessSocketProtectionCapability.OwnUidExcluded) {
        return null
    }
    val supportsProtectSocketPath =
        spec.protectionCapability == SubprocessSocketProtectionCapability.ProtectSocketPath ||
            (spec.runtimeKind == RelayKindNaiveProxy && spec.binaryName == "ripdpi-naiveproxy")
    if (!supportsProtectSocketPath) {
        throw ServiceStartupRejectedException(
            FailureReason.RelayConfigRejected(
                "${config.kind} cannot run in VPN mode because its helper does not support Android socket protection",
            ),
        )
    }
    return activeProtectPath?.takeIf(String::isNotBlank)
        ?: throw ServiceStartupRejectedException(
            FailureReason.RelayConfigRejected(
                "${config.kind} cannot start in VPN mode because the socket-protection service is unavailable",
            ),
        )
}

@Singleton
class SubprocessSocksRelayManager
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val protectPathProvider: ActiveProtectSocketPathProvider,
    ) {
        private val binaryLocator by lazy { HelperExecutableLocator.forContext(context) }
        private val launchPlanner = SubprocessRelayLaunchPlanner()
        private val outputParser = SubprocessRelayOutputParser()
        private val processSupervisor = SubprocessRelayProcessSupervisor(outputParser)
        private val readinessProbe = SubprocessRelayReadinessProbe()
        private val versionProbe = SubprocessRelayVersionProbe()
        private val bridgeOrchestrator = SubprocessRelayBridgeOrchestrator()
        private val telemetryProjector = SubprocessRelayTelemetryProjector()

        @Volatile private var config: ResolvedRipDpiRelayConfig? = null

        @Volatile private var launchSpec: SubprocessSocksRelayLaunchSpec? = null

        @Volatile private var lastError: String? = null

        @Volatile private var upstreamVerified = false

        @Volatile private var runtimeVersion: String? = null

        @Volatile private var lastFailureClass: String? = null

        @Volatile private var runtimeStateOverride: String? = null

        /** Resolves a directly packaged helper, for example `ripdpi-naiveproxy`, in nativeLibraryDir. */
        fun resolveHelperBinary(binaryName: String): File = binaryLocator.locateHelper(binaryName)

        /** Resolves a pluggable transport to its packaged upstream binary in nativeLibraryDir. */
        fun resolvePluggableTransportBinary(outputName: String): File =
            binaryLocator.locatePluggableTransport(outputName)

        private fun resolveBinary(spec: SubprocessSocksRelayLaunchSpec): File =
            when (spec.binaryPackaging) {
                SubprocessBinaryPackaging.Direct -> resolveHelperBinary(spec.binaryName)
                SubprocessBinaryPackaging.PluggableTransport -> resolvePluggableTransportBinary(spec.binaryName)
            }

        suspend fun start(
            config: ResolvedRipDpiRelayConfig,
            spec: SubprocessSocksRelayLaunchSpec,
            preparedBinary: File? = null,
        ) {
            val protectPath =
                resolveSubprocessProtectPath(
                    config = config,
                    spec = spec,
                    activeProtectPath = protectPathProvider.current(),
                )
            try {
                withContext(Dispatchers.IO) {
                    stopInternal()
                    runtimeStateOverride = "starting"
                    val binary = preparedBinary ?: resolveBinary(spec)
                    this@SubprocessSocksRelayManager.config = config
                    this@SubprocessSocksRelayManager.launchSpec = spec
                    lastError = null
                    lastFailureClass = null
                    upstreamVerified = false
                    processSupervisor.start(
                        processBuilder = launchPlanner.buildMainProcess(binary, spec, protectPath),
                        spec = spec,
                        onOutputEvent = ::handleProcessOutputEvent,
                    )
                    runtimeVersion = versionProbe.probe(binary, spec)
                }
                val managedClientBridgeSpec = spec.managedClientBridge
                if (managedClientBridgeSpec != null) {
                    val listener =
                        readinessProbe.waitForManagedClientListener(
                            bridgeSpec = managedClientBridgeSpec,
                            currentListener = bridgeOrchestrator::currentManagedClientListener,
                            startupFailure = ::startupFailure,
                            isRunning = processSupervisor::isRunning,
                            onFailure = ::markFailed,
                        )
                    withContext(Dispatchers.IO) {
                        bridgeOrchestrator.startBridge(
                            config = config,
                            bridgeSpec = managedClientBridgeSpec,
                            listener = listener,
                        )
                    }
                }
                readinessProbe.waitUntilReady(
                    config = config,
                    startupFailure = ::startupFailure,
                    isRunning = processSupervisor::isRunning,
                    onFailure = ::markFailed,
                )
                synchronized(this) {
                    lastError.takeIf { spec.managedClientBridge != null && lastFailureClass != null }?.let { error(it) }
                    runtimeStateOverride = null
                }
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                stop()
                throw error
            }
        }

        suspend fun waitForExit(): Int =
            withContext(Dispatchers.IO) {
                processSupervisor.waitForExit()
            }

        suspend fun pollTelemetry(): NativeRuntimeSnapshot =
            withContext(Dispatchers.IO) {
                telemetryProjector.project(
                    SubprocessRelayTelemetryInputs(
                        config = config,
                        launchSpec = launchSpec,
                        running = processSupervisor.isRunning(),
                        runtimeVersion = runtimeVersion,
                        lastError = lastError,
                        lastFailureClass = lastFailureClass,
                        runtimeStateOverride = runtimeStateOverride,
                        upstreamVerified = upstreamVerified,
                    ),
                )
            }

        suspend fun stop() {
            withContext(NonCancellable + Dispatchers.IO) {
                stopInternal()
            }
        }

        private fun stopInternal() {
            bridgeOrchestrator.reset()
            processSupervisor.stop()?.let { errorMessage ->
                lastError = errorMessage
                throw RuntimeCleanupPendingException()
            }
            runtimeVersion = null
            runtimeStateOverride = null
            config = null
            launchSpec = null
        }

        fun noteRestarting(reason: String) {
            runtimeStateOverride = "restarting"
            lastError = reason
        }

        fun notePrelaunchFailure(
            config: ResolvedRipDpiRelayConfig,
            spec: SubprocessSocksRelayLaunchSpec,
            failureClass: String,
            message: String,
        ) {
            this.config = config
            launchSpec = spec
            lastError = message
            lastFailureClass = failureClass
            runtimeStateOverride = "failed"
        }

        @Synchronized
        internal fun handleProcessOutputEvent(event: SubprocessRelayOutputEvent) {
            when (event) {
                is SubprocessRelayOutputEvent.ManagedClientListener -> {
                    bridgeOrchestrator.noteManagedClientListener(event.listener)
                }

                is SubprocessRelayOutputEvent.Ready -> {
                    if (runtimeVersion.isNullOrBlank()) {
                        runtimeVersion = event.version
                    }
                }

                is SubprocessRelayOutputEvent.Error -> {
                    lastFailureClass = event.failureClass
                    lastError = event.message
                    runtimeStateOverride = "failed"
                }

                is SubprocessRelayOutputEvent.UpstreamOk -> {
                    upstreamVerified = true
                    lastFailureClass = null
                    lastError = null
                    if (runtimeStateOverride == "failed") {
                        runtimeStateOverride = null
                    }
                }

                is SubprocessRelayOutputEvent.PlainError -> {
                    lastError = event.message
                }
            }
        }

        @Synchronized
        private fun startupFailure(): String? = lastError.takeIf { lastFailureClass != null }

        @Synchronized
        private fun markFailed(message: String): String {
            val retainedMessage = startupFailure() ?: message
            lastError = retainedMessage
            runtimeStateOverride = "failed"
            return retainedMessage
        }
    }
