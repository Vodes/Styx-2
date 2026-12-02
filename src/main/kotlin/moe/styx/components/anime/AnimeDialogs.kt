package moe.styx.components.anime

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.dokar.sonner.TextToastAction
import com.dokar.sonner.Toast
import com.dokar.sonner.ToastType
import moe.styx.common.compose.extensions.joinAndSyncProgress
import moe.styx.common.compose.utils.LocalGlobalNavigator
import moe.styx.common.compose.utils.LocalToaster
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.common.data.MediaEntry
import moe.styx.logic.runner.MpvFinishStatus
import moe.styx.logic.runner.currentPlayer
import moe.styx.logic.runner.launchMPV
import moe.styx.views.settings.SettingsView

@Composable
fun rememberDesktopPlaybackHandler(sm: MainDataViewModel): (MediaEntry) -> Unit {
    val nav = LocalGlobalNavigator.current
    val toaster = LocalToaster.current
    var failedToPlayMessage by remember { mutableStateOf("") }
    var appendEntry by remember { mutableStateOf<MediaEntry?>(null) }

    LaunchedEffect(failedToPlayMessage) {
        if (failedToPlayMessage.isNotBlank()) {
            toaster.show(
                Toast(
                    failedToPlayMessage,
                    type = ToastType.Error,
                    action = TextToastAction("Open Settings") {
                        nav.push(SettingsView())
                    }
                )
            )
            failedToPlayMessage = ""
        }
    }

    val onResult: (MpvFinishStatus) -> Unit = { result ->
        if (!result.isOK) {
            failedToPlayMessage = result.message
        } else {
            sm.updateData(true).also { job -> result.lastEntry?.let { job.joinAndSyncProgress(it, sm) } }
        }
    }

    appendEntry?.let { entry ->
        AppendDialog(
            entry,
            sm,
            Modifier.fillMaxWidth(0.6F),
            onDismiss = { appendEntry = null },
            onResult = onResult
        )
    }

    return { entry ->
        if (currentPlayer == null) {
            launchMPV(entry, sm, false, onResult)
        } else {
            appendEntry = entry
        }
    }
}

@Composable
fun AppendDialog(
    mediaEntry: MediaEntry,
    mainDataViewModel: MainDataViewModel,
    modifier: Modifier = Modifier,
    buttonModifier: Modifier = Modifier,
    onDismiss: () -> Unit = {},
    onResult: (MpvFinishStatus) -> Unit = {}
) {
    AlertDialog(
        { onDismiss() },
        modifier = modifier,
        title = { Text("Choose playback") },
        text = { Text("Do you want to start playing now or append to the current playlist?") },
        dismissButton = {
            Button({
                launchMPV(mediaEntry, mainDataViewModel, false, onResult)
                onDismiss()
            }, modifier = buttonModifier) { Text("Play now") }
        },
        confirmButton = {
            Button({
                launchMPV(mediaEntry, mainDataViewModel, true, onResult)
                onDismiss()
            }, modifier = buttonModifier) { Text("Append") }
        }
    )
}
