package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.strategy.QuicFakeProfileCompatDefault
import com.poyka.ripdpi.data.strategy.QuicFakeProfileDisabled
import com.poyka.ripdpi.data.strategy.QuicFakeProfileRealisticInitial
import com.poyka.ripdpi.data.strategy.QuicInitialModeDisabled
import com.poyka.ripdpi.data.strategy.QuicInitialModeRoute
import com.poyka.ripdpi.data.strategy.QuicInitialModeRouteAndCache
import com.poyka.ripdpi.data.strategy.normalizeFakeSni
import com.poyka.ripdpi.data.strategy.normalizeQuicFakeHost
import com.poyka.ripdpi.data.strategy.normalizeQuicFakeProfile
import com.poyka.ripdpi.data.strategy.normalizeQuicInitialMode
import com.poyka.ripdpi.data.strategy.quicInitialModeCachesHosts
import com.poyka.ripdpi.data.strategy.quicInitialModeUsesRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuicSettingsTest {
    // -- normalizeQuicInitialMode --

    @Test
    fun `normalizeQuicInitialMode returns known mode unchanged`() {
        assertEquals(QuicInitialModeDisabled, normalizeQuicInitialMode("disabled"))
        assertEquals(QuicInitialModeRoute, normalizeQuicInitialMode("route"))
        assertEquals(QuicInitialModeRouteAndCache, normalizeQuicInitialMode("route_and_cache"))
    }

    @Test
    fun `normalizeQuicInitialMode lowercases and trims`() {
        assertEquals(QuicInitialModeRoute, normalizeQuicInitialMode("  ROUTE  "))
    }

    @Test
    fun `normalizeQuicInitialMode falls back to route_and_cache for unknown`() {
        assertEquals(QuicInitialModeRouteAndCache, normalizeQuicInitialMode("invalid"))
        assertEquals(QuicInitialModeRouteAndCache, normalizeQuicInitialMode(""))
    }

    // -- quicInitialModeUsesRouting --

    @Test
    fun `quicInitialModeUsesRouting returns false for disabled`() {
        assertFalse(quicInitialModeUsesRouting(QuicInitialModeDisabled))
    }

    @Test
    fun `quicInitialModeUsesRouting returns true for route`() {
        assertTrue(quicInitialModeUsesRouting(QuicInitialModeRoute))
    }

    @Test
    fun `quicInitialModeUsesRouting returns true for route_and_cache`() {
        assertTrue(quicInitialModeUsesRouting(QuicInitialModeRouteAndCache))
    }

    // -- quicInitialModeCachesHosts --

    @Test
    fun `quicInitialModeCachesHosts returns true only for route_and_cache`() {
        assertTrue(quicInitialModeCachesHosts(QuicInitialModeRouteAndCache))
        assertFalse(quicInitialModeCachesHosts(QuicInitialModeRoute))
        assertFalse(quicInitialModeCachesHosts(QuicInitialModeDisabled))
    }

    // -- normalizeQuicFakeProfile --

    @Test
    fun `normalizeQuicFakeProfile returns known profile unchanged`() {
        assertEquals(QuicFakeProfileDisabled, normalizeQuicFakeProfile("disabled"))
        assertEquals(QuicFakeProfileCompatDefault, normalizeQuicFakeProfile("compat_default"))
        assertEquals(QuicFakeProfileRealisticInitial, normalizeQuicFakeProfile("realistic_initial"))
    }

    @Test
    fun `normalizeQuicFakeProfile lowercases and trims`() {
        assertEquals(QuicFakeProfileCompatDefault, normalizeQuicFakeProfile("  COMPAT_DEFAULT  "))
    }

    @Test
    fun `normalizeQuicFakeProfile falls back to disabled for unknown`() {
        assertEquals(QuicFakeProfileDisabled, normalizeQuicFakeProfile("nonexistent"))
        assertEquals(QuicFakeProfileDisabled, normalizeQuicFakeProfile(""))
    }

    @Test
    fun `normalizeFakeSni accepts DNS hosts and rejects IP literals and long names`() {
        assertEquals("www.example.org", normalizeFakeSni("WWW.Example.org."))
        assertEquals("", normalizeFakeSni("1.2.3.4"))
        assertEquals("", normalizeFakeSni("bad host/ü"))
        assertEquals("", normalizeFakeSni("a".repeat(300) + ".com"))
    }

    @Test
    fun `normalizeFakeSni rejects non-ASCII hosts and enforces the 63 byte label limit`() {
        listOf("bücher.de", "пример.рф", "١.example", "\u212A.example").forEach {
            assertEquals("", normalizeFakeSni(it))
        }
        assertEquals("a".repeat(63) + ".com", normalizeFakeSni("a".repeat(63) + ".com"))
        assertEquals("", normalizeFakeSni("a".repeat(64) + ".com"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects non-ASCII hosts`() {
        listOf("bücher.de", "пример.рф", "١.example", "\u212A.example").forEach {
            assertEquals("", normalizeQuicFakeHost(it))
        }
    }

    // -- normalizeQuicFakeHost --

    @Test
    fun `normalizeQuicFakeHost lowercases and trims trailing dot`() {
        assertEquals("www.example.com", normalizeQuicFakeHost("WWW.Example.COM."))
    }

    @Test
    fun `normalizeQuicFakeHost rejects empty string`() {
        assertEquals("", normalizeQuicFakeHost(""))
        assertEquals("", normalizeQuicFakeHost("   "))
    }

    @Test
    fun `normalizeQuicFakeHost rejects host with colon`() {
        assertEquals("", normalizeQuicFakeHost("host:8080"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects leading dot`() {
        assertEquals("", normalizeQuicFakeHost(".example.com"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects double dots`() {
        assertEquals("", normalizeQuicFakeHost("example..com"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects label starting with dash`() {
        assertEquals("", normalizeQuicFakeHost("-example.com"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects label ending with dash`() {
        assertEquals("", normalizeQuicFakeHost("example-.com"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects IPv4 literal`() {
        assertEquals("", normalizeQuicFakeHost("192.168.1.1"))
        assertEquals("", normalizeQuicFakeHost("0.0.0.0"))
    }

    @Test
    fun `normalizeQuicFakeHost accepts valid hostname`() {
        assertEquals("www.wikipedia.org", normalizeQuicFakeHost("www.wikipedia.org"))
        assertEquals("cdn-1.example.com", normalizeQuicFakeHost("cdn-1.example.com"))
    }

    @Test
    fun `normalizeQuicFakeHost rejects non-hostname characters`() {
        assertEquals("", normalizeQuicFakeHost("host_name.com"))
        assertEquals("", normalizeQuicFakeHost("host name.com"))
    }
}
