package com.poyka.ripdpi.ui.screens.connection.relay.kinds

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.service.runtime.activation.NaiveProxyCheckOutcome
import com.poyka.ripdpi.service.runtime.activation.NaiveProxyProfileCheck
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionEffect
import com.poyka.ripdpi.ui.feature.connection.relay.toRelayCredentialRecord
import com.poyka.ripdpi.ui.feature.connection.relay.toRelayProfileRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Runs one NaiveProxy server check for the editor draft and reports the result as a message. */
internal class ConnectionNaiveProfileCheckRunner(
    private val scope: CoroutineScope,
    private val check: NaiveProxyProfileCheck,
    private val effects: MutableSharedFlow<ConnectionEffect>,
    private val strings: StringResolver,
    private val clock: AppClock = SystemAppClock,
) {
    private val running = AtomicBoolean(false)

    fun start(draft: ConnectionDraft) {
        if (!running.compareAndSet(false, true)) return
        effects.tryEmit(ConnectionEffect.Message(strings.getString(R.string.config_relay_naive_check_running)))
        scope.launch {
            try {
                val outcome =
                    try {
                        check.check(
                            draft.toRelayProfileRecord(draft.relayProfileId),
                            draft
                                .toRelayCredentialRecord(draft.relayProfileId)
                                .copy(updatedAtEpochMillis = clock.wallMillis()),
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // A draft that cannot map to a profile must not crash the editor.
                        NaiveProxyCheckOutcome.Failed
                    }
                effects.tryEmit(ConnectionEffect.Message(strings.getString(outcome.messageResource())))
            } finally {
                running.set(false)
            }
        }
    }
}

private fun NaiveProxyCheckOutcome.messageResource(): Int =
    when (this) {
        NaiveProxyCheckOutcome.Ok -> R.string.config_relay_naive_check_ok
        NaiveProxyCheckOutcome.Auth -> R.string.config_relay_naive_check_auth
        NaiveProxyCheckOutcome.Tls -> R.string.config_relay_naive_check_tls
        NaiveProxyCheckOutcome.Dns -> R.string.config_relay_naive_check_dns
        NaiveProxyCheckOutcome.Connect -> R.string.config_relay_naive_check_connect
        NaiveProxyCheckOutcome.Timeout -> R.string.config_relay_naive_check_timeout
        NaiveProxyCheckOutcome.Failed -> R.string.config_relay_naive_check_failed
    }
