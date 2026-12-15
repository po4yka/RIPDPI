package com.poyka.ripdpi.service.check.nodecheck

import com.google.crypto.tink.subtle.Ed25519Sign
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64

internal const val NodeAddressCheckSchemaVersion = 2

enum class NodeProbeStatus(
    val wire: String,
) {
    Pass("pass"),
    Fail("fail"),
    NotRun("not_run"),
}

enum class NodeIcmpHint(
    val wire: String,
) {
    Reply("reply"),
    NoReply("no_reply"),
    NotRun("not_run"),
}

enum class NodeNetworkType(
    val wire: String,
) {
    Cellular("cellular"),
    Wifi("wifi"),
    Wired("wired"),
}

enum class BulkEnd { Complete, Silence, Rst, Fin }

data class BulkTransfer(
    val sentBytes: Int,
    val receivedBytes: Int,
    val end: BulkEnd,
    val exact: Boolean = false,
)

data class NodeProbeOutcome(
    val tcp: NodeProbeStatus,
    val tls: NodeProbeStatus,
    val bulk: NodeProbeStatus,
    val icmp: NodeIcmpHint,
    val transfer: BulkTransfer?,
) {
    init {
        require(tls == NodeProbeStatus.NotRun || tcp == NodeProbeStatus.Pass) { "tls ran without a passing tcp" }
        require(bulk == NodeProbeStatus.NotRun || tls == NodeProbeStatus.Pass) { "bulk ran without a passing tls" }
    }
}

data class NodeAddressCheck(
    val address: String,
    val port: Int,
    val checkedAt: Instant,
    val networkType: NodeNetworkType,
    val outcome: NodeProbeOutcome,
)

interface NodeCheckSigner {
    val publicKey: ByteArray

    fun sign(message: ByteArray): ByteArray
}

class SeedNodeCheckSigner(
    seed: ByteArray,
) : NodeCheckSigner {
    private val keyPair = Ed25519Sign.KeyPair.newKeyPairFromSeed(seed)
    private val signer = Ed25519Sign(keyPair.privateKey)
    override val publicKey: ByteArray get() = keyPair.publicKey.copyOf()

    override fun sign(message: ByteArray): ByteArray = signer.sign(message)
}

fun NodeCheckSigner.publicKeyBase64(): String = Base64.getEncoder().encodeToString(publicKey)

internal fun NodeAddressCheck.record(): JsonObject =
    JsonObject(
        mapOf(
            "schema_version" to JsonPrimitive(NodeAddressCheckSchemaVersion),
            "address" to JsonPrimitive(address),
            "port" to JsonPrimitive(port),
            "checked_at" to JsonPrimitive(checkedAt.truncatedTo(ChronoUnit.SECONDS).toString()),
            "vantage" to
                JsonObject(
                    mapOf("side" to JsonPrimitive("filtered"), "network_type" to JsonPrimitive(networkType.wire)),
                ),
            "probes" to
                JsonObject(
                    mapOf(
                        "tcp" to JsonPrimitive(outcome.tcp.wire),
                        "tls" to JsonPrimitive(outcome.tls.wire),
                        "bulk" to JsonPrimitive(outcome.bulk.wire),
                        "icmp" to JsonPrimitive(outcome.icmp.wire),
                    ),
                ),
        ),
    )

internal fun canonicalJson(element: JsonElement): String =
    when (element) {
        is JsonObject -> {
            element.entries.sortedBy { it.key }.joinToString(",", "{", "}") { (key, value) ->
                "${JsonPrimitive(key)}:${canonicalJson(value)}"
            }
        }

        is JsonArray -> {
            element.joinToString(",", "[", "]") { canonicalJson(it) }
        }

        is JsonPrimitive -> {
            element.toString()
        }
    }

fun NodeAddressCheck.attest(signer: NodeCheckSigner): String = signRecord(record(), signer)

internal fun NodeAddressCheck.attestWithServerName(
    signer: NodeCheckSigner,
    serverName: String,
): String =
    signRecord(
        JsonObject(
            mapOf(
                "type" to JsonPrimitive("ripdpi.node-check-context.v1"),
                "server_name" to JsonPrimitive(serverName),
                "measurement" to record(),
            ),
        ),
        signer,
    )

private fun signRecord(
    record: JsonObject,
    signer: NodeCheckSigner,
): String {
    val signature = signer.sign(canonicalJson(record).toByteArray(Charsets.UTF_8))
    val encoder = Base64.getEncoder()
    return JsonObject(
        record +
            (
                "signature" to
                    JsonObject(
                        mapOf(
                            "algorithm" to JsonPrimitive("ed25519"),
                            "public_key" to JsonPrimitive(encoder.encodeToString(signer.publicKey)),
                            "value" to JsonPrimitive(encoder.encodeToString(signature)),
                        ),
                    )
            ),
    ).toString()
}

private const val MaxIpv4Octet = 255
private const val Ipv6Groups = 8
private const val HexRadix = 16
private const val MinCompressedRun = 2
private const val GroupMask = 0xffff

fun canonicalNodeAddress(input: String): String? {
    val text = input.trim()
    val v4 = text.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) && text.split('.').all { it.toInt() <= MaxIpv4Octet }
    val v6 = text.contains(':') && text.matches(Regex("""[0-9a-fA-F:.]+"""))
    val parsed = if (v4 || v6) runCatching { InetAddress.getByName(text) }.getOrNull() else null
    return when {
        parsed == null -> null
        parsed is Inet4Address -> parsed.hostAddress.takeIf { v4 }
        else -> compressIpv6(parsed.address)
    }
}

private const val MaxServerNameLength = 253
private val ServerNameLabel = Regex("""[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?""")

fun canonicalNodeServerName(input: String): String? {
    val name = input.trim().trimEnd('.').lowercase()
    val labels = name.split('.')
    val valid =
        name.length in 1..MaxServerNameLength &&
            labels.size > 1 &&
            labels.all(ServerNameLabel::matches) &&
            !labels.last().all(Char::isDigit)
    return name.takeIf { valid }
}

private fun compressIpv6(bytes: ByteArray): String {
    val shorts = ByteBuffer.wrap(bytes).asShortBuffer()
    val groups = IntArray(Ipv6Groups) { shorts.get(it).toInt() and GroupMask }
    var bestStart = -1
    var bestLength = 0
    var start = 0
    while (start < Ipv6Groups) {
        var end = start
        while (end < Ipv6Groups && groups[end] == 0) end++
        if (end - start > bestLength) {
            bestStart = start
            bestLength = end - start
        }
        start = maxOf(end, start + 1)
    }
    if (bestLength < MinCompressedRun) return groups.joinToString(":") { it.toString(HexRadix) }
    val head = groups.take(bestStart).joinToString(":") { it.toString(HexRadix) }
    val tail = groups.drop(bestStart + bestLength).joinToString(":") { it.toString(HexRadix) }
    return "$head::$tail"
}
