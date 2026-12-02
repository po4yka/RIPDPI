package com.poyka.ripdpi.core.runtime.probe

import androidx.annotation.Keep
import com.poyka.ripdpi.core.RipDpiNativeLoader
import com.poyka.ripdpi.core.routing.ProfileAddressResult
import com.poyka.ripdpi.serialization.RipDpiJson
import kotlinx.serialization.Serializable

@Serializable
private data class ProfileAddressTarget(
    val host: String?,
    val ip: String?,
    val port: Int,
    val protocol: String,
)

@Keep
object ProfileAddressNativeBindings {
    fun evaluate(
        configJson: String,
        host: String?,
        ip: String?,
        port: Int,
        protocol: String,
    ): ProfileAddressResult {
        RipDpiNativeLoader.ensureLoaded()
        val target = ProfileAddressTarget(host, ip, port, protocol)
        val result = jniEvaluate(configJson, RipDpiJson.encodeToString(ProfileAddressTarget.serializer(), target))
        return result?.let { RipDpiJson.decodeFromString(ProfileAddressResult.serializer(), it) }
            ?: ProfileAddressResult("unavailable")
    }

    private external fun jniEvaluate(
        configJson: String,
        targetJson: String,
    ): String?
}
