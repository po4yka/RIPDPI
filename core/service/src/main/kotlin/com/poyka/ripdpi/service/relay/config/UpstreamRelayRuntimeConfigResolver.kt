package com.poyka.ripdpi.service.relay.config

import android.content.Context
import com.poyka.ripdpi.core.ResolvedRelayFinalmaskConfig
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.ResolvedShadowTlsInnerRelayConfig
import com.poyka.ripdpi.core.ResolvedTorPluggableTransportConfig
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayFinalmaskConfig
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RuntimeConfigurationSelection
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

internal interface UpstreamRelayRuntimeConfigResolver {
    suspend fun resolve(
        config: RipDpiRelayConfig,
        inputs: RelayResolutionInputs,
        expectedSelection: RuntimeConfigurationSelection,
    ): ResolvedRipDpiRelayConfig
}

internal data class LocalNetworkAwareRelayConfigResolution(
    val config: ResolvedRipDpiRelayConfig,
    val localNetworkDependent: Boolean,
)

internal interface LocalNetworkAwareRelayRuntimeConfigResolver {
    suspend fun resolveWithLocalNetworkDependency(
        config: RipDpiRelayConfig,
        inputs: RelayResolutionInputs,
        expectedSelection: RuntimeConfigurationSelection,
    ): LocalNetworkAwareRelayConfigResolution
}

internal data class RelayResolverRequest(
    val profileId: String,
    val mergedConfig: RipDpiRelayConfig,
    val credentials: RelayCredentialRecord?,
    val requestedTlsProfile: String,
    val featureFlags: Map<String, Boolean>,
)

internal data class RelayResolverResult(
    val effectiveConfig: RipDpiRelayConfig,
    val effectiveTlsProfile: String,
    val masqueAuthMode: String? = null,
    val privacyPassRuntime: MasquePrivacyPassRuntimeConfig? = null,
    val resolvedChainRelay: ResolvedChainRelayConfig? = null,
    val shadowTlsInner: ResolvedShadowTlsInnerRelayConfig? = null,
)

internal interface RelayKindResolver {
    fun supports(kind: String): Boolean

    suspend fun resolve(request: RelayResolverRequest): RelayResolverResult
}

internal data class TorRuntimePaths(
    val stateDir: String,
    val cacheDir: String,
)

internal interface TorRuntimePathProvider {
    fun pathsFor(profileId: String): TorRuntimePaths
}

@Singleton
internal class AndroidTorRuntimePathProvider
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : TorRuntimePathProvider {
        override fun pathsFor(profileId: String): TorRuntimePaths {
            val stateSegment = torProfilePath(profileId)
            return TorRuntimePaths(
                stateDir = File(context.noBackupFilesDir, "$stateSegment/state").apply { mkdirs() }.absolutePath,
                cacheDir = File(context.cacheDir, "$stateSegment/cache").apply { mkdirs() }.absolutePath,
            )
        }
    }

internal interface TorPluggableTransportProvider {
    fun transportsFor(config: RipDpiRelayConfig): List<ResolvedTorPluggableTransportConfig>
}

internal class LocalTorRuntimePathProvider(
    private val rootDir: File = File(System.getProperty("java.io.tmpdir"), "ripdpi-tor"),
) : TorRuntimePathProvider {
    override fun pathsFor(profileId: String): TorRuntimePaths {
        val stateSegment = torProfilePath(profileId).removePrefix("tor/")
        return TorRuntimePaths(
            stateDir = File(rootDir, "$stateSegment/state").absolutePath,
            cacheDir = File(rootDir, "$stateSegment/cache").absolutePath,
        )
    }
}

internal class UnconfiguredTorPluggableTransportProvider : TorPluggableTransportProvider {
    override fun transportsFor(config: RipDpiRelayConfig): List<ResolvedTorPluggableTransportConfig> =
        error("Tor pluggable transport provider is not configured")
}

// Safe legacy IDs are ASCII, so character count equals the filename byte count.
private const val MaxLegacyTorProfileLength = 255

private fun torProfilePath(profileId: String): String {
    // Legacy underscores also represent replaced characters, so their state has no proven owner.
    val dotSegment = profileId == "." || profileId == ".."
    if (profileId.length in 1..MaxLegacyTorProfileLength && !dotSegment &&
        profileId.matches(Regex("[a-zA-Z0-9.-]+"))
    ) {
        return "tor/$profileId"
    }
    val hasher = MessageDigest.getInstance("SHA-256")
    // Encode raw code units: UTF-8 replaces distinct unpaired surrogates with the same byte.
    profileId.forEach { character ->
        hasher.update((character.code ushr Byte.SIZE_BITS).toByte())
        hasher.update(character.code.toByte())
    }
    val digest = hasher.digest()
    return "tor-profile-ids/" + digest.joinToString("") { "%02x".format(it) }
}

internal fun RipDpiRelayFinalmaskConfig.toResolvedFinalmaskConfig(): ResolvedRelayFinalmaskConfig =
    ResolvedRelayFinalmaskConfig(
        type = type,
        headerHex = headerHex,
        trailerHex = trailerHex,
        randRange = randRange,
        sudokuSeed = sudokuSeed,
        fragmentPackets = fragmentPackets,
        fragmentMinBytes = fragmentMinBytes,
        fragmentMaxBytes = fragmentMaxBytes,
    )
