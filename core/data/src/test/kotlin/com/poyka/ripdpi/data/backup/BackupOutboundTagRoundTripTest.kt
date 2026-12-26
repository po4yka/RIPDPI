package com.poyka.ripdpi.data.backup

import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleTypeConverters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Locks the backup [OutboundTag] contract to the durable, Room-shared
 * `"sentinel:kind"` encoding ([RuleTypeConverters]) rather than the fragile Kotlin
 * data-class `toString()` form. Every variant must survive an export→restore round
 * trip. Reject unknown values before an import can change a route.
 */
class BackupOutboundTagRoundTripTest {
    private val allVariants =
        listOf(
            OutboundTag.Proxy,
            OutboundTag.Bypass,
            OutboundTag.Block,
            OutboundTag.Profile(7),
            OutboundTag.Group(42),
        )

    @Test
    fun everyOutboundTagVariantRoundTripsThroughTheDurableEncoding() {
        allVariants.forEach { tag ->
            // The exporter records RuleTypeConverters.fromOutboundTag(tag); the decoder
            // parses it back. They must be exact inverses for every variant.
            val encoded = RuleTypeConverters.fromOutboundTag(tag)
            assertEquals(tag, BackupRestoreDecoder.parseOutboundTag(encoded))
        }
    }

    @Test
    fun legacyToStringFormNoLongerDictatesTheContract() {
        // The durable encoding is the packed "sentinel:kind" form, not "Profile(profileId=7)".
        assertEquals("7:0", RuleTypeConverters.fromOutboundTag(OutboundTag.Profile(7)))
        assertEquals("42:1", RuleTypeConverters.fromOutboundTag(OutboundTag.Group(42)))
    }

    @Test
    fun malformedOrUnsupportedOutboundTagsAreRejected() {
        listOf("", "garbage", "Profile(profileId=7)", "not:a:number", "-3", "-3:0", "-2:1", "0:1", "7:2", "7:0:1")
            .forEach { malformed ->
                assertThrows(IllegalArgumentException::class.java) { BackupRestoreDecoder.parseOutboundTag(malformed) }
            }
    }

    @Test
    fun legacyNumericTagsRetainTheirOriginalRoute() {
        assertEquals(OutboundTag.Bypass, BackupRestoreDecoder.parseOutboundTag("-1"))
        assertEquals(OutboundTag.Block, BackupRestoreDecoder.parseOutboundTag("-2"))
        assertEquals(OutboundTag.Proxy, BackupRestoreDecoder.parseOutboundTag("0"))
        assertEquals(OutboundTag.Profile(7), BackupRestoreDecoder.parseOutboundTag("7"))
    }
}
