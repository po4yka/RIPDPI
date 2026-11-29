package com.poyka.ripdpi.services.nodecheck

import com.google.crypto.tink.subtle.Ed25519Sign
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.Inet4Address
import java.net.InetAddress
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64

/** Contract version of `node-address-check.schema.json`, vendored from the deploy repository. */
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

/** Local evidence for a bulk stage. It never reaches the attestation, which carries the stage verdict only. */
data class BulkTransfer(
    val sentBytes: Int,
    val receivedBytes: Int,
    val end: BulkEnd,
    /** The status line, length and body matched the canonical echo byte for byte. */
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
    /** Raw 32-byte Ed25519 public key. */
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

/** The unsigned record: every member the schema requires and nothing else. */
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

/** Keys sorted, no whitespace. Every string is ASCII and every number an integer, so this equals RFC 8785 output. */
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

/** Signs the canonical record and returns the attestation document. */
fun NodeAddressCheck.attest(signer: NodeCheckSigner): String {
    val record = record()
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

/**
 * The bundle's address form: an IPv4 dotted quad or a compressed lowercase IPv6 literal (RFC 5952).
 * Returns null for anything else, including host names, so no input is resolved through DNS.
 */
fun canonicalNodeAddress(input: String): String? {
    val text = input.trim()
    val v4 = text.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) && text.split('.').all { it.toInt() <= 255 }
    val v6 = text.contains(':') && text.matches(Regex("""[0-9a-fA-F:.]+"""))
    val parsed = if (v4 || v6) runCatching { InetAddress.getByName(text) }.getOrNull() else null
    return when {
        parsed == null -> null
        parsed is Inet4Address -> parsed.hostAddress.takeIf { v4 }
        else -> compressIpv6(parsed.address)
    }
}

private fun compressIpv6(bytes: ByteArray): String {
    val groups = IntArray(8) { ((bytes[it * 2].toInt() and 0xff) shl 8) or (bytes[it * 2 + 1].toInt() and 0xff) }
    var bestStart = -1
    var bestLength = 0
    var start = 0
    while (start < 8) {
        var end = start
        while (end < 8 && groups[end] == 0) end++
        if (end - start > bestLength) {
            bestStart = start
            bestLength = end - start
        }
        start = maxOf(end, start + 1)
    }
    if (bestLength < 2) return groups.joinToString(":") { it.toString(16) }
    val head = groups.take(bestStart).joinToString(":") { it.toString(16) }
    val tail = groups.drop(bestStart + bestLength).joinToString(":") { it.toString(16) }
    return "$head::$tail"
}
