package com.poyka.ripdpi.ui.feature.imports

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.poyka.ripdpi.platform.LocalAppClock
import com.poyka.ripdpi.proxyimport.PendingProxyImportStore
import com.poyka.ripdpi.proxyimport.link.ImportPayload
import com.poyka.ripdpi.proxyimport.link.ImportPayloadClassifier
import com.poyka.ripdpi.proxyimport.read.readImportText
import com.poyka.ripdpi.ui.navigation.Route
import kotlinx.coroutines.launch

/**
 * Returns an action that opens the system file picker for a WireGuard / AmneziaWG `.conf`
 * (or a file that holds an AmneziaVPN `vpn://` key), stages the text outside saved state
 * (it carries the private key), and calls [onOpenEditor] with the editor route that claims
 * it. An unreadable, oversized, or binary file is staged as empty text, so the editor reports
 * "could not read the file" instead of opening silently blank.
 */
@Composable
internal fun rememberAwgConfFileImport(onOpenEditor: (Route) -> Unit): () -> Unit {
    val context = LocalContext.current
    val clock = LocalAppClock.current
    val scope = rememberCoroutineScope()
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    val text =
                        readImportText(
                            context.applicationContext.contentResolver,
                            uri,
                            clock::nanoTime,
                        ).orEmpty()
                    val conf = (ImportPayloadClassifier.classify(text) as? ImportPayload.WireGuardConf)?.conf ?: text
                    val token = PendingProxyImportStore.process.stageAmneziaWgConf(conf) ?: return@launch
                    onOpenEditor(Route.AmneziaWgProfile(importToken = token))
                }
            }
        }
    // `.conf` has no registered MIME type; providers report it as text/plain or octet-stream.
    return { launcher.launch(arrayOf("*/*")) }
}
