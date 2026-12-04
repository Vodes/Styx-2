package moe.styx.logic.runner

import kotlinx.coroutines.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import moe.styx.common.isWindows
import moe.styx.common.json
import moe.styx.common.util.Log
import moe.styx.common.util.launchThreaded
import moe.styx.logic.pipe.UnixPipe
import moe.styx.logic.pipe.WinPipe
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MPVSocket {
    private val sysSocket = if (isWindows) WinPipe("\\\\.\\pipe\\styx-mpvsocket") else UnixPipe("/tmp/styx-mpvsocket")
    private val commandResponseQueue = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val nextRequestId = AtomicInteger(10_000)
    private val writeLock = Any()
    private val dirty = AtomicBoolean(false)

    val properties = mapOf(
        1 to "pause",
        2 to "path",
        3 to "playback-time",
        4 to "percent-pos",
        5 to "eof-reached",
        6 to "time-remaining",
        7 to "playlist-current-pos",
        8 to "playlist-count",
        9 to "paused-for-cache"
    )
    val rawDataMap = ConcurrentHashMap<String, String>()

    fun connect() = sysSocket.connect()

    fun consumeDirty(): Boolean = dirty.getAndSet(false)

    fun addListeners() = runBlocking {
        while (!sysSocket.isConnected && !sysSocket.isClosed)
            delay(50)
        if (sysSocket.isClosed)
            return@runBlocking
        properties.forEach { (idx, prop) ->
            command("observe_property_string", "5$idx".toInt(), listOf(idx, prop))
        }
        processListeners()
    }

    fun command(command: String, requestID: Int, params: List<Any> = emptyList(), waitForResponse: Boolean = false): Boolean {
        var success = true
        val effectiveRequestId = if (waitForResponse) nextRequestId.getAndIncrement() else requestID
        val paramsString = if (params.isEmpty()) "" else ", ${params.joinToString(", ") { if (it is String) "\"$it\"" else "$it" }}"
        val commandString = """{ "command": [ "$command" $paramsString ], "request_id": $effectiveRequestId }"""
        val deferred = if (waitForResponse) {
            CompletableDeferred<Boolean>().also { commandResponseQueue[effectiveRequestId] = it }
        } else {
            null
        }
        try {
            synchronized(writeLock) {
                sysSocket.writeLine(commandString)
            }
        } catch (e: Exception) {
            Log.e("MPV", e) { "Failed to send command: $commandString" }
            if (deferred != null) {
                commandResponseQueue.remove(effectiveRequestId, deferred)
                deferred.complete(false)
            }
            success = false
        }
        if (!waitForResponse || deferred == null)
            return success
        if (!success)
            return false

        val result = runBlocking {
            withTimeoutOrNull(5000L) {
                deferred.await()
            }
        }
        commandResponseQueue.remove(effectiveRequestId, deferred)
        if (result == null) {
            Log.w("MPV-IPC") { "Timed out waiting for response to command '$command' (request_id=$effectiveRequestId)" }
        }
        return result ?: false
    }

    private fun processListeners() = launchThreaded {
        try {
            var line: String?
            while (sysSocket.readLine().also { line = it } != null && sysSocket.isConnected) {
                val currentLine = line ?: continue
                if (currentLine.contains("property-change", ignoreCase = false)) {
                    val parsed = runCatching { json.decodeFromString<MPVEvent>(currentLine) }.getOrNull() ?: continue
                    var propName = parsed.name
                    if (propName == null) {
                        if (parsed.id != null) {
                            propName = properties.getOrDefault(parsed.id, null)
                            if (propName == null)
                                continue
                        } else
                            continue
                    }
                    if (parsed.data != null) {
                        rawDataMap[propName] = parsed.data
                    } else {
                        rawDataMap.remove(propName)
                    }
                    dirty.set(true)
                } else if (currentLine.contains("\"event\"", ignoreCase = false)) {
                    val parsed = runCatching { json.decodeFromString<MPVEvent>(currentLine) }.getOrNull()
                    if (parsed != null) {
                        logLifecycleEvent(parsed)
                    }
                }
                if (currentLine.contains("request_id") && currentLine.contains("error")) {
                    val parsed = runCatching { json.decodeFromString<MPVResponse>(currentLine) }.getOrNull() ?: continue
                    commandResponseQueue.remove(parsed.requestID)?.complete(parsed.isOK())
                }
            }
            Log.d("MPV-IPC") { "IPC listener loop ended (connected=${sysSocket.isConnected}, closed=${sysSocket.isClosed})" }
        } catch (e: Exception) {
            if (!sysSocket.isClosed) {
                Log.w("MPV-IPC", e) { "IPC listener read failed" }
            }
        } finally {
            failPendingCommands()
        }
    }

    private fun logLifecycleEvent(event: MPVEvent) {
        when (event.event) {
            "end-file" -> {
                val details = buildList {
                    if (!event.reason.isNullOrBlank()) add("reason=${event.reason}")
                    if (!event.fileError.isNullOrBlank()) add("error=${event.fileError}")
                }.joinToString(", ")
                val suffix = if (details.isNotEmpty()) " ($details)" else ""
                if (event.reason == "error" || !event.fileError.isNullOrBlank()) {
                    Log.w("MPV-IPC") { "Event: end-file$suffix" }
                } else {
                    Log.i("MPV-IPC") { "Event: end-file$suffix" }
                }
            }

            "start-file", "file-loaded", "playback-restart" -> {
                Log.d("MPV-IPC") { "Event: ${event.event}" }
            }
        }
    }

    private fun failPendingCommands() {
        val entries = commandResponseQueue.entries.toList()
        commandResponseQueue.clear()
        entries.forEach { (_, deferred) ->
            deferred.complete(false)
        }
    }

    fun close() = closeAllTheThings()

    fun closeAllTheThings() {
        failPendingCommands()
        sysSocket.closeAllTheThings()
    }
}

@Serializable
data class MPVEvent(
    val event: String,
    val id: Int? = null,
    val name: String? = null,
    val data: String? = null,
    val reason: String? = null,
    @SerialName("file_error") val fileError: String? = null
)

@Serializable
data class MPVResponse(@SerialName("request_id") val requestID: Int, val error: String) {
    fun isOK() = error == "success"
}
