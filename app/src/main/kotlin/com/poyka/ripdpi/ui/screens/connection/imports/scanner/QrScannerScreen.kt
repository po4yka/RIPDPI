package com.poyka.ripdpi.ui.screens.connection.imports.scanner

import android.Manifest
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.permissions.BatteryOptimizationIntents
import com.poyka.ripdpi.platform.permissions.PermissionResult
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.platform.permissions.RuntimePermissionDecision
import com.poyka.ripdpi.proxyimport.link.ImportPayload
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.coroutines.launch

/**
 * QR scanner destination.
 *
 * A Compose screen wrapping a CameraX preview + ML Kit barcode analyzer ([QrCameraAnalyzer]).
 * On a successful decode the screen hands the recognised [ImportPayload] (a proxy URI, a
 * subscription link, a WireGuard / AmneziaWG `.conf`, or an AmneziaVPN key, including a
 * multi-code key series) to [onImport]. The camera-permission
 * flow degrades gracefully: a denied permission keeps the image-file-pick fallback
 * ([QrImageScanner]) available rather than bricking the screen. Invalid QR content shows
 * a redacted error (first 16 chars only); the full payload is never logged.
 * Without the camera permission the screen first explains why it needs the camera; the system
 * prompt opens only from its Continue action. Later grant-state changes only synchronize the
 * scanner state, so an explicit revocation is not immediately re-prompted.
 */
@Composable
fun QrScannerRoute(
    sessionId: String,
    onBack: () -> Unit,
    onImport: (ImportPayload) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: QrScannerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val permission = Manifest.permission.CAMERA
    val canRequestCameraPermissionAgain = {
        activity?.shouldShowRequestPermissionRationale(permission) == true ||
            RuntimePermissionDecision.status(context, permission) != PermissionStatus.RequiresSettings
    }

    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (activity != null) {
                val result = RuntimePermissionDecision.fromActivityResult(activity, permission, grants)
                if (result == PermissionResult.Cancelled) {
                    if (grants[permission] == false) viewModel.offerCameraSettingsFallback()
                } else {
                    viewModel.onCameraPermissionResult(
                        granted = result == PermissionResult.Granted,
                        canRequestAgain = result == PermissionResult.Denied,
                    )
                }
            }
        }
    val imagePickLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val payload = QrImageScanner.decode(context, uri)
                    if (payload == null) {
                        viewModel.onQrImageReadFailed()
                    } else {
                        viewModel.onQrDecoded(payload)
                    }
                }
            }
        }

    // The camera permission is the data-determining argument for the
    // state synchronization effect below: it is re-evaluated whenever the host resumes,
    // so a grant made from system settings while this destination stays
    // composed still reaches the scanner state machine.
    val cameraPermissionGranted = rememberCameraPermissionGranted(context)

    QrScannerPermissionEffects(
        sessionId = sessionId,
        cameraPermissionGranted = cameraPermissionGranted,
        canRequestCameraPermissionAgain = canRequestCameraPermissionAgain,
        viewModel = viewModel,
        settingsFallbackAvailable = {
            RuntimePermissionDecision.status(context, permission) == PermissionStatus.Unknown
        },
    )

    LaunchedEffect(uiState.scanResult) {
        val payload = uiState.scanResult ?: return@LaunchedEffect
        viewModel.consumeScanResult()
        onImport(payload)
    }

    QrScannerScreen(
        uiState = uiState,
        onBack = onBack,
        onQrDecoded = viewModel::onQrDecoded,
        onDismissError = viewModel::consumeDecodeError,
        onPickImage = { imagePickLauncher.launch(arrayOf("image/*")) },
        onRequestCameraPermission = {
            if (activity != null) {
                RuntimePermissionDecision.recordRequest(activity, permission)
                runCatching { cameraPermissionLauncher.launch(arrayOf(permission)) }
                    .onFailure { viewModel.onCameraUnavailable() }
            }
        },
        onOpenAppSettings = {
            runCatching {
                context.startActivity(
                    BatteryOptimizationIntents.createAppDetailsIntent(context.packageName),
                )
            }.onFailure {
                Toast.makeText(context, R.string.settings_system_screen_unavailable, Toast.LENGTH_LONG).show()
            }
        },
        onCameraUnavailable = viewModel::onCameraUnavailable,
        modifier = modifier,
    )
}

@Composable
internal fun QrScannerScreen(
    uiState: QrScannerUiState,
    onBack: () -> Unit,
    onQrDecoded: (String) -> Unit,
    onDismissError: () -> Unit,
    onPickImage: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onCameraUnavailable: () -> Unit = {},
) {
    RipDpiContentScreenScaffold(
        title = stringResource(R.string.scanner_title),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
        navigationContentDescription = stringResource(R.string.navigation_back),
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.QrScanner)),
    ) {
        ScannerCameraContent(
            uiState = uiState,
            onQrDecoded = onQrDecoded,
            onCameraUnavailable = onCameraUnavailable,
            onRequestCameraPermission = onRequestCameraPermission,
            onOpenAppSettings = onOpenAppSettings,
        )

        uiState.seriesProgress?.let { progress ->
            WarningBanner(
                title = stringResource(R.string.scanner_series_title),
                message = stringResource(R.string.scanner_series_progress, progress.received, progress.total),
                tone = WarningBannerTone.Info,
            )
        }

        if (uiState.decodeError != null) {
            WarningBanner(
                title = stringResource(R.string.scanner_invalid_qr_title),
                message = stringResource(R.string.scanner_invalid_qr_body),
                tone = WarningBannerTone.Warning,
                onDismiss = onDismissError,
            )
        }

        if (uiState.cameraSettingsFallback && uiState.cameraState != ScannerCameraState.SCANNING) {
            CameraSettingsButton(onOpenAppSettings, RipDpiButtonVariant.Secondary)
        }

        if (uiState.imageFallbackAvailable) {
            RipDpiButton(
                text = stringResource(R.string.scanner_pick_image_action),
                onClick = onPickImage,
                variant = RipDpiButtonVariant.Secondary,
                leadingIcon = RipDpiIcons.Image,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ScannerCameraContent(
    uiState: QrScannerUiState,
    onQrDecoded: (String) -> Unit,
    onCameraUnavailable: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    when (uiState.cameraState) {
        ScannerCameraState.REQUESTING_PERMISSION -> {
            RipDpiCard {
                RipDpiPanelHeader(
                    title = stringResource(R.string.scanner_permission_rationale_title),
                    supporting = stringResource(R.string.scanner_permission_rationale_body),
                )
            }
            RipDpiButton(
                text = stringResource(R.string.scanner_permission_continue),
                onClick = onRequestCameraPermission,
                leadingIcon = RipDpiIcons.PhotoCamera,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        ScannerCameraState.SCANNING -> {
            RipDpiCard {
                RipDpiPanelHeader(
                    title = stringResource(R.string.scanner_scanning_title),
                    supporting = stringResource(R.string.scanner_scanning_body),
                )
                CameraPreview(
                    onQrDecoded = onQrDecoded,
                    onCameraUnavailable = onCameraUnavailable,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                )
            }
        }

        ScannerCameraState.CAMERA_UNAVAILABLE -> {
            WarningBanner(
                title = stringResource(R.string.scanner_title),
                message = stringResource(R.string.scanner_camera_unavailable),
                tone = WarningBannerTone.Restricted,
                icon = RipDpiIcons.CameraOff,
            )
        }

        ScannerCameraState.PERMISSION_DENIED -> {
            CameraDeniedContent(
                canRequestAgain = uiState.canRequestCameraPermissionAgain,
                onRequestCameraPermission = onRequestCameraPermission,
                onOpenAppSettings = onOpenAppSettings,
            )
        }
    }
}

@Composable
private fun CameraDeniedContent(
    canRequestAgain: Boolean,
    onRequestCameraPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    WarningBanner(
        title = stringResource(R.string.scanner_permission_denied_title),
        message = stringResource(R.string.scanner_permission_denied_body),
        tone = WarningBannerTone.Restricted,
        icon = RipDpiIcons.CameraOff,
    )
    if (canRequestAgain) {
        RipDpiButton(
            text = stringResource(R.string.scanner_permission_continue),
            onClick = onRequestCameraPermission,
            variant = RipDpiButtonVariant.Primary,
            leadingIcon = RipDpiIcons.PhotoCamera,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        // After repeated denials the system no longer prompts; only app settings can grant the camera.
        CameraSettingsButton(onOpenAppSettings, RipDpiButtonVariant.Primary)
    }
}

@Composable
private fun CameraSettingsButton(
    onClick: () -> Unit,
    variant: RipDpiButtonVariant,
) {
    RipDpiButton(
        text = stringResource(R.string.settings_permission_action_open_settings),
        onClick = onClick,
        variant = variant,
        leadingIcon = RipDpiIcons.Settings,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CameraPreview(
    onQrDecoded: (String) -> Unit,
    onCameraUnavailable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val currentOnQrDecoded by rememberUpdatedState(onQrDecoded)
    val currentOnCameraUnavailable by rememberUpdatedState(onCameraUnavailable)
    val analyzerExecutor =
        remember {
            java.util.concurrent.Executors
                .newSingleThreadExecutor()
        }

    DisposableEffect(lifecycleOwner, previewView) {
        var disposed = false
        var cameraProvider: ProcessCameraProvider? = null
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val preview =
            Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val analyzer = QrCameraAnalyzer { currentOnQrDecoded(it) }
        val analysis =
            ImageAnalysis
                .Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analyzerExecutor, analyzer) }
        cameraProviderFuture.addListener(
            {
                if (disposed) return@addListener
                runCatching {
                    val provider = cameraProviderFuture.get()
                    cameraProvider = provider
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                }.onFailure { currentOnCameraUnavailable() }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            disposed = true
            analysis.clearAnalyzer()
            analyzer.close()
            runCatching { cameraProvider?.unbindAll() }
            analyzerExecutor.shutdown()
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}

/**
 * Observes the runtime camera-permission grant state as Compose state.
 *
 * The value is read once on composition entry and re-evaluated whenever the
 * host lifecycle resumes, so a permission granted (or revoked) from system
 * settings while this destination stays composed is picked up without an
 * activity recreation. This is the data-determining key for the scanner's
 * state synchronization [LaunchedEffect] in [QrScannerRoute].
 */
@Composable
internal fun rememberCameraPermissionGranted(context: Context): Boolean {
    var granted by remember(context) { mutableStateOf(isCameraPermissionGranted(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(context, lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    granted = isCameraPermissionGranted(context)
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return granted
}

private fun isCameraPermissionGranted(context: Context): Boolean =
    RuntimePermissionDecision.status(context, Manifest.permission.CAMERA) == PermissionStatus.Granted

@Composable
internal fun QrScannerPermissionEffects(
    sessionId: String,
    cameraPermissionGranted: Boolean,
    canRequestCameraPermissionAgain: () -> Boolean,
    viewModel: QrScannerViewModel,
    settingsFallbackAvailable: () -> Boolean = { false },
) {
    LaunchedEffect(cameraPermissionGranted) {
        viewModel.syncCameraPermission(cameraPermissionGranted, canRequestAgain = canRequestCameraPermissionAgain())
    }

    LaunchedEffect(sessionId, cameraPermissionGranted) {
        if (!cameraPermissionGranted && settingsFallbackAvailable()) viewModel.offerCameraSettingsFallback()
        viewModel.showCameraRationaleOnce(
            sessionId = sessionId,
            cameraPermissionGranted = cameraPermissionGranted,
            canRequestAgain = canRequestCameraPermissionAgain(),
        )
    }
}
