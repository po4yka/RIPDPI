package com.poyka.ripdpi.e2e

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.debug.DebugDnsPacketCodec
import com.poyka.ripdpi.debug.PacketSmokeEncryptedDnsPreset
import com.poyka.ripdpi.debug.PacketSmokeEncryptedDnsPresets
import com.poyka.ripdpi.debug.PacketSmokeMapDnsAddress
import com.poyka.ripdpi.debug.PacketSmokeMapDnsPort
import com.poyka.ripdpi.debug.PacketSmokePhase
import com.poyka.ripdpi.debug.PacketSmokePrepareState
import com.poyka.ripdpi.debug.PacketSmokePrepareStateFileName
import com.poyka.ripdpi.debug.PacketSmokeProbeResultFileName
import com.poyka.ripdpi.debug.PacketSmokeRunnerProbeResult
import com.poyka.ripdpi.proto.AppSettings
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.BufferedReader
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.random.Random

private const val DefaultFixtureControlHost = "10.0.2.2"
private const val LoopbackFixtureHost = "127.0.0.1"
private const val DefaultFixtureControlPort = 46090
private const val FixtureControlRetryCount = 3
private const val FixtureControlRetryDelayMs = 100L
private const val PhysicalDeviceVpnConsentTimeoutMs = 20_000L
private const val EmulatorVpnConsentTimeoutMs = 10_000L
private const val VpnConsentRetryCount = 2
private const val VpnConsentShellGrantTimeoutMs = 2_000L
private const val LocalNetworkPermissionGrantTimeoutMs = 2_000L
private const val VpnConsentTimeoutArg = "ripdpi.vpnConsentTimeoutMs"
private const val VpnConsentPackageHintsArg = "ripdpi.vpnConsentPackageHints"
private const val FixtureControlHostArg = "ripdpi.fixtureControlHost"
private const val FixtureControlPortArg = "ripdpi.fixtureControlPort"
private const val PacketSmokeDeviceProfileArg = "ripdpi.packetSmokeDeviceProfile"
private const val PacketSmokePhaseArg = "ripdpi.packetSmokePhase"
private const val PacketSmokeScenarioIdArg = "ripdpi.packetSmokeScenarioId"
private const val NearbyWifiDevicesPermission = "android.permission.NEARBY_WIFI_DEVICES"
private const val DebugNetworkProbeAction = "com.poyka.ripdpi.debug.PROBE_TCP"
private const val DebugUdpProbeAction = "com.poyka.ripdpi.debug.PROBE_UDP"
private const val DebugDnsProbeAction = "com.poyka.ripdpi.debug.PROBE_DNS"
private const val DebugIcmpProbeAction = "com.poyka.ripdpi.debug.PROBE_ICMP"
private const val DebugNetworkProbeReceiverClass = "com.poyka.ripdpi.debug.DebugNetworkProbeReceiver"
private const val TestNetworkProbeReceiverClass = "com.poyka.ripdpi.e2e.TestNetworkProbeReceiver"
private const val DebugNetworkProbeExtraHost = "host"
private const val DebugNetworkProbeExtraPort = "port"
private const val DebugNetworkProbeExtraConnectTimeoutMs = "connect_timeout_ms"
private const val DebugNetworkProbeExtraReadTimeoutMs = "read_timeout_ms"
private const val DebugNetworkProbeExtraPayload = "payload"
private const val DebugNetworkProbeExtraBindDevice = "bind_device"
private const val DebugNetworkProbeExtraQueryHost = "query_host"
private const val DebugNetworkProbeExtraRequestId = "request_id"
private const val DebugNetworkProbeExtraScenarioId = "scenario_id"
private const val DebugNetworkProbeExtraOk = "ok"
private const val DebugNetworkProbeExtraLocalAddress = "local_address"
private const val DebugNetworkProbeExtraLocalPort = "local_port"
private const val DebugNetworkProbeExtraResponse = "response"
private const val DebugNetworkProbeExtraBoundDevice = "bound_device"
private const val DebugNetworkProbeExtraDnsRcode = "rcode"
private const val DebugNetworkProbeExtraDnsAnswers = "answers"
private const val DebugNetworkProbeExtraDnsLatencyMs = "latency_ms"
private const val DebugNetworkProbeExtraErrorClass = "error_class"
private const val DebugNetworkProbeExtraErrorMessage = "error_message"
private const val DebugNetworkProbeExtraFailureKind = "failure_kind"
private const val DebugNetworkProbeExtraFailureStage = "failure_stage"
private const val DebugNetworkProbeExtraErrno = "errno"
private const val DebugNetworkProbeExtraProbePid = "probe_pid"
private const val DebugNetworkProbeExtraProbeUid = "probe_uid"
private const val DebugNetworkProbeExtraDefaultNetworkStateBefore = "default_network_state_before"
private const val DebugNetworkProbeExtraDefaultNetworkStateAfter = "default_network_state_after"
private const val DebugNetworkProbeExtraSocketConstructionStartedAtElapsedMs =
    "socket_construction_started_at_elapsed_ms"
private const val DebugNetworkProbeExtraExchangeCompletedAtElapsedMs = "exchange_completed_at_elapsed_ms"
private const val DebugNetworkProbeTimeoutMs = 3_000L
private const val DebugNetworkProbeBroadcastTimeoutMs = 10_000L
private const val TestProbeNetworkAllowlistDurationMs = 60_000L
private const val FixturePreflightPayload = "ripdpi-fixture-preflight"

data class FixtureManifestDto(
    val bindHost: String,
    val androidHost: String,
    val tcpEchoPort: Int,
    val udpEchoPort: Int,
    val tlsEchoPort: Int,
    val verifiedHttpsPort: Int?,
    val dnsUdpPort: Int,
    val dnsHttpPort: Int,
    val dnsHttpsPort: Int,
    val dnsDotPort: Int,
    val dnsDnscryptPort: Int,
    val dnsDoqPort: Int,
    val socks5Port: Int,
    val controlPort: Int,
    val fixtureDomain: String,
    val fixtureIpv4: String,
    val dnsAnswerIpv4: String,
    val tlsCertificatePem: String,
    val dnscryptProviderName: String,
    val dnscryptPublicKey: String,
    val icmpIpv4Observer: Boolean,
    val icmpIpv6Observer: Boolean,
)

data class FixtureEventDto(
    val service: String,
    val protocol: String,
    val peer: String,
    val target: String,
    val detail: String,
    val bytes: Int,
    val sni: String? = null,
    val createdAt: Long,
)

/** Maps primitive codes emitted by the isolated receiver in the test runner process only. */
enum class TestProbeDefaultNetworkState(
    val wireValue: String,
) {
    Vpn("vpn"),
    NonVpn("non_vpn"),
    Unknown("unknown"),
    ;

    companion object {
        fun fromCode(code: Int?): TestProbeDefaultNetworkState? =
            when (code) {
                1 -> Vpn
                2 -> NonVpn
                3 -> Unknown
                else -> null
            }
    }
}

data class AppProcessTcpProbeResult(
    val host: String,
    val port: Int,
    val ok: Boolean,
    val localAddress: String? = null,
    val localPort: Int? = null,
    val response: String? = null,
    val boundDevice: String? = null,
    val failureKind: String? = null,
    val failureStage: String? = null,
    val errno: Int? = null,
    val probePid: Int? = null,
    val probeUid: Int? = null,
    val defaultNetworkStateBefore: TestProbeDefaultNetworkState? = null,
    val defaultNetworkStateAfter: TestProbeDefaultNetworkState? = null,
    val socketConstructionStartedAtElapsedMs: Long? = null,
    val exchangeCompletedAtElapsedMs: Long? = null,
    val errorClass: String? = null,
    val errorMessage: String? = null,
)

data class AppProcessUdpProbeResult(
    val host: String,
    val port: Int,
    val ok: Boolean,
    val localAddress: String? = null,
    val localPort: Int? = null,
    val response: String? = null,
    val boundDevice: String? = null,
    val failureKind: String? = null,
    val failureStage: String? = null,
    val errno: Int? = null,
    val probePid: Int? = null,
    val probeUid: Int? = null,
    val errorClass: String? = null,
    val errorMessage: String? = null,
)

data class AppProcessDnsProbeResult(
    val queryHost: String,
    val serverHost: String,
    val serverPort: Int,
    val ok: Boolean,
    val rcode: Int? = null,
    val answers: List<String> = emptyList(),
    val latencyMs: Long? = null,
    val localAddress: String? = null,
    val localPort: Int? = null,
    val boundDevice: String? = null,
    val failureKind: String? = null,
    val failureStage: String? = null,
    val errno: Int? = null,
    val probePid: Int? = null,
    val probeUid: Int? = null,
    val errorClass: String? = null,
    val errorMessage: String? = null,
)

data class AppProcessIcmpProbeResult(
    val host: String,
    val ok: Boolean,
    val response: String? = null,
    val localAddress: String? = null,
    val boundDevice: String? = null,
    val failureKind: String? = null,
    val failureStage: String? = null,
    val errno: Int? = null,
    val probePid: Int? = null,
    val probeUid: Int? = null,
    val errorClass: String? = null,
    val errorMessage: String? = null,
)

data class PacketSmokeTelemetryDelta(
    val txPackets: Long,
    val rxPackets: Long,
    val txBytes: Long,
    val rxBytes: Long,
    val dnsQueriesTotal: Long,
    val dnsFailuresTotal: Long,
)

data class E2eEnvironmentContext(
    val fixtureClient: LocalFixtureClient,
    val fixture: FixtureManifestDto,
)

enum class PacketSmokeDeviceProfile(
    val argumentValue: String,
) {
    EMULATOR_RAW("emulator_raw"),
    ROOTED_ANDROID_PCAP("rooted_android_pcap"),
    PHYSICAL_INDIRECT("physical_indirect"),
    ;

    companion object {
        fun fromInstrumentationArgs(): PacketSmokeDeviceProfile {
            val value = InstrumentationRegistry.getArguments().getString(PacketSmokeDeviceProfileArg)?.trim()
            return entries.firstOrNull { it.argumentValue == value }
                ?: if (isLikelyEmulator()) {
                    EMULATOR_RAW
                } else {
                    PHYSICAL_INDIRECT
                }
        }
    }
}

enum class FixtureFaultScopeDto {
    ONE_SHOT,
    PERSISTENT,
}

enum class FixtureFaultTargetDto {
    TCP_ECHO,
    UDP_ECHO,
    TLS_ECHO,
    DNS_UDP,
    DNS_HTTP,
    DNS_DOT,
    DNS_DNSCRYPT,
    DNS_DOQ,
    SOCKS5_RELAY,
}

enum class FixtureFaultOutcomeDto {
    TCP_RESET,
    TCP_TRUNCATE,
    UDP_DROP,
    UDP_DELAY,
    TLS_ABORT,
    DNS_NX_DOMAIN,
    DNS_SERV_FAIL,
    DNS_TIMEOUT,
    SOCKS_REJECT_CONNECT,
}

data class FixtureFaultSpecDto(
    val target: FixtureFaultTargetDto,
    val outcome: FixtureFaultOutcomeDto,
    val scope: FixtureFaultScopeDto = FixtureFaultScopeDto.ONE_SHOT,
    val delayMs: Long? = null,
)

class LocalFixtureClient(
    private val controlHost: String,
    private val controlPort: Int,
) {
    fun manifest(): FixtureManifestDto =
        request("/manifest") { body ->
            parseManifest(body).normalizeForControlHost(controlHost)
        }

    fun events(): List<FixtureEventDto> =
        request("/events") { body ->
            parseFixtureEvents(body)
        }

    fun resetEvents() {
        withRetry {
            val connection = openConnection("/events/reset", method = "POST")
            connection.outputStream.use { output ->
                output.write(ByteArray(0))
            }
            connection.inputStream.close()
            connection.disconnect()
        }
    }

    fun setFault(spec: FixtureFaultSpecDto) {
        withRetry {
            val connection = openConnection("/faults", method = "POST")
            connection.outputStream.use { output ->
                val body =
                    org.json
                        .JSONObject()
                        .put("target", spec.target.toFixtureWireName())
                        .put("outcome", spec.outcome.name.lowercase())
                        .put("scope", spec.scope.name.lowercase())
                        .apply {
                            spec.delayMs?.let { put("delayMs", it) }
                        }.toString()
                output.write(body.toByteArray(StandardCharsets.UTF_8))
            }
            connection.inputStream.close()
            connection.disconnect()
        }
    }

    fun resetFaults() {
        withRetry {
            val connection = openConnection("/faults/reset", method = "POST")
            connection.outputStream.use { output ->
                output.write(ByteArray(0))
            }
            connection.inputStream.close()
            connection.disconnect()
        }
    }

    private fun <T> request(
        path: String,
        decode: (String) -> T,
    ): T =
        withRetry {
            val connection = openConnection(path)
            val body =
                connection.inputStream.bufferedReader().use { reader -> reader.readText() }
            connection.disconnect()
            decode(body)
        }

    private fun openConnection(
        path: String,
        method: String = "GET",
    ): HttpURLConnection =
        (URL("http://$controlHost:$controlPort$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = 5_000
            doInput = true
            if (method == "POST") {
                doOutput = true
            }
        }

    companion object {
        fun fromInstrumentationArgs(): LocalFixtureClient {
            val args = InstrumentationRegistry.getArguments()
            val host = args.getString(FixtureControlHostArg) ?: defaultFixtureControlHost()
            val port = args.getString(FixtureControlPortArg)?.toIntOrNull() ?: DefaultFixtureControlPort
            return LocalFixtureClient(host, port)
        }
    }
}

private fun FixtureFaultTargetDto.toFixtureWireName(): String =
    when (this) {
        FixtureFaultTargetDto.DNS_DNSCRYPT -> "dns_dns_crypt"
        else -> name.lowercase()
    }

private inline fun <T> withRetry(block: () -> T): T {
    repeat(FixtureControlRetryCount - 1) {
        try {
            return block()
        } catch (_: IOException) {
            Thread.sleep(FixtureControlRetryDelayMs)
        }
    }
    return block()
}

private fun FixtureManifestDto.normalizeForControlHost(controlHost: String): FixtureManifestDto {
    if (androidHost == DefaultFixtureControlHost && controlHost != DefaultFixtureControlHost) {
        return copy(androidHost = controlHost)
    }
    return this
}

private fun defaultFixtureControlHost(): String =
    if (isLikelyEmulator()) {
        DefaultFixtureControlHost
    } else {
        LoopbackFixtureHost
    }

fun isLikelyEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.lowercase()
    val hardware = Build.HARDWARE.lowercase()
    val model = Build.MODEL.lowercase()
    val product = Build.PRODUCT.lowercase()
    return "generic" in fingerprint ||
        "emulator" in fingerprint ||
        "ranchu" in hardware ||
        "goldfish" in hardware ||
        "sdk" in product ||
        "sdk_gphone" in product ||
        "emulator" in model ||
        "android sdk built for" in model
}

suspend fun AppSettingsRepository.applyFixtureEncryptedDns(
    fixture: FixtureManifestDto,
    proxyPort: Int,
    protocol: String = EncryptedDnsProtocolDoh,
) {
    val normalizedProtocol = protocol.trim().lowercase()
    val bootstrapIps = listOf(fixture.androidHost)
    val endpointHost =
        when (normalizedProtocol) {
            EncryptedDnsProtocolDot, EncryptedDnsProtocolDnsCrypt, EncryptedDnsProtocolDoq -> fixture.fixtureDomain
            else -> fixture.androidHost
        }
    val endpointPort =
        when (normalizedProtocol) {
            EncryptedDnsProtocolDot -> fixture.dnsDotPort
            EncryptedDnsProtocolDnsCrypt -> fixture.dnsDnscryptPort
            EncryptedDnsProtocolDoq -> fixture.dnsDoqPort
            else -> fixture.dnsHttpsPort
        }
    val dohUrl =
        if (normalizedProtocol == EncryptedDnsProtocolDoh) {
            "https://${fixture.androidHost}:${fixture.dnsHttpsPort}/dns-query"
        } else {
            ""
        }
    val tlsServerName =
        when (normalizedProtocol) {
            EncryptedDnsProtocolDot, EncryptedDnsProtocolDoq -> fixture.fixtureDomain
            EncryptedDnsProtocolDoh -> fixture.androidHost
            else -> ""
        }
    update {
        proxyIp = "127.0.0.1"
        this.proxyPort = proxyPort
        setDnsMode(DnsModeEncrypted)
        setDnsProviderId(DnsProviderCustom)
        setDnsIp(bootstrapIps.first())
        setEncryptedDnsProtocol(normalizedProtocol)
        setEncryptedDnsHost(endpointHost)
        setEncryptedDnsPort(endpointPort)
        setEncryptedDnsTlsServerName(tlsServerName)
        clearEncryptedDnsBootstrapIps()
        addAllEncryptedDnsBootstrapIps(bootstrapIps)
        setEncryptedDnsDohUrl(dohUrl)
        setEncryptedDnsDnscryptProviderName(
            if (normalizedProtocol == EncryptedDnsProtocolDnsCrypt) fixture.dnscryptProviderName else "",
        )
        setEncryptedDnsDnscryptPublicKey(
            if (normalizedProtocol == EncryptedDnsProtocolDnsCrypt) fixture.dnscryptPublicKey else "",
        )
        setEncryptedDnsTlsRootsPem(
            if (normalizedProtocol == EncryptedDnsProtocolDnsCrypt) "" else fixture.tlsCertificatePem,
        )
        setDetectionCheckDnsRouteThroughProxy(false)
    }
}

fun AppSettings.Builder.useXrayPeerDns(
    bootstrapIp: String,
    manifest: JSONObject,
) {
    val dnsHttpsPort = manifest.getInt("dnsHttpsPort").also { require(it in 1..65_535) }
    val certificate = manifest.getString("qualityCertificate")
    val dnsTlsRoots =
        (listOf("-----BEGIN CERTIFICATE-----") + certificate.chunked(64) + "-----END CERTIFICATE-----")
            .joinToString("\n", postfix = "\n")
    setDnsMode(DnsModeEncrypted)
    setDnsProviderId(DnsProviderCustom)
    setDnsIp(bootstrapIp)
    setEncryptedDnsProtocol(EncryptedDnsProtocolDoh)
    setEncryptedDnsHost("fixture.test")
    setEncryptedDnsPort(dnsHttpsPort)
    setEncryptedDnsTlsServerName("fixture.test")
    clearEncryptedDnsBootstrapIps()
    addEncryptedDnsBootstrapIps(bootstrapIp)
    setEncryptedDnsDohUrl("https://fixture.test:$dnsHttpsPort/dns-query")
    setEncryptedDnsDnscryptProviderName("")
    setEncryptedDnsDnscryptPublicKey("")
    setEncryptedDnsTlsRootsPem(dnsTlsRoots)
    clearEncryptedDnsOdohProxyUrl()
    clearEncryptedDnsOdohProxyOperatorId()
    clearEncryptedDnsOdohTargetHost()
    clearEncryptedDnsOdohTargetPath()
    clearEncryptedDnsOdohTargetOperatorId()
    clearEncryptedDnsOdohConfigSource()
    clearEncryptedDnsOdohConfigsHex()
    clearEncryptedDnsOdohConfigsRetrievedAtSecs()
    clearEncryptedDnsOdohConfigsTtlSecs()
    setDetectionCheckDnsRouteThroughProxy(false)
}

suspend fun AppSettingsRepository.applyPacketSmokePlainDns(
    proxyPort: Int,
    dnsIp: String,
) {
    update {
        proxyIp = "127.0.0.1"
        this.proxyPort = proxyPort
        setDnsMode(DnsModePlainUdp)
        setDnsProviderId(DnsProviderCustom)
        setDnsIp(dnsIp)
        setEncryptedDnsProtocol("")
        setEncryptedDnsHost("")
        setEncryptedDnsPort(0)
        setEncryptedDnsTlsServerName("")
        clearEncryptedDnsBootstrapIps()
        setEncryptedDnsDohUrl("")
        setEncryptedDnsDnscryptProviderName("")
        setEncryptedDnsDnscryptPublicKey("")
        setEncryptedDnsTlsRootsPem("")
    }
}

suspend fun AppSettingsRepository.applyPacketSmokeEncryptedDns(
    proxyPort: Int,
    preset: PacketSmokeEncryptedDnsPreset,
) {
    update {
        proxyIp = "127.0.0.1"
        this.proxyPort = proxyPort
        setDnsMode(DnsModeEncrypted)
        setDnsProviderId(preset.providerId)
        setDnsIp(preset.bootstrapIps.firstOrNull().orEmpty())
        setEncryptedDnsProtocol(preset.protocol)
        setEncryptedDnsHost(preset.host)
        setEncryptedDnsPort(preset.port)
        setEncryptedDnsTlsServerName(preset.tlsServerName)
        clearEncryptedDnsBootstrapIps()
        addAllEncryptedDnsBootstrapIps(preset.bootstrapIps)
        setEncryptedDnsDohUrl(preset.dohUrl)
        setEncryptedDnsDnscryptProviderName(preset.dnscryptProviderName)
        setEncryptedDnsDnscryptPublicKey(preset.dnscryptPublicKey)
        setEncryptedDnsTlsRootsPem("")
    }
}

fun packetSmokeDeviceProfile(): PacketSmokeDeviceProfile = PacketSmokeDeviceProfile.fromInstrumentationArgs()

fun packetSmokePhase(): PacketSmokePhase =
    PacketSmokePhase.fromArgument(InstrumentationRegistry.getArguments().getString(PacketSmokePhaseArg))

fun packetSmokeScenarioId(): String? =
    InstrumentationRegistry
        .getArguments()
        .getString(PacketSmokeScenarioIdArg)
        ?.trim()
        ?.takeIf(String::isNotBlank)

fun requirePacketSmokeScenarioId(): String =
    requireNotNull(packetSmokeScenarioId()) {
        "Missing instrumentation arg $PacketSmokeScenarioIdArg for packet-smoke phase ${packetSmokePhase().argumentValue}"
    }

fun packetSmokeUsesPhysicalIndirectContract(): Boolean =
    packetSmokeDeviceProfile() == PacketSmokeDeviceProfile.PHYSICAL_INDIRECT

fun packetSmokeUsesPhasedPhysicalRunner(): Boolean =
    packetSmokeUsesPhysicalIndirectContract() && packetSmokePhase() != PacketSmokePhase.SINGLE

fun packetSmokeEncryptedDnsPreset(protocol: String): PacketSmokeEncryptedDnsPreset =
    PacketSmokeEncryptedDnsPresets.success(protocol)

fun packetSmokeEncryptedDnsFaultPreset(protocol: String): PacketSmokeEncryptedDnsPreset =
    PacketSmokeEncryptedDnsPresets.fault(protocol)

fun reserveLoopbackPort(): Int =
    ServerSocket(0).use { socket ->
        socket.localPort
    }

fun packetSmokeScenarioDirectory(
    context: Context,
    scenarioId: String,
): File = File(context.cacheDir, "packet-smoke/$scenarioId")

fun clearPacketSmokeScenarioState(
    context: Context,
    scenarioId: String,
) {
    packetSmokeScenarioDirectory(context, scenarioId).deleteRecursively()
}

fun writePacketSmokePrepareState(
    context: Context,
    scenarioId: String,
    state: PacketSmokePrepareState,
) {
    val scenarioDir = packetSmokeScenarioDirectory(context, scenarioId).apply { mkdirs() }
    File(scenarioDir, PacketSmokePrepareStateFileName).writeText(state.toJson(), Charsets.UTF_8)
}

fun readPacketSmokePrepareState(
    context: Context,
    scenarioId: String,
): PacketSmokePrepareState? =
    File(packetSmokeScenarioDirectory(context, scenarioId), PacketSmokePrepareStateFileName)
        .takeIf(File::exists)
        ?.readText(Charsets.UTF_8)
        ?.let(PacketSmokePrepareState::fromJson)

fun readPacketSmokeRunnerProbeResult(
    context: Context,
    scenarioId: String,
): PacketSmokeRunnerProbeResult? =
    File(packetSmokeScenarioDirectory(context, scenarioId), PacketSmokeProbeResultFileName)
        .takeIf(File::exists)
        ?.readText(Charsets.UTF_8)
        ?.let(PacketSmokeRunnerProbeResult::fromJson)

fun prepareE2eEnvironment(
    context: Context,
    requireVpnConsent: Boolean = false,
): E2eEnvironmentContext {
    assumeE2eFixtureConfigured()
    ensureLocalNetworkAccessGranted(context)
    val fixtureClient = LocalFixtureClient.fromInstrumentationArgs()
    val fixture = selectReachableFixtureManifest(context, fixtureClient.manifest())
    fixtureClient.resetEvents()
    fixtureClient.resetFaults()
    if (requireVpnConsent) {
        ensureVpnConsentGranted(context)
    }
    println(
        "e2e-preflight fixtureHost=${fixture.androidHost} " +
            "tcp=${fixture.tcpEchoPort} tls=${fixture.tlsEchoPort} dnsHttp=${fixture.dnsHttpPort}",
    )
    return E2eEnvironmentContext(
        fixtureClient = fixtureClient,
        fixture = fixture,
    )
}

fun assumeE2eFixtureConfigured() {
    assumeTrue(
        "E2E fixture control arguments are required for com.poyka.ripdpi.e2e tests.",
        isE2eFixtureConfigured(),
    )
}

class E2eFixtureRule(
    private val allowPacketSmokeAssertWithoutFixture: Boolean = false,
) : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        object : Statement() {
            override fun evaluate() {
                assumeTrue(
                    "E2E fixture control arguments are required for com.poyka.ripdpi.e2e tests.",
                    isE2eFixtureConfigured() || allowsPacketSmokeAssertWithoutFixture(),
                )
                base.evaluate()
            }
        }

    private fun allowsPacketSmokeAssertWithoutFixture(): Boolean =
        allowPacketSmokeAssertWithoutFixture &&
            packetSmokeUsesPhasedPhysicalRunner() &&
            packetSmokePhase() == PacketSmokePhase.ASSERT
}

fun isE2eFixtureConfigured(): Boolean {
    val args = InstrumentationRegistry.getArguments()
    return args.containsKey(FixtureControlHostArg) || args.containsKey(FixtureControlPortArg)
}

fun capturePacketSmokePrepareState(
    scenarioId: String,
    deviceProfile: PacketSmokeDeviceProfile,
    snapshot: ServiceTelemetrySnapshot,
    expectedResolverId: String? = null,
    expectedResolverProtocol: String? = null,
    expectedResolverEndpoint: String? = null,
    expectedDnsHost: String? = null,
): PacketSmokePrepareState =
    PacketSmokePrepareState(
        scenarioId = scenarioId,
        deviceProfile = deviceProfile.argumentValue,
        mode = snapshot.mode?.name,
        status = snapshot.status.name,
        proxySessions = snapshot.proxyTelemetry.totalSessions,
        txPackets = snapshot.tunnelStats.txPackets,
        rxPackets = snapshot.tunnelStats.rxPackets,
        txBytes = snapshot.tunnelStats.txBytes,
        rxBytes = snapshot.tunnelStats.rxBytes,
        dnsQueriesTotal = snapshot.tunnelTelemetry.dnsQueriesTotal,
        dnsFailuresTotal = snapshot.tunnelTelemetry.dnsFailuresTotal,
        restartCount = snapshot.restartCount,
        capturedAtEpochMs = snapshot.updatedAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
        expectedResolverId = expectedResolverId,
        expectedResolverProtocol = expectedResolverProtocol,
        expectedResolverEndpoint = expectedResolverEndpoint,
        expectedDnsHost = expectedDnsHost,
    )

fun PacketSmokeRunnerProbeResult.toTcpProbeResult(): AppProcessTcpProbeResult =
    AppProcessTcpProbeResult(
        host = host,
        port = port,
        ok = ok,
        localAddress = localAddress,
        localPort = localPort,
        response = response,
        errorClass = errorClass,
        errorMessage = errorMessage,
    )

fun PacketSmokeRunnerProbeResult.toDnsProbeResult(): AppProcessDnsProbeResult =
    AppProcessDnsProbeResult(
        queryHost = queryHost.orEmpty(),
        serverHost = host,
        serverPort = port,
        ok = ok,
        rcode = rcode,
        answers = answers,
        latencyMs = latencyMs,
        localAddress = localAddress,
        localPort = localPort,
        errorClass = errorClass,
        errorMessage = errorMessage,
    )

fun awaitUntil(
    timeoutMs: Long = 10_000,
    pollMs: Long = 50,
    failureMessage: (() -> String)? = null,
    condition: () -> Boolean,
) {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (SystemClock.elapsedRealtime() < deadline) {
        if (condition()) {
            return
        }
        Thread.sleep(pollMs)
    }
    val suffix = failureMessage?.invoke()?.takeIf(String::isNotBlank)
    throw AssertionError(
        buildString {
            append("Timed out after ${timeoutMs}ms")
            suffix?.let {
                append('\n')
                append(it)
            }
        },
    )
}

fun awaitStable(
    timeoutMs: Long = 10_000,
    pollMs: Long = 50,
    stablePollCount: Int = 5,
    failureMessage: (() -> String)? = null,
    condition: () -> Boolean,
) {
    require(stablePollCount > 0) { "stablePollCount must be > 0" }
    var consecutiveSuccesses = 0
    awaitUntil(
        timeoutMs = timeoutMs,
        pollMs = pollMs,
        failureMessage = failureMessage,
    ) {
        if (condition()) {
            consecutiveSuccesses += 1
            consecutiveSuccesses >= stablePollCount
        } else {
            consecutiveSuccesses = 0
            false
        }
    }
}

private data class VpnConsentUiObjectCandidate(
    val candidate: VpnConsentUiCandidate,
    val uiObject: UiObject2,
)

private data class VpnConsentAttemptSnapshot(
    val attempt: Int,
    val note: String,
    val activePackage: String?,
    val visiblePackages: List<String>,
    val attemptedSelectors: List<String>,
    val selectorMatches: List<String>,
    val fallbackCandidateCount: Int,
)

private data class VpnConsentArtifacts(
    val hierarchyPath: String?,
    val screenshotPath: String?,
)

fun ensureVpnConsentGranted(context: Context) {
    if (VpnService.prepare(context) == null) {
        return
    }

    val shellGrantAttempt = tryGrantVpnConsentViaShellAppOps(context)
    if (VpnService.prepare(context) == null) {
        return
    }

    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    val timeoutMs = vpnConsentTimeoutMs()
    val dialogPackages = vpnDialogPackages()
    val attempts = mutableListOf<VpnConsentAttemptSnapshot>()

    repeat(VpnConsentRetryCount) { attemptIndex ->
        if (VpnService.prepare(context) == null) {
            return
        }

        val consentIntent =
            requireNotNull(VpnService.prepare(context)) {
                "VPN consent intent disappeared unexpectedly"
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(consentIntent)

        attemptGrantVpnConsent(
            context = context,
            device = device,
            dialogPackages = dialogPackages,
            timeoutMs = timeoutMs,
            attempt = attemptIndex + 1,
        )?.let(attempts::add) ?: return
    }

    val artifacts = captureVpnConsentArtifacts(context, device)
    throw AssertionError(
        buildString {
            appendLine("VPN consent dialog was not confirmed after $VpnConsentRetryCount attempts.")
            appendLine("dialogPackages=$dialogPackages")
            appendLine("timeoutMs=$timeoutMs")
            shellGrantAttempt?.let { appendLine("shellGrantAttempt=$it") }
            attempts.forEach { attempt ->
                appendLine(
                    "attempt ${attempt.attempt}: ${attempt.note}; " +
                        "activePackage=${attempt.activePackage ?: "<none>"}; " +
                        "visiblePackages=${attempt.visiblePackages}; " +
                        "attemptedSelectors=${attempt.attemptedSelectors}; " +
                        "selectorMatches=${attempt.selectorMatches}; " +
                        "fallbackCandidateCount=${attempt.fallbackCandidateCount}",
                )
            }
            artifacts.hierarchyPath?.let { appendLine("uiHierarchy=$it") }
            artifacts.screenshotPath?.let { appendLine("screenshot=$it") }
        },
    )
}

fun ensureLocalNetworkAccessGranted(context: Context) {
    val permission =
        when {
            Build.VERSION.SDK_INT >= com.poyka.ripdpi.data.network.LocalNetworkPermissionApi -> {
                com.poyka.ripdpi.data.network.LocalNetworkPermission
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                NearbyWifiDevicesPermission
            }

            else -> {
                return
            }
        }
    if (context.packageManager.checkPermission(permission, context.packageName) ==
        PackageManager.PERMISSION_GRANTED
    ) {
        return
    }

    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val descriptor = instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} $permission")
    ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use(BufferedReader::readText)
    awaitUntil(timeoutMs = LocalNetworkPermissionGrantTimeoutMs, pollMs = 100) {
        context.packageManager.checkPermission(permission, context.packageName) == PackageManager.PERMISSION_GRANTED
    }
}

fun ensureProbeLocalNetworkAccessGranted() {
    if (Build.VERSION.SDK_INT >= com.poyka.ripdpi.data.network.LocalNetworkPermissionApi) {
        ensureLocalNetworkAccessGranted(InstrumentationRegistry.getInstrumentation().context)
    }
}

fun selectReachableFixtureManifest(
    context: Context,
    fixture: FixtureManifestDto,
): FixtureManifestDto {
    val candidates =
        buildList {
            add(fixture.androidHost)
            if (fixture.androidHost != LoopbackFixtureHost) {
                add(LoopbackFixtureHost)
            }
        }.distinct()
    val probes =
        candidates.map { host ->
            appProcessTcpRoundTrip(
                context = context,
                host = host,
                port = fixture.tcpEchoPort,
                payload = FixturePreflightPayload,
            )
        }
    val reachable =
        probes.firstOrNull { probe ->
            probe.ok && probe.response == FixturePreflightPayload
        } ?: throw AssertionError(
            buildString {
                append("App process could not reach the local fixture TCP endpoint. ")
                append("Candidates: ")
                append(
                    probes.joinToString { probe ->
                        val detail =
                            if (probe.ok) {
                                "ok local=${probe.localAddress}:${probe.localPort}"
                            } else {
                                "${probe.errorClass}: ${probe.errorMessage}"
                            }
                        "${probe.host}:${probe.port} -> $detail"
                    },
                )
            },
        )
    return if (reachable.host == fixture.androidHost) {
        fixture
    } else {
        fixture.copy(androidHost = reachable.host)
    }
}

fun serviceStateDebugSummary(
    serviceStateStore: ServiceStateStore,
    fixtureClient: LocalFixtureClient? = null,
): String {
    val telemetry = serviceStateStore.telemetry.value
    val recentFixtureEvents =
        fixtureClient
            ?.let { client ->
                runCatching { client.events().takeLast(5) }
                    .getOrElse { error ->
                        listOf(
                            FixtureEventDto(
                                service = "fixture-client",
                                protocol = "error",
                                peer = "",
                                target = "",
                                detail = error.message ?: error::class.java.name,
                                bytes = 0,
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
            }.orEmpty()
    return buildString {
        appendLine("serviceStatus=${serviceStateStore.status.value}")
        appendLine(
            "telemetry=" +
                "mode=${telemetry.mode} status=${telemetry.status} restartCount=${telemetry.restartCount} " +
                "proxySessions=${telemetry.proxyTelemetry.totalSessions} " +
                "dnsFailures=${telemetry.tunnelTelemetry.dnsFailuresTotal} " +
                "lastDnsError=${telemetry.tunnelTelemetry.lastDnsError.orEmpty()} " +
                "txPackets=${telemetry.tunnelStats.txPackets} rxPackets=${telemetry.tunnelStats.rxPackets}",
        )
        if (recentFixtureEvents.isNotEmpty()) {
            appendLine(
                "recentFixtureEvents=" +
                    recentFixtureEvents.joinToString(" | ") { event ->
                        "${event.service}:${event.detail}"
                    },
            )
        }
    }.trim()
}

fun awaitServiceStatus(
    serviceStateStore: ServiceStateStore,
    status: AppStatus,
    mode: Mode,
    fixtureClient: LocalFixtureClient? = null,
    timeoutMs: Long = 10_000,
    pollMs: Long = 50,
) {
    awaitUntil(
        timeoutMs = timeoutMs,
        pollMs = pollMs,
        failureMessage = {
            serviceStateDebugSummary(
                serviceStateStore = serviceStateStore,
                fixtureClient = fixtureClient,
            )
        },
    ) {
        val telemetry = serviceStateStore.telemetry.value
        serviceStateStore.status.value == status to mode &&
            telemetry.status == status &&
            telemetry.mode == mode
    }
}

fun probeAppProcessTcpConnect(
    context: Context,
    host: String,
    port: Int,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
): AppProcessTcpProbeResult {
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessTcpProbeResult?>()
    val intent =
        Intent(DebugNetworkProbeAction).apply {
            setClassName(context.packageName, DebugNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, host)
            putExtra(DebugNetworkProbeExtraPort, port)
            putExtra(DebugNetworkProbeExtraConnectTimeoutMs, timeoutMs.toInt())
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessTcpProbeResult(
                        host = host,
                        port = port,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        response = extras.getString(DebugNetworkProbeExtraResponse),
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.optionalInt(DebugNetworkProbeExtraErrno),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        defaultNetworkStateBefore =
                            TestProbeDefaultNetworkState.fromCode(
                                extras.optionalInt(DebugNetworkProbeExtraDefaultNetworkStateBefore),
                            ),
                        defaultNetworkStateAfter =
                            TestProbeDefaultNetworkState.fromCode(
                                extras.optionalInt(DebugNetworkProbeExtraDefaultNetworkStateAfter),
                            ),
                        socketConstructionStartedAtElapsedMs =
                            extras.optionalLong(DebugNetworkProbeExtraSocketConstructionStartedAtElapsedMs),
                        exchangeCompletedAtElapsedMs =
                            extras.optionalLong(DebugNetworkProbeExtraExchangeCompletedAtElapsedMs),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    check(latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)) {
        "Timed out waiting for app-process TCP probe for $host:$port"
    }
    return requireNotNull(probeResult.get()) {
        "App-process TCP probe did not deliver a result for $host:$port"
    }
}

fun probeInstrumentationTcpConnect(
    host: String,
    port: Int,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
): AppProcessTcpProbeResult =
    runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs.toInt())
            AppProcessTcpProbeResult(
                host = host,
                port = port,
                ok = true,
                localAddress = socket.localAddress?.hostAddress,
                localPort = socket.localPort,
            )
        }
    }.getOrElse { error ->
        AppProcessTcpProbeResult(
            host = host,
            port = port,
            ok = false,
            errorClass = error::class.java.name,
            errorMessage = error.message,
        )
    }

fun testProcessTcpConnect(
    host: String,
    port: Int,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
): AppProcessTcpProbeResult {
    ensureTestProbeNetworkEligibility()
    val context = InstrumentationRegistry.getInstrumentation().context
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessTcpProbeResult?>()
    val intent =
        Intent(DebugNetworkProbeAction).apply {
            setClassName(context.packageName, TestNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, host)
            putExtra(DebugNetworkProbeExtraPort, port)
            putExtra(DebugNetworkProbeExtraConnectTimeoutMs, timeoutMs.toInt())
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessTcpProbeResult(
                        host = host,
                        port = port,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        response = extras.getString(DebugNetworkProbeExtraResponse),
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.optionalInt(DebugNetworkProbeExtraErrno),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    check(latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)) {
        "Timed out waiting for test-process TCP probe for $host:$port"
    }
    return requireNotNull(probeResult.get()) {
        "Test-process TCP probe did not deliver a result for $host:$port"
    }
}

fun testProcessTcpRoundTrip(
    host: String,
    port: Int,
    payload: String,
    connectTimeoutMs: Long = DebugNetworkProbeTimeoutMs,
    readTimeoutMs: Long = 5_000L,
    throwOnBroadcastTimeout: Boolean = true,
    bindDevice: String? = null,
): AppProcessTcpProbeResult {
    ensureTestProbeNetworkEligibility()
    val context = InstrumentationRegistry.getInstrumentation().context
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessTcpProbeResult?>()
    val intent =
        Intent(DebugNetworkProbeAction).apply {
            setClassName(context.packageName, TestNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, host)
            putExtra(DebugNetworkProbeExtraPort, port)
            putExtra(DebugNetworkProbeExtraConnectTimeoutMs, connectTimeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraReadTimeoutMs, readTimeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraPayload, payload)
            bindDevice?.let { putExtra(DebugNetworkProbeExtraBindDevice, it) }
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessTcpProbeResult(
                        host = host,
                        port = port,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        response = extras.getString(DebugNetworkProbeExtraResponse),
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.optionalInt(DebugNetworkProbeExtraErrno),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        defaultNetworkStateBefore =
                            TestProbeDefaultNetworkState.fromCode(
                                extras.optionalInt(DebugNetworkProbeExtraDefaultNetworkStateBefore),
                            ),
                        defaultNetworkStateAfter =
                            TestProbeDefaultNetworkState.fromCode(
                                extras.optionalInt(DebugNetworkProbeExtraDefaultNetworkStateAfter),
                            ),
                        socketConstructionStartedAtElapsedMs =
                            extras.optionalLong(DebugNetworkProbeExtraSocketConstructionStartedAtElapsedMs),
                        exchangeCompletedAtElapsedMs =
                            extras.optionalLong(DebugNetworkProbeExtraExchangeCompletedAtElapsedMs),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    val delivered = latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)
    if (!delivered && !throwOnBroadcastTimeout) {
        return AppProcessTcpProbeResult(
            host = host,
            port = port,
            ok = false,
            failureKind = "BROADCAST_TIMEOUT",
            errorClass = java.util.concurrent.TimeoutException::class.java.name,
            errorMessage = "Timed out waiting for test-process TCP round-trip for $host:$port",
        )
    }
    check(delivered) {
        "Timed out waiting for test-process TCP round-trip for $host:$port"
    }
    return requireNotNull(probeResult.get()) {
        "Test-process TCP round-trip did not deliver a result for $host:$port"
    }
}

fun testProcessUdpRoundTrip(
    host: String,
    port: Int,
    payload: String,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
    bindDevice: String? = null,
): AppProcessUdpProbeResult {
    ensureTestProbeNetworkEligibility()
    val context = InstrumentationRegistry.getInstrumentation().context
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessUdpProbeResult?>()
    val intent =
        Intent(DebugUdpProbeAction).apply {
            setClassName(context.packageName, TestNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, host)
            putExtra(DebugNetworkProbeExtraPort, port)
            putExtra(DebugNetworkProbeExtraReadTimeoutMs, timeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraPayload, payload)
            bindDevice?.let { putExtra(DebugNetworkProbeExtraBindDevice, it) }
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessUdpProbeResult(
                        host = host,
                        port = port,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        response = extras.getString(DebugNetworkProbeExtraResponse),
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.optionalInt(DebugNetworkProbeExtraErrno),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    val delivered = latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)
    if (!delivered) {
        return AppProcessUdpProbeResult(
            host = host,
            port = port,
            ok = false,
            failureKind = "BROADCAST_TIMEOUT",
            errorClass = java.util.concurrent.TimeoutException::class.java.name,
            errorMessage = "Timed out waiting for test-process UDP round-trip for $host:$port",
        )
    }
    return requireNotNull(probeResult.get()) {
        "Test-process UDP round-trip did not deliver a result for $host:$port"
    }
}

fun testProcessIcmpEcho(
    host: String,
    payload: String,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
    bindDevice: String? = null,
): AppProcessIcmpProbeResult {
    ensureTestProbeNetworkEligibility()
    val context = InstrumentationRegistry.getInstrumentation().context
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessIcmpProbeResult?>()
    val intent =
        Intent(DebugIcmpProbeAction).apply {
            setClassName(context.packageName, TestNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, host)
            putExtra(DebugNetworkProbeExtraReadTimeoutMs, timeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraPayload, payload)
            bindDevice?.let { putExtra(DebugNetworkProbeExtraBindDevice, it) }
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessIcmpProbeResult(
                        host = host,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        response = extras.getString(DebugNetworkProbeExtraResponse),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.optionalInt(DebugNetworkProbeExtraErrno),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    check(latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)) {
        "Timed out waiting for test-process ICMP echo for $host"
    }
    return requireNotNull(probeResult.get()) {
        "Test-process ICMP echo did not deliver a result for $host"
    }
}

fun probeAppProcessDns(
    context: Context,
    queryHost: String,
    serverHost: String = PacketSmokeMapDnsAddress,
    serverPort: Int = PacketSmokeMapDnsPort,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
): AppProcessDnsProbeResult {
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessDnsProbeResult?>()
    val intent =
        Intent(DebugDnsProbeAction).apply {
            setClassName(context.packageName, DebugNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, serverHost)
            putExtra(DebugNetworkProbeExtraPort, serverPort)
            putExtra(DebugNetworkProbeExtraReadTimeoutMs, timeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraQueryHost, queryHost)
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessDnsProbeResult(
                        queryHost = queryHost,
                        serverHost = serverHost,
                        serverPort = serverPort,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        rcode =
                            extras
                                .takeIf { it.containsKey(DebugNetworkProbeExtraDnsRcode) }
                                ?.getInt(DebugNetworkProbeExtraDnsRcode),
                        answers = extras.getStringArrayList(DebugNetworkProbeExtraDnsAnswers).orEmpty(),
                        latencyMs =
                            extras
                                .takeIf { it.containsKey(DebugNetworkProbeExtraDnsLatencyMs) }
                                ?.getLong(DebugNetworkProbeExtraDnsLatencyMs),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.optionalInt(DebugNetworkProbeExtraErrno),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    check(latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)) {
        "Timed out waiting for app-process DNS probe for $queryHost via $serverHost:$serverPort"
    }
    return requireNotNull(probeResult.get()) {
        "App-process DNS probe did not deliver a result for $queryHost via $serverHost:$serverPort"
    }
}

fun testProcessDnsProbe(
    queryHost: String,
    serverHost: String = PacketSmokeMapDnsAddress,
    serverPort: Int = PacketSmokeMapDnsPort,
    queryType: Int = DnsQueryTypeA,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
    bindDevice: String? = null,
): AppProcessDnsProbeResult {
    ensureTestProbeNetworkEligibility()
    val context = InstrumentationRegistry.getInstrumentation().context
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessDnsProbeResult?>()
    val intent =
        Intent(DebugDnsProbeAction).apply {
            setClassName(context.packageName, TestNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, serverHost)
            putExtra(DebugNetworkProbeExtraPort, serverPort)
            putExtra(DebugNetworkProbeExtraReadTimeoutMs, timeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraQueryHost, queryHost)
            putExtra(ExtraDnsQueryType, queryType)
            bindDevice?.let { putExtra(DebugNetworkProbeExtraBindDevice, it) }
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessDnsProbeResult(
                        queryHost = queryHost,
                        serverHost = serverHost,
                        serverPort = serverPort,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        rcode =
                            extras
                                .takeIf { it.containsKey(DebugNetworkProbeExtraDnsRcode) }
                                ?.getInt(DebugNetworkProbeExtraDnsRcode),
                        answers = extras.getStringArrayList(DebugNetworkProbeExtraDnsAnswers).orEmpty(),
                        latencyMs =
                            extras
                                .takeIf { it.containsKey(DebugNetworkProbeExtraDnsLatencyMs) }
                                ?.getLong(DebugNetworkProbeExtraDnsLatencyMs),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                        boundDevice = extras.getString(DebugNetworkProbeExtraBoundDevice),
                        failureKind = extras.getString(DebugNetworkProbeExtraFailureKind),
                        failureStage = extras.getString(DebugNetworkProbeExtraFailureStage),
                        errno = extras.getInt(DebugNetworkProbeExtraErrno).takeIf { it != 0 },
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    check(latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)) {
        "Timed out waiting for test-process DNS probe for $queryHost via $serverHost:$serverPort"
    }
    return requireNotNull(probeResult.get()) {
        "Test-process DNS probe did not deliver a result for $queryHost via $serverHost:$serverPort"
    }
}

fun bindTestProcessDnsProbeService(timeoutMs: Long): TestProcessDnsProbeServiceHandle {
    require(timeoutMs > 0) { "Invalid test-process probe service bind timeout: $timeoutMs" }
    ensureTestProbeNetworkEligibility()
    val context = InstrumentationRegistry.getInstrumentation().context
    val connected = CountDownLatch(1)
    val serviceBinder = AtomicReference<IBinder?>()
    val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                serviceBinder.set(service)
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
    check(
        context.bindService(
            Intent().setClassName(context.packageName, TestNetworkProbeServiceClassName),
            connection,
            Context.BIND_AUTO_CREATE,
        ),
    ) {
        "Unable to bind the test-process network probe service"
    }
    try {
        check(connected.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            "Timed out binding the test-process network probe service"
        }
        return TestProcessDnsProbeServiceHandle(
            context = context,
            connection = connection,
            binder = checkNotNull(serviceBinder.get()) { "Test-process network probe service returned no Binder" },
        )
    } catch (error: Throwable) {
        context.unbindService(connection)
        throw error
    }
}

class TestProcessDnsProbeServiceHandle internal constructor(
    private val context: Context,
    private val connection: ServiceConnection,
    private val binder: IBinder,
) : Closeable {
    private val closed = AtomicBoolean(false)

    fun transfer(
        operation: String,
        id: String,
        size: Int = 1_048_576,
        seconds: Int = 60,
        port: Int = 80,
    ): Bundle {
        check(!closed.get())
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(TestNetworkProbeServiceDescriptor)
            data.writeString(operation)
            data.writeString(id)
            data.writeInt(size)
            data.writeInt(seconds)
            data.writeInt(port)
            check(binder.transact(TestNetworkProbeTransportTransactionCode, data, reply, 0))
            reply.readException()
            return requireNotNull(reply.readBundle(javaClass.classLoader))
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun isVpnDefaultNetwork(): Boolean = transactForBoolean(TestNetworkProbeIsVpnTransactionCode)

    fun awaitVpnDefaultNetwork(timeoutMs: Long): Boolean {
        require(timeoutMs in 1..Int.MAX_VALUE.toLong()) { "Invalid VPN default-network timeout: $timeoutMs" }
        check(!closed.get()) { "Test-process network probe service is closed" }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(TestNetworkProbeServiceDescriptor)
            data.writeInt(timeoutMs.toInt())
            check(binder.transact(TestNetworkProbeAwaitVpnTransactionCode, data, reply, 0)) {
                "Test-process network probe service rejected the VPN await transaction"
            }
            reply.readException()
            return reply.readInt() == 1
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun awaitNonVpnDefaultNetwork(timeoutMs: Long): Boolean {
        require(timeoutMs in 1..Int.MAX_VALUE.toLong()) { "Invalid non-VPN default-network timeout: $timeoutMs" }
        check(!closed.get()) { "Test-process network probe service is closed" }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(TestNetworkProbeServiceDescriptor)
            data.writeInt(timeoutMs.toInt())
            check(binder.transact(TestNetworkProbeAwaitNonVpnTransactionCode, data, reply, 0)) {
                "Test-process network probe service rejected the non-VPN await transaction"
            }
            reply.readException()
            return reply.readInt() == 1
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun transactForBoolean(code: Int): Boolean {
        check(!closed.get()) { "Test-process network probe service is closed" }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(TestNetworkProbeServiceDescriptor)
            check(binder.transact(code, data, reply, 0)) {
                "Test-process network probe service rejected transaction $code"
            }
            reply.readException()
            return reply.readInt() == 1
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    @Suppress("DEPRECATION")
    fun dnsProbe(
        queryHost: String,
        serverHost: String = PacketSmokeMapDnsAddress,
        serverPort: Int = PacketSmokeMapDnsPort,
        queryType: Int = DnsQueryTypeA,
        transport: String = DnsTransportUdp,
        timeoutMs: Long = DebugNetworkProbeTimeoutMs,
        signalId: String,
        probeSignalBinder: IBinder,
    ): AppProcessDnsProbeResult {
        check(!closed.get()) { "Test-process network probe service is closed" }
        require(timeoutMs in 1..Int.MAX_VALUE.toLong()) { "Invalid DNS probe timeout: $timeoutMs" }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(TestNetworkProbeServiceDescriptor)
            data.writeString(serverHost)
            data.writeInt(serverPort)
            data.writeInt(timeoutMs.toInt())
            data.writeString(queryHost)
            data.writeInt(queryType)
            data.writeString(transport)
            data.writeString(signalId)
            data.writeStrongBinder(probeSignalBinder)
            check(binder.transact(TestNetworkProbeDnsTransactionCode, data, reply, 0)) {
                "Test-process network probe service rejected the DNS transaction"
            }
            reply.readException()
            val resultCode = reply.readInt()
            val extras = reply.readBundle(javaClass.classLoader) ?: Bundle.EMPTY
            return AppProcessDnsProbeResult(
                queryHost = queryHost,
                serverHost = serverHost,
                serverPort = serverPort,
                ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                rcode =
                    extras
                        .takeIf { it.containsKey(DebugNetworkProbeExtraDnsRcode) }
                        ?.getInt(DebugNetworkProbeExtraDnsRcode),
                answers = extras.getStringArrayList(DebugNetworkProbeExtraDnsAnswers).orEmpty(),
                latencyMs =
                    extras
                        .takeIf { it.containsKey(DebugNetworkProbeExtraDnsLatencyMs) }
                        ?.getLong(DebugNetworkProbeExtraDnsLatencyMs),
                localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
            )
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            context.unbindService(connection)
        }
    }
}

fun probeInstrumentationDns(
    queryHost: String,
    serverHost: String = PacketSmokeMapDnsAddress,
    serverPort: Int = PacketSmokeMapDnsPort,
    timeoutMs: Long = DebugNetworkProbeTimeoutMs,
): AppProcessDnsProbeResult =
    runCatching {
        val requestId = Random.nextInt(0, 0x1_0000)
        val query = DebugDnsPacketCodec.buildQuery(queryHost, requestId)
        val startedAt = SystemClock.elapsedRealtime()
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs.toInt()
            socket.connect(InetSocketAddress(serverHost, serverPort))
            val outgoingPacket = DatagramPacket(query, query.size)
            socket.send(outgoingPacket)

            val responseBytes = ByteArray(1500)
            val incomingPacket = DatagramPacket(responseBytes, responseBytes.size)
            socket.receive(incomingPacket)

            val decoded =
                DebugDnsPacketCodec.decodeResponse(
                    packet = responseBytes.copyOf(incomingPacket.length),
                    query = query,
                )
            AppProcessDnsProbeResult(
                queryHost = queryHost,
                serverHost = serverHost,
                serverPort = serverPort,
                ok = true,
                rcode = decoded.rcode,
                answers = decoded.answers,
                latencyMs = SystemClock.elapsedRealtime() - startedAt,
                localAddress = socket.localAddress?.hostAddress,
                localPort = socket.localPort,
            )
        }
    }.getOrElse { error ->
        AppProcessDnsProbeResult(
            queryHost = queryHost,
            serverHost = serverHost,
            serverPort = serverPort,
            ok = false,
            errorClass = error::class.java.name,
            errorMessage = error.message,
        )
    }

fun appProcessTcpRoundTrip(
    context: Context,
    host: String,
    port: Int,
    payload: String,
    connectTimeoutMs: Long = DebugNetworkProbeTimeoutMs,
    readTimeoutMs: Long = 5_000L,
): AppProcessTcpProbeResult {
    val latch = CountDownLatch(1)
    val probeResult = AtomicReference<AppProcessTcpProbeResult?>()
    val intent =
        Intent(DebugNetworkProbeAction).apply {
            setClassName(context.packageName, DebugNetworkProbeReceiverClass)
            putExtra(DebugNetworkProbeExtraHost, host)
            putExtra(DebugNetworkProbeExtraPort, port)
            putExtra(DebugNetworkProbeExtraConnectTimeoutMs, connectTimeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraReadTimeoutMs, readTimeoutMs.toInt())
            putExtra(DebugNetworkProbeExtraPayload, payload)
        }
    context.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                val extras = getResultExtras(false) ?: Bundle.EMPTY
                probeResult.set(
                    AppProcessTcpProbeResult(
                        host = host,
                        port = port,
                        ok = resultCode == Activity.RESULT_OK && extras.getBoolean(DebugNetworkProbeExtraOk, false),
                        localAddress = extras.getString(DebugNetworkProbeExtraLocalAddress),
                        localPort = extras.getInt(DebugNetworkProbeExtraLocalPort).takeIf { it > 0 },
                        response = extras.getString(DebugNetworkProbeExtraResponse),
                        probePid = extras.optionalInt(DebugNetworkProbeExtraProbePid),
                        probeUid = extras.optionalInt(DebugNetworkProbeExtraProbeUid),
                        errorClass = extras.getString(DebugNetworkProbeExtraErrorClass),
                        errorMessage = extras.getString(DebugNetworkProbeExtraErrorMessage),
                    ),
                )
                latch.countDown()
            }
        },
        null,
        Activity.RESULT_CANCELED,
        null,
        null,
    )
    check(latch.await(DebugNetworkProbeBroadcastTimeoutMs, TimeUnit.MILLISECONDS)) {
        "Timed out waiting for app-process TCP round-trip for $host:$port"
    }
    return requireNotNull(probeResult.get()) {
        "App-process TCP round-trip did not deliver a result for $host:$port"
    }
}

fun ServiceTelemetrySnapshot.packetSmokeDeltaFrom(before: ServiceTelemetrySnapshot): PacketSmokeTelemetryDelta =
    PacketSmokeTelemetryDelta(
        txPackets = tunnelStats.txPackets - before.tunnelStats.txPackets,
        rxPackets = tunnelStats.rxPackets - before.tunnelStats.rxPackets,
        txBytes = tunnelStats.txBytes - before.tunnelStats.txBytes,
        rxBytes = tunnelStats.rxBytes - before.tunnelStats.rxBytes,
        dnsQueriesTotal = tunnelTelemetry.dnsQueriesTotal - before.tunnelTelemetry.dnsQueriesTotal,
        dnsFailuresTotal = tunnelTelemetry.dnsFailuresTotal - before.tunnelTelemetry.dnsFailuresTotal,
    )

fun ServiceTelemetrySnapshot.packetSmokeDeltaFrom(before: PacketSmokePrepareState): PacketSmokeTelemetryDelta =
    PacketSmokeTelemetryDelta(
        txPackets = tunnelStats.txPackets - before.txPackets,
        rxPackets = tunnelStats.rxPackets - before.rxPackets,
        txBytes = tunnelStats.txBytes - before.txBytes,
        rxBytes = tunnelStats.rxBytes - before.rxBytes,
        dnsQueriesTotal = tunnelTelemetry.dnsQueriesTotal - before.dnsQueriesTotal,
        dnsFailuresTotal = tunnelTelemetry.dnsFailuresTotal - before.dnsFailuresTotal,
    )

private fun Bundle.optionalInt(key: String): Int? = getInt(key).takeIf { containsKey(key) }

private fun Bundle.optionalLong(key: String): Long? = getLong(key).takeIf { containsKey(key) }

private fun tryGrantVpnConsentViaShellAppOps(context: Context): String? {
    val command = "cmd appops set ${context.packageName} ACTIVATE_VPN allow"
    return runCatching {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use(BufferedReader::readText)
        awaitUntil(timeoutMs = VpnConsentShellGrantTimeoutMs, pollMs = 100) {
            VpnService.prepare(context) == null
        }
        command
    }.getOrNull()
}

private fun attemptGrantVpnConsent(
    context: Context,
    device: UiDevice,
    dialogPackages: List<String>,
    timeoutMs: Long,
    attempt: Int,
): VpnConsentAttemptSnapshot? {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    var lastSnapshot =
        VpnConsentAttemptSnapshot(
            attempt = attempt,
            note = "VPN consent dialog not observed yet.",
            activePackage = null,
            visiblePackages = emptyList(),
            attemptedSelectors = VpnConsentUiSelector.defaultPositiveButtonResources,
            selectorMatches = emptyList(),
            fallbackCandidateCount = 0,
        )

    while (SystemClock.elapsedRealtime() < deadline) {
        if (VpnService.prepare(context) == null) {
            return null
        }

        dialogPackages.forEach { packageName ->
            device.wait(Until.hasObject(By.pkg(packageName)), 250)
        }

        val activePackage = activeVpnDialogPackage(device, dialogPackages)
        val knownCandidates = resolveKnownPositiveButtonCandidates(device)
        val fallbackCandidates = resolveFallbackCandidates(device)
        val selectorMatches = knownCandidates.mapNotNull { it.candidate.resourceName }.distinct()
        val visiblePackages = visiblePackages(device, activePackage)
        val positive =
            selectKnownPositiveButton(activePackage, knownCandidates)
                ?: selectFallbackPositiveButton(activePackage, fallbackCandidates)

        lastSnapshot =
            VpnConsentAttemptSnapshot(
                attempt = attempt,
                note =
                    when {
                        activePackage == null -> "Waiting for VPN dialog package to become active."
                        positive == null -> "Dialog is visible, but no positive action candidate matched yet."
                        else -> "Positive action candidate resolved for VPN consent dialog."
                    },
                activePackage = activePackage,
                visiblePackages = visiblePackages,
                attemptedSelectors = VpnConsentUiSelector.defaultPositiveButtonResources,
                selectorMatches = selectorMatches,
                fallbackCandidateCount = fallbackCandidates.count { it.candidate.packageName == activePackage },
            )

        if (positive != null) {
            positive.click()
            val granted =
                runCatching {
                    awaitUntil(timeoutMs = 10_000) {
                        VpnService.prepare(context) == null
                    }
                    true
                }.getOrDefault(false)
            if (granted) {
                return null
            }
            return lastSnapshot.copy(
                note = "Clicked candidate ${describeCandidate(positive)} but VPN consent remained required.",
            )
        }

        device.waitForIdle(250)
    }

    return lastSnapshot.copy(
        note = "${lastSnapshot.note} Timed out after ${timeoutMs}ms.",
    )
}

private fun selectKnownPositiveButton(
    activePackage: String?,
    candidates: List<VpnConsentUiObjectCandidate>,
): UiObject2? {
    val selected =
        VpnConsentUiSelector.selectKnownPositiveButton(
            activeDialogPackage = activePackage,
            candidates = candidates.map(VpnConsentUiObjectCandidate::candidate),
        ) ?: return null
    return candidates.firstOrNull { it.candidate == selected }?.uiObject
}

private fun selectFallbackPositiveButton(
    activePackage: String?,
    candidates: List<VpnConsentUiObjectCandidate>,
): UiObject2? {
    val selected =
        VpnConsentUiSelector.selectFallbackPositiveButton(
            activeDialogPackage = activePackage,
            candidates = candidates.map(VpnConsentUiObjectCandidate::candidate),
        ) ?: return null
    return candidates.firstOrNull { it.candidate == selected }?.uiObject
}

private fun resolveKnownPositiveButtonCandidates(device: UiDevice): List<VpnConsentUiObjectCandidate> =
    VpnConsentUiSelector.defaultPositiveButtonResources.mapNotNull { resourceName ->
        device.findObject(By.res(resourceName))?.let { uiObject ->
            VpnConsentUiObjectCandidate(
                candidate = uiCandidate(uiObject),
                uiObject = uiObject,
            )
        }
    }

private fun resolveFallbackCandidates(device: UiDevice): List<VpnConsentUiObjectCandidate> =
    device.findObjects(By.clickable(true)).map { uiObject ->
        VpnConsentUiObjectCandidate(
            candidate = uiCandidate(uiObject),
            uiObject = uiObject,
        )
    }

private fun uiCandidate(uiObject: UiObject2): VpnConsentUiCandidate {
    val bounds = uiObject.visibleBounds
    return VpnConsentUiCandidate(
        packageName = uiObject.applicationPackage,
        resourceName = uiObject.resourceName,
        clickable = uiObject.isClickable,
        enabled = uiObject.isEnabled,
        bottom = bounds.bottom,
        right = bounds.right,
    )
}

private fun activeVpnDialogPackage(
    device: UiDevice,
    dialogPackages: List<String>,
): String? {
    val currentPackage = runCatching { device.currentPackageName }.getOrNull()
    if (currentPackage != null && currentPackage in dialogPackages) {
        return currentPackage
    }

    return dialogPackages.firstOrNull { packageName ->
        device.findObject(By.pkg(packageName)) != null
    }
}

private fun visiblePackages(
    device: UiDevice,
    activePackage: String?,
): List<String> =
    buildSet {
        activePackage?.let(::add)
        device.findObjects(By.clickable(true)).mapNotNullTo(this) { it.applicationPackage }
    }.toList().sorted()

private fun describeCandidate(candidate: UiObject2): String =
    buildString {
        append("package=${candidate.applicationPackage ?: "<unknown>"}")
        append(", resource=${candidate.resourceName ?: "<none>"}")
        candidate.text?.takeIf { it.isNotBlank() }?.let { append(", text=$it") }
    }

private fun vpnConsentTimeoutMs(): Long {
    val configuredTimeout =
        InstrumentationRegistry
            .getArguments()
            .getString(VpnConsentTimeoutArg)
            ?.toLongOrNull()
    return configuredTimeout
        ?: if (isLikelyEmulator()) EmulatorVpnConsentTimeoutMs else PhysicalDeviceVpnConsentTimeoutMs
}

private fun vpnConsentPackageHints(): List<String> =
    InstrumentationRegistry
        .getArguments()
        .getString(VpnConsentPackageHintsArg)
        ?.split(',')
        .orEmpty()

private fun vpnDialogPackages(): List<String> = VpnConsentUiSelector.orderedDialogPackages(vpnConsentPackageHints())

private fun captureVpnConsentArtifacts(
    context: Context,
    device: UiDevice,
): VpnConsentArtifacts {
    val directory = File(context.cacheDir, "vpn-consent-diagnostics").apply { mkdirs() }
    val prefix = "vpn-consent-${System.currentTimeMillis()}"
    val hierarchyPath =
        File(directory, "$prefix.xml").let { file ->
            if (runCatching { device.dumpWindowHierarchy(file) }.isSuccess) {
                file.absolutePath
            } else {
                null
            }
        }
    val screenshotPath =
        File(directory, "$prefix.png").let { file ->
            if (runCatching { device.takeScreenshot(file) }.getOrDefault(false)) {
                file.absolutePath
            } else {
                null
            }
        }
    return VpnConsentArtifacts(
        hierarchyPath = hierarchyPath,
        screenshotPath = screenshotPath,
    )
}

fun socksTcpRoundTrip(
    proxyPort: Int,
    host: String,
    port: Int,
    payload: ByteArray,
): ByteArray =
    socksConnect(proxyPort, host, port).use { socket ->
        socket.getOutputStream().write(payload)
        socket.getOutputStream().flush()
        DataInputStream(socket.inputStream).readExact(payload.size)
    }

fun socksTcpRequestResponse(
    proxyPort: Int,
    host: String,
    port: Int,
    request: ByteArray,
): ByteArray =
    socksConnect(proxyPort, host, port).use { socket ->
        socket.getOutputStream().write(request)
        socket.getOutputStream().flush()
        socket.getInputStream().readBytes()
    }

fun directTcpRoundTrip(
    host: String,
    port: Int,
    payload: ByteArray,
): ByteArray =
    Socket().use { socket ->
        socket.connect(InetSocketAddress(host, port), 5_000)
        socket.soTimeout = 5_000
        socket.getOutputStream().write(payload)
        socket.getOutputStream().flush()
        DataInputStream(socket.inputStream).readExact(payload.size)
    }

internal fun DataInputStream.readExact(size: Int): ByteArray = ByteArray(size).also(::readFully)

fun socksTlsHandshake(
    proxyPort: Int,
    targetHost: String,
    targetPort: Int,
    sniHost: String,
): String {
    val socket = socksConnect(proxyPort, targetHost, targetPort)
    return tlsHandshake(socket, sniHost, targetPort)
}

fun directTlsHandshake(
    targetHost: String,
    targetPort: Int,
    sniHost: String,
): String {
    val socket = Socket()
    socket.connect(InetSocketAddress(targetHost, targetPort), 5_000)
    socket.soTimeout = 5_000
    return tlsHandshake(socket, sniHost, targetPort)
}

private fun tlsHandshake(
    socket: Socket,
    sniHost: String,
    targetPort: Int,
): String {
    val trustAll =
        object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) = Unit

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) = Unit

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
    val sslContext = SSLContext.getInstance("TLS")
    sslContext.init(null, arrayOf(trustAll), SecureRandom())
    val sslSocket =
        sslContext.socketFactory.createSocket(socket, sniHost, targetPort, true) as SSLSocket
    sslSocket.startHandshake()
    return sslSocket.inputStream.bufferedReader().use(BufferedReader::readText)
}

fun execShell(command: String): String {
    val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use(BufferedReader::readText)
}

private fun ensureTestProbeNetworkEligibility() {
    if (!isLikelyEmulator()) return
    val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
    check(testPackage.matches(Regex("[A-Za-z0-9_.]+"))) {
        "Unexpected instrumentation package name"
    }
    execShell("am set-standby-bucket $testPackage active")
    execShell("cmd deviceidle tempwhitelist -d $TestProbeNetworkAllowlistDurationMs $testPackage")
}

fun clearTestProbeNetworkEligibility() {
    val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
    check(testPackage.matches(Regex("[A-Za-z0-9_.]+"))) {
        "Unexpected instrumentation package name"
    }
    execShell("cmd deviceidle tempwhitelist -r $testPackage")
}

private fun parseManifest(body: String): FixtureManifestDto {
    val json = org.json.JSONObject(body)
    return FixtureManifestDto(
        bindHost = json.getString("bindHost"),
        androidHost = json.getString("androidHost"),
        tcpEchoPort = json.getInt("tcpEchoPort"),
        udpEchoPort = json.getInt("udpEchoPort"),
        tlsEchoPort = json.getInt("tlsEchoPort"),
        verifiedHttpsPort = json.optInt("verifiedHttpsPort").takeIf { it in 1..65535 },
        dnsUdpPort = json.getInt("dnsUdpPort"),
        dnsHttpPort = json.getInt("dnsHttpPort"),
        dnsHttpsPort = json.getInt("dnsHttpsPort"),
        dnsDotPort = json.getInt("dnsDotPort"),
        dnsDnscryptPort = json.getInt("dnsDnscryptPort"),
        dnsDoqPort = json.getInt("dnsDoqPort"),
        socks5Port = json.getInt("socks5Port"),
        controlPort = json.getInt("controlPort"),
        fixtureDomain = json.getString("fixtureDomain"),
        fixtureIpv4 = json.getString("fixtureIpv4"),
        dnsAnswerIpv4 = json.getString("dnsAnswerIpv4"),
        tlsCertificatePem = json.getString("tlsCertificatePem"),
        dnscryptProviderName = json.getString("dnscryptProviderName"),
        dnscryptPublicKey = json.getString("dnscryptPublicKey"),
        icmpIpv4Observer = json.optBoolean("icmpIpv4Observer", false),
        icmpIpv6Observer = json.optBoolean("icmpIpv6Observer", false),
    )
}

internal fun parseFixtureEvents(body: String): List<FixtureEventDto> {
    val array = org.json.JSONArray(body)
    return buildList(array.length()) {
        for (index in 0 until array.length()) {
            val json = array.getJSONObject(index)
            add(
                FixtureEventDto(
                    service = json.getString("service"),
                    protocol = json.getString("protocol"),
                    peer = json.getString("peer"),
                    target = json.getString("target"),
                    detail = json.getString("detail"),
                    bytes = json.getInt("bytes"),
                    sni = if (json.isNull("sni")) null else json.getString("sni"),
                    createdAt = json.getLong("createdAt"),
                ),
            )
        }
    }
}

private fun socksConnect(
    proxyPort: Int,
    host: String,
    port: Int,
): Socket {
    val socket = Socket()
    socket.connect(InetSocketAddress("127.0.0.1", proxyPort), 5_000)
    socket.soTimeout = 5_000
    val output = socket.getOutputStream()
    val input = DataInputStream(socket.getInputStream())

    output.write(byteArrayOf(0x05, 0x01, 0x00))
    check(input.readExact(2).contentEquals(byteArrayOf(0x05, 0x00))) { "SOCKS auth failed" }

    val request =
        buildList {
            add(0x05)
            add(0x01)
            add(0x00)
            val numericHost = numericHostBytes(host)
            if (numericHost != null) {
                add(numericHost.first)
                numericHost.second.forEach { add(it.toInt() and 0xff) }
            } else {
                val hostBytes = host.toByteArray(StandardCharsets.UTF_8)
                add(0x03)
                add(hostBytes.size)
                hostBytes.forEach { add(it.toInt() and 0xff) }
            }
            add((port shr 8) and 0xff)
            add(port and 0xff)
        }.map(Int::toByte).toByteArray()
    output.write(request)

    val reply = input.readExact(4)
    check(reply[1] == 0.toByte()) { "SOCKS connect failed: ${reply.toList()}" }
    when (reply[3].toInt() and 0xff) {
        0x01 -> {
            input.readExact(6)
        }

        0x03 -> {
            val length = input.readUnsignedByte()
            input.readExact(length + 2)
        }

        0x04 -> {
            input.readExact(18)
        }
    }
    return socket
}

private fun numericHostBytes(host: String): Pair<Int, ByteArray>? {
    ipv4LiteralBytes(host)?.let { return 0x01 to it }
    ipv6LiteralBytes(host)?.let { return 0x04 to it }
    return null
}

private fun ipv4LiteralBytes(host: String): ByteArray? {
    val parts = host.split('.')
    if (parts.size != 4) {
        return null
    }
    val octets = ByteArray(4)
    for ((index, part) in parts.withIndex()) {
        val value = part.toIntOrNull() ?: return null
        if (value !in 0..255) {
            return null
        }
        octets[index] = value.toByte()
    }
    return octets
}

private fun ipv6LiteralBytes(host: String): ByteArray? {
    if (!host.contains(':')) {
        return null
    }
    return runCatching { java.net.InetAddress.getByName(host) }.getOrNull()?.let { address ->
        if (address is Inet6Address) {
            address.address
        } else {
            null
        }
    }
}
