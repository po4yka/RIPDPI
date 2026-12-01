package com.poyka.ripdpi.service.platform.io

import com.poyka.ripdpi.data.runtime.evidence.InMemoryStrategyPackStateStore
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackRuntimeState
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeDesktopStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileFirefoxEchStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileFirefoxStable
import okhttp3.CipherSuite
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedTlsClientFactoryTest {
    @Test
    fun `apply tls fingerprint profile maps desktop and ech variants onto browser cipher sets`() {
        val chromeDesktop =
            OkHttpClient
                .Builder()
                .applyTlsFingerprintProfile(TlsFingerprintProfileChromeDesktopStable)
                .build()
                .connectionSpecs
                .first()
        val firefoxEch =
            OkHttpClient
                .Builder()
                .applyTlsFingerprintProfile(TlsFingerprintProfileFirefoxEchStable)
                .build()
                .connectionSpecs
                .first()

        assertEquals(
            listOf(
                CipherSuite.TLS_AES_128_GCM_SHA256,
                CipherSuite.TLS_AES_256_GCM_SHA384,
                CipherSuite.TLS_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256,
            ),
            chromeDesktop.cipherSuites,
        )
        assertEquals(
            listOf(
                CipherSuite.TLS_AES_128_GCM_SHA256,
                CipherSuite.TLS_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
            ),
            firefoxEch.cipherSuites,
        )
    }

    @Test
    fun `selection for authority stays within expanded browser family set`() {
        val stateStore =
            InMemoryStrategyPackStateStore().apply {
                update(
                    StrategyPackRuntimeState(
                        tlsProfileSetId = "browser_family_v2",
                        tlsProfileAllowedIds =
                            listOf(
                                TlsFingerprintProfileChromeStable,
                                TlsFingerprintProfileChromeDesktopStable,
                                TlsFingerprintProfileFirefoxStable,
                                TlsFingerprintProfileFirefoxEchStable,
                            ),
                        tlsRotationEnabled = true,
                    ),
                )
            }
        val factory =
            DefaultOwnedTlsClientFactory(
                profileProvider = FakeOwnedTlsFingerprintProfileProvider(TlsFingerprintProfileChromeStable),
                strategyPackStateStore = stateStore,
                sessionSeed = 42L,
            )

        val selection = factory.selectionForAuthority("video.example")
        val repeated = factory.selectionForAuthority("video.example")

        assertEquals(selection, repeated)
        assertTrue(
            selection.profileId in
                listOf(
                    TlsFingerprintProfileChromeStable,
                    TlsFingerprintProfileChromeDesktopStable,
                    TlsFingerprintProfileFirefoxStable,
                    TlsFingerprintProfileFirefoxEchStable,
                ),
        )
        assertEquals("browser_family_v2", selection.profileSetId)
    }

    @Test
    fun `selection for ECH-capable authority carries Android ECH policy and bootstrap metadata`() {
        val stateStore =
            InMemoryStrategyPackStateStore().apply {
                update(
                    StrategyPackRuntimeState(
                        tlsProfileSetId = "ech_canary_v1",
                        tlsProfileAllowedIds = listOf(TlsFingerprintProfileFirefoxEchStable),
                        tlsRotationEnabled = true,
                        tlsProfileEchPolicy = "preferred",
                        tlsProfileProxyModeNotice = "browser_native_tls_suppressed",
                        tlsProfileAcceptanceCorpusRef = "phase11_tls_template_acceptance",
                    ),
                )
            }
        val factory =
            DefaultOwnedTlsClientFactory(
                profileProvider = FakeOwnedTlsFingerprintProfileProvider(TlsFingerprintProfileFirefoxEchStable),
                strategyPackStateStore = stateStore,
                sessionSeed = 42L,
            )

        val selection = factory.selectionForAuthority("cdn.example")

        assertEquals(TlsFingerprintProfileFirefoxEchStable, selection.profileId)
        assertEquals("preferred", selection.echPolicy)
        assertEquals("browser_native_tls_suppressed", selection.proxyModeNotice)
        assertEquals("phase11_tls_template_acceptance", selection.acceptanceCorpusRef)
        assertTrue(selection.tlsTemplateEchCapable)
        assertEquals("https_rr_or_cdn_fallback", selection.tlsTemplateEchBootstrapPolicy)
        assertEquals("adguard", selection.tlsTemplateEchBootstrapResolverId)
        assertEquals("preserve_ech_or_grease", selection.tlsTemplateEchOuterExtensionPolicy)
    }

    @Test
    fun `selection for non-ECH profile keeps fallback metadata disabled`() {
        val factory =
            DefaultOwnedTlsClientFactory(
                profileProvider = FakeOwnedTlsFingerprintProfileProvider(TlsFingerprintProfileChromeStable),
                strategyPackStateStore = InMemoryStrategyPackStateStore(),
                sessionSeed = 42L,
            )

        val selection = factory.selectionForAuthority(null)

        assertEquals(TlsFingerprintProfileChromeStable, selection.profileId)
        assertEquals("none", selection.echPolicy)
        assertFalse(selection.tlsTemplateEchCapable)
        assertEquals("none", selection.tlsTemplateEchBootstrapPolicy)
        assertEquals(null, selection.tlsTemplateEchBootstrapResolverId)
        assertEquals("not_applicable", selection.tlsTemplateEchOuterExtensionPolicy)
    }

    @Test
    fun `diagnostic tls state exposes Android template fallback mode`() {
        val factory =
            DefaultOwnedTlsClientFactory(
                profileProvider = FakeOwnedTlsFingerprintProfileProvider(TlsFingerprintProfileChromeStable),
                strategyPackStateStore = InMemoryStrategyPackStateStore(),
                sessionSeed = 42L,
            )

        val state = factory.tlsClientState()

        assertEquals(TlsFingerprintProfileChromeStable, state.profileId)
        assertFalse(state.nativeOwnedTlsAvailable)
        assertTrue(state.fallbackActive)
        assertEquals("android_okhttp_fingerprint_template", state.fallbackReason)
    }

    private class FakeOwnedTlsFingerprintProfileProvider(
        private val profileId: String,
    ) : OwnedTlsFingerprintProfileProvider {
        override fun currentProfile(): String = profileId
    }
}
