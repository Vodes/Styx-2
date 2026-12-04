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
import moe.styx.common.util.Log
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
    val timeRemaining: Float,
    val pausedForCache: Boolean = false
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
            val pausedForCache = dataMap["paused-for-cache"]?.equals("yes") ?: false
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
                dataMap["time-remaining"]?.toFloat() ?: 0F,
                pausedForCache
            )
            if (new.isAvailable()) {
                val previous = current
                if (previous.isAvailable() && !previous.file.trim().equals(new.file.trim(), true)) {
                    saveWatchedProgress(previous) { currentPlayer?.onClose(it) }
                }
                logStateTransitions(previous, new)
                current = new
            }
            StyxGateway.updateActivity(current.toGatewayActivity())

            if (Main.wasLaunchedInDebug && lastPrint < (currentUnixSeconds() - 4))
                println(current).also { lastPrint = currentUnixSeconds() }
            if (shouldAutoplay && currentPlayer != null)
                currentPlayer!!.attemptPlayNext()
        }

        private fun logStateTransitions(previous: MpvStatus, next: MpvStatus) {
            val sameFile = previous.isAvailable() && previous.file.trim().equals(next.file.trim(), true)
            if (sameFile) {
                if (previous.paused != next.paused) {
                    Log.i("MPV-State") {
                        "pause ${previous.paused} -> ${next.paused} " +
                            "(file=${next.file}, pos=${next.seconds}s, pct=${next.percentage}%, " +
                            "eof=${next.eof}, pausedForCache=${next.pausedForCache})"
                    }
                }
                if (previous.pausedForCache != next.pausedForCache) {
                    if (next.pausedForCache) {
                        Log.w("MPV-State") {
                            "paused-for-cache=true (file=${next.file}, pos=${next.seconds}s, pct=${next.percentage}%)"
                        }
                    } else {
                        Log.i("MPV-State") {
                            "paused-for-cache=false (file=${next.file}, pos=${next.seconds}s, pct=${next.percentage}%)"
                        }
                    }
                }
                if (!previous.eof && next.eof) {
                    if (next.percentage in 0..94) {
                        Log.w("MPV-State") {
                            "Premature eof-reached=true (file=${next.file}, pos=${next.seconds}s, " +
                                "pct=${next.percentage}%, remaining=${next.timeRemaining.roundToInt()}s, paused=${next.paused})"
                        }
                    } else {
                        Log.i("MPV-State") {
                            "eof-reached=true (file=${next.file}, pos=${next.seconds}s, pct=${next.percentage}%)"
                        }
                    }
                }
            } else {
                if (next.pausedForCache) {
                    Log.w("MPV-State") {
                        "paused-for-cache=true (file=${next.file}, pos=${next.seconds}s, pct=${next.percentage}%)"
                    }
                }
                if (next.eof && next.percentage in 0..94) {
                    Log.w("MPV-State") {
                        "Premature eof-reached=true (file=${next.file}, pos=${next.seconds}s, " +
                            "pct=${next.percentage}%, remaining=${next.timeRemaining.roundToInt()}s, paused=${next.paused})"
                    }
                }
            }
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
