package smarttube.player

import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.Format
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import java.io.Closeable
import java.io.File
import java.io.InputStream

/**
 * One SABR video as a single playable stream, starting at [startMs]:
 *
 *   SABR loaders (SmartTube's code) -> TrackPipe -> LocalStreamServer (127.0.0.1)
 *     -> ffmpeg (joins video + audio, no re-encoding) -> [output] (Matroska)
 *
 * The output's time 0 is [startMs] in the video, for both tracks. Seeking = a new SabrStream.
 * ffmpeg: shipped with the app, or on PATH.
 */
class SabrStream(
    formatInfo: MediaItemFormatInfo,
    val startMs: Long = 0,
    maxHeight: Int = 1080,
) : Closeable {
    private val session = SabrSession(formatInfo)
    val durationMs: Long = session.manifest.durationMs

    /** Video qualities this video has (1080, 720, ...), best first. Above 1080p YouTube only has VP9/AV1. */
    val qualities: List<Int> = session.qualities()

    val video: Format = session.pickVideo(maxHeight, if (maxHeight <= 1080) "avc1" else "vp9")
        ?: throw IllegalStateException("No video format")

    /** The quality actually playing (at most maxHeight, unless the video has nothing that low). */
    val quality: Int = SabrSession.quality(video)
    val audio: Format = session.pickAudio() ?: throw IllegalStateException("No audio format")

    private val videoPipe = TrackPipe()
    private val audioPipe = TrackPipe()
    private val loaders = listOf(
        session.loader(C.TRACK_TYPE_VIDEO, video, videoPipe.output, startMs),
        session.loader(C.TRACK_TYPE_AUDIO, audio, audioPipe.output, startMs),
    )
    private val server = LocalStreamServer(mapOf("video" to videoPipe, "audio" to audioPipe))
    private val mux: Process

    /** The joined stream (Matroska); read it once - either this or [url]. */
    val output: InputStream

    /**
     * The same stream over loopback HTTP, for VLC. VLC paces its reading of HTTP input to playback; callback input
     * without seeking it treats as a live broadcast (drops audio as "late", rushes the video to catch up).
     */
    val url: String

    init {
        val ffmpeg = findTool("ffmpeg") ?: run { server.close(); throw IllegalStateException("ffmpeg not found on PATH") }
        loaders.forEach { Thread(it, "sabr-${it.format.id}").apply { isDaemon = true; start() } }
        mux = ProcessBuilder(
            ffmpeg, "-hide_banner", "-loglevel", "error",
            "-i", server.url("video"), "-i", server.url("audio"),
            "-map", "0:v:0", "-map", "1:a:0", "-c", "copy",
            // Keep the video's own timestamps. After a seek the video and audio start at different points (each at
            // its own segment boundary); without -copyts ffmpeg moved each input to 0 on its own, which put the
            // sound out of step with the picture by up to a segment.
            "-copyts",
            // Strict interleaving: never write one track ahead of the other. With the default (10 s) the video
            // download running ahead put video up to 10 s before its audio, and players then dropped the audio as
            // "late" and rushed the video to catch up.
            "-max_interleave_delta", "0",
            // After a seek, start both tracks at the seek point: the output's time 0 is [startMs] for video and audio
            // alike (the picture starts at its first keyframe after it). Not from the start: the first frame is
            // timed a hair before 0 (-0.033 s), and -ss 0 then dropped the whole first group of pictures, so the
            // sound began 2-5 s before the picture and the player jumped ahead to it.
            *(if (startMs > 0) arrayOf("-ss", "%.3f".format(startMs / 1000.0)) else emptyArray()),
            // Matroska, not MP4: the MP4 muxer starts each track at 0 on its own, which undid the above.
            "-f", "matroska", "-live", "1", "pipe:1",
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        // -Dsmarttube.tee=<file>: also save exactly what the player reads (for checking the stream)
        output = System.getProperty("smarttube.tee")?.let { tee ->
            val copy = File(tee).outputStream().buffered()
            object : java.io.FilterInputStream(mux.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    super.read(b, off, len).also { if (it > 0) copy.write(b, off, it) }
                override fun close() { runCatching { copy.close() }; super.close() }
            }
        } ?: mux.inputStream
        server.serve("stream", output, "video/x-matroska")
        url = server.url("stream")
    }

    val description: String
        get() = "${quality}p${video.frameRate.toInt().takeIf { it > 0 } ?: ""} ${video.codecs?.substringBefore('.')} + " +
            "${audio.codecs} ${audio.bitrate / 1000} kbps"

    /** How far both tracks are downloaded, in the video's time. */
    val bufferedUntilMs: Long get() = loaders.minOf { it.bufferedUntilMs }

    /** Set when a loader stopped with an error (playback goes on with what was downloaded). */
    val error: Throwable? get() = loaders.firstNotNullOfOrNull { it.error }

    override fun close() {
        loaders.forEach { it.stop() }
        mux.destroy()
        server.close()
    }

    companion object {
        /** The program [name] (name.exe on Windows) shipped with the installed app (its resources folder), else on PATH. */
        fun findTool(name: String): String? {
            val file = if (System.getProperty("os.name").startsWith("Windows")) "$name.exe" else name
            val dirs = listOfNotNull(System.getProperty("compose.application.resources.dir")) +
                System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotEmpty() } +
                // Apps started from the macOS Finder get a short PATH without Homebrew's folders
                listOf("/opt/homebrew/bin", "/usr/local/bin")
            return dirs.map { File(it, file) }.firstOrNull { it.isFile && it.canExecute() }?.absolutePath
        }
    }
}
