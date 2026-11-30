package com.poyka.ripdpi.service.relay.runtime

import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.service.relay.config.validateNaiveRelayCredentials
import com.poyka.ripdpi.service.testsupport.sampleResolvedRelayConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NaiveProxyRuntimePolicyTest {
    @Test
    fun `manager command arguments do not expose credentials in argv`() {
        val config =
            sampleResolvedRelayConfig(kind = RelayKindNaiveProxy).copy(
                server = "proxy.example",
                serverPort = 8443,
                serverName = "sni.example",
                localSocksHost = "127.0.0.2",
                localSocksPort = 11980,
                localSocksUsername = "local-user",
                localSocksPassword = "local-pass", // Fixture credential.
                naiveUsername = "alice",
                naivePassword = "secret",
                naivePath = "/proxy",
            )

        val args = naiveProxyCommandArguments(config)

        assertEquals(
            listOf(
                "--listen",
                "127.0.0.2:11980",
                "--server",
                "proxy.example",
                "--server-port",
                "8443",
                "--server-name",
                "sni.example",
                "--credentials-stdin",
                "--path",
                "/proxy",
            ),
            args,
        )
        assertFalse(args.contains("alice"))
        assertFalse(args.contains("secret"))
        assertFalse(args.contains("local-user"))
        assertFalse(args.contains("local-pass"))
    }

    @Test
    fun `manager writes naive credentials to stdin payload`() {
        val config =
            sampleResolvedRelayConfig(kind = RelayKindNaiveProxy).copy(
                localSocksUsername = "local-user",
                localSocksPassword = "local-pass", // Fixture credential.
                naiveUsername = "alice",
                naivePassword = "secret",
            )

        assertEquals(
            "YWxpY2U=\nc2VjcmV0\nbG9jYWwtdXNlcg==\nbG9jYWwtcGFzcw==\n\n",
            naiveProxyCredentialsStdin(config).toString(Charsets.UTF_8),
        )
    }

    @Test
    fun `empty password stays an authenticated identity distinct from absent auth`() {
        val base =
            sampleResolvedRelayConfig(kind = RelayKindNaiveProxy).copy(
                localSocksUsername = "local-user",
                localSocksPassword = "local-pass", // Fixture credential.
            )

        // base64("alice"), empty password line.
        assertEquals(
            "YWxpY2U=\n\nbG9jYWwtdXNlcg==\nbG9jYWwtcGFzcw==\n\n",
            naiveProxyCredentialsStdin(base.copy(naiveUsername = "alice", naivePassword = "")).toString(Charsets.UTF_8),
        )
        val emptyPassword = RelayCredentialRecord(profileId = "p", naiveUsername = "alice", naivePassword = "")
        validateNaiveRelayCredentials("p", emptyPassword)
        assertThrows(IllegalArgumentException::class.java) {
            validateNaiveRelayCredentials("p", RelayCredentialRecord(profileId = "p", naiveUsername = "alice"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateNaiveRelayCredentials("p", RelayCredentialRecord(profileId = "p", naivePassword = "x"))
        }
    }

    @Test
    fun `restored invalid Basic credentials are refused without disclosure`() {
        val credentials =
            RelayCredentialRecord(
                profileId = "p",
                naiveUsername = "private-user",
                naivePassword = "secret-pass", // Fixture credential.
            )
        val invalid =
            listOf(
                credentials.copy(naiveUsername = "private:user"),
                credentials.copy(naiveUsername = "private\u001fuser"),
                credentials.copy(naivePassword = "secret\rpass"), // Fixture credential.
                credentials.copy(naivePassword = "secret\u007fpass"), // Fixture credential.
            )
        for (record in invalid) {
            val error =
                assertThrows(IllegalArgumentException::class.java) { validateNaiveRelayCredentials("p", record) }
            assertFalse(error.message.orEmpty().contains("private"))
            assertFalse(error.message.orEmpty().contains("secret"))
        }
        validateNaiveRelayCredentials(
            "p",
            credentials.copy(naiveUsername = " алиса ", naivePassword = " secret:пароль "), // Fixture credential.
        )
    }

    @Test
    fun `extra headers travel as the fifth stdin line`() {
        val config =
            sampleResolvedRelayConfig(kind = RelayKindNaiveProxy).copy(
                localSocksUsername = "local-user",
                localSocksPassword = "local-pass", // Fixture credential.
                naiveUsername = "alice",
                naivePassword = "secret",
                naiveExtraHeaders = "X-Token: s3cret\r\nX-Other: v",
            )

        // base64("X-Token: s3cret\r\nX-Other: v")
        assertEquals(
            "YWxpY2U=\nc2VjcmV0\nbG9jYWwtdXNlcg==\nbG9jYWwtcGFzcw==\nWC1Ub2tlbjogczNjcmV0DQpYLU90aGVyOiB2\n",
            naiveProxyCredentialsStdin(config).toString(Charsets.UTF_8),
        )
    }

    @Test
    fun `server pin is an argv flag only when set and never on stdin`() {
        val base = sampleResolvedRelayConfig(kind = RelayKindNaiveProxy)
        val pin = "ab".repeat(32)

        assertFalse("--server-pin-sha256" in naiveProxyCommandArguments(base))
        val pinned = naiveProxyCommandArguments(base.copy(naiveServerPinSha256 = "AB:".repeat(31) + "AB"))
        assertEquals(pin, pinned[pinned.indexOf("--server-pin-sha256") + 1])
        val pinnedConfig =
            base.copy(
                localSocksUsername = "local-user",
                localSocksPassword = "local-pass", // Fixture credential.
                naiveServerPinSha256 = pin,
            )
        val stdinLines =
            naiveProxyCredentialsStdin(pinnedConfig)
                .toString(Charsets.UTF_8)
                .lines()
                .filter(String::isNotEmpty)
                .map { Base64.getDecoder().decode(it).toString(Charsets.UTF_8) }
        assertFalse(stdinLines.any { pin in it })
    }

    @Test
    fun `manager rejects absent local listener credentials`() {
        val config =
            sampleResolvedRelayConfig(kind = RelayKindNaiveProxy).copy(
                naiveUsername = null,
                naivePassword = null,
            )

        assertThrows(IllegalArgumentException::class.java) { naiveProxyCredentialsStdin(config) }
    }

    @Test
    fun `clean exit is not restarted`() {
        val decision = naiveProxyRestartDecision(exitCode = 0)

        assertFalse(decision.shouldRestart)
        assertEquals("clean_exit", decision.reasonLabel)
    }

    @Test
    fun `crash exits stay retryable`() {
        listOf(1, 2, 134, -1).forEach { exitCode ->
            assertTrue("exit $exitCode must restart", naiveProxyRestartDecision(exitCode).shouldRestart)
        }
    }
}
