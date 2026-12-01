package com.poyka.ripdpi.data.profile

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.poyka.ripdpi.data.secret.UnreadableCredentialException
import com.poyka.ripdpi.data.secret.commitOrThrow
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class KeystoreEncryptedPreferences(
    private val preferences: SharedPreferences,
    private val keyAlias: String,
    durableReads: Boolean = false,
) {
    private val durability = if (durableReads) ProfilePreferenceDurability.forPreferences(preferences) else null

    fun <T> withDurableState(block: () -> T): T =
        if (durability == null) block() else durability.access(preferences, block)

    fun getStringStrict(key: String): String? =
        withDurableState {
            val payload = preferences.getString(key, null) ?: return@withDurableState null
            decrypt(payload)
        }

    fun getCredentialString(key: String): String? =
        withDurableState {
            val payload = preferences.getString(key, null) ?: return@withDurableState null
            runCatching { decrypt(payload) }.getOrElse { throw UnreadableCredentialException(it) }
        }

    fun putString(
        key: String,
        value: String,
        configure: SharedPreferences.Editor.() -> Unit = {},
    ) = withDurableState {
        val encrypted = encrypt(value)
        commit(preferences.edit().apply(configure).putString(key, encrypted))
    }

    fun remove(key: String) = withDurableState { commit(preferences.edit().remove(key)) }

    fun clear() = withDurableState { commit(preferences.edit().clear()) }

    fun keys(): Set<String> = withDurableState { preferences.all.keys }

    private fun commit(editor: SharedPreferences.Editor) {
        if (durability == null) editor.commitOrThrow() else durability.commit(editor)
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(AesTransformation)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val payload = ByteBuffer.allocate(Int.SIZE_BYTES + iv.size + ciphertext.size)
        payload.putInt(iv.size)
        payload.put(iv)
        payload.put(ciphertext)
        return Base64.encodeToString(payload.array(), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(bytes)
        val ivLength = buffer.int
        require(ivLength > 0 && ivLength <= buffer.remaining() - GcmTagLengthBytes) {
            "Encrypted preferences payload framing is invalid"
        }
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)
        val cipher = Cipher.getInstance(AesTransformation)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GcmTagLengthBits, iv))
        return cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keystore = KeyStore.getInstance(KeystoreProvider).apply { load(null) }
        val existing = keystore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KeystoreProvider)
        generator.init(
            KeyGenParameterSpec
                .Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(AesKeySizeBits)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KeystoreProvider = "AndroidKeyStore"
        const val AesTransformation = "AES/GCM/NoPadding"
        const val GcmTagLengthBits = 128
        const val GcmTagLengthBytes = GcmTagLengthBits / Byte.SIZE_BITS
        const val AesKeySizeBits = 256
    }
}
