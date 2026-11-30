package moe.styx.logic

import com.russhwolf.settings.get
import dev.cbyrne.kdiscordipc.KDiscordIPC
import dev.cbyrne.kdiscordipc.core.event.impl.DisconnectedEvent
import dev.cbyrne.kdiscordipc.core.event.impl.ErrorEvent
import dev.cbyrne.kdiscordipc.core.event.impl.ReadyEvent
import dev.cbyrne.kdiscordipc.data.activity.*
import io.github.xxfast.kstore.extensions.getOrEmpty
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.styx.Styx_2.BuildConfig
import moe.styx.common.compose.extensions.getURL
import moe.styx.common.compose.files.Stores
import moe.styx.common.compose.settings
import moe.styx.common.data.*
import moe.styx.common.extension.eqI
import moe.styx.common.extension.toBoolean
import moe.styx.common.util.Log
import moe.styx.common.util.launchGlobal
import moe.styx.logic.runner.MpvStatus
import moe.styx.logic.runner.currentPlayer

object DiscordRPC {
    private sealed interface RpcSnapshot {
        data object Cleared : RpcSnapshot
        data object Idle : RpcSnapshot
        data class Playing(
            val entryId: String,
            val playing: Boolean,
            val seconds: Long,
            val title: String,
            val imageUrl: String?
        ) : RpcSnapshot
    }

    @Volatile
    private var ipc: KDiscordIPC? = null

    @Volatile
    private var errored = false

    @Volatile
    private var cachedEntryId: String? = null

    @Volatile
    private var cachedResolved: Triple<MediaEntry, Media, Image?>? = null

    @Volatile
    private var lastSnapshot: RpcSnapshot? = null

    fun isStarted() = ipc?.connected == true

    fun start() {
        launchGlobal {
            val previousIpc = ipc
            val newIpc = KDiscordIPC(BuildConfig.DISCORD_CLIENT_ID)
            ipc = newIpc
            lastSnapshot = null
            if (previousIpc != null && previousIpc !== newIpc) {
                runCatching { previousIpc.disconnect() }
            }
            runCatching {
                newIpc.on<ErrorEvent> {
                    errored = true
                    Log.e("Discord IPC Initialization") { "Failed to initialize DiscordIPC: ${this.data.message}" }
                }.start()
                newIpc.on<DisconnectedEvent> {
                    lastSnapshot = null
                    Log.w { "Discord-RPC disconnected." }
                }.start()
                newIpc.on<ReadyEvent> {
                    errored = false
                    lastSnapshot = null
                    Log.i { "Discord-RPC initialized." }
                    delay(5000)
                    updateActivity()
                }.start()
                newIpc.connect()
            }.onFailure { Log.e("Discord IPC Initialization") { "Failed to initialize DiscordIPC: ${it.localizedMessage}" } }
        }
    }

    fun clearActivity() {
        val currentIpc = ipc ?: return
        ipc = null
        lastSnapshot = null
        cachedEntryId = null
        cachedResolved = null
        currentIpc.scope.launch {
            runCatching {
                if (currentIpc.connected) {
                    currentIpc.activityManager.clearActivity()
                }
            }
            runCatching { currentIpc.disconnect() }
        }
    }

    private suspend fun resolveMediaInfo(entryId: String): Triple<MediaEntry, Media, Image?>? {
        if (cachedEntryId != null && cachedEntryId eqI entryId) {
            return cachedResolved
        }
        val entry = Stores.entryStore.getOrEmpty().find { it.GUID eqI entryId } ?: return null
        val media = Stores.mediaStore.getOrEmpty().find { it.GUID eqI entry.mediaID } ?: return null
        val image = Stores.imageStore.getOrEmpty().find { it.GUID eqI media.thumbID }
        val resolved = Triple(entry, media, image)
        cachedEntryId = entryId
        cachedResolved = resolved
        return resolved
    }

    fun updateActivity() {
        val currentIpc = ipc
        if (currentIpc == null || !currentIpc.connected)
            return
        val status = MpvStatus.current
        val mediaActivity = if (currentPlayer != null && status.file.isNotEmpty() && status.percentage > -1)
            MediaActivity(status.file, status.seconds.toLong(), !status.paused)
        else null

        currentIpc.scope.launch {
            if (errored || ipc !== currentIpc || !currentIpc.connected)
                return@launch
            runCatching {
                val resolved = mediaActivity?.let { resolveMediaInfo(it.mediaEntry) }
                if (mediaActivity == null || resolved == null) {
                    val showIdle = settings["discord-rpc-idle", true]
                    val targetSnapshot = if (showIdle) RpcSnapshot.Idle else RpcSnapshot.Cleared
                    if (lastSnapshot == targetSnapshot)
                        return@launch
                    if (showIdle) {
                        currentIpc.activityManager.setActivity("Not watching anything") {
                            button("View on GitHub", "https://github.com/Vodes?tab=repositories&q=Styx&language=kotlin")
                            largeImage("styx", "v${BuildConfig.APP_VERSION}")
                        }
                    } else {
                        currentIpc.activityManager.clearActivity()
                    }
                    lastSnapshot = targetSnapshot
                    return@launch
                }

                val (entry, media, image) = resolved
                val title = media.name + if (media.isSeries.toBoolean()) " - ${entry.entryNumber}" else ""
                val imageUrl = image?.getURL()
                val targetSnapshot = RpcSnapshot.Playing(
                    entryId = entry.GUID,
                    playing = mediaActivity.playing,
                    seconds = if (mediaActivity.playing) status.seconds.toLong() else -1L,
                    title = title,
                    imageUrl = imageUrl
                )
                if (lastSnapshot == targetSnapshot)
                    return@launch

                currentIpc.activityManager.setActivity(
                    if (mediaActivity.playing) "Watching" else "Paused",
                    title
                ) {
                    button("View on GitHub", "https://github.com/Vodes?tab=repositories&q=Styx&language=kotlin")
                    if (mediaActivity.playing)
                        timestamps(1, 1 + status.seconds.toLong())
                    if (imageUrl == null) {
                        largeImage("styx", "v${BuildConfig.APP_VERSION}")
                    } else {
                        smallImage("styx", "v${BuildConfig.APP_VERSION}")
                        largeImage(imageUrl)
                    }
                }
                lastSnapshot = targetSnapshot
            }.onFailure { Log.e { "Failed to update discord activity. Exception: ${it.localizedMessage}" } }
        }
    }
}