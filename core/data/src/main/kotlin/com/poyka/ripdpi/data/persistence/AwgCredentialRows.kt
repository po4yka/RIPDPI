package com.poyka.ripdpi.data.persistence

import com.poyka.ripdpi.data.awg.AwgSecrets
import com.poyka.ripdpi.serialization.RipDpiContractJson

internal class AwgCredentialRows(
    private val records: ProfileRecordAccess,
) {
    fun load(profileId: String): AwgSecrets? = decode(records.readCredential(Namespace, profileId))

    fun save(
        profileId: String,
        secrets: AwgSecrets,
    ) = records.write(
        Namespace,
        profileId,
        RipDpiContractJson.encodeToString(AwgSecrets.serializer(), secrets).encodeToByteArray(),
    )

    fun clear(profileId: String) = records.delete(Namespace, profileId)

    fun clearAll() = records.clear(Namespace)

    companion object {
        const val Namespace = "awg_credentials"

        fun decode(payload: ByteArray?): AwgSecrets? =
            payload?.let {
                runCatching {
                    RipDpiContractJson.decodeFromString(AwgSecrets.serializer(), it.decodeToString())
                }.getOrNull()
            }
    }
}
