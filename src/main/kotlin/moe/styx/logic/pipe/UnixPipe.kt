package moe.styx.logic.pipe

import org.newsclub.net.unix.AFUNIXSocket
import org.newsclub.net.unix.AFUNIXSocketAddress
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File

class UnixPipe(val path: String) : Pipe() {
    private val socket: AFUNIXSocket = AFUNIXSocket.newInstance()

    @Volatile
    private var socketReader: BufferedReader? = null

    @Volatile
    private var socketWriter: BufferedWriter? = null

    init {
        AFUNIXSocket.ensureSupported()
    }

    override fun connect() {
        val file = File(path)
        socket.connect(AFUNIXSocketAddress.of(file))
        socketReader = socket.inputStream.bufferedReader(Charsets.UTF_8)
        socketWriter = socket.outputStream.bufferedWriter(Charsets.UTF_8)
    }

    override val isConnected: Boolean
        get() {
            return socket.isConnected
        }

    override val isClosed: Boolean
        get() {
            return !socket.isConnected
        }

    override fun writeLine(line: String) {
        val writer = socketWriter ?: socket.outputStream.bufferedWriter(Charsets.UTF_8).also { socketWriter = it }
        writer.appendLine(line.trim())
        writer.flush()
    }

    override fun readLine(): String? {
        val reader = socketReader ?: socket.inputStream.bufferedReader(Charsets.UTF_8).also { socketReader = it }
        return reader.readLine()
    }

    override fun close() {
        runCatching { socketWriter?.close() }
        socketWriter = null
        runCatching { socketReader?.close() }
        socketReader = null
        runCatching { socket.outputStream.close() }
        runCatching { socket.inputStream.close() }
        runCatching { socket.close() }
    }
}
