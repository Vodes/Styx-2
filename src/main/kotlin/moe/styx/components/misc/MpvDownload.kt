package moe.styx.components.misc

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import moe.styx.logic.utils.MpvUtils

@Composable
fun MpvVersionAndDownload() {
    val currentVersion by MpvUtils.mpvVersionFlow.collectAsState()
    val downloading by MpvUtils.isMpvDownloadingFlow.collectAsState()
    Column(Modifier.padding(9.dp, 7.dp)) {
        Text("Local version: ${currentVersion.split("mpv-").getOrNull(1)?.removeSuffix(".zip") ?: currentVersion}")
        if (downloading) {
            Text("Is downloading", color = MaterialTheme.colorScheme.secondary)
        }
    }
}
