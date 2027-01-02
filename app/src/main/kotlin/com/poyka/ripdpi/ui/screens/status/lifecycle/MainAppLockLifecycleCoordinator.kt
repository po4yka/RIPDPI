package com.poyka.ripdpi.ui.screens.status.lifecycle

import com.poyka.ripdpi.security.AppLockLifecycleObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

class MainAppLockLifecycleCoordinator
    @Inject
    constructor(
        private val appLockLifecycleObserver: AppLockLifecycleObserver,
    ) {
        private var authenticated = false

        fun start(
            scope: CoroutineScope,
            isBiometricEnabled: () -> Boolean,
            onRelockNeeded: () -> Unit,
        ) {
            scope.launch {
                appLockLifecycleObserver.graceExpirations.collect {
                    if (authenticated && isBiometricEnabled()) {
                        authenticated = false
                        onRelockNeeded()
                    }
                }
            }
            appLockLifecycleObserver.startObserving()
        }

        fun onAuthenticated() {
            authenticated = true
        }
    }
