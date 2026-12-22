package com.poyka.ripdpi.ui.feature.connection.relay

import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.relay.RelayXhttpModeStreamOne
import com.poyka.ripdpi.data.relay.RelayXhttpModeStreamUp
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionRelayXhttpPoolTest {
    @Test
    fun `editing a bounded profile retains its limit only for stream-up XHTTP`() {
        listOf(RelayKindVless, RelayKindVlessReality).forEach { kind ->
            val source =
                RelayProfileRecord(
                    id = "bounded",
                    kind = kind,
                    vlessTransport = RelayVlessTransportXhttp,
                    xhttpMode = RelayXhttpModeStreamUp,
                    xhttpMaxConnections = 2,
                )
            val draft =
                ConnectionDraft(
                    relayKind = kind,
                    relayProfileId = source.id,
                    sourceRelayProfile = source,
                    relayVlessTransport = RelayVlessTransportXhttp,
                    relayXhttpMode = RelayXhttpModeStreamUp,
                    relayXhttpMaxConnections = "2",
                )
            assertEquals(2, draft.toRelayProfileRecord(source.id).xhttpMaxConnections)
            assertNull(
                draft
                    .copy(
                        relayXhttpMode = RelayXhttpModeStreamOne,
                    ).toRelayProfileRecord(source.id)
                    .xhttpMaxConnections,
            )
            assertNull(
                draft
                    .copy(relayVlessTransport = RelayVlessTransportRealityTcp)
                    .toRelayProfileRecord(source.id)
                    .xhttpMaxConnections,
            )
            assertNull(
                draft
                    .applyRelayDraftEdit { copy(relayProfileId = "new-profile") }
                    .toRelayProfileRecord("new-profile")
                    .xhttpMaxConnections,
            )
            assertEquals(2, source.xhttpMaxConnections)
        }
    }
}
