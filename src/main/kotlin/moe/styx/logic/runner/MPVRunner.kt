package moe.styx.logic.runner

import com.russhwolf.settings.get
import io.github.xxfast.kstore.extensions.getOrEmpty
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import moe.styx.common.compose.files.Storage
import moe.styx.common.compose.files.getBlocking
import moe.styx.common.compose.http.Endpoints
import moe.styx.common.compose.http.login
import moe.styx.common.compose.settings
import moe.styx.common.compose.threads.RequestQueue
import moe.styx.common.compose.utils.MpvPreferences
import moe.styx.common.compose.utils.getExecutableFromPath
import moe.styx.common.compose.viewmodels.MainDataViewModel
import moe.styx.common.data.MediaEntry
import moe.styx.common.data.MediaWatched
import moe.styx.common.extension.currentUnixSeconds
import moe.styx.common.extension.eqI
import moe.styx.common.isWindows
import moe.styx.common.util.Log
import moe.styx.common.util.launchThreaded
import moe.styx.logic.Files
import java.io.*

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
                    val finalStatus = MpvStatus.current
                    val currentEntry =
                        runBlocking { Storage.stores.entryStore.getOrEmpty() }.find { finalStatus.file eqI it.GUID }
                    if (finalStatus.file.isNotBlank() && currentEntry != null && finalStatus.seconds > 5) {
                        launchThreaded {
                            val watched = MediaWatched(
                                currentEntry.GUID,
                                login?.userID ?: "",
                                currentUnixSeconds(),
                                finalStatus.seconds.toLong(),
                                finalStatus.percentage.toFloat(),
                                finalStatus.percentage.toFloat()
                            )
                            RequestQueue.updateWatched(watched).first.join()
                            onClose(MpvFinishStatus(0, "", currentEntry.GUID))
                        }
                    }
                }
                MpvStatus.current = MpvStatus.current.copy(file = "", paused = true)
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

    fun createScope(): CoroutineScope {
        return CoroutineScope(instanceJob)
    }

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
        val downloadedEntry = runBlocking { Storage.stores.downloadedStore.getOrEmpty() }.find { it.entryID eqI mediaEntry.GUID }
        val uri = downloadedEntry?.path ?: "${Endpoints.WATCH.url()}/${mediaEntry.GUID}?token=${login?.watchToken}"
        if ((login == null || login!!.watchToken.isBlank()) && downloadedEntry == null) {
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
        if (watched != null && watched.progress > 5)
            commands.add("--start=${watched.progress - 5}")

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
                printLogs(startedProcess.inputStream)
            }
            launchThreaded {
                printLogs(startedProcess.errorStream)
            }
            launch(Dispatchers.IO) {
                try {
                    onFinish(startedProcess.waitFor())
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

            launch(Dispatchers.IO) {
                while (instanceJob.isActive && firstPrint)
                    delay(200)
                delay(500)
                var connected = false
                while (!connected && instanceJob.isActive) {
                    runCatching {
                        mpvSock.connect()
                        mpvSock.addListeners()
                        connected = true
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
        }
        return true
    }

    fun play(mediaEntry: MediaEntry, mainDataViewModel: MainDataViewModel, append: Boolean = true): Boolean {
        this.viewModel = mainDataViewModel
        val current = MpvStatus.current.copy()
        val downloadedEntry = runBlocking { Storage.stores.downloadedStore.getOrEmpty() }.find { it.entryID eqI mediaEntry.GUID }
        val uri = downloadedEntry?.okioPath?.normalized()?.toString()?.replace("\\", "\\\\")
            ?: "${Endpoints.WATCH.url()}/${mediaEntry.GUID}?token=${login?.watchToken}"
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
                            while (currentPlayer === this@MpvInstance && (!MpvStatus.current.isAvailable() || !MpvStatus.current.file.equals(
                                    mediaEntry.GUID,
                                    true
                                ))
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

    private fun printLogs(stream: InputStream) {
        var output = ""
        val inputStream = BufferedReader(InputStreamReader(stream))
        inputStream.use {
            while (inputStream.readLine()?.also { output = it.trim() } != null) {
                if (output.isBlank())
                    continue
                firstPrint = false
                if (!output.startsWith("{") || !output.endsWith("}")) {
                    if (!output.startsWith("AV") && !output.startsWith("(Paused)") && !output.startsWith("(...)"))
                        Log.d { "[MPV] - ${output.split("?token")[0]}" }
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

        val current = entry.entryNumber.toDoubleOrNull() ?: 0.0
        val entries =
            mediaStorage.entries.filter {
                val num = it.entryNumber.toDoubleOrNull() ?: 0.0
                it.mediaID == mediaStorage.media.GUID && num > current
            }
        val next = entries.minByOrNull { it.entryNumber.toDoubleOrNull() ?: 9999.0 } ?: return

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


