package com.poyka.ripdpi.data

import com.poyka.ripdpi.proto.GeositeCatalog
import com.poyka.ripdpi.proto.GeositeDomain
import com.poyka.ripdpi.proto.GeositeEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostPackCatalogTest {
    @Test
    fun `replace separates names from changes to subdomain coverage even at equal counts`() {
        val changes =
            previewHostPackChanges(
                "^Login.Test. media.test ^gone.test",
                listOf("login.test", "^media.test", "^new.test"),
                HostPackApplyModeReplace,
            )
        assertEquals(listOf("^new.test"), changes.added)
        assertEquals(listOf("^gone.test"), changes.removed)
        assertEquals(listOf("login.test"), changes.includeSubdomains)
        assertEquals(listOf("media.test"), changes.exactOnly)
        assertEquals(emptyList<String>(), changes.changed)
    }

    @Test
    fun `merge preserves exclusions and exact rules and reports only newly inserted names`() {
        val changes =
            previewHostPackChanges(
                "!private.test ^Keep.test ^!X.test. 192.0.2.0/24",
                listOf("private.test", "keep.test", "x.test", "^New.test.", "new.test"),
                HostPackApplyModeMerge,
            )
        assertEquals(
            HostPackRuleChanges(listOf("new.test"), emptyList(), emptyList(), emptyList(), emptyList()),
            changes,
        )
    }

    @Test
    fun `replacement reveals lifted exceptions and removed manual filters`() {
        val changes =
            previewHostPackChanges(
                "owner.test ^!api.owner.test. !private.test 192.0.2.0/24 geosite:media",
                listOf("owner.test", "^api.owner.test", "private.test"),
                HostPackApplyModeReplace,
            )
        assertEquals(listOf("!^api.owner.test → ^api.owner.test", "!private.test → private.test"), changes.changed)
        assertEquals(listOf("192.0.2.0/24", "geosite:media"), changes.removed)
        assertEquals(emptyList<String>(), changes.added)
    }

    @Test
    fun `comparison ignores order case trailing dots and ineffective duplicate rules`() {
        val changes =
            previewHostPackChanges(
                "^First.Test FIRST.TEST. second.test",
                listOf("SECOND.test.", "^first.test"),
                HostPackApplyModeReplace,
            )
        assertEquals(HostPackRuleChanges(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()), changes)
    }

    @Test
    fun `catalog json parses host packs and sources`() {
        val catalog =
            hostPackCatalogFromJson(
                """
                {
                  "version": 1,
                  "generatedAt": "2026-03-12T00:00:00Z",
                  "packs": [
                    {
                      "id": "youtube",
                      "title": "YouTube",
                      "description": "Video hosts",
                      "hostCount": 2,
                      "hosts": ["youtube.com", "ytimg.com"],
                      "sources": [
                        {
                          "name": "runetfreedom/russia-blocked-geosite",
                          "url": "https://example.test/youtube.txt",
                          "ref": "release",
                          "commit": "abc123"
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent(),
            )

        assertEquals(1, catalog.version)
        assertEquals("2026-03-12T00:00:00Z", catalog.generatedAt)
        assertEquals(1, catalog.packs.size)
        assertEquals("youtube", catalog.packs.single().id)
        assertEquals(
            "abc123",
            catalog.packs
                .single()
                .sources
                .single()
                .commit,
        )
    }

    @Test
    fun `normalizes host tokens using RIPDPI-compatible rules`() {
        assertEquals("example.com", normalizeHostSpecToken("Example.COM"))
        assertEquals("cdn/video-1", normalizeHostSpecToken("CDN/VIDEO-1"))
        assertNull(normalizeHostSpecToken("bad^host"))
    }

    @Test
    fun `geosite raw values cannot supply their own match operators or addresses with a prefix length`() {
        fun full(value: String) =
            GeositeDomain
                .newBuilder()
                .setType(GeositeDomain.Type.FULL)
                .setValue(value)
                .build()

        assertEquals("^_service.example", safeGeositeDomainToHost(full("_Service.Example.")))
        for (value in listOf("^injected.example", "!denied.example", "", ".", "192.0.2.0/24")) {
            assertNull(safeGeositeDomainToHost(full(value)))
        }
    }

    @Test
    fun `extract normalized host tokens skips invalid entries`() {
        val tokens = extractNormalizedHostTokens("Example.COM bad^host !^Api-1.test. !!bad ^!other.test")

        assertEquals(listOf("example.com", "api-1.test", "other.test"), tokens)
    }

    @Test
    fun `format host pack hosts normalizes and deduplicates`() {
        val formatted =
            formatHostPackHosts(
                listOf(
                    "^Example.COM",
                    "^ytimg.com",
                    "example.com",
                    "^YTIMG.COM",
                    "example.net",
                    "^example.net",
                    "bad^host",
                    "^^bad",
                ),
            )

        assertEquals("example.com\n^ytimg.com\nexample.net", formatted)
    }

    @Test
    fun `merge keeps existing raw text and appends only missing hosts`() {
        val merged =
            mergeHostPackHosts(
                existingText = "Example.COM\ncustom.example\n",
                presetHosts = listOf("example.com", "ytimg.com", "custom.example"),
            )

        assertEquals("Example.COM\ncustom.example\nytimg.com", merged)
    }

    @Test
    fun `merge preserves existing scopes and appends only new names`() {
        val existing = "^Example.com\n!private.test\n!^only.test\n192.0.2.0/24\n!2001:db8::/32\nkept.test"

        assertEquals(
            "$existing\n^new.test",
            mergeHostPackHosts(
                existing,
                listOf("example.com", "^PRIVATE.test", "only.test", "^KEPT.TEST", "^New.test"),
            ),
        )
    }

    @Test
    fun `replace updates only blacklist target`() {
        val result =
            applyCuratedHostPack(
                currentBlacklist = "old.example",
                currentWhitelist = "allowed.example",
                presetHosts = listOf("YouTube.com", "^ytimg.com"),
                targetMode = HostPackTargetBlacklist,
                applyMode = HostPackApplyModeReplace,
            )

        assertEquals(HostPackTargetBlacklist, result.hostsMode)
        assertEquals("youtube.com\n^ytimg.com", result.hostsBlacklist)
        assertEquals("allowed.example", result.hostsWhitelist)
    }

    @Test
    fun `merge updates only whitelist target`() {
        val result =
            applyCuratedHostPack(
                currentBlacklist = "blocked.example",
                currentWhitelist = "telegram.org",
                presetHosts = listOf("telegram.org", "t.me"),
                targetMode = HostPackTargetWhitelist,
                applyMode = HostPackApplyModeMerge,
            )

        assertEquals(HostPackTargetWhitelist, result.hostsMode)
        assertEquals("blocked.example", result.hostsBlacklist)
        assertEquals("telegram.org\nt.me", result.hostsWhitelist)
    }

    @Test
    fun `snapshot json preserves fetch metadata`() {
        val snapshot =
            hostPackCatalogSnapshotFromJson(
                """
                {
                  "catalog": {
                    "version": 1,
                    "generatedAt": "2026-03-12T00:00:00Z",
                    "packs": []
                  },
                  "source": "downloaded",
                  "lastFetchedAtEpochMillis": 1741765600000,
                  "verifiedChecksumSha256": "96b19c3ec2011e4e5ec87dd54b3c209f1e0efaa36fe8b5dd275129b032a01438"
                }
                """.trimIndent(),
            )

        assertEquals(HostPackCatalogSourceDownloaded, snapshot.source)
        assertEquals(1741765600000, snapshot.lastFetchedAtEpochMillis)
        assertEquals(
            "96b19c3ec2011e4e5ec87dd54b3c209f1e0efaa36fe8b5dd275129b032a01438",
            snapshot.verifiedChecksumSha256,
        )
    }

    @Test
    fun `curated geosite extraction keeps root and full domains only`() {
        val source =
            HostPackSource(
                name = HostPackCatalogRemoteSourceName,
                url = HostPackCatalogRemoteSourceUrl,
                ref = HostPackCatalogRemoteSourceRef,
            )

        fun entry(
            pack: String,
            vararg rules: Pair<GeositeDomain.Type, String>,
        ): GeositeEntry =
            GeositeEntry
                .newBuilder()
                .setCountryCode(pack)
                .addAllDomain(
                    rules.map { (type, value) ->
                        GeositeDomain
                            .newBuilder()
                            .setType(type)
                            .setValue(value)
                            .build()
                    },
                ).build()

        val root = GeositeDomain.Type.ROOT_DOMAIN
        val full = GeositeDomain.Type.FULL
        val catalog =
            curatedHostPackCatalogFromGeosite(
                geositeCatalog =
                    GeositeCatalog
                        .newBuilder()
                        .addEntry(
                            entry(
                                "youtube",
                                root to "YouTube.com",
                                full to "ytimg.com",
                                GeositeDomain.Type.PLAIN to "skip",
                            ),
                        ).addEntry(
                            entry(
                                "telegram",
                                full to "Telegram.org",
                                GeositeDomain.Type.REGEX to ".*",
                                root to "telegram.org",
                            ),
                        ).addEntry(
                            entry(
                                "discord",
                                full to "discord.gg",
                                root to "Discord.com",
                                full to "discord.COM",
                                full to "DISCORD.GG",
                            ),
                        ).build(),
                generatedAt = "2026-03-12T00:00:00Z",
                source = source,
            )

        assertEquals(listOf("youtube.com", "^ytimg.com"), catalog.packs[0].hosts)
        assertEquals(listOf("telegram.org"), catalog.packs[1].hosts)
        assertEquals(listOf("^discord.gg", "discord.com"), catalog.packs[2].hosts)
        assertEquals(
            HostPackCatalogRemoteSourceUrl,
            catalog.packs[0]
                .sources
                .single()
                .url,
        )
    }
}
