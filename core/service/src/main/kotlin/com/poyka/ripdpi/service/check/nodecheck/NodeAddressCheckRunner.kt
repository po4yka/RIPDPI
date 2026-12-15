package com.poyka.ripdpi.service.check.nodecheck

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.time.Clock
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

class NodeCheckKeys(
    private val file: File,
    private val wrapKey: () -> SecretKey,
) {
    private var cached: NodeCheckSigner? = null

    @Synchronized
    fun signer(): NodeCheckSigner =
        cached ?: (readSeed() ?: createSeed()).let(::SeedNodeCheckSigner).also { cached = it }

    private fun readSeed(): ByteArray? =
        if (!file.isFile) {
            null
        } else {
            runCatching {
                val sealed = file.readBytes()
                Cipher.getInstance(Transformation).run {
                    init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(TagBits, sealed, 0, IvBytes))
                    doFinal(sealed, IvBytes, sealed.size - IvBytes)
                }
            }.getOrNull()?.takeIf { it.size == SeedBytes }
        }

    private fun createSeed(): ByteArray {
        val seed = ByteArray(SeedBytes).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance(Transformation).apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeBytes(cipher.iv + cipher.doFinal(seed))
        check(temporary.renameTo(file)) { "node check key not stored" }
        return seed
    }

    private companion object {
        const val Transformation = "AES/GCM/NoPadding"
        const val SeedBytes = 32
        const val IvBytes = 12
        const val TagBits = 128
    }
}

private const val WrapKeyAlias = "ripdpi_node_check_wrap"
private const val WrapKeyBits = 256

internal fun androidKeystoreWrapKey(): SecretKey {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keyStore.getKey(WrapKeyAlias, null) as? SecretKey)?.let { return it }
    val spec =
        KeyGenParameterSpec
            .Builder(WrapKeyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(WrapKeyBits)
            .build()
    return KeyGenerator
        .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        .apply { init(spec) }
        .generateKey()
}

@Module
@InstallIn(SingletonComponent::class)
internal object NodeCheckKeysModule {
    @Provides
    @Singleton
    fun nodeCheckKeys(
        @ApplicationContext context: Context,
    ): NodeCheckKeys = NodeCheckKeys(File(context.noBackupFilesDir, "node-check-key.bin"), ::androidKeystoreWrapKey)
}

sealed interface NodeAddressCheckResult {
    data class Attested(
        val check: NodeAddressCheck,
        val document: String,
        val signedContext: String? = null,
    ) : NodeAddressCheckResult

    data object NoVantage : NodeAddressCheckResult
}

@Singleton
class NodeAddressCheckRunner
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val keys: NodeCheckKeys,
    ) {
        private val probe = NodeAddressProbe()

        fun publicKey(): String = keys.signer().publicKeyBase64()

        suspend fun run(
            address: String,
            port: Int,
            serverName: String,
        ): NodeAddressCheckResult {
            val networkType = networkType() ?: return NodeAddressCheckResult.NoVantage
            val outcome = probe.run(address, port, serverName)
            val check = NodeAddressCheck(address, port, Clock.systemUTC().instant(), networkType, outcome)
            val signer = keys.signer()
            return NodeAddressCheckResult
                .Attested(check, check.attest(signer), check.attestWithServerName(signer, serverName))
        }

        private fun networkType(): NodeNetworkType? {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            return manager.getNetworkCapabilities(manager.activeNetwork)?.nodeNetworkType()
        }
    }

internal fun NetworkCapabilities.nodeNetworkType(): NodeNetworkType? =
    when {
        hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> null
        hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NodeNetworkType.Cellular
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NodeNetworkType.Wifi
        hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NodeNetworkType.Wired
        else -> null
    }
