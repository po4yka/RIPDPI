package com.poyka.ripdpi.ui.screens.connection.editors.mieru

import com.poyka.ripdpi.data.NativeMieruMultiplexingLevels
import com.poyka.ripdpi.data.NativeMieruProtocols
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.RelayMieruMtuDefault
import com.poyka.ripdpi.data.RelayMieruMtuMax
import com.poyka.ripdpi.data.RelayMieruMtuMin
import com.poyka.ripdpi.data.RelayMieruMultiplexingMiddle
import com.poyka.ripdpi.data.RelayMieruProtocolTcp
import com.poyka.ripdpi.data.isValidRelayMieruUsername
import com.poyka.ripdpi.data.relay.MieruTrafficPattern
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import java.util.UUID

/** Lower bound (inclusive) of a valid TCP/UDP port. */
private const val MinPort = 1

/** Upper bound (inclusive) of a valid TCP/UDP port. */
private const val MaxPort = 65535

/**
 * Every editable field of the Mieru profile editor.
 *
 * [validate] returns the parsed value when the raw text is legal for the field,
 * or `null` otherwise.
 */
enum class MieruEditorField {
    DISPLAY_NAME,
    SERVER,
    SERVER_PORT,
    USERNAME,
    PASSWORD,
    MTU,
    ;

    /** Validates [raw] for this field, returning the parsed value when legal or `null` when not. */
    fun validate(raw: String): Any? =
        when (this) {
            SERVER_PORT -> raw.toIntOrNull()?.takeIf { it in MinPort..MaxPort }

            MTU -> raw.toIntOrNull()?.takeIf { it in RelayMieruMtuMin..RelayMieruMtuMax }

            USERNAME -> raw.takeIf(::isValidRelayMieruUsername)

            PASSWORD -> raw.takeIf { it.isNotBlank() }

            SERVER -> raw.takeIf { it.isNotBlank() }

            // Display name is free-form text.
            else -> raw
        }
}

/**
 * Immutable snapshot of the Mieru profile editor.
 *
 * [rawTextByField] keeps the user-typed text per field so an in-progress invalid
 * edit is not silently discarded; [protocol] and [multiplexing] are picker-backed
 * whitelisted selections. Unlike Trojan-Go, Mieru is **not** a legacy protocol.
 */
data class MieruProfileEditorState(
    val rawTextByField: Map<MieruEditorField, String> = emptyMap(),
    val protocol: String = RelayMieruProtocolTcp,
    val multiplexing: String = RelayMieruMultiplexingMiddle,
    val handshakeMode: String? = null,
    val trafficPattern: MieruTrafficPattern? = null,
) {
    /** Raw user-typed text for [field] (empty when never edited). */
    fun rawText(field: MieruEditorField): String = rawTextByField[field].orEmpty()

    /** `true` when [field]'s raw text is non-empty but fails [MieruEditorField.validate]. */
    fun hasFieldError(field: MieruEditorField): Boolean {
        val raw = rawTextByField[field].orEmpty()
        return raw.isNotEmpty() && field.validate(raw) == null
    }

    fun differsFrom(loaded: MieruProfileEditorState): Boolean = comparable() != loaded.comparable()

    private fun comparable(): MieruProfileEditorState =
        copy(rawTextByField = rawTextByField.filterValues(String::isNotEmpty))

    /** Applies a user edit of [field] to [raw], tracking the keystrokes regardless of validity. */
    fun updateField(
        field: MieruEditorField,
        raw: String,
    ): MieruProfileEditorState = copy(rawTextByField = rawTextByField + (field to raw))

    /** Selects the protocol [value] from the whitelist; an unknown value is ignored. */
    fun selectProtocol(value: String): MieruProfileEditorState =
        if (value in NativeMieruProtocols) copy(protocol = value) else this

    /** Selects the multiplexing [value] from the whitelist; an unknown value is ignored. */
    fun selectMultiplexing(value: String): MieruProfileEditorState =
        if (value in NativeMieruMultiplexingLevels) copy(multiplexing = value) else this

    /**
     * `true` when every required field (server, port, username, password)
     * validates. The MTU defaults to [RelayMieruMtuDefault] when left blank, so it
     * is only blocking when the user typed an out-of-range value.
     */
    val isComplete: Boolean
        get() =
            MieruEditorField.SERVER.validate(rawText(MieruEditorField.SERVER)) != null &&
                MieruEditorField.SERVER_PORT.validate(rawText(MieruEditorField.SERVER_PORT)) != null &&
                MieruEditorField.USERNAME.validate(rawText(MieruEditorField.USERNAME)) != null &&
                MieruEditorField.PASSWORD.validate(rawText(MieruEditorField.PASSWORD)) != null &&
                !hasFieldError(MieruEditorField.MTU)

    /**
     * Builds a [ProxyProfile.Mieru] from the current editor state, or `null` when
     * the required fields do not validate or the protocol is [RelayMieruProtocolUdp]:
     * the native relay rejects the UDP carrier at connect time.
     */
    fun toProfile(): ProxyProfile.Mieru? {
        if (!isComplete || protocol !in NativeMieruProtocols) return null
        val server = rawText(MieruEditorField.SERVER).trim()
        val port = rawText(MieruEditorField.SERVER_PORT).toIntOrNull()
        val username = rawText(MieruEditorField.USERNAME)
        val password = rawText(MieruEditorField.PASSWORD)
        val mtu = rawText(MieruEditorField.MTU).toIntOrNull() ?: RelayMieruMtuDefault
        val displayName = rawText(MieruEditorField.DISPLAY_NAME).trim().ifEmpty { server }
        return port?.let {
            ProxyProfile.Mieru(
                id = UUID.randomUUID().toString(),
                displayName = displayName,
                groupId = "",
                server = server,
                serverPort = it,
                username = username,
                password = password,
                protocol = protocol,
                multiplexing = multiplexing,
                mtu = mtu,
            )
        }
    }

    companion object {
        /** A fresh editor: empty fields, TCP transport, and the Mieru-default `middle` multiplexing. */
        fun initial(): MieruProfileEditorState = MieruProfileEditorState()

        fun fromDraft(draft: ConnectionDraft): MieruProfileEditorState =
            MieruProfileEditorState(
                rawTextByField =
                    mapOf(
                        MieruEditorField.DISPLAY_NAME to draft.relayProfileId,
                        MieruEditorField.SERVER to draft.relayServer,
                        MieruEditorField.SERVER_PORT to draft.relayServerPort,
                        MieruEditorField.USERNAME to draft.relayMieruUsername,
                        MieruEditorField.PASSWORD to draft.relayMieruPassword,
                        MieruEditorField.MTU to draft.relayMieruMtu,
                    ),
                protocol = draft.relayMieruProtocol,
                multiplexing = draft.relayMieruMultiplexing,
                handshakeMode = draft.sourceRelayProfile?.mieruHandshakeMode,
                trafficPattern = draft.sourceRelayProfile?.mieruTrafficPattern,
            )
    }
}
