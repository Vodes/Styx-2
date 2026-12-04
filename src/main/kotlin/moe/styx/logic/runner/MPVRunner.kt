package moe.styx.logic.runner

import com.russhwolf.settings.get
import io.github.xxfast.kstore.extensions.getOrEmpty
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import moe.styx.common.compose.extensions.findNext
import moe.styx.common.compose.files.Storage
import moe.styx.common.compose.files.getBlocking
import moe.styx.common.compose.http.Endpoints
import moe.styx.common.compose.http.login
import moe.styx.common.compose.settings
import moe.styx.common.compose.threads.StyxGateway
import moe.styx.common.compose.utils.MpvPreferences
import moe.styx.common.compose.utils.getExecutableFromPath
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.common.data.MediaEntry
import moe.styx.common.extension.eqI
import moe.styx.common.extension.formattedStrFile
import moe.styx.common.isWindows
import moe.styx.common.util.Log
import moe.styx.common.util.launchThreaded
import moe.styx.logic.Files
import java.io.*
import kotlin.time.Clock

@Volatile
var currentPlayer: MpvInstance? = null
private val playerLock = Any()

data class MpvFinishStatus(val statusCode: Int, val message: String, val lastEntry: String?) {
    val isOK: Boolean = statusCode == 0
}

fun launchMPV(entry: MediaEntry, mainDataViewModel: MainDataViewModel, append: Boolean, onClose: (MpvFinishStatus) -> Unit = {}) {
    val existingPlayer: MpvInstance?
    val newPlayer: MpvInstance?
    synchronized(playerLock) {
        if (currentPlayer == null) {
            val instance = MpvInstance()
            currentPlayer = instance
            existingPlayer = null
            newPlayer = instance
        } else {
            existingPlayer = currentPlayer
            newPlayer = null
        }
    }

    if (newPlayer != null) {
        launchThreaded {
            newPlayer.start(entry, mainDataViewModel, onClose) { processCode ->
                synchronized(playerLock) {
                    if (currentPlayer === newPlayer) {
                        currentPlayer = null
                    }
                }
                if (processCode > 0) {
                    onClose(MpvFinishStatus(processCode, "Playback ended with a bad status code: $processCode", null))
                } else {
                    saveWatchedProgress(MpvStatus.current, onClose)
                }
                MpvStatus.current = MpvStatus.current.copy(file = "", paused = true, pausedForCache = false)
                StyxGateway.updateActivity(null)
            }
        }
    } else if (existingPlayer != null) {
        launchThreaded {
            val result = existingPlayer.play(entry, mainDataViewModel, append)
            if (!result)
                onClose(MpvFinishStatus(-1, "Failed to add episode to the queue!", null))
        }
    }
}

class MpvInstance {
    private lateinit var process: Process
    private val tryFlatpak = settings["mpv-flatpak", false]
    private val instanceJob = Job()

    @Volatile
    private var firstPrint = true
    var mpvSock = MPVSocket()
    var onClose: (MpvFinishStatus) -> Unit = {}
    var viewModel: MainDataViewModel? = null

    fun createScope(): CoroutineScope = CoroutineScope(instanceJob)

    private fun clearCurrentPlayerIfSelf() {
        synchronized(playerLock) {
            if (currentPlayer === this) {
                currentPlayer = null
            }
        }
    }

    fun start(
        mediaEntry: MediaEntry,
        mainDataViewModel: MainDataViewModel,
        onClose: (MpvFinishStatus) -> Unit = {},
        onFinish: (Int) -> Unit
    ): Boolean {
        this.onClose = onClose
        this.viewModel = mainDataViewModel
        val systemMpv = settings["mpv-system", !isWindows]
        val useConfigRegardless = settings["mpv-system-styx-conf", !isWindows]
        val mpvExecutable = if (systemMpv || !isWindows) {
            if (!isWindows && tryFlatpak)
                getExecutableFromPath("flatpak")
            else
                getExecutableFromPath("mpv")
        } else
            File(Files.getMpvDir(), "mpv.exe")

        if (mpvExecutable == null || !mpvExecutable.exists()) {
            onClose(MpvFinishStatus(404, "MPV executable not found!", null))
            clearCurrentPlayerIfSelf()
            return false
        }
        val (uri, isDownloaded) = resolveEntryUri(mediaEntry)
        if ((login == null || login!!.watchToken.isBlank()) && !isDownloaded) {
            onClose(MpvFinishStatus(403, "You are not logged in or online and don't have this downloaded!", null))
            clearCurrentPlayerIfSelf()
            return false
        }
        val pipe = if (isWindows) """--input-ipc-server=\\.\pipe\styx-mpvsocket""" else "--input-ipc-server=/tmp/styx-mpvsocket"
        val commands = if (!isWindows && tryFlatpak) mutableListOf(
            mpvExecutable.absolutePath,
            "run",
            "io.mpv.Mpv",
            uri,
            pipe,
            "--keep-open=yes",
            "--force-window=yes"
        ) else mutableListOf(mpvExecutable.absolutePath, uri, pipe, "--keep-open=yes")
        val pref = MpvPreferences.getOrDefault()
        val mediaPrefs = runCatching {
            runBlocking {
                val storage = viewModel?.storageFlow?.first()
                storage?.let {
                    viewModel?.getMediaStorageForID(mediaEntry.mediaID, storage)?.preferences
                }
            }
        }.getOrNull()
        commands.add("--slang=${pref.getSlangArg(mediaPrefs)}")
        commands.add("--alang=${pref.getAlangArg(mediaPrefs)}")
        if (useConfigRegardless || !systemMpv) {
            commands.add("--config-dir=${Files.getMpvConfDir().absolutePath}")
            commands.add("--profile=${pref.getPlatformProfile()}")
        }

        val watched = runBlocking { Storage.stores.watchedStore.getOrEmpty() }.find { it.entryID eqI mediaEntry.GUID }
        val startOffset = if (watched != null && watched.progress > 5) watched.progress - 5 else 0L
        if (startOffset > 0)
            commands.add("--start=$startOffset")

        val mpvLogFile = if (settings["enable-mpv-verbose-logs", false]) {
            val time = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).formattedStrFile()
            File(Files.getLogsDir(), "MPV - $time.log").also { file ->
                commands.add("--log-file=${file.absolutePath}")
                commands.add("--msg-level=cplayer=v,ffmpeg=v,demux=v,stream=v,vo=v,vd=v,ao=v,reload=debug")
            }
        } else null

        val mpvMode = when {
            !isWindows && tryFlatpak -> "flatpak"
            systemMpv || !isWindows -> "system"
            else -> "bundled"
        }
        Log.i("MPV") {
            "Launching MPV (mode=$mpvMode, bundle=${settings["mpv-version", "None"]}, " +
                "exe=${mpvExecutable.absolutePath}, entry=${mediaEntry.GUID}, " +
                "source=${if (isDownloaded) "local" else "stream"}, vo=${pref.videoOutputDriver}, " +
                "gpuApi=${pref.gpuAPI}, hwdec=${pref.hwDecoding}, profile=${pref.getPlatformProfile()}, " +
                "start=${startOffset}s, verboseLog=${mpvLogFile?.name ?: "off"})"
        }

        createScope().launch(Dispatchers.IO) {
            val startedProcess = try {
                ProcessBuilder(commands).directory(mpvExecutable.parentFile)
                    .redirectOutput(ProcessBuilder.Redirect.PIPE)
                    .redirectError(ProcessBuilder.Redirect.PIPE).start()
            } catch (e: Exception) {
                Log.e("MPV", e) { "Failed to start MPV process!" }
                clearCurrentPlayerIfSelf()
                mpvSock.closeAllTheThings()
                instanceJob.cancel()
                onClose(MpvFinishStatus(-1, "Failed to start MPV: ${e.message ?: "Unknown error"}", null))
                return@launch
            }
            process = startedProcess

            launchThreaded {
                printLogs(startedProcess.inputStream, isError = false)
            }
            launchThreaded {
                printLogs(startedProcess.errorStream, isError = true)
            }
            val pollJob = launch(Dispatchers.IO) {
                while (instanceJob.isActive && firstPrint)
                    delay(200)
                delay(500)
                var connected = false
                while (!connected && instanceJob.isActive) {
                    runCatching {
                        mpvSock.connect()
                        mpvSock.addListeners()
                        connected = true
                        Log.i("MPV") { "Connected to MPV IPC socket." }
                    }.onFailure {
                        Log.e(exception = it) { "Could not connect to mpv socket!" }
                    }
                    if (connected) break
                    delay(5000L)
                }
                delay(1000L)
                while (currentPlayer === this@MpvInstance && instanceJob.isActive) {
                    delay(100L)
                    if (mpvSock.consumeDirty() && mpvSock.rawDataMap.isNotEmpty()) {
                        MpvStatus.updateCurrent(mpvSock.rawDataMap)
                    }
                }
            }
            launch(Dispatchers.IO) {
                try {
                    val exitCode = startedProcess.waitFor()
                    pollJob.cancelAndJoin()
                    val lastStatus = MpvStatus.current
                    if (exitCode != 0) {
                        Log.w("MPV") {
                            "MPV process exited with code $exitCode " +
                                "(file=${lastStatus.file}, pos=${lastStatus.seconds}s, pct=${lastStatus.percentage}%)"
                        }
                    } else {
                        Log.i("MPV") {
                            "MPV process exited normally " +
                                "(code=0, file=${lastStatus.file}, pos=${lastStatus.seconds}s, pct=${lastStatus.percentage}%)"
                        }
                    }
                    onFinish(exitCode)
                } finally {
                    mpvSock.closeAllTheThings()
                    instanceJob.cancel()
                }
            }
            launch(Dispatchers.IO) {
                while (instanceJob.isActive && (firstPrint || !MpvStatus.current.isAvailable()))
                    delay(200)

                delay(4000)
                val startSet = mpvSock.command("set", 11, listOf("start", "0"), waitForResponse = true)
                if (!startSet)
                    Log.w("MPV") { "Could not reset start value!" }
            }
        }
        return true
    }

    private fun resolveEntryUri(mediaEntry: MediaEntry, escapeForIpc: Boolean = false): Pair<String, Boolean> {
        val downloadedEntry = runBlocking { Storage.stores.downloadedStore.getOrEmpty() }.find { it.entryID eqI mediaEntry.GUID }
        val localPath = if (escapeForIpc) {
            downloadedEntry?.okioPath?.normalized()?.toString()?.replace("\\", "\\\\")
        } else {
            downloadedEntry?.path
        }
        val uri = localPath ?: "${Endpoints.WATCH.url()}/${mediaEntry.GUID}?token=${login?.watchToken}"
        return uri to (downloadedEntry != null)
    }

    fun play(mediaEntry: MediaEntry, mainDataViewModel: MainDataViewModel, append: Boolean = true): Boolean {
        this.viewModel = mainDataViewModel
        val current = MpvStatus.current.copy()
        val (uri, _) = resolveEntryUri(mediaEntry, escapeForIpc = true)
        val loaded = mpvSock.command(
            "loadfile",
            35,
            mutableListOf(uri).apply {
                if (append)
                    add(if (current.percentage == 100 && current.eof) "append-play" else "append")
            },
            true
        )
        if (loaded) {
            if (current.percentage == 100 && (current.paused || current.eof))
                mpvSock.command("set", 0, listOf("pause", "no"))

            if (!append) {
                val watched = Storage.stores.watchedStore.getBlocking().find { it.entryID eqI mediaEntry.GUID }
                if (watched != null)
                    launchThreaded {
                        delay(100)
                        val ready = withTimeoutOrNull(15_000L) {
                            while (currentPlayer === this@MpvInstance && (
                                    !MpvStatus.current.isAvailable() || !MpvStatus.current.file.equals(
                                        mediaEntry.GUID,
                                        true
                                    )
                                    )
                                )
                                delay(350)
                            currentPlayer === this@MpvInstance
                        } ?: false
                        if (ready) {
                            mpvSock.command("set", 0, listOf("pause", "yes"))
                            mpvSock.command("set_property", 0, listOf("playback-time", watched.progress - 5))
                        }
                    }
            }
        }

        return loaded
    }

    private fun printLogs(stream: InputStream, isError: Boolean = false) {
        var output = ""
        val inputStream = BufferedReader(InputStreamReader(stream))
        runCatching {
            inputStream.use {
                while (inputStream.readLine()?.also { output = it.trim() } != null) {
                    if (output.isBlank())
                        continue
                    firstPrint = false
                    if (!output.startsWith("{") || !output.endsWith("}")) {
                        if (!output.startsWith("AV") && !output.startsWith("(Paused)") && !output.startsWith("(...)")) {
                            val sanitized = output.split("?token")[0]
                            if (isError) {
                                Log.w("MPV-Err") { sanitized }
                            } else {
                                Log.d { "[MPV] - $sanitized" }
                            }
                        }
                    }
                }
            }
        }
    }

    fun attemptPlayNext() {
        if (viewModel == null)
            return

        val storage = runCatching {
            runBlocking { viewModel?.storageFlow?.first() }
        }.getOrNull() ?: return

        val (entry, mediaStorage) = viewModel!!.getMediaStorageForEntryID(MpvStatus.current.file, storage)
        val next = mediaStorage.entries.findNext(entry, mediaStorage.media) ?: return

        if (currentPlayer == null || !currentPlayer!!.mpvSock.command(
                "show-text",
                0,
                listOf("Playing next episode in 5 seconds...", 1500),
                waitForResponse = true
            )
        )
            return

        currentPlayer!!.createScope().launch {
            delay(5000L)
            if (MpvStatus.current.eof)
                launchMPV(next, viewModel!!, true)
        }
    }
}
