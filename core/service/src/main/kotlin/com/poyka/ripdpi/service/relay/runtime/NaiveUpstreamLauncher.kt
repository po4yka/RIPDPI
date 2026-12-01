package com.poyka.ripdpi.service.relay.runtime

import android.content.Context
import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.localSocksCredentialsOrNull
import com.poyka.ripdpi.data.relay.MaxNaiveConcurrency
import com.poyka.ripdpi.data.relay.NaiveExtraHeadersResult
import com.poyka.ripdpi.data.relay.parseNaiveExtraHeaders
import com.poyka.ripdpi.service.relay.naive.DefaultNaiveProxyResolveClient
import com.poyka.ripdpi.service.relay.naive.DefaultNaiveUpstreamVersionProbe
import com.poyka.ripdpi.service.relay.naive.NaiveProxyResolveClient
import com.poyka.ripdpi.service.relay.naive.NaiveProxyResolveResult
import com.poyka.ripdpi.service.relay.naive.NaiveRustHelperBinaryName
import com.poyka.ripdpi.service.relay.naive.NaiveUpstreamBinaryName
import com.poyka.ripdpi.service.relay.naive.NaiveUpstreamConfigStore
import com.poyka.ripdpi.service.relay.naive.NaiveUpstreamConfigValues
import com.poyka.ripdpi.service.relay.naive.NaiveUpstreamVersionPrefix
import com.poyka.ripdpi.service.relay.naive.NaiveUpstreamVersionProbe
import com.poyka.ripdpi.service.relay.naive.isIpLiteralHost
import com.poyka.ripdpi.service.relay.naive.isPinnedUpstreamVersion
import com.poyka.ripdpi.service.relay.naive.isValidProxyHost
import com.poyka.ripdpi.service.relay.naive.naiveUpstreamConfigJson
import com.poyka.ripdpi.service.relay.naive.naiveUpstreamRedactions
import com.poyka.ripdpi.service.relay.naive.withProfileOptions
import com.poyka.ripdpi.service.relay.subprocess.SubprocessSocketProtectionCapability
import com.poyka.ripdpi.service.relay.subprocess.SubprocessSocksRelayLaunchSpec
import com.poyka.ripdpi.service.relay.subprocess.SubprocessSocksRelayManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Starts the pinned upstream Chromium client for a profile without a server certificate pin. */
@Singleton
internal class NaiveUpstreamLauncher
    internal constructor(
        private val launchDelegate: NaiveProxyLaunchDelegate,
        private val resolveClient: NaiveProxyResolveClient,
        private val versionProbe: NaiveUpstreamVersionProbe,
        private val configStore: NaiveUpstreamConfigStore,
    ) {
        @Inject
        constructor(
            subprocessManager: SubprocessSocksRelayManager,
            resolveClient: DefaultNaiveProxyResolveClient,
            versionProbe: DefaultNaiveUpstreamVersionProbe,
            @ApplicationContext context: Context,
        ) : this(
            DefaultNaiveProxyLaunchDelegate(subprocessManager),
            resolveClient,
            versionProbe,
            NaiveUpstreamConfigStore { context.noBackupFilesDir },
        )

        private val ownedFiles: MutableSet<File> = ConcurrentHashMap.newKeySet()

        suspend fun start(config: ResolvedRipDpiRelayConfig) {
            val prelaunchSpec = launchSpec(config, emptyList(), emptyList())
            if (config.outboundBindIp.isNotBlank()) {
                reject(config, prelaunchSpec, "NaiveProxy does not support an outbound bind IP", "config")
            }
            val proxyHost = proxyHost(config)
            if (!isValidProxyHost(config.server) || !isValidProxyHost(proxyHost)) {
                reject(config, prelaunchSpec, "NaiveProxy server host is not a valid hostname or IP", "config")
            }
            if (config.naiveConcurrency !in 1..MaxNaiveConcurrency) {
                reject(config, prelaunchSpec, "NaiveProxy concurrency must be 1 to $MaxNaiveConcurrency", "config")
            }
            val local =
                localSocksCredentialsOrNull(config.localSocksUsername, config.localSocksPassword)
                    ?: reject(config, prelaunchSpec, "NaiveProxy requires local listener credentials", "config")
            val extraHeaders =
                when (val parsed = parseNaiveExtraHeaders(config.naiveExtraHeaders)) {
                    is NaiveExtraHeadersResult.Valid -> {
                        parsed.normalized
                    }

                    is NaiveExtraHeadersResult.Invalid -> {
                        reject(config, prelaunchSpec, "NaiveProxy extra headers are invalid: ${parsed.error}", "config")
                    }
                }
            val binary = launchDelegate.resolveBinary(NaiveUpstreamBinaryName)
            val versionLine = versionProbe.versionLine(binary)
            if (!isPinnedUpstreamVersion(versionLine)) {
                reject(
                    config,
                    prelaunchSpec,
                    "NaiveProxy upstream client is not the pinned release ($NaiveUpstreamVersionPrefix)",
                    "relay_compatibility",
                )
            }
            val values = configValues(config, local, extraHeaders, mappedAddress(config, prelaunchSpec))
            val redactions = naiveUpstreamRedactions(values) + naiveExtraHeaderRedactions(config.naiveExtraHeaders)
            val file =
                try {
                    configStore.write(naiveUpstreamConfigJson(values))
                } catch (_: IOException) {
                    reject(config, prelaunchSpec, "NaiveProxy upstream config could not be written", "config")
                }
            ownedFiles += file
            try {
                launchDelegate.start(binary, config, launchSpec(config, listOf(file.absolutePath), redactions))
            } finally {
                // Upstream reads the file at startup only: readiness has passed or the start failed.
                ownedFiles -= file
                configStore.delete(file)
            }
        }

        /** Idempotent; also called on stop. Deletes only files this runtime created. */
        fun cleanup() {
            ownedFiles.toList().forEach { file ->
                ownedFiles -= file
                configStore.delete(file)
            }
        }

        private suspend fun mappedAddress(
            config: ResolvedRipDpiRelayConfig,
            spec: SubprocessSocksRelayLaunchSpec,
        ): String? {
            val proxyHost = proxyHost(config)
            if (isIpLiteralHost(config.server)) {
                return config.server.takeUnless { isIpLiteralHost(proxyHost) }
            }
            val helper = launchDelegate.resolveBinary(NaiveRustHelperBinaryName)
            val result = resolveClient.resolve(helper, config.server, config.serverPort, config.socketProtection)
            return when (result) {
                is NaiveProxyResolveResult.Resolved -> {
                    result.addresses.map(String::trim).firstOrNull(::isIpLiteralHost)
                        ?: reject(config, spec, "NaiveProxy protected DNS returned no valid address", "dns")
                }

                is NaiveProxyResolveResult.Failed -> {
                    reject(config, spec, "NaiveProxy protected DNS resolution failed: ${result.message}", "dns")
                }
            }
        }

        // The URI host carries SNI and certificate verification; MAP points it at the dialed address.
        private fun proxyHost(config: ResolvedRipDpiRelayConfig): String =
            config.serverName.takeIf { it.isNotBlank() && !isIpLiteralHost(it) } ?: config.server

        private fun configValues(
            config: ResolvedRipDpiRelayConfig,
            local: LocalSocksCredentials,
            extraHeaders: String,
            mappedAddress: String?,
        ): NaiveUpstreamConfigValues =
            NaiveUpstreamConfigValues(
                proxyHost = proxyHost(config),
                proxyPort = config.serverPort,
                proxyUsername = config.naiveUsername.orEmpty(),
                proxyPassword = config.naivePassword.orEmpty(),
                localUsername = local.username,
                localPassword = local.password,
                localHost = config.localSocksHost,
                localPort = config.localSocksPort,
                extraHeaders = extraHeaders,
                mappedAddress = mappedAddress?.takeIf { !isIpLiteralHost(proxyHost(config)) },
            ).withProfileOptions(config)

        private fun launchSpec(
            config: ResolvedRipDpiRelayConfig,
            arguments: List<String>,
            redactions: List<String>,
        ) = SubprocessSocksRelayLaunchSpec(
            binaryName = NaiveUpstreamBinaryName,
            versionArguments = listOf("--version"),
            runtimeKind = config.kind,
            upstreamAddress = "${config.server}:${config.serverPort}",
            redactedValues = redactions,
            commandArguments = arguments,
            protectionCapability = SubprocessSocketProtectionCapability.OwnUidExcluded,
        )

        private fun reject(
            config: ResolvedRipDpiRelayConfig,
            spec: SubprocessSocksRelayLaunchSpec,
            message: String,
            failureClass: String,
        ): Nothing {
            launchDelegate.notePrelaunchFailure(config, spec, failureClass, message)
            throw NaiveProxyCompatibilityException(message, failureClass)
        }
    }
