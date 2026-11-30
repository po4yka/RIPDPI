package com.poyka.ripdpi.ui.screens.diagnostics

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.check.nodecheck.NodeAddressCheckResult
import com.poyka.ripdpi.ui.screens.diagnostics.state.NodeAddressCheckViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val AttestationFileName = "node-address-check.json"

@Composable
fun NodeAddressCheckRoute(
    onBack: () -> Unit,
    viewModel: NodeAddressCheckViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val failure = stringResource(R.string.node_check_export_failed)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            val document = (state.result as? NodeAddressCheckResult.Attested)?.document
            if (uri != null && document != null) {
                scope.launch {
                    val saved =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                                    it.write(document.toByteArray(Charsets.UTF_8))
                                }
                            }.isSuccess
                        }
                    if (!saved) Toast.makeText(context, failure, Toast.LENGTH_LONG).show()
                }
            }
        }
    NodeAddressCheckScreen(
        state = state,
        onAddressChanged = viewModel::onAddressChanged,
        onPortChanged = viewModel::onPortChanged,
        onServerNameChanged = viewModel::onServerNameChanged,
        onRun = viewModel::run,
        onExport = { launcher.launch(AttestationFileName) },
        onBack = onBack,
    )
}
