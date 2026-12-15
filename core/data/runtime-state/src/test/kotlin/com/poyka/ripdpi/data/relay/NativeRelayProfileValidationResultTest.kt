package com.poyka.ripdpi.data.relay

import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.subscription.uri.ProxyUriCodec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [validateNativeRelayProfile] signals invalid field material by throwing; the
 * [validateNativeRelayProfileResult] wrapper must surface that as a failed
 * [Result] so UI callers can show an error instead of crashing the coroutine.
 */
class NativeRelayProfileValidationResultTest {
    @Test
    fun `unknown URI fingerprint cannot become a native profile`() {
        val uri = "vless://user@relay.example:443?security=reality&pbk=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
        assertTrue(ProxyUriCodec.parse("$uri&fp=unknown") == null)
        val profile = ProxyUriCodec.parse("$uri&fp=chrome") as ProxyProfile.VlessReality
        assertTrue(validateNativeRelayProfileResult(profile).isSuccess)
        assertTrue(validateNativeRelayProfileResult(profile.copy(fingerprint = "unknown")).isFailure)
    }

    @Test
    fun `TLS XHTTP admission preserves pool bounds and transport restrictions`() {
        val profile =
            ProxyProfile.Vless(
                id = "tls",
                displayName = "TLS",
                groupId = "group",
                server = "example.com",
                serverPort = 443,
                uuid = "11111111-2222-3333-4444-555555555555",
                serverName = "example.com",
                xhttpPath = "/stream",
                xhttpMode = RelayXhttpModeStreamUp,
            )
        for ((count, accepted) in listOf(0 to false, 1 to true, 4 to true, 5 to false)) {
            org.junit.Assert.assertEquals(
                "pool size $count",
                accepted,
                validateNativeRelayProfileResult(profile.copy(xhttpMaxConnections = count)).isSuccess,
            )
        }
        // Native splits pooled packet-up too, but the deploy tool emits pools only with stream-up.
        listOf(RelayXhttpModeAuto, "packet-up", "stream-one").forEach { mode ->
            org.junit.Assert.assertEquals(
                mode,
                "Unsupported XHTTP pool settings",
                validateNativeRelayProfileResult(profile.copy(xhttpMaxConnections = 1, xhttpMode = mode))
                    .exceptionOrNull()
                    ?.message,
            )
        }
        assertTrue(validateNativeRelayProfileResult(profile.copy(xhttpMaxConnections = 1, xhttpPath = null)).isFailure)
        assertTrue(
            validateNativeRelayProfileResult(
                profile.copy(xhttpMaxConnections = 1, xhttpPath = null, xhttpHost = "example.com"),
            ).isSuccess,
        )
    }

    @Test
    fun `shadowsocks admission accepts supported methods and AES identity keys`() {
        val key16 = "AAECAwQFBgcICQoLDA0ODw=="
        val key32 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        for ((method, password) in listOf(
            "aes-128-gcm" to "credential",
            "aes-256-gcm" to "credential",
            "chacha20-ietf-poly1305" to "credential",
            "2022-blake3-aes-128-gcm" to key16,
            "2022-blake3-aes-256-gcm" to key32,
            "2022-blake3-chacha20-poly1305" to key32,
            "2022-blake3-aes-128-gcm" to "$key16:$key16",
            "2022-blake3-aes-256-gcm" to "$key32:$key32:$key32",
            "2022-blake3-aes-128-gcm" to key16.dropLast(1),
            "2022-blake3-aes-128-gcm" to key16.trimEnd('='),
            "2022-blake3-aes-256-gcm" to key32.trimEnd('='),
            "2022-blake3-chacha20-poly1305" to key32.trimEnd('='),
        )) {
            assertTrue(method, validateNativeRelayProfileResult(shadowsocksProfile(method, password)).isSuccess)
        }
    }

    @Test
    fun `shadowsocks admission rejects invalid methods keys and endpoints`() {
        val key16 = "AAECAwQFBgcICQoLDA0ODw=="
        val key32 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        for ((method, password) in listOf(
            "none" to "credential",
            "aes-128-cfb" to "credential",
            "aes-128-gcm" to " ",
            "2022-blake3-aes-128-gcm" to key32,
            "2022-blake3-aes-256-gcm" to key16,
            "2022-blake3-aes-128-gcm" to "$key16:$key32",
            "2022-blake3-aes-128-gcm" to "$key32:$key16",
            "2022-blake3-aes-128-gcm" to "$key16::$key16",
            "2022-blake3-chacha20-poly1305" to "$key32:$key32",
            "2022-blake3-aes-128-gcm" to " $key16",
            "2022-blake3-aes-128-gcm" to "$key16=",
            "2022-blake3-aes-128-gcm" to "AAECAwQFBgcICQoLDA0ODx==",
            "2022-blake3-aes-128-gcm" to "_____________________w==",
        )) {
            assertTrue(method, validateNativeRelayProfileResult(shadowsocksProfile(method, password)).isFailure)
        }
        val valid = shadowsocksProfile("aes-128-gcm", "credential")
        assertTrue(validateNativeRelayProfileResult(valid.copy(server = "")).isFailure)
        assertTrue(validateNativeRelayProfileResult(valid.copy(serverPort = 0)).isFailure)
        assertTrue(validateNativeRelayProfileResult(valid.copy(serverPort = 65536)).isFailure)
    }

    private fun shadowsocksProfile(
        method: String,
        password: String,
    ) = ProxyProfile.Shadowsocks(
        id = "shadowsocks",
        displayName = "Shadowsocks",
        groupId = "group",
        server = "example.com",
        serverPort = 443,
        method = method,
        password = password,
    )

    @Test
    fun `admission rejects unsupported flows and modes and accepts TLS automatic XHTTP`() {
        val reality =
            ProxyProfile.VlessReality(
                id = "reality",
                displayName = "Reality",
                groupId = "group",
                server = "example.com",
                serverPort = 443,
                uuid = "11111111-2222-3333-4444-555555555555",
                realityPublicKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
                realityShortId = "",
                serverName = "example.com",
                flow = "unsupported-flow",
            )
        val tls =
            ProxyProfile.Vless(
                id = "tls",
                displayName = "TLS",
                groupId = "group",
                server = "example.com",
                serverPort = 443,
                uuid = reality.uuid,
                serverName = "example.com",
                flow = "",
                xhttpPath = "/stream",
                xhttpMode = "auto",
            )

        assertTrue(validateNativeRelayProfileResult(reality).isFailure)
        assertTrue(
            validateNativeRelayProfileResult(
                reality.copy(flow = RelayVlessFlowVision, xhttpPath = "/stream"),
            ).isFailure,
        )
        assertTrue(validateNativeRelayProfileResult(tls).isSuccess)
        assertTrue(validateNativeRelayProfileResult(tls.copy(xhttpMode = "packet-up")).isSuccess)
        assertTrue(validateNativeRelayProfileResult(tls.copy(xhttpMode = "stream-down")).isFailure)
        assertTrue(validateNativeRelayProfileResult(tls.copy(xhttpMode = RelayXhttpModeStreamOne)).isSuccess)
        assertTrue(
            validateNativeRelayProfileResult(
                tls.copy(flow = RelayVlessFlowVision, xhttpMode = RelayXhttpModeStreamOne),
            ).isFailure,
        )
        org.junit.Assert.assertEquals("unsupported-flow", reality.flow)
        org.junit.Assert.assertEquals("auto", tls.xhttpMode)
    }

    @Test
    fun `result is failure for invalid vless reality fields instead of throwing`() {
        val invalid =
            ProxyProfile.VlessReality(
                id = "id",
                displayName = "bad",
                groupId = "",
                server = "example.com",
                serverPort = 443,
                uuid = "not-a-uuid",
                realityPublicKey = "",
                realityShortId = "",
                serverName = "",
            )

        assertTrue(
            "invalid reality fields must surface as a failed Result, not an exception",
            validateNativeRelayProfileResult(invalid).isFailure,
        )
    }

    @Test
    fun `result is success for valid vless reality`() {
        val valid =
            ProxyProfile.VlessReality(
                id = "id",
                displayName = "ok",
                groupId = "",
                server = "example.com",
                serverPort = 443,
                uuid = "11111111-2222-3333-4444-555555555555",
                // base64 of 32 bytes (valid X25519 key length).
                realityPublicKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
                realityShortId = "",
                serverName = "cdn.example",
            )

        val result = validateNativeRelayProfileResult(valid)

        assertTrue(result.isSuccess)
        assertTrue("a native relay kind validates to true", result.getOrThrow())
    }

    @Test
    fun `pasted whitespace is rejected around the vless uuid and accepted around reality fields the engine trims`() {
        val uuid = "11111111-2222-3333-4444-555555555555"
        val encoder = java.util.Base64.getEncoder()
        val publicKey = encoder.encodeToString(ByteArray(32) { it.toByte() })

        assertTrue(isValidVlessUuid(uuid))
        assertFalse(isValidVlessUuid("$uuid\n"))
        assertTrue(isValidRealityPublicKey(publicKey))
        assertTrue(isValidRealityPublicKey(" $publicKey\n"))
        assertFalse(isValidRealityPublicKey(" "))
        assertTrue(isValidRealityShortId("ab12"))
        assertTrue(isValidRealityShortId("ab12 "))
        assertFalse(isValidRealityShortId("ab 12"))
    }

    @Test
    fun `vless uuid accepts only the forms the native parser accepts`() {
        assertTrue(isValidVlessUuid("550e8400-e29b-41d4-a716-446655440000"))
        assertTrue(isValidVlessUuid("550E8400E29B41D4A716446655440000"))
        assertFalse(isValidVlessUuid("550e8400-e29b41d4-a716-4466-55440000"))
        assertFalse(isValidVlessUuid("-550e8400e29b41d4a716446655440000"))
        assertFalse(isValidVlessUuid("550e-8400-e29b-41d4-a716-4466-5544-0000"))
        assertFalse(isValidVlessUuid(null))
    }

    @Test
    fun `vless id accepts one to thirty bytes like xray`() {
        // Boundaries from running Xray v26.10.29 uuid.ParseString: 1..30 bytes map to a UUIDv5, 0 and 31 fail.
        assertTrue(isValidVlessUuid("a"))
        assertTrue(isValidVlessUuid("example"))
        assertTrue(isValidVlessUuid("z".repeat(30)))
        assertTrue(isValidVlessUuid("h\u00e9llo"))
        assertFalse(isValidVlessUuid(""))
        assertFalse(isValidVlessUuid("z".repeat(31)))
        assertFalse(isValidVlessUuid("z".repeat(32)))
        assertFalse(isValidVlessUuid("\u00e9".repeat(16)))
    }

    @Test
    fun `hysteria2 admission requires a Salamander key of at least 4 bytes`() {
        val base =
            ProxyProfile.Hysteria2(
                id = "h",
                displayName = "h",
                groupId = "",
                server = "h.example",
                serverPort = 443,
                password = "fixture-pw",
            )
        assertTrue(validateNativeRelayProfileResult(base).isSuccess)
        assertTrue(validateNativeRelayProfileResult(base.copy(obfsPassword = " ")).isSuccess)
        assertTrue(validateNativeRelayProfileResult(base.copy(obfsPassword = "abcd")).isSuccess)
        assertTrue(validateNativeRelayProfileResult(base.copy(obfsPassword = "abc")).isFailure)
    }

    @Test
    fun `mieru admission requires TCP a valid user name and a server`() {
        val ok =
            ProxyProfile.Mieru(
                id = "id",
                displayName = "n",
                groupId = "",
                server = "m.example",
                serverPort = 443,
                username = "alice",
                password = "pw-fixture",
            )
        assertTrue(validateNativeRelayProfileResult(ok).isSuccess)
        // A stored UDP profile still loads, but cannot be admitted.
        assertFalse(validateNativeRelayProfileResult(ok.copy(protocol = "udp")).isSuccess)
        assertFalse(validateNativeRelayProfileResult(ok.copy(server = " ")).isSuccess)
        assertFalse(validateNativeRelayProfileResult(ok.copy(username = "a".repeat(65))).isSuccess)
    }
}
