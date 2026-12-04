package com.poyka.ripdpi.service.packetbackend

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val MinRootHelperNonceLength = 32
internal const val MaxRootHelperFrameBytes = 8192

internal val nfqwsInitializers =
    listOf("zapret-lib", "zapret-antidpi", "zapret-auto", "zapret-obfs", "zapret-pcap", "zapret-tests")
        .map { "--lua-init=@lua/$it.lua" }

internal const val RootHelperProtocolVersion = 4
internal const val StartNfqwsCommand = "v4/start_nfqws2"

internal fun nfqwsStartParameters(
    args: List<String>,
    directory: String,
    pid: Int,
    protectPath: String?,
): JsonObject =
    buildJsonObject {
        put("binary_path", "${directory.trimEnd('/')}/nfqws2")
        put("working_directory", directory)
        put("owner_pid", pid)
        protectPath?.let { put("protect_path", it) }
        put("args", buildJsonArray { (nfqwsInitializers + args).forEach { add(it) } })
    }

internal fun rootHelperRequestBytes(
    command: String,
    nonce: String,
    params: JsonObject,
): ByteArray =
    buildJsonObject {
        put("protocol_version", RootHelperProtocolVersion)
        put("command", command)
        put("session_nonce", nonce)
        put("params", params)
    }.toString().toByteArray(Charsets.UTF_8)
