package com.poyka.ripdpi.proxyimport.link

import com.poyka.ripdpi.data.ProxyProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic tests for [ClipboardImportClassifier]: the one-shot classifier behind the
 * explicit "Import from clipboard" menu action. It is invoked only after the user taps
 * the menu entry — the clipboard is never watched or polled. Classification reuses the
 * shared [ImportPayloadClassifier]; unknown content surfaces a typed
 * error carrying only the scheme prefix, never the payload.
 */
class ClipboardImportClassifierTest {
    @Test
    fun `unknown clipboard prefixes do not enter error results`() {
        listOf("FixtureKey://node", "private key fixture://node").forEach { text ->
            assertEquals(ClipboardImportResult.UnknownContent(""), ClipboardImportClassifier.classify(text))
        }
    }

    @Test
    fun `vless clipboard content classifies as an importable profile`() {
        val result =
            ClipboardImportClassifier.classify(
                "vless://11111111-2222-3333-4444-555555555555@example.com:443#Clip",
            )

        assertTrue(result is ClipboardImportResult.Importable)
        val payload = (result as ClipboardImportResult.Importable).payload
        assertTrue((payload as ImportPayload.Profile).request.profile is ProxyProfile.Vless)
    }

    @Test
    fun `subscription link classifies as an importable subscription`() {
        val result = ClipboardImportClassifier.classify("https://sub.example.com/s/token")

        val payload = (result as ClipboardImportResult.Importable).payload
        assertEquals("https://sub.example.com/s/token", (payload as ImportPayload.Subscription).request.url)
    }

    @Test
    fun `wireguard conf classifies as an importable conf`() {
        val conf = "[Interface]\nPrivateKey = k==\n\n[Peer]\nPublicKey = p==\nEndpoint = vpn.example.com:51820"

        val payload = (ClipboardImportClassifier.classify(conf) as ClipboardImportResult.Importable).payload

        assertEquals(ImportPayload.WireGuardConf(conf), payload)
    }

    @Test
    fun `surrounding whitespace is trimmed before parsing`() {
        val result =
            ClipboardImportClassifier.classify(
                "  \n trojan://pass@trojan.example.com:443#Clip \n ",
            )

        assertTrue(result is ClipboardImportResult.Importable)
    }

    @Test
    fun `unknown scheme yields a typed error carrying only the scheme`() {
        val result =
            ClipboardImportClassifier.classify("http://malicious.example.com/secret/path?token=leak")

        assertTrue(result is ClipboardImportResult.UnknownContent)
        // The error carries the scheme it found, never the payload itself.
        assertEquals("http", (result as ClipboardImportResult.UnknownContent).scheme)
    }

    @Test
    fun `malformed conf with an unknown prefix returns no clipboard text`() {
        val text = "PrivateKey = fixture-key\n# A note links to https://example.com"

        assertEquals(ClipboardImportResult.UnknownContent(""), ClipboardImportClassifier.classify(text))
    }

    @Test
    fun `content with no scheme yields an empty-scheme error`() {
        val result = ClipboardImportClassifier.classify("just some random clipboard text")

        assertTrue(result is ClipboardImportResult.UnknownContent)
        assertEquals("", (result as ClipboardImportResult.UnknownContent).scheme)
    }

    @Test
    fun `blank clipboard content yields the empty result`() {
        assertEquals(ClipboardImportResult.Empty, ClipboardImportClassifier.classify("   "))
        assertEquals(ClipboardImportResult.Empty, ClipboardImportClassifier.classify(""))
    }

    @Test
    fun `null clipboard content yields the empty result`() {
        assertEquals(ClipboardImportResult.Empty, ClipboardImportClassifier.classify(null))
    }

    @Test
    fun `structurally broken known scheme is unknown content, never throws`() {
        val result = ClipboardImportClassifier.classify("vless://")

        assertTrue(result is ClipboardImportResult.UnknownContent)
        assertEquals("vless", (result as ClipboardImportResult.UnknownContent).scheme)
    }

    @Test
    fun `raw RIPDPI bundle JSON is a local subscription import`() {
        val bundle = "{\"outbounds\":[],\"ripdpi\":{\"schema_version\":2,\"amneziawg\":[]}}"
        val result = ClipboardImportClassifier.classify("\n$bundle\n")
        val request = ((result as ClipboardImportResult.Importable).payload as ImportPayload.Subscription).request
        assertEquals("", request.url)
        assertEquals(bundle, request.bundle)
        assertTrue(request.isBounded())
    }

    @Test
    fun `JSON without a ripdpi block and arbitrary text stay unknown`() {
        listOf("{\"outbounds\":[]}", "{\"ripdpi\":2}", "hello {\"ripdpi\":{}}", "{not json").forEach { text ->
            assertTrue(text, ClipboardImportClassifier.classify(text) is ClipboardImportResult.UnknownContent)
        }
    }
}
