package smarttube.player

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A one-way, bounded in-memory pipe: a SABR track loader writes into [output], a player reads [input].
 * When the player falls behind, the loader blocks, so the downloading is paced by playback.
 */
class TrackPipe(capacityChunks: Int = 256) {
    private val queue = ArrayBlockingQueue<ByteArray>(capacityChunks)
    @Volatile private var closedByReader = false

    val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            put(b.copyOfRange(off, off + len))
        }
        override fun close() { if (!closedByReader) put(EOF) }
    }

    private fun put(chunk: ByteArray) {
        while (!closedByReader) {
            if (queue.offer(chunk, 200, TimeUnit.MILLISECONDS)) return
        }
        throw IOException("player closed the stream")
    }

    val input: InputStream = object : InputStream() {
        private var current: ByteArray? = null
        private var pos = 0
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (ended) return -1
            var chunk = current
            if (chunk == null || pos >= chunk.size) {
                chunk = queue.take()
                if (chunk === EOF) { ended = true; return -1 }
                current = chunk; pos = 0
            }
            val n = minOf(len, chunk.size - pos)
            System.arraycopy(chunk, pos, b, off, n)
            pos += n
            return n
        }

        override fun close() { closedByReader = true; queue.clear() }
    }

    companion object { private val EOF = ByteArray(0) }
}

/**
 * Serves track pipes to a local player at http://127.0.0.1:<port>/<name> (loopback only). Each path is
 * read once, from the start, as a live stream; a desktop player (ffmpeg, mpv) opens it like any URL.
 */
class LocalStreamServer(private val tracks: Map<String, TrackPipe>) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val port: Int get() = server.address.port

    init {
        server.executor = Executors.newCachedThreadPool { r -> Thread(r, "stream-server").apply { isDaemon = true } }
        tracks.forEach { (name, pipe) ->
            server.createContext("/$name") { ex ->
                ex.responseHeaders.add("Content-Type", "application/octet-stream")
                ex.sendResponseHeaders(200, 0) // chunked: a live stream of unknown length
                try {
                    ex.responseBody.use { out -> pipe.input.copyTo(out, 256 * 1024) }
                } catch (_: IOException) {
                    // the player went away
                } finally {
                    pipe.input.close()
                }
            }
        }
        server.start()
    }

    /** Also serves [input] (read once) at /[name]. */
    fun serve(name: String, input: InputStream, contentType: String = "application/octet-stream") {
        server.createContext("/$name") { ex ->
            ex.responseHeaders.add("Content-Type", contentType)
            ex.sendResponseHeaders(200, 0) // chunked: a live stream of unknown length
            try {
                ex.responseBody.use { out -> input.copyTo(out, 256 * 1024) }
            } catch (_: IOException) {
                // the player went away
            } finally {
                input.close()
            }
        }
    }

    fun url(name: String) = "http://127.0.0.1:$port/$name"

    override fun close() = server.stop(0)
}
