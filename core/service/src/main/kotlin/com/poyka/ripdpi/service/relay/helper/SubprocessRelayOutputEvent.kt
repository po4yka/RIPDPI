package com.poyka.ripdpi.service.relay.helper

import java.net.InetSocketAddress

internal sealed interface SubprocessRelayOutputEvent {
    data class ManagedClientListener(
        val listener: InetSocketAddress,
    ) : SubprocessRelayOutputEvent

    data class Ready(
        val runtimeKind: String,
        val version: String?,
    ) : SubprocessRelayOutputEvent

    data class Error(
        val runtimeKind: String,
        val failureClass: String,
        val message: String,
    ) : SubprocessRelayOutputEvent

    /** An upstream open succeeded, first after start or after a reported failure. */
    data class UpstreamOk(
        val runtimeKind: String,
    ) : SubprocessRelayOutputEvent

    data class PlainError(
        val message: String,
    ) : SubprocessRelayOutputEvent
}
