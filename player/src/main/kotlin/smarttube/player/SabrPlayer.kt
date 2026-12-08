package smarttube.player

import com.google.android.exoplayer2.C
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import java.io.File
import java.io.IOException

/**
 * Plays a SABR video in a window, step 2 prototype:
 *
 *   SABR loaders (SmartTube's code) -> TrackPipe -> LocalStreamServer (127.0.0.1)
 *     -> ffmpeg (joins video + audio, no re-encoding) -> ffplay window
 *
 * ffmpeg/ffplay must be on PATH. The desktop app will swap ffplay for an embedded mpv player and keep the rest.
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
    fun play(maxHeight: Int = 1080, recordTo: File? = null, recordSeconds: Int = 30, status: (String) -> Unit = ::println): Boolean {
        val ffmpeg = findTool("ffmpeg") ?: return false.also { status("ffmpeg not found on PATH") }
        val ffplay = findTool("ffplay") ?: return false.also { status("ffplay not found on PATH") }

        val session = SabrSession(formatInfo)
        val video = session.pickVideo(maxHeight, "avc1") ?: return false.also { status("No video format") }
        val audio = session.pickAudio() ?: return false.also { status("No audio format") }
        status("Playing ${video.height}p${video.frameRate.toInt()} ${video.codecs} + ${audio.codecs} ${audio.bitrate / 1000} kbps")

        val videoPipe = TrackPipe()
        val audioPipe = TrackPipe()
        val loaders = listOf(
            session.loader(C.TRACK_TYPE_VIDEO, video, videoPipe.output),
            session.loader(C.TRACK_TYPE_AUDIO, audio, audioPipe.output),
        )
        val threads = loaders.map { Thread(it, "sabr-${it.format.id}").apply { isDaemon = true; start() } }

        LocalStreamServer(mapOf("video" to videoPipe, "audio" to audioPipe)).use { server ->
            val mux = ProcessBuilder(
                listOf(ffmpeg, "-hide_banner", "-loglevel", "error",
                    "-i", server.url("video"), "-i", server.url("audio"),
                    "-map", "0:v:0", "-map", "1:a:0", "-c", "copy") +
                    (if (recordTo != null) listOf("-t", recordSeconds.toString(), "-y", recordTo.absolutePath)
                     else listOf("-f", "matroska", "pipe:1")),
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()

            if (recordTo != null) {
                val ok = mux.waitFor(180, java.util.concurrent.TimeUnit.SECONDS) && mux.exitValue() == 0
                loaders.forEach { it.stop() }
                mux.destroy()
                status(if (ok) "Recorded ${recordTo.absolutePath}" else "Recording failed")
                return ok
            }

            val window = ProcessBuilder(
                ffplay, "-hide_banner", "-loglevel", "error", "-autoexit",
                "-window_title", "SmartTube - $title", "-x", "1280", "-y", "720", "-i", "pipe:0",
            ).redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            this.window = window
            if (stopped) window.destroy()

            // ffmpeg's output -> ffplay's input
            val pump = Thread({
                try {
                    mux.inputStream.use { inp -> window.outputStream.use { out -> inp.copyTo(out, 256 * 1024) } }
                } catch (_: IOException) { }
            }, "mux-pump").apply { isDaemon = true; start() }

            var lastReport = 0L
            var reportedError = false
            while (window.isAlive) {
                Thread.sleep(250)
                val now = System.currentTimeMillis()
                if (now - lastReport > 5_000) {
                    lastReport = now
                    val (v, a) = loaders
                    status("  downloaded: video ${v.bufferedUntilMs / 1000}s, audio ${a.bufferedUntilMs / 1000}s of ${session.manifest.durationMs / 1000}s")
                }
                val error = loaders.firstNotNullOfOrNull { it.error }
                if (error != null && !reportedError) {
                    reportedError = true
                    status("  stream stopped: ${error.message} (plays what was downloaded, then ends)")
                }
            }

            loaders.forEach { it.stop() }
            mux.destroy()
            pump.join(2_000)
            threads.forEach { it.join(2_000) }
        }
        status("Player closed")
        return true
    }

    companion object {
        fun findTool(name: String): String? =
            System.getenv("PATH")?.split(File.pathSeparator)
                ?.map { File(it, "$name.exe") }?.firstOrNull { it.isFile }?.absolutePath
    }
}
