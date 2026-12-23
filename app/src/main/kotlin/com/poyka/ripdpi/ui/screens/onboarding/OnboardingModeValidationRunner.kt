package com.poyka.ripdpi.ui.screens.onboarding

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.platform.io.OwnedTlsClientFactory
import com.poyka.ripdpi.service.platform.network.ConnectivityCheckProbeUrl
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.session.LocalSocksRoute
import com.poyka.ripdpi.service.session.connectProxySocket
import com.poyka.ripdpi.service.session.isLocalSocksHostUnreachable
import com.poyka.ripdpi.service.session.localSocksProxy
import com.poyka.ripdpi.service.session.openTunnel
import com.poyka.ripdpi.service.session.withLogin
import com.poyka.ripdpi.ui.feature.home.displayMessage
import com.poyka.ripdpi.ui.feature.home.suggestedModeFor
import com.poyka.ripdpi.ui.feature.home.userMessageRes
import com.poyka.ripdpi.ui.feature.home.validationRecoveryKind
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationStep
import com.poyka.ripdpi.ui.feature.settings.dns.dnsSummaryLabel
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val ValidationStartTimeoutMs = 15_000L
private const val ValidationStopTimeoutMs = 5_000L

// Above the engine's 10 s connect timeout: a CONNECT reply covers name resolution plus that connect.
private const val ValidationTrafficTimeoutMs = 25_000L
private const val DefaultProxyPort = 1080
private const val DefaultProxyHost = "127.0.0.1"
private const val HttpNoContent = 204
private const val HttpsPort = 443
private const val ProxyProbeUsername = "onboarding"

sealed interface OnboardingValidationResult {
    data class Success(
        val dnsSummary: String,
        val volumeTested: Boolean,
    ) : OnboardingValidationResult

    data class Failed(
        val reason: String,
        val recoveryKind: OnboardingValidationRecoveryKind = OnboardingValidationRecoveryKind.RETRY,
        val suggestedMode: Mode? = null,
        val failedStep: OnboardingValidationStep? = null,
        val transferredBytes: Long? = null,
    ) : OnboardingValidationResult
}

interface OnboardingModeValidationRunner {
    suspend fun validate(
        mode: Mode,
        onProgress: (OnboardingValidationState) -> Unit,
    ): OnboardingValidationResult

    fun stopActiveValidation()

    fun retainActiveValidation()

    /** Stops the validated runtime, also one that was already running before the validation. */
    suspend fun disconnect()
}

@Singleton
class DefaultOnboardingModeValidationRunner
    @Inject
    constructor(
        private val appSettingsRepository: AppSettingsRepository,
        private val serviceController: ServiceController,
        private val serviceStateStore: ServiceStateStore,
        private val serviceRuntimeRegistry: ServiceRuntimeRegistry,
        private val tlsClientFactory: OwnedTlsClientFactory,
        private val stringResolver: StringResolver,
        private val dispatchers: AppCoroutineDispatchers,
        private val volumeCheck: OnboardingVolumeCheck,
    ) : OnboardingModeValidationRunner {
        private var ownedValidationReceipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt? = null
        private var ownedValidationMode: Mode? = null
        private var latestRun = 0
        private var haltPending = false

        override suspend fun validate(
            mode: Mode,
            onProgress: (OnboardingValidationState) -> Unit,
        ): OnboardingValidationResult {
            val run = ++latestRun
            return try {
                ensureSelectedModeRunning(mode = mode, onProgress = onProgress)
                val route = probeRoute(mode)
                onProgress(OnboardingValidationState.CheckingDns(mode))
                runDnsProbe(mode, route)
                onProgress(OnboardingValidationState.RunningTrafficCheck(mode))
                runConnectivityProbe(route)
                val volumeTested = runVolumeProbe(mode, route)
                val dns = appSettingsRepository.snapshot().activeDnsSettings()
                OnboardingValidationResult.Success(
                    dnsSummary =
                        stringResolver.dnsSummaryLabel(
                            dns.mode,
                            dns.providerId,
                            dns.encryptedDnsProtocol,
                            dns.dnsIp,
                        ),
                    volumeTested = volumeTested,
                )
            } catch (e: OnboardingProbeException) {
                Logger.w(e, tag = LogTags.UI) { "Onboarding validation ${e.step} probe failed for $mode" }
                stopUnlessNewerRun(run)
                OnboardingValidationResult.Failed(
                    reason = e.reasonMessage,
                    recoveryKind = OnboardingValidationRecoveryKind.RETRY,
                    // Reply 4 can also mean an unreachable host, so a DNS failure keeps the mode switch too.
                    suggestedMode = mode.alternateOrNull(),
                    failedStep = e.step,
                    transferredBytes = e.transferredBytes,
                )
            } catch (e: TimeoutCancellationException) {
                Logger.w(e, tag = LogTags.UI) { "Onboarding validation timed out for $mode" }
                stopUnlessNewerRun(run)
                OnboardingValidationResult.Failed(
                    reason = stringResolver.getString(R.string.onboarding_validation_failed_generic),
                    suggestedMode = mode.alternateOrNull(),
                    failedStep = OnboardingValidationStep.Tunnel,
                )
            } catch (e: CancellationException) {
                stopUnlessNewerRun(run)
                throw e
            } catch (e: IOException) {
                Logger.w(e, tag = LogTags.UI) { "Onboarding validation failed for $mode" }
                stopUnlessNewerRun(run)
                OnboardingValidationResult.Failed(
                    reason = e.message ?: stringResolver.getString(R.string.onboarding_validation_failed_generic),
                    suggestedMode = mode.alternateOrNull(),
                    failedStep = OnboardingValidationStep.Connectivity,
                )
            } catch (e: ImmediateServiceStartRejected) {
                Logger.w(tag = LogTags.UI) { "Onboarding validation start rejected for ${e.mode}: ${e.reason}" }
                stopUnlessNewerRun(run)
                OnboardingValidationResult.Failed(
                    reason = e.reason.displayMessage(stringResolver),
                    recoveryKind = e.reason.validationRecoveryKind(),
                    suggestedMode = e.reason.suggestedModeFor(e.mode),
                    failedStep = OnboardingValidationStep.Tunnel,
                )
            } catch (e: ServiceStartupRejectedException) {
                Logger.w(e, tag = LogTags.UI) { "Onboarding validation failed for $mode" }
                stopUnlessNewerRun(run)
                OnboardingValidationResult.Failed(
                    reason = stringResolver.getString(e.reason.userMessageRes()),
                    suggestedMode = mode.alternateOrNull(),
                    failedStep = OnboardingValidationStep.Tunnel,
                )
            }
        }

        private fun stopUnlessNewerRun(run: Int) {
            if (run == latestRun) stopActiveValidation()
        }

        override fun stopActiveValidation() {
            if (ownedValidationMode == null) {
                return
            }
            haltPending = ownedValidationReceipt?.let(serviceController::finishOwnedRuntime) == true
            ownedValidationReceipt = null
            ownedValidationMode = null
        }

        override fun retainActiveValidation() {
            ownedValidationReceipt = null
            ownedValidationMode = null
        }

        override suspend fun disconnect() {
            if (ownedValidationMode == null) {
                serviceController.stop()
            } else {
                stopActiveValidation()
            }
        }

        private suspend fun ensureSelectedModeRunning(
            mode: Mode,
            onProgress: (OnboardingValidationState) -> Unit,
        ) {
            onProgress(OnboardingValidationState.StartingMode(mode))
            if (haltPending) {
                withTimeoutOrNull(ValidationStopTimeoutMs) {
                    serviceStateStore.status.first { it.first == AppStatus.Halted }
                }
                haltPending = false
            }
            val current = serviceStateStore.status.value
            if (current.first == AppStatus.Running && current.second != mode) {
                serviceController.stop()
                ownedValidationMode = null
                awaitHalted()
            }

            val updated = serviceStateStore.status.value
            if (updated.first != AppStatus.Running || updated.second != mode) {
                when (
                    val startResult =
                        serviceController
                            .prepareStart(mode)
                            .let { receipt ->
                                ownedValidationReceipt = receipt
                                serviceController.startPrepared(mode, receipt)
                            }
                ) {
                    is ServiceStartResult.Accepted -> {
                        ownedValidationMode = mode
                    }

                    is ServiceStartResult.MaintenanceAccepted -> {
                        error("Expected a mode-bound validation start")
                    }

                    is ServiceStartResult.Rejected -> {
                        throw ImmediateServiceStartRejected(mode = mode, reason = startResult.reason)
                    }
                }
            }
            awaitRunning(mode)
        }

        private suspend fun awaitRunning(mode: Mode) {
            val current = serviceStateStore.status.value
            if (current.first == AppStatus.Running && current.second == mode) {
                return
            }
            withTimeout(ValidationStartTimeoutMs) {
                merge(
                    serviceStateStore.status
                        .filter { it.first == AppStatus.Running && it.second == mode }
                        .map { Unit },
                    serviceStateStore.events
                        .filterIsInstance<ServiceEvent.Failed>()
                        .map { event -> throw ServiceStartupRejectedException(event.reason) },
                ).first()
            }
        }

        private suspend fun awaitHalted() {
            val current = serviceStateStore.status.value
            if (current.first == AppStatus.Halted) {
                return
            }
            withTimeout(ValidationStopTimeoutMs) {
                serviceStateStore.status
                    .filter { (status, _) -> status == AppStatus.Halted }
                    .first()
            }
        }

        /** Own-UID traffic bypasses the TUN, so probes must enter the listener the tunnel forwards into. */
        private suspend fun probeRoute(mode: Mode): LocalSocksRoute =
            when (mode) {
                Mode.VPN -> {
                    val route =
                        serviceRuntimeRegistry.current(Mode.VPN)?.tunnelSocksRoute
                            ?: throw OnboardingProbeException(
                                step = OnboardingValidationStep.Tunnel,
                                reasonMessage = stringResolver.getString(R.string.onboarding_validation_failed_generic),
                            )
                    route.copy(resolveNamesLocally = appSettingsRepository.snapshot().noDomain)
                }

                Mode.Proxy -> {
                    val settings = appSettingsRepository.snapshot()
                    val route =
                        LocalSocksRoute(
                            host = settings.proxyIp.ifBlank { DefaultProxyHost },
                            port = settings.proxyPort.takeIf { it > 0 } ?: DefaultProxyPort,
                            resolveNamesLocally = settings.noDomain,
                        )
                    // With allow-LAN on, the listener requires the token from loopback clients too.
                    settings.proxyLanAuthToken
                        .takeIf { settings.proxyAllowLan && it.isNotEmpty() }
                        ?.let { token -> route.withLogin(ProxyProbeUsername, token) }
                        ?: route
                }
            }

        private fun dnsProbeTarget(
            host: String,
            route: LocalSocksRoute,
        ): InetSocketAddress =
            if (route.resolveNamesLocally) {
                try {
                    InetSocketAddress(InetAddress.getByName(host), HttpsPort)
                } catch (e: UnknownHostException) {
                    throw dnsProbeFailure(cause = e)
                }
            } else {
                InetSocketAddress.createUnresolved(host, HttpsPort)
            }

        /** A CONNECT by name makes the engine resolve it with the configured DNS, as user traffic does. */
        private suspend fun runDnsProbe(
            mode: Mode,
            route: LocalSocksRoute,
        ) {
            Logger.d(tag = LogTags.UI) { "Onboarding DNS probe starting for $mode" }
            val host = resolveDnsProbeHost()
            withContext(dispatchers.io) {
                try {
                    route.connectProxySocket(ValidationTrafficTimeoutMs.toInt()).use { socket ->
                        socket.soTimeout = ValidationTrafficTimeoutMs.toInt()
                        route.openTunnel(socket, dnsProbeTarget(host, route))
                    }
                } catch (e: ProtocolException) {
                    if (e.isLocalSocksHostUnreachable()) {
                        throw dnsProbeFailure(cause = e)
                    }
                    throw OnboardingProbeException(
                        step = OnboardingValidationStep.Connectivity,
                        reasonMessage = stringResolver.getString(R.string.onboarding_validation_failed_generic),
                        cause = e,
                    )
                }
            }
        }

        private fun resolveDnsProbeHost(): String =
            runCatching { URI(ConnectivityCheckProbeUrl).host }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: throw dnsProbeFailure()

        private fun dnsProbeFailure(cause: Throwable? = null): OnboardingProbeException =
            OnboardingProbeException(
                step = OnboardingValidationStep.Dns,
                reasonMessage = stringResolver.getString(R.string.onboarding_validation_failed_generic),
                cause = cause,
            )

        private suspend fun runConnectivityProbe(route: LocalSocksRoute) =
            try {
                withContext(dispatchers.io) {
                    runConnectivityProbeBlocking(route)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw OnboardingProbeException(
                    step = OnboardingValidationStep.Connectivity,
                    reasonMessage =
                        e.message?.takeIf { it.isNotBlank() }
                            ?: stringResolver.getString(R.string.onboarding_validation_failed_generic),
                    cause = e,
                )
            }

        private fun runConnectivityProbeBlocking(route: LocalSocksRoute) {
            val request =
                Request
                    .Builder()
                    .url(ConnectivityCheckProbeUrl)
                    .head()
                    .build()
            val client =
                tlsClientFactory.create {
                    connectTimeout(ValidationTrafficTimeoutMs, TimeUnit.MILLISECONDS)
                    readTimeout(ValidationTrafficTimeoutMs, TimeUnit.MILLISECONDS)
                    callTimeout(ValidationTrafficTimeoutMs, TimeUnit.MILLISECONDS)
                    followRedirects(false)
                    localSocksProxy(route)
                }
            runCatching {
                val responseCode = client.newCall(request).execute().use { response -> response.code }
                // generate_204 answers exactly 204: anything else comes from a captive portal or a filter.
                if (responseCode != HttpNoContent) throw IOException("HTTP $responseCode")
            }.getOrElse { e -> throwProbeFailure(e) }
        }

        private suspend fun runVolumeProbe(
            mode: Mode,
            route: LocalSocksRoute,
        ): Boolean =
            when (val outcome = volumeCheck.run(mode, route)) {
                OnboardingVolumeOutcome.NotTested -> {
                    false
                }

                OnboardingVolumeOutcome.Verified -> {
                    true
                }

                OnboardingVolumeOutcome.Rejected -> {
                    throw OnboardingProbeException(
                        step = OnboardingValidationStep.Volume,
                        reasonMessage = stringResolver.getString(R.string.onboarding_validation_failed_volume_rejected),
                    )
                }

                is OnboardingVolumeOutcome.Stalled -> {
                    throw OnboardingProbeException(
                        step = OnboardingValidationStep.Volume,
                        reasonMessage =
                            outcome.hop?.let { hop ->
                                stringResolver.getString(
                                    R.string.onboarding_validation_failed_volume_hop,
                                    hop,
                                    outcome.receivedBytes,
                                )
                            } ?: stringResolver.getString(
                                R.string.onboarding_validation_failed_volume,
                                outcome.receivedBytes,
                            ),
                        transferredBytes = outcome.receivedBytes,
                    )
                }
            }

        private fun throwProbeFailure(e: Throwable): Nothing {
            if (e is CancellationException) throw e
            val message =
                when (e) {
                    is ServiceStartupRejectedException -> {
                        stringResolver.getString(e.reason.userMessageRes())
                    }

                    else -> {
                        stringResolver.getString(R.string.onboarding_validation_failed_generic)
                    }
                }
            throw IOException(message, e)
        }
    }

private class OnboardingProbeException(
    val step: OnboardingValidationStep,
    val reasonMessage: String,
    cause: Throwable? = null,
    val transferredBytes: Long? = null,
) : RuntimeException(reasonMessage, cause)

private class ImmediateServiceStartRejected(
    val mode: Mode,
    val reason: ServiceStartRejectionReason,
) : RuntimeException()

private fun Mode.alternateOrNull(): Mode? =
    when (this) {
        Mode.VPN -> Mode.Proxy
        Mode.Proxy -> Mode.VPN
    }

@Module
@InstallIn(SingletonComponent::class)
abstract class OnboardingModeValidationRunnerModule {
    @Binds
    @Singleton
    abstract fun bindOnboardingModeValidationRunner(
        runner: DefaultOnboardingModeValidationRunner,
    ): OnboardingModeValidationRunner
}
