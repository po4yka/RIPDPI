package com.poyka.ripdpi.ui.screens.settings.permissions

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.security.AppLockAuthenticator
import com.poyka.ripdpi.security.AppLockStart
import com.poyka.ripdpi.security.BiometricAuthManager
import com.poyka.ripdpi.security.BiometricAuthResult
import com.poyka.ripdpi.security.PinVerifyResult
import com.poyka.ripdpi.security.appLockPromptAuthenticators
import com.poyka.ripdpi.security.appLockStart
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiIntroScaffoldMetrics
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.settings.main.SettingsViewModel
import com.poyka.ripdpi.ui.security.SecureWindowEffect
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MsPerSecond = 1_000L

enum class BiometricPromptStage {
    Biometric,
    Pin,
}

@Composable
fun BiometricPromptRoute(
    onAuthenticated: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SecureWindowEffect()
    val biometricAuthManager = remember { BiometricAuthManager() }
    val coroutineScope = rememberCoroutineScope()
    val pinErrorText = stringResource(R.string.biometric_prompt_pin_error)
    val biometricTitle = stringResource(R.string.biometric_dialog_title)
    val biometricSubtitle = stringResource(R.string.biometric_dialog_subtitle)
    val biometricCancel = stringResource(R.string.biometric_dialog_cancel)
    var stage by rememberSaveable { mutableStateOf(BiometricPromptStage.Biometric) }
    var pin by remember { mutableStateOf("") }
    var pinError by rememberSaveable { mutableStateOf<String?>(null) }
    var lockoutRemainingMs by rememberSaveable { mutableLongStateOf(0L) }
    var biometricError by rememberSaveable { mutableStateOf<String?>(null) }
    var authenticator by remember { mutableStateOf(biometricAuthManager.appLockAuthenticator(context)) }

    val launchBiometric: () -> Unit =
        launchBiometricCallback(
            coroutineScope = coroutineScope,
            biometricAuthManager = biometricAuthManager,
            context = context,
            biometricTitle = biometricTitle,
            biometricSubtitle = biometricSubtitle,
            biometricCancel = biometricCancel,
            onAuthenticatorChange = { authenticator = it },
            onAuthenticated = onAuthenticated,
            onError = { biometricError = it },
        )

    BiometricPromptEffects(
        uiState = uiState,
        stage = stage,
        lockoutRemainingMs = lockoutRemainingMs,
        appLockAuthenticator = { biometricAuthManager.appLockAuthenticator(context).also { authenticator = it } },
        isPinLockedOut = viewModel::isPinLockedOut,
        pinLockoutRemainingMs = viewModel::pinLockoutRemainingMs,
        onAuthenticated = onAuthenticated,
        launchBiometric = launchBiometric,
        onStageChange = { stage = it },
        onLockoutChange = { lockoutRemainingMs = it },
    )

    BiometricPromptScreen(
        uiState = uiState,
        stage = stage,
        pin = pin,
        pinError = pinError,
        lockoutRemainingMs = lockoutRemainingMs,
        biometricError = biometricError,
        authenticator = authenticator,
        modifier = modifier,
        onAuthenticate = {
            // Re-read the device state at tap time: a screen lock added since the screen opened must be used.
            val current = biometricAuthManager.appLockAuthenticator(context).also { authenticator = it }
            if (uiState.isHydrated && appLockStart(current, uiState.hasBackupPin) == AppLockStart.ExplainNoLock) {
                onAuthenticated()
            } else {
                launchBiometric()
            }
        },
        onUseBackupPin = {
            stage = BiometricPromptStage.Pin
            pinError = null
        },
        onBackToBiometric = {
            stage = BiometricPromptStage.Biometric
            pin = ""
            pinError = null
            biometricError = null
        },
        onPinChanged = { value ->
            pin = value.filter(Char::isDigit)
            pinError = null
        },
        onSubmitPin = {
            val result = viewModel.verifyBackupPin(pin)
            pinError = if (result is PinVerifyResult.Failed) pinErrorText else null
            if (result is PinVerifyResult.LockedOut) lockoutRemainingMs = result.remainingMs
            if (result is PinVerifyResult.Success) onAuthenticated()
        },
    )
}

private fun launchBiometricCallback(
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    biometricAuthManager: BiometricAuthManager,
    context: android.content.Context,
    biometricTitle: String,
    biometricSubtitle: String,
    biometricCancel: String,
    onAuthenticatorChange: (AppLockAuthenticator) -> Unit,
    onAuthenticated: () -> Unit,
    onError: (String?) -> Unit,
): () -> Unit =
    launch@{
        onError(null)
        // Re-read the device state: the user may have removed fingerprints or the screen lock meanwhile.
        val authenticator = biometricAuthManager.appLockAuthenticator(context)
        onAuthenticatorChange(authenticator)
        if (authenticator == AppLockAuthenticator.None) return@launch
        coroutineScope.launch {
            val result =
                biometricAuthManager.authenticate(
                    context as FragmentActivity,
                    biometricTitle,
                    biometricSubtitle,
                    biometricCancel,
                    appLockPromptAuthenticators(authenticator, Build.VERSION.SDK_INT),
                )
            if (result is BiometricAuthResult.Success) {
                onAuthenticated()
            } else if (result is BiometricAuthResult.Error) {
                onError(result.message)
            }
        }
    }

@Composable
private fun BiometricPromptEffects(
    uiState: SettingsUiState,
    stage: BiometricPromptStage,
    lockoutRemainingMs: Long,
    appLockAuthenticator: () -> AppLockAuthenticator,
    isPinLockedOut: () -> Boolean,
    pinLockoutRemainingMs: () -> Long,
    onAuthenticated: () -> Unit,
    launchBiometric: () -> Unit,
    onStageChange: (BiometricPromptStage) -> Unit,
    onLockoutChange: (Long) -> Unit,
) {
    LaunchedEffect(uiState.isHydrated, uiState.biometricEnabled) {
        if (uiState.isHydrated && !uiState.biometricEnabled) onAuthenticated()
    }

    LaunchedEffect(stage, uiState.isHydrated) {
        if (!uiState.isHydrated || stage != BiometricPromptStage.Biometric) return@LaunchedEffect
        when (appLockStart(appLockAuthenticator(), uiState.hasBackupPin)) {
            AppLockStart.LaunchPrompt -> launchBiometric()
            AppLockStart.UseBackupPin -> onStageChange(BiometricPromptStage.Pin)
            AppLockStart.ExplainNoLock -> Unit
        }
    }

    LaunchedEffect(stage) {
        if (stage == BiometricPromptStage.Pin && isPinLockedOut()) {
            onLockoutChange(pinLockoutRemainingMs())
        }
    }

    LaunchedEffect(lockoutRemainingMs) {
        if (lockoutRemainingMs <= 0L) return@LaunchedEffect
        delay(timeMillis = 1_000L)
        onLockoutChange(pinLockoutRemainingMs())
    }
}

@Composable
fun BiometricPromptScreen(
    uiState: SettingsUiState,
    stage: BiometricPromptStage,
    pin: String,
    pinError: String?,
    onAuthenticate: () -> Unit,
    onUseBackupPin: () -> Unit,
    onBackToBiometric: () -> Unit,
    onPinChanged: (String) -> Unit,
    onSubmitPin: () -> Unit,
    modifier: Modifier = Modifier,
    lockoutRemainingMs: Long = 0L,
    biometricError: String? = null,
    authenticator: AppLockAuthenticator = AppLockAuthenticator.StrongBiometric,
) {
    val isLockedOut = lockoutRemainingMs > 0L
    val hasBackupPin = uiState.hasBackupPin
    val isPinStage = stage == BiometricPromptStage.Pin && hasBackupPin
    val introLayout = rememberRipDpiIntroScaffoldMetrics()

    AuthPromptScaffold(
        title =
            stringResource(
                if (isPinStage) {
                    R.string.biometric_prompt_pin_title
                } else {
                    R.string.biometric_prompt_title
                },
            ),
        message =
            stringResource(
                if (isPinStage) {
                    R.string.biometric_prompt_pin_body
                } else {
                    R.string.biometric_prompt_body
                },
            ),
        illustration =
            if (isPinStage) {
                AuthPromptIllustration.Pin
            } else {
                AuthPromptIllustration.Biometric
            },
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.BiometricPrompt)),
        banner = {
            BiometricPromptBanner(
                isPinStage = isPinStage,
                isLockedOut = isLockedOut,
                hasBackupPin = hasBackupPin,
                lockoutRemainingMs = lockoutRemainingMs,
                biometricError = biometricError,
                authenticator = authenticator,
            )
        },
        content = {
            if (isPinStage) {
                BiometricPromptPinInput(
                    pin = pin,
                    onPinChanged = onPinChanged,
                    onSubmitPin = onSubmitPin,
                    pinError = pinError,
                    horizontalPadding = introLayout.bodyHorizontalPadding,
                )
            }
        },
        footer = {
            BiometricPromptFooter(
                isPinStage = isPinStage,
                isLockedOut = isLockedOut,
                hasBackupPin = hasBackupPin,
                hasAuthenticator = authenticator != AppLockAuthenticator.None,
                onSubmitPin = onSubmitPin,
                onAuthenticate = onAuthenticate,
                onBackToBiometric = onBackToBiometric,
                onUseBackupPin = onUseBackupPin,
            )
        },
    )
}

@Composable
private fun BiometricPromptBanner(
    isPinStage: Boolean,
    isLockedOut: Boolean,
    hasBackupPin: Boolean,
    lockoutRemainingMs: Long,
    biometricError: String?,
    authenticator: AppLockAuthenticator,
) {
    if (isPinStage && isLockedOut) {
        val remainingSeconds = ((lockoutRemainingMs + MsPerSecond - 1) / MsPerSecond).toInt()
        WarningBanner(
            title = stringResource(R.string.biometric_prompt_pin_lockout_title),
            message =
                pluralStringResource(
                    R.plurals.biometric_prompt_pin_lockout_body,
                    remainingSeconds,
                    remainingSeconds,
                ),
            tone = WarningBannerTone.Restricted,
        )
    } else if (!isPinStage && biometricError != null) {
        WarningBanner(
            title = stringResource(R.string.biometric_auth_error_title),
            message = biometricError,
            tone = WarningBannerTone.Restricted,
        )
    } else if (!isPinStage && authenticator == AppLockAuthenticator.None) {
        WarningBanner(
            title = stringResource(R.string.biometric_prompt_no_lock_title),
            message = stringResource(R.string.biometric_prompt_no_lock_body),
            tone = WarningBannerTone.Warning,
        )
    } else if (!isPinStage && authenticator == AppLockAuthenticator.DeviceCredential) {
        WarningBanner(
            title = stringResource(R.string.biometric_prompt_device_credential_title),
            message = stringResource(R.string.biometric_prompt_device_credential_body),
            tone = WarningBannerTone.Info,
        )
    } else if (!isPinStage && !hasBackupPin) {
        WarningBanner(
            title = stringResource(R.string.biometric_prompt_no_pin_title),
            message = stringResource(R.string.biometric_prompt_no_pin_body),
            tone = WarningBannerTone.Restricted,
        )
    }
}

@Composable
private fun BiometricPromptFooter(
    isPinStage: Boolean,
    isLockedOut: Boolean,
    hasBackupPin: Boolean,
    hasAuthenticator: Boolean,
    onSubmitPin: () -> Unit,
    onAuthenticate: () -> Unit,
    onBackToBiometric: () -> Unit,
    onUseBackupPin: () -> Unit,
) {
    val introLayout = rememberRipDpiIntroScaffoldMetrics()

    RipDpiButton(
        text =
            stringResource(
                if (isPinStage || hasAuthenticator) R.string.biometric_prompt_action else R.string.onboarding_continue,
            ),
        onClick = if (isPinStage) onSubmitPin else onAuthenticate,
        enabled = !isPinStage || !isLockedOut,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = introLayout.footerButtonHorizontalInset)
                .heightIn(min = introLayout.footerButtonMinHeight)
                .ripDpiTestTag(RipDpiTestTags.BiometricPromptPrimaryAction),
        trailingIcon = if (isPinStage) null else com.poyka.ripdpi.ui.theme.RipDpiIcons.ChevronRight,
    )

    if (isPinStage) {
        RipDpiButton(
            text = stringResource(R.string.biometric_prompt_use_biometric),
            onClick = onBackToBiometric,
            variant = RipDpiButtonVariant.Outline,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = introLayout.footerButtonHorizontalInset)
                    .heightIn(min = introLayout.footerButtonMinHeight)
                    .ripDpiTestTag(RipDpiTestTags.BiometricPromptSecondaryAction),
        )
    } else if (hasBackupPin) {
        RipDpiButton(
            text = stringResource(R.string.biometric_prompt_use_pin),
            onClick = onUseBackupPin,
            variant = RipDpiButtonVariant.Outline,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = introLayout.footerButtonHorizontalInset)
                    .heightIn(min = introLayout.footerButtonMinHeight)
                    .ripDpiTestTag(RipDpiTestTags.BiometricPromptSecondaryAction),
        )
    }
}

@Composable
private fun BiometricPromptPinInput(
    pin: String,
    onPinChanged: (String) -> Unit,
    onSubmitPin: () -> Unit,
    pinError: String?,
    horizontalPadding: androidx.compose.ui.unit.Dp,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm),
    ) {
        RipDpiTextField(
            value = pin,
            onValueChange = onPinChanged,
            decoration =
                RipDpiTextFieldDecoration(
                    label = stringResource(R.string.biometric_prompt_pin_label),
                    placeholder = stringResource(R.string.biometric_prompt_pin_placeholder),
                    helperText = stringResource(R.string.biometric_prompt_pin_helper),
                    errorText = pinError,
                    testTag = RipDpiTestTags.BiometricPromptPinField,
                ),
            behavior =
                RipDpiTextFieldBehavior(
                    keyboardOptions =
                        KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    onKeyboardAction = { onSubmitPin() },
                    textObfuscationMode = TextObfuscationMode.Hidden,
                ),
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun BiometricPromptScreenPreview() {
    RipDpiTheme(themePreference = "light") {
        BiometricPromptScreen(
            uiState =
                SettingsUiState(
                    biometricEnabled = true,
                    backupPinHash = "preview_pin_set",
                ),
            stage = BiometricPromptStage.Biometric,
            pin = "",
            pinError = null,
            onAuthenticate = {},
            onUseBackupPin = {},
            onBackToBiometric = {},
            onPinChanged = {},
            onSubmitPin = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun BiometricPromptPinDarkPreview() {
    RipDpiTheme(themePreference = "dark") {
        BiometricPromptScreen(
            uiState =
                SettingsUiState(
                    biometricEnabled = true,
                    backupPinHash = "preview_pin_set",
                ),
            stage = BiometricPromptStage.Pin,
            pin = "0000",
            pinError = "The backup PIN does not match.",
            onAuthenticate = {},
            onUseBackupPin = {},
            onBackToBiometric = {},
            onPinChanged = {},
            onSubmitPin = {},
        )
    }
}
