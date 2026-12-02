package com.poyka.ripdpi.ui.screens.onboarding

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationState
import javax.inject.Inject

class OnboardingValidationCoordinator
    @Inject
    constructor(
        private val validationRunner: OnboardingModeValidationRunner,
    ) {
        suspend fun validate(
            mode: Mode,
            onProgress: (OnboardingValidationState) -> Unit,
        ): OnboardingValidationState {
            val result = validationRunner.validate(mode = mode, onProgress = onProgress)
            return result.toValidationState(mode)
        }

        fun retainActiveValidation() {
            validationRunner.retainActiveValidation()
        }

        fun stopActiveValidation() {
            validationRunner.stopActiveValidation()
        }

        suspend fun disconnect() {
            validationRunner.disconnect()
        }

        private fun OnboardingValidationResult.toValidationState(mode: Mode): OnboardingValidationState =
            when (this) {
                is OnboardingValidationResult.Success -> {
                    OnboardingValidationState.Success(mode = mode, dnsSummary = dnsSummary, volumeTested = volumeTested)
                }

                is OnboardingValidationResult.Failed -> {
                    OnboardingValidationState.Failed(
                        reason = reason,
                        recoveryKind =
                            if (recoveryKind == OnboardingValidationRecoveryKind.RETRY && suggestedMode != null) {
                                OnboardingValidationRecoveryKind.SWITCH_MODE
                            } else {
                                recoveryKind
                            },
                        suggestedMode = suggestedMode,
                        failedStep = failedStep,
                        transferredBytes = transferredBytes,
                    )
                }
            }
    }
