package com.poyka.ripdpi.ui.screens.settings.advanced.sections

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.DiagnosticsStorage
import com.poyka.ripdpi.diagnostics.DiagnosticsStorageGroup
import com.poyka.ripdpi.diagnostics.dpi.reach.diagnosticTlsKeylogDirectory
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.pcap.PcapController
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.theme.state.RipDpiDialogTone
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import javax.inject.Inject

@HiltViewModel
internal class DiagnosticsStorageViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val storage: DiagnosticsStorage,
        private val captures: PcapController,
        private val runtime: PcapCaptureRuntimeController,
    ) : ViewModel() {
        var sizes by mutableStateOf(emptyMap<DiagnosticsStorageGroup, Long>())
            private set
        var failed by mutableStateOf(false)
            private set
        var busy by mutableStateOf(false)
            private set

        fun hours(
            group: DiagnosticsStorageGroup,
            days: Int,
        ): Long = storage.retentionHours(group, days)

        fun refresh(delete: DiagnosticsStorageGroup? = null) {
            if (busy) return
            busy = true
            failed = false
            viewModelScope.launch {
                try {
                    sizes =
                        withContext(Dispatchers.IO) {
                            if (delete != null) {
                                runtime.whileCaptureIdle {
                                    storage.clear(delete) {
                                        files(delete).forEach { Files.delete(it.toPath()) }
                                    }
                                }
                            }
                            DiagnosticsStorageGroup.entries.associateWith { group ->
                                storage.payloadBytes(group) { files(group).sumOf(File::length) }
                            }
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    busy = false
                }
            }
        }

        private fun files(group: DiagnosticsStorageGroup): List<File> =
            when (group) {
                DiagnosticsStorageGroup.Captures -> {
                    storageFiles(captures.captureDirectory, capturesOnly = true)
                }

                DiagnosticsStorageGroup.Keylogs -> {
                    storageFiles(
                        diagnosticTlsKeylogDirectory(context.filesDir),
                        capturesOnly = false,
                    )
                }

                else -> {
                    error("Not a file category")
                }
            }
    }

internal fun storageFiles(
    directory: File,
    capturesOnly: Boolean,
): List<File> {
    check(!Files.isSymbolicLink(directory.toPath()))
    if (!directory.exists()) return emptyList()
    return checkNotNull(directory.listFiles()).filter {
        !Files.isSymbolicLink(it.toPath()) && it.isFile &&
            (!capturesOnly || it.name.endsWith(".pcap") || it.name.endsWith(".pcap.drops"))
    }
}

@Composable
internal fun DiagnosticsStorageRow(days: Int) {
    var open by remember { mutableStateOf(false) }
    SettingsRow(
        title = stringResource(R.string.diagnostics_storage_title),
        onClick = { open = true },
        showChevron = true,
        showDivider = true,
    )
    if (open) StorageDialog(days, { open = false })
}

@Composable
private fun StorageDialog(
    days: Int,
    dismiss: () -> Unit,
    model: DiagnosticsStorageViewModel = hiltViewModel(),
) {
    var selected by remember { mutableStateOf<DiagnosticsStorageGroup?>(null) }
    LaunchedEffect(model) { model.refresh() }
    val group = selected
    if (group != null) {
        RipDpiDialog(
            onDismissRequest = { selected = null },
            title = stringResource(group.title()),
            dismissAction =
                RipDpiDialogAction(
                    stringResource(R.string.confirm_clear_remembered_networks_dismiss),
                    { selected = null },
                ),
            confirmAction =
                RipDpiDialogAction(
                    label = stringResource(R.string.server_action_delete),
                    destructive = true,
                    onClick = {
                        selected = null
                        model.refresh(group)
                    },
                ),
            visuals =
                RipDpiDialogVisuals(
                    message = stringResource(R.string.diagnostics_storage_confirm),
                    tone = RipDpiDialogTone.Destructive,
                ),
        )
        return
    }
    RipDpiDialog(
        onDismissRequest = dismiss,
        title = stringResource(R.string.diagnostics_storage_title),
        dismissAction = RipDpiDialogAction(stringResource(R.string.app_picker_done), dismiss),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (model.failed) Text(stringResource(R.string.diagnostics_storage_failed))
            model.sizes.forEach { (item, size) ->
                SettingsRow(
                    title = stringResource(item.title()),
                    subtitle =
                        stringResource(
                            R.string.diagnostics_storage_size,
                            Formatter.formatShortFileSize(LocalContext.current, size),
                            model.hours(item, days),
                        ),
                    enabled = !model.busy,
                    onClick = { selected = item },
                )
            }
        }
    }
}

private fun DiagnosticsStorageGroup.title(): Int =
    when (this) {
        DiagnosticsStorageGroup.History -> R.string.diagnostics_history_section
        DiagnosticsStorageGroup.Networks -> R.string.diagnostics_remembered_networks_title
        DiagnosticsStorageGroup.Archives -> R.string.diagnostics_storage_archives
        DiagnosticsStorageGroup.Captures -> R.string.diagnostics_pcap_card_title
        DiagnosticsStorageGroup.Keylogs -> R.string.diagnostics_storage_keylogs
    }
