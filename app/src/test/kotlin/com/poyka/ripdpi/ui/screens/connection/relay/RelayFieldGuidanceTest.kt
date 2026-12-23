package com.poyka.ripdpi.ui.screens.connection.relay

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.RelayFinalmaskTypeFragment
import com.poyka.ripdpi.data.RelayFinalmaskTypeHeaderCustom
import com.poyka.ripdpi.data.RelayFinalmaskTypeNoise
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayKindWebTunnel
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmask
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskFragmentBytes
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskRange
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.screens.connection.state.validateConfigDraft
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.toImmutableMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RelayFieldGuidanceTest {
    private val hasError = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

    @get:Rule val composeRule = createComposeRule()

    private val finalmaskDraft =
        ConnectionDraft(
            relayEnabled = true,
            relayKind = RelayKindVlessReality,
            relayVlessTransport = RelayVlessTransportXhttp,
            relayFinalmaskType = RelayFinalmaskTypeHeaderCustom,
            relayFinalmaskHeaderHex = "0a1b",
        )

    @Test
    fun `Finalmask range follows the native limits and reports its own field`() {
        listOf("", "0-0", "4-16", "0-16384").forEach { range ->
            val errors = validateConfigDraft(finalmaskDraft.copy(relayFinalmaskRandRange = range))
            assertNull(range, errors[ConnectionFieldRelayFinalmaskRange])
        }
        listOf("16", "16-4", "0-16385", "4-99999999999", "a-b").forEach { range ->
            val errors = validateConfigDraft(finalmaskDraft.copy(relayFinalmaskRandRange = range))
            assertEquals(range, "invalid_range", errors[ConnectionFieldRelayFinalmaskRange])
            assertNull(range, errors[ConnectionFieldRelayFinalmask])
        }
        val noise = validateConfigDraft(finalmaskDraft.copy(relayFinalmaskType = RelayFinalmaskTypeNoise))
        assertEquals("required", noise[ConnectionFieldRelayFinalmaskRange])
    }

    @Test
    fun `Fragment error reports the byte fields when the packet count is valid`() {
        val fragment =
            finalmaskDraft.copy(
                relayFinalmaskType = RelayFinalmaskTypeFragment,
                relayFinalmaskFragmentPackets = "3",
                relayFinalmaskFragmentMinBytes = "0",
                relayFinalmaskFragmentMaxBytes = "100",
            )
        assertEquals("out_of_range", validateConfigDraft(fragment)[ConnectionFieldRelayFinalmaskFragmentBytes])
        val packets = validateConfigDraft(fragment.copy(relayFinalmaskFragmentPackets = "17"))
        assertEquals("out_of_range", packets[ConnectionFieldRelayFinalmask])
    }

    @Test
    fun `an invalid Finalmask range shows how to write it on the range field`() {
        show(finalmaskDraft.copy(relayFinalmaskRandRange = "16-4"))
        composeRule.onNodeWithText(string(R.string.relay_finalmask_range_error)).assertExists()
        composeRule
            .onNode(hasContentDescription(string(R.string.relay_finalmask_random_range_label)) and hasError)
            .assertExists()
    }

    @Test
    fun `a Finalmask type the server cannot use shows why Save is blocked`() {
        var draft by mutableStateOf(
            finalmaskDraft.copy(
                relayKind = RelayKindCloudflareTunnel,
                relayFinalmaskType = RelayFinalmaskTypeNoise,
                relayFinalmaskRandRange = "4-16",
            ),
        )
        composeRule.setContent { Fields(draft) }
        composeRule.onNodeWithText(string(R.string.config_error_unsupported)).assertExists()

        draft = finalmaskDraft.copy(relayVlessTransport = RelayVlessTransportRealityTcp)

        composeRule.onNodeWithText(string(R.string.config_error_unsupported)).assertExists()
    }

    @Test
    fun `a missing address is reported on the address field`() {
        show(ConnectionDraft(relayEnabled = true, relayKind = RelayKindWebTunnel))
        composeRule
            .onNode(hasContentDescription(string(R.string.relay_webtunnel_url_label)) and hasError)
            .assertExists()
    }

    @Test
    fun `the info button explains the parameter and its format`() {
        show(ConnectionDraft(relayEnabled = true, relayKind = RelayKindVlessReality))
        val label = string(R.string.config_relay_reality_short_id)
        composeRule.onAllNodesWithText(string(R.string.param_help_reality_short_id)).assertCountEquals(0)

        composeRule
            .onNodeWithContentDescription(string(R.string.param_help_action, label))
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithText(string(R.string.param_help_reality_short_id)).assertExists()
        composeRule.onNodeWithText(string(R.string.param_format_reality_short_id)).assertExists()
    }

    private fun show(draft: ConnectionDraft) {
        composeRule.setContent { Fields(draft) }
    }

    @Composable
    private fun Fields(draft: ConnectionDraft) {
        val uiState =
            ConnectionUiState(draft = draft, validationErrors = validateConfigDraft(draft).toImmutableMap())
        RipDpiTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RelayKindFields(draft = draft, uiState = uiState)
                RelayKindAdvancedFields(draft = draft, uiState = uiState)
            }
        }
    }

    private fun string(
        id: Int,
        vararg args: Any,
    ): String = RuntimeEnvironment.getApplication().getString(id, *args)
}
