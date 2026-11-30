package com.poyka.ripdpi.service.relay.supervisor

import android.content.Context
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayFactory
import com.poyka.ripdpi.core.RipDpiRelayRuntime
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.service.relay.config.AppsScriptRelayCertificateStore
import com.poyka.ripdpi.service.relay.model.GoogleAppsScriptRelayRuntimeFactory
import com.poyka.ripdpi.service.relay.model.RelayKindGoogleAppsScript
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CompletableDeferred
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Google Apps Script-backed relay runtime.
 *
 * **Configuration path:** The Apps Script relay kind is selected via [RelayKindGoogleAppsScript]
 * in [UpstreamRelaySupervisor]. Per-instance parameters (script URL, auth key) are sourced from
 * the resolved relay config's credential fields, validated by the upstream relay support modules.
 * before the runtime is started.
 *
 * Direct UI fields for these parameters are intentionally not exposed — Apps Script integration
 * is an advanced/expert feature with a hard dependency on the user's own GCP project setup.
 * Configuration is managed through the relay profile editor's credential fields.
 */
internal class GoogleAppsScriptRelayRuntime
    @Inject
    constructor(
        private val relayFactory: RipDpiRelayFactory,
        @ApplicationContext private val context: Context,
    ) : RipDpiRelayRuntime {
        @Volatile private var relayRuntime: RipDpiRelayRuntime? = null

        @Volatile private var relayStartSignal = CompletableDeferred<RipDpiRelayRuntime>()

        override suspend fun start(config: ResolvedRipDpiRelayConfig): Int {
            require(config.kind == RelayKindGoogleAppsScript) {
                "Google Apps Script relay runtime only supports $RelayKindGoogleAppsScript profiles"
            }
            val runtime = relayFactory.create()
            val startSignal = CompletableDeferred<RipDpiRelayRuntime>()
            relayRuntime = runtime
            relayStartSignal = startSignal
            startSignal.complete(runtime)
            return try {
                runtime.start(
                    config.copy(
                        appsScriptDataDir = AppsScriptRelayCertificateStore(context.filesDir).dataDirectory.path,
                    ),
                )
            } finally {
                if (relayRuntime === runtime) {
                    relayRuntime = null
                }
                if (relayStartSignal === startSignal) {
                    relayStartSignal = CompletableDeferred()
                }
            }
        }

        override suspend fun awaitReady(timeoutMillis: Long) {
            relayStartSignal.await().awaitReady(timeoutMillis)
        }

        override suspend fun stop() {
            relayRuntime?.stop()
        }

        override suspend fun pollTelemetry(): NativeRuntimeSnapshot =
            relayRuntime?.pollTelemetry()
                ?: error("Google Apps Script relay runtime is not active")
    }

@Singleton
internal class DefaultGoogleAppsScriptRelayRuntimeFactory
    @Inject
    constructor(
        private val runtimeProvider: Provider<GoogleAppsScriptRelayRuntime>,
    ) : GoogleAppsScriptRelayRuntimeFactory {
        override fun create(): RipDpiRelayRuntime = runtimeProvider.get()
    }

@Module
@InstallIn(SingletonComponent::class)
internal abstract class GoogleAppsScriptRelayRuntimeFactoryModule {
    @Binds
    @Singleton
    abstract fun bindGoogleAppsScriptRelayRuntimeFactory(
        factory: DefaultGoogleAppsScriptRelayRuntimeFactory,
    ): GoogleAppsScriptRelayRuntimeFactory
}
