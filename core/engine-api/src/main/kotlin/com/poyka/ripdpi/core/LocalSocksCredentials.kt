package com.poyka.ripdpi.core

import java.security.SecureRandom

data class LocalSocksCredentials(
    val username: String,
    val password: String,
) {
    init {
        require(username.toByteArray(Charsets.UTF_8).size in CredentialFieldBytes) { "invalid SOCKS username" }
        require(password.toByteArray(Charsets.UTF_8).size in CredentialFieldBytes) { "invalid SOCKS password" }
    }

    override fun toString(): String = "LocalSocksCredentials([REDACTED])"

    companion object {
        private val random = SecureRandom()

        fun generate(): LocalSocksCredentials = LocalSocksCredentials(randomToken(), randomToken())

        private fun randomToken(): String {
            val bytes = ByteArray(TokenBytes).also(random::nextBytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

fun localSocksCredentialsOrNull(
    username: String?,
    password: String?,
): LocalSocksCredentials? =
    if (username != null &&
        password != null
    ) {
        LocalSocksCredentials(username, password)
    } else {
        null
    }

private val CredentialFieldBytes = 1..255
private const val TokenBytes = 16
