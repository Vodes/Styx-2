package moe.styx.logic.runner

import io.github.xxfast.kstore.extensions.getOrEmpty
import kotlinx.coroutines.runBlocking
import moe.styx.Main
import moe.styx.common.compose.files.Storage
import moe.styx.common.compose.http.login
import moe.styx.common.compose.threads.RequestQueue
import moe.styx.common.compose.threads.StyxGateway
import moe.styx.common.data.MediaActivity
import moe.styx.common.data.MediaWatched
import moe.styx.common.data.gateway.GatewayActivity
import moe.styx.common.extension.currentUnixSeconds
import moe.styx.common.extension.eqI
import moe.styx.common.util.launchThreaded
import kotlin.math.roundToInt

data class MpvStatus(
    val pos: Float,
    val percentage: Int,
    val file: String,
    val paused: Boolean,
    val playlistCurrent: Int,
    val playlistSize: Int,
    val eof: Boolean,
    val timeRemaining: Float
) {
    companion object {
        @Volatile
        var current = MpvStatus(-1F, 0, "", true, 0, 0, false, 0F)
        private var was100 = false
        var lastPrint = currentUnixSeconds()

        fun updateCurrent(dataMap: Map<String, String?>) {
            var path = dataMap["path"]
            path = if (path.isNullOrBlank()) "" else path.substringAfterLast("/").substringBefore("?").substringBefore(".")

            val percent = dataMap["percent-pos"]?.toDoubleOrNull()?.roundToInt() ?: -1
            val eof = dataMap["eof-reached"]?.equals("yes") ?: false
            val playlistCurrent = dataMap["playlist-current-pos"]?.toIntOrNull() ?: 0
            val playlistSize = dataMap["playlist-count"]?.toIntOrNull() ?: 1

            var shouldAutoplay = percent == 100 && eof && playlistCurrent + 1 == playlistSize

            if (!was100 && shouldAutoplay) {
                was100 = true
                shouldAutoplay = true
            } else {
                shouldAutoplay = false
            }

            was100 = current.percentage == 100 && eof

            val new = MpvStatus(
                dataMap["playback-time"]?.toFloat() ?: -1F,
                percent,
                path,
                dataMap["pause"]?.equals("yes") ?: true,
                playlistCurrent,
                playlistSize,
                eof,
                dataMap["time-remaining"]?.toFloat() ?: 0F
            )
            if (new.isAvailable()) {
                if (current.isAvailable() && !current.file.trim().equals(new.file.trim(), true)) {
                    saveWatchedProgress(current) { currentPlayer?.onClose(it) }
                }
                current = new
            }
            StyxGateway.updateActivity(current.toGatewayActivity())

            if (Main.wasLaunchedInDebug && lastPrint < (currentUnixSeconds() - 4))
                println(current).also { lastPrint = currentUnixSeconds() }
            if (shouldAutoplay && currentPlayer != null)
                currentPlayer!!.attemptPlayNext()
        }
    }

    val seconds: Int
        get() = pos.roundToInt()

    fun isAvailable(): Boolean = file.isNotBlank() && (pos != -1F || file.contains("unavailable", true))

    fun toMediaActivity(): MediaActivity? = if (currentPlayer != null && file.isNotEmpty() && percentage > -1)
        MediaActivity(file, seconds.toLong(), !paused)
    else null

    fun toGatewayActivity(): GatewayActivity? = if (currentPlayer != null && file.isNotEmpty() && percentage > -1)
        GatewayActivity(file, !paused)
    else null
}

internal fun saveWatchedProgress(status: MpvStatus, onSaved: (MpvFinishStatus) -> Unit) {
    if (status.file.isBlank() || status.seconds <= 5)
        return
    val entry = runBlocking { Storage.stores.entryStore.getOrEmpty() }.find { status.file eqI it.GUID } ?: return
    val watched = MediaWatched(
        entry.GUID,
        login?.userID ?: "",
        currentUnixSeconds(),
        status.seconds.toLong(),
        status.percentage.toFloat(),
        status.percentage.toFloat()
    )
    launchThreaded {
        RequestQueue.updateWatched(watched).first.join()
        onSaved(MpvFinishStatus(0, "", entry.GUID))
    }
}
