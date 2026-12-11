package smarttube.player

import android.net.Uri
import android.util.Log
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.Format
import com.google.android.exoplayer2.extractor.DefaultExtractorInput
import com.google.android.exoplayer2.source.sabr.manifest.SabrManifest
import com.google.android.exoplayer2.source.sabr.manifest.SabrManifestParser
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrBackoffError
import com.google.android.exoplayer2.source.sabr.parser.misc.SabrExtractorInput
import com.google.android.exoplayer2.source.sabr.parser.models.AudioSelector
import com.google.android.exoplayer2.source.sabr.parser.models.VideoSelector
import com.google.android.exoplayer2.upstream.DataSpec
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import java.io.IOException
import java.io.OutputStream

/**
 * Runs YouTube SABR streaming on Windows with SmartTube's own SABR code (SabrManifest, SabrStream,
 * SabrExtractorInput from its ExoPlayer fork): one loader per track, writing the track's container
 * bytes (init segment, then media segments in order) to an OutputStream, i.e. a playable fMP4/WebM stream.
 */
class SabrSession(formatInfo: MediaItemFormatInfo) {
    val manifest: SabrManifest = SabrManifestParser().parse(formatInfo)

    fun formats(trackType: Int): List<Format> =
        manifest.getPeriod(0).adaptationSets.filter { it.type == trackType }
            .flatMap { set -> set.representations.map { it.format } }

    /** The video qualities this video has (1080, 720, ...), best first. */
    fun qualities(): List<Int> =
        formats(C.TRACK_TYPE_VIDEO).map { quality(it) }.filter { it > 0 }.distinct().sortedDescending()

    /** Best video up to quality [maxQuality]; [preferCodec] e.g. "avc1" or "vp9" when available. */
    fun pickVideo(maxQuality: Int, preferCodec: String? = null): Format? {
        val all = formats(C.TRACK_TYPE_VIDEO).filter { quality(it) > 0 }
        // Nothing that small (e.g. a 144p limit on a 360p-only video): the lowest there is
        val fits = all.filter { quality(it) <= maxQuality }.ifEmpty { all.filter { quality(it) == all.minOf(::quality) } }
        val preferred = preferCodec?.let { c -> fits.filter { it.codecs?.startsWith(c) == true } }?.takeIf { it.isNotEmpty() }
        return (preferred ?: fits).maxWithOrNull(compareBy<Format>({ quality(it) }, { it.frameRate }, { it.bitrate }))
    }

    companion object {
        private val TIERS = listOf(144, 240, 360, 480, 720, 1080, 1440, 2160, 4320)

        /**
         * The quality YouTube would call a video format: from its shorter side, or from its longer side for very
         * wide/tall pictures (1920x800 is 1080p, a 1080x1920 vertical video is 1080p), on the usual steps.
         */
        fun quality(f: Format): Int =
            if (f.width <= 0 || f.height <= 0) f.height.coerceAtLeast(0) else quality(f.width, f.height)

        /** The same for a picture or screen of [width] x [height] pixels. */
        fun quality(width: Int, height: Int): Int {
            val short = minOf(width, height)
            val long = maxOf(width, height)
            val q = maxOf(short, long * 9 / 16)
            return TIERS.firstOrNull { q <= it * 21 / 20 } ?: q
        }
    }

    /** Best audio, preferring the original track (not a dubbed or speech-boosted copy). */
    fun pickAudio(): Format? = formats(C.TRACK_TYPE_AUDIO).maxWithOrNull(compareBy<Format>(
        // YouTube marks each track, e.g. "en (original)", "es-US (dubbed-auto)", "en (descriptive)"
        { it.language?.contains("(original)") == true },
        // No original marked: English, else a track with no language (a video with just one track)
        { it.language?.lowercase()?.startsWith("en") == true },
        { it.language == null },
        { it.language?.contains("dubbed") != true && it.language?.contains("descriptive") != true },
        { !it.isDrc }, // not the "stable volume" (speech-boosted) copy
        { it.bitrate },
    )).also { picked ->
        System.err.println("SABR audio: ${picked?.language ?: "-"} ${picked?.bitrate} of " +
            formats(C.TRACK_TYPE_AUDIO).map { "${it.language ?: "-"}${if (it.isDrc) " drc" else ""} ${it.bitrate}" })
    }

    /** A loader for one track; with [startMs] > 0 the media starts there (a seek). */
    fun loader(trackType: Int, format: Format, sink: OutputStream, startMs: Long = 0): SabrTrackLoader {
        val stream = manifest.getSabrStream(trackType)
        stream.formatSelector = if (trackType == C.TRACK_TYPE_VIDEO)
            VideoSelector("selected_video", false, format) else AudioSelector("selected_audio", false, format)
        return SabrTrackLoader(manifest, trackType, format, sink, startMs)
    }
}

class SabrTrackLoader(
    private val manifest: SabrManifest,
    private val trackType: Int,
    val format: Format,
    private val sink: OutputStream,
    private val startMs: Long = 0,
) : Runnable {
    @Volatile var bytesWritten = 0L; private set
    @Volatile var bufferedUntilMs = 0L; private set
    @Volatile var finished = false; private set
    @Volatile var error: Throwable? = null; private set
    @Volatile private var stopped = false

    private val name = if (trackType == C.TRACK_TYPE_VIDEO) "video" else "audio"
    private val stream = manifest.getSabrStream(trackType)
    private val itag = format.id?.substringBefore(':')?.toIntOrNull() ?: -1

    fun stop() { stopped = true }

    override fun run() {
        val input = SabrExtractorInput(stream)
        val buffer = ByteArray(64 * 1024)
        var isInit = true
        var seekPending = startMs > 0
        var emptyResponses = 0

        try {
            while (!stopped) {
                // The first media request after the init segment asks for the start position, the rest continue from there
                val seekTimeUs = if (!isInit && seekPending) startMs * 1000 else C.TIME_UNSET
                if (!isInit) seekPending = false
                val body = manifest.createVideoPlaybackAbrRequest(trackType, isInit, seekTimeUs).toByteArray()
                val url = manifest.getRequestUrl(trackType)
                val spec = DataSpec(Uri.parse(url), DataSpec.HTTP_METHOD_POST, body, 0, 0, C.LENGTH_UNSET.toLong(),
                    null, 0, HEADERS)
                val source = DefaultHttpDataSource(USER_AGENT)
                var got = 0L
                stream.setInitRequest(isInit)
                try {
                    source.open(spec)
                    input.init(DefaultExtractorInput(source, 0, C.LENGTH_UNSET.toLong()))
                    while (!stopped) {
                        val n = input.read(buffer, 0, buffer.size)
                        if (n == C.RESULT_END_OF_INPUT) break
                        sink.write(buffer, 0, n)
                        got += n
                    }
                    sink.flush()
                } catch (e: SabrBackoffError) {
                    Log.d(TAG, "$name: server asked to wait ${stream.backoffTimeMs} ms")
                } finally {
                    input.dispose()
                    try { source.close() } catch (_: IOException) { }
                }

                bytesWritten += got
                if (stream.hasSegmentStartTime(itag)) {
                    // Already the end of the last segment received (its start + its duration). Adding the duration
                    // again counted one segment too many: the track was taken as complete a segment early and its last
                    // one (10 s of sound) never asked for, so a 20 s short went quiet at 10 s.
                    bufferedUntilMs = stream.getSegmentStartTimeMs(itag)
                }
                Log.d(TAG, "$name: +$got bytes, buffered to ${bufferedUntilMs / 1000}s of ${manifest.durationMs / 1000}s")
                // -Dsmarttube.testBreakAtMs=<ms>: break both downloads off there, once (to test recovering from it)
                TEST_BREAK_AT_MS?.let { at ->
                    if (!isInit && bufferedUntilMs >= at && testBroken.add(name)) throw IOException("test: download broken off at ${at / 1000}s")
                }

                if (!isInit && manifest.durationMs > 0 && bufferedUntilMs >= manifest.durationMs - 500) break
                if (got == 0L && isInit) {
                    // No init segment yet (the server sometimes answers the first request with only policies): ask again
                    if (++emptyResponses >= 8) throw IOException("no init segment from the server")
                    val wait = stream.backoffTimeMs.takeIf { it > 0 } ?: 250
                    Thread.sleep(wait.toLong())
                    continue
                }
                if (got == 0L && !isInit) {
                    if (++emptyResponses >= 5) { Log.w(TAG, "$name: no more media from the server"); break }
                } else emptyResponses = 0
                isInit = false

                val backoff = stream.backoffTimeMs
                if (backoff > 0) Thread.sleep(backoff.toLong())
            }
            finished = true
        } catch (e: Throwable) {
            if (!stopped) { error = e; Log.e(TAG, "$name: ${e.javaClass.simpleName}: ${e.message}") }
        } finally {
            try { sink.close() } catch (_: IOException) { }
        }
    }

    companion object {
        private const val TAG = "SabrTrackLoader"
        private val TEST_BREAK_AT_MS = System.getProperty("smarttube.testBreakAtMs")?.toLongOrNull()
        private val testBroken = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val HEADERS = mapOf("Content-Type" to "application/x-protobuf", "Accept" to "application/vnd.yt-ump")
    }
}
