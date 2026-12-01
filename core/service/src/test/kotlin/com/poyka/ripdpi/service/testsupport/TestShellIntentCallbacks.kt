package com.poyka.ripdpi.service.testsupport

import com.poyka.ripdpi.service.lifecycle.controller.AcceptedServiceStop
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellIntentCallbacks

internal fun testShellIntentCallbacks(
    reference: () -> com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
): ServiceShellIntentCallbacks =
    ServiceShellIntentCallbacks(acceptedStop = { command ->
        when (command) {
            is AcceptedServiceStop.Prepared -> command.reference
            is AcceptedServiceStop.Notification -> reference()
        }
    })
