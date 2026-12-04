package moe.styx.logic.pipe

import moe.styx.common.util.Log
import moe.styx.common.util.launchThreaded
import moe.styx.logic.Files
import okhttp3.internal.closeQuietly
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File

class WinPipe(val path: String) : Pipe() {
    @Volatile
    var process: Process? = null

    @Volatile
    private var reader: BufferedReader? = null

    @Volatile
    private var writer: BufferedWriter? = null

    override fun connect() {
        if (process != null) {
            close()
        }
        val file = File(Files.getMpvDir(), "mpv-ipc-bridge.exe")
        if (!file.exists()) {
            throw Exception("MPV ipc bridge not found!")
        }
        val started = ProcessBuilder(listOf(file.absolutePath, path))
            .redirectOutput(ProcessBuilder.Redirect.PIPE)
            .redirectInput(ProcessBuilder.Redirect.PIPE)
            .redirectError(ProcessBuilder.Redirect.PIPE)
            .start()
        process = started
        reader = started.inputStream.bufferedReader()
        writer = started.outputStream.bufferedWriter()
        launchThreaded {
            runCatching {
                started.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val trimmed = line.trim()
                        if (trimmed.isNotBlank()) {
                            Log.w("MPV-Bridge") { trimmed }
                        }
                    }
                }
            }
        }
    }

    override val isConnected: Boolean
        get() {
            return process?.isAlive == true
        }

    override val isClosed: Boolean
        get() {
            return process?.isAlive != true
        }

    override fun writeLine(line: String) {
        val currentWriter = writer ?: throw IllegalStateException("WinPipe is not connected")
        currentWriter.write(line.trim() + "\n")
        currentWriter.flush()
    }

    override fun readLine(): String? = reader?.readLine()

    override fun close() {
        runCatching {
            reader?.closeQuietly()
            reader = null
            writer?.closeQuietly()
            writer = null
            process?.destroy()
            process = null
        }
    }
}
