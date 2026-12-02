package com.poyka.ripdpi.ui.screens.settings.dns

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.LocalNetworkDnsRules
import com.poyka.ripdpi.data.dns.LocalNetworkDnsState
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.network.LocalNetworkPermissionApi
import com.poyka.ripdpi.platform.permissions.BatteryOptimizationIntents
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.platform.permissions.RuntimePermissionDecision
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
internal class LocalNetworkDnsViewModel
    @Inject
    constructor(
        private val rules: LocalNetworkDnsRules,
    ) : ViewModel() {
        val state = rules.state

        fun refresh() = rules.refresh()

        fun setEnabled(
            scopeKey: String,
            enabled: Boolean,
        ) {
            viewModelScope.launch { rules.setEnabled(scopeKey, enabled) }
        }
    }

internal enum class LocalDnsPermission(
    val nameOnAndroid: String,
    val rationale: Int,
) {
    Location(Manifest.permission.ACCESS_FINE_LOCATION, R.string.dns_local_location),
    LocalNetwork(LocalNetworkPermission, R.string.dns_local_network_access),
}

private fun missingPermission(context: Context): Pair<LocalDnsPermission, PermissionStatus>? =
    LocalDnsPermission.entries
        .filter { it != LocalDnsPermission.LocalNetwork || Build.VERSION.SDK_INT >= LocalNetworkPermissionApi }
        .firstNotNullOfOrNull { permission ->
            val status = RuntimePermissionDecision.status(context, permission.nameOnAndroid)
            if (status == PermissionStatus.Granted) null else permission to status
        }

@Composable
internal fun LocalNetworkDnsRoute(viewModel: LocalNetworkDnsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle(initialValue = LocalNetworkDnsState())
    val context = LocalContext.current
    val activity = LocalActivity.current
    var missing by remember(context) { mutableStateOf(missingPermission(context)) }
    LifecycleResumeEffect(viewModel) {
        missing = missingPermission(context)
        viewModel.refresh()
        onPauseOrDispose {}
    }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (activity != null) {
                LocalDnsPermission.entries.filter { it.nameOnAndroid in grants }.forEach {
                    RuntimePermissionDecision.fromActivityResult(activity, it.nameOnAndroid, grants)
                }
            }
            missing = missingPermission(context)
            viewModel.refresh()
        }
    val permission = missing?.first?.takeIf { state.wifiAvailable }
    val openSettings =
        missing?.second == PermissionStatus.RequiresSettings || missing?.second == PermissionStatus.Unknown
    LocalNetworkDnsCard(
        state = state,
        permission = permission,
        openSettings = openSettings,
        onPermission = { required ->
            if (openSettings) {
                runCatching {
                    context.startActivity(
                        BatteryOptimizationIntents.createAppDetailsIntent(context.packageName),
                    )
                }.onFailure {
                    Toast
                        .makeText(
                            context,
                            R.string.settings_system_screen_unavailable,
                            Toast.LENGTH_LONG,
                        ).show()
                }
            } else if (activity != null) {
                RuntimePermissionDecision.recordRequest(activity, required.nameOnAndroid)
                val request =
                    if (required == LocalDnsPermission.Location) {
                        arrayOf(required.nameOnAndroid, Manifest.permission.ACCESS_COARSE_LOCATION)
                    } else {
                        arrayOf(required.nameOnAndroid)
                    }
                launcher.launch(request)
            }
        },
        onEnabled = viewModel::setEnabled,
    )
}

@Composable
internal fun LocalNetworkDnsCard(
    state: LocalNetworkDnsState,
    permission: LocalDnsPermission?,
    openSettings: Boolean,
    onPermission: (LocalDnsPermission) -> Unit,
    onEnabled: (String, Boolean) -> Unit,
) {
    val title = stringResource(R.string.dns_local_title)
    RipDpiCard {
        val scopeKey = state.scopeKey
        if (permission != null) {
            SettingsRow(
                title = title,
                subtitle = stringResource(permission.rationale),
                value =
                    if (openSettings) {
                        stringResource(R.string.settings_permission_action_open_settings)
                    } else {
                        stringResource(R.string.settings_permission_action_allow)
                    },
                onClick = { onPermission(permission) },
            )
        } else {
            SettingsRow(
                title = title,
                subtitle =
                    when {
                        scopeKey == null -> stringResource(R.string.dns_local_unavailable)
                        state.resolver != null -> stringResource(R.string.dns_local_resolver, state.resolver.orEmpty())
                        else -> stringResource(R.string.dns_local_system)
                    },
                checked = scopeKey != null && state.enabled,
                enabled = scopeKey != null,
                onCheckedChange = { enabled -> scopeKey?.let { onEnabled(it, enabled) } },
            )
        }
    }
}
