package com.poyka.ripdpi.data.xray

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int

/** Projects the supported client shape; supplied fields must survive rendering unchanged. */
internal object XrayJsonProfileReader {
    fun read(
        config: JsonObject,
        name: String,
    ): XrayProfile? =
        runCatching {
            val outbound = config.array("outbounds").first() as JsonObject
            val server = outbound.obj("settings").array("vnext").single() as JsonObject
            val user = server.array("users").single() as JsonObject
            val stream = outbound.obj("streamSettings")
            val security = XrayProfile.Security.valueOf(stream.text("security").uppercase())
            val network = XrayProfile.Network.valueOf(stream.text("network", "tcp").uppercase())
            XrayProfile(
                name = name,
                outbound =
                    XrayProfile.Outbound(
                        serverAddress = server.text("address"),
                        serverPort = server.number("port"),
                        uuid = user.text("id"),
                        flow = user.text("flow", ""),
                        security = security,
                        network = network,
                        reality =
                            if (security ==
                                XrayProfile.Security.REALITY
                            ) {
                                reality(stream.obj("realitySettings"))
                            } else {
                                null
                            },
                        tls = if (security == XrayProfile.Security.TLS) tls(stream.obj("tlsSettings")) else null,
                        xhttp = if (network == XrayProfile.Network.XHTTP) xhttp(stream.obj("xhttpSettings")) else null,
                    ),
                inbound =
                    config["inbounds"]?.let { inbound((it as JsonArray).single() as JsonObject) }
                        ?: XrayProfile.LocalInbound(),
                dns = config["dns"]?.let { dns(it as JsonObject) } ?: XrayProfile.DnsSettings(),
            )
        }.getOrNull()

    /**
     * Omitted fields use typed defaults. Extra fields, unsupported routing, extra
     * peers/users and differing fixed values fail instead of silently disappearing.
     * A single VLESS outbound may omit the renderer's unused direct outbound.
     */
    fun preservesInput(
        input: JsonObject,
        rendered: JsonObject,
    ): Boolean {
        val outbounds = input["outbounds"] as? JsonArray
        val expectedOutbounds = rendered["outbounds"] as? JsonArray
        if (outbounds == null || expectedOutbounds == null) return false
        val expected = JsonObject(rendered + ("outbounds" to JsonArray(expectedOutbounds.take(outbounds.size))))
        return outbounds.isNotEmpty() && matches(input, expected)
    }

    private fun matches(
        input: JsonElement,
        rendered: JsonElement?,
    ): Boolean =
        when {
            input is JsonObject && rendered is JsonObject -> {
                input.all { (key, value) -> matches(value, rendered[key]) }
            }

            input is JsonArray && rendered is JsonArray -> {
                input.size == rendered.size && input.indices.all { matches(input[it], rendered[it]) }
            }

            else -> {
                input == rendered
            }
        }

    private fun reality(value: JsonObject) =
        XrayProfile.Reality(
            publicKey = value.text("publicKey"),
            serverName = value.text("serverName"),
            shortId = value.text("shortId", ""),
            fingerprint = value.text("fingerprint", "chrome"),
        )

    private fun tls(value: JsonObject) =
        XrayProfile.Tls(
            serverName = value.text("serverName"),
            fingerprint = value.text("fingerprint", "chrome"),
            allowInsecure = value.flag("allowInsecure", false),
        )

    private fun xhttp(value: JsonObject) =
        XrayProfile.Xhttp(
            path = value.text("path", "/"),
            mode = value.text("mode", "auto"),
            host = value.text("host", ""),
        )

    private fun inbound(value: JsonObject) =
        XrayProfile.LocalInbound(
            listen = value.text("listen", "127.0.0.1"),
            port = value.number("port"),
            udpEnabled = value.obj("settings").flag("udp", true),
        )

    private fun dns(value: JsonObject) =
        XrayProfile.DnsSettings(
            servers = value.array("servers").map { (it as JsonPrimitive).also { p -> require(p.isString) }.content },
            queryStrategy = value.text("queryStrategy", "UseIP"),
        )
}

private fun JsonObject.obj(key: String) = getValue(key) as JsonObject

private fun JsonObject.array(key: String) = getValue(key) as JsonArray

private fun JsonObject.number(key: String) = (getValue(key) as JsonPrimitive).int

private fun JsonObject.flag(
    key: String,
    default: Boolean,
) = (get(key) as? JsonPrimitive)?.boolean ?: default

private fun JsonObject.text(
    key: String,
    default: String? = null,
): String =
    get(key)?.let { (it as JsonPrimitive).also { value -> require(value.isString) }.content }
        ?: requireNotNull(default)

internal fun JsonObject.canonicalVlessConfig(): JsonObject {
    val outbounds = this["outbounds"] as? JsonArray ?: return this
    val first = outbounds.firstOrNull() as? JsonObject ?: return this
    if (first["protocol"] != JsonPrimitive("vless")) return this
    val outbound = first.toMutableMap()
    (first["settings"] as? JsonObject)?.let { outbound["settings"] = it.canonicalSettings() }
    (first["streamSettings"] as? JsonObject)?.let { outbound["streamSettings"] = it.canonicalStream() }
    return JsonObject(this + ("outbounds" to JsonArray(listOf(JsonObject(outbound)) + outbounds.drop(1))))
}

private fun JsonObject.canonicalSettings(): JsonObject {
    if ("vnext" in this) return this
    val endpoint = setOf("address", "port")
    val user = JsonObject(this - endpoint)
    val peer = JsonObject(filterKeys { it in endpoint } + ("users" to JsonArray(listOf(user))))
    return JsonObject(mapOf("vnext" to JsonArray(listOf(peer))))
}

private fun JsonObject.canonicalStream(): JsonObject {
    val stream = toMutableMap()
    for (key in listOf("network", "method")) {
        if (stream[key] == JsonPrimitive("raw")) stream[key] = JsonPrimitive("tcp")
    }
    stream.remove("method")?.let { method ->
        require("network" !in stream || stream["network"] == method)
        stream["network"] = method
    }
    val reality = this["realitySettings"] as? JsonObject
    reality?.get("password")?.let { password ->
        require("publicKey" !in reality || reality["publicKey"] == password)
        stream["realitySettings"] = JsonObject(reality - "password" + ("publicKey" to password))
    }
    return JsonObject(stream)
}
