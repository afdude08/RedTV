package smarttube.player

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import java.io.File
import java.io.IOException

/**
 * Plays a SABR video in a separate ffplay window (used by the command-line tool; the app plays inside its own window).
 * ffmpeg/ffplay must be on PATH.
 */
class SabrPlayer(private val formatInfo: MediaItemFormatInfo, private val title: String) {
    @Volatile private var window: Process? = null
    @Volatile private var stopped = false

    /** Closes the player window (from any thread); [play] then returns. */
    fun stop() {
        stopped = true
        window?.destroy()
    }

    /**
     * Plays until the window is closed (or the stream ends). Returns false if it couldn't start.
     * With [recordTo], no window: the first [recordSeconds] are written to that .mkv instead (for testing).
     */
    fun play(maxHeight: Int = 1080, recordTo: File? = null, recordSeconds: Int = 30, startMs: Long = 0, status: (String) -> Unit = ::println): Boolean {
        val ffmpeg = findTool("ffmpeg") ?: return false.also { status("ffmpeg not found on PATH") }
        val ffplay = findTool("ffplay") ?: return false.also { status("ffplay not found on PATH") }

        val stream = try {
            SabrStream(formatInfo, startMs, maxHeight)
        } catch (e: IllegalStateException) {
            return false.also { status(e.message ?: "Can't play") }
        }
        stream.use {
            status("Playing ${stream.description}")
            val window = ProcessBuilder(
                if (recordTo != null) listOf(ffmpeg, "-hide_banner", "-loglevel", "error", "-i", "pipe:0",
                    "-c", "copy", "-t", recordSeconds.toString(), "-y", recordTo.absolutePath)
                else listOf(ffplay, "-hide_banner", "-loglevel", "error", "-autoexit",
                    "-window_title", "SmartTube - $title", "-x", "1280", "-y", "720", "-i", "pipe:0"),
            ).redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            this.window = window
            if (stopped) window.destroy()

            // the joined stream -> ffplay (or the recorder)
            val pump = Thread({
                try {
                    stream.output.use { inp -> window.outputStream.use { out -> inp.copyTo(out, 256 * 1024) } }
                } catch (_: IOException) { }
            }, "mux-pump").apply { isDaemon = true; start() }

            var lastReport = 0L
            var reportedError = false
            while (window.isAlive) {
                Thread.sleep(250)
                val now = System.currentTimeMillis()
                if (now - lastReport > 5_000) {
                    lastReport = now
                    status("  downloaded to ${stream.bufferedUntilMs / 1000}s of ${stream.durationMs / 1000}s")
                }
                val error = stream.error
                if (error != null && !reportedError) {
                    reportedError = true
                    status("  stream stopped: ${error.message} (plays what was downloaded, then ends)")
                }
            }
            pump.join(2_000)
            if (recordTo != null) {
                val ok = window.exitValue() == 0
                status(if (ok) "Recorded ${recordTo.absolutePath}" else "Recording failed")
                return ok
            }
        }
        status("Player closed")
        return true
    }

    companion object {
        fun findTool(name: String): String? = SabrStream.findTool(name)
    }
}
