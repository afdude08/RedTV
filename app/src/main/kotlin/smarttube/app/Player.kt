package smarttube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.sun.jna.Native
import kotlinx.coroutines.runBlocking
import smarttube.player.SabrStream
import java.awt.Canvas
import java.awt.Color
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.Executors

/**
 * The player inside the app window: SabrStream (SmartTube's SABR code + ffmpeg) -> mpv (libmpv) drawing into
 * [canvas]. Seeking or changing quality starts a new SabrStream at that position.
 * State is Compose state, read by PlayerScreen.
 */
object Player {
    /** The video being shown; null = player closed. */
    var item by mutableStateOf<MediaItem?>(null)
        private set
    var title by mutableStateOf("")
        private set
    /** Loading / error text; empty while playing normally. */
    var status by mutableStateOf("")
        private set
    var playing by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var bufferedMs by mutableLongStateOf(0L)
        private set
    /** The qualities this video has (1080, 720, ...), best first; empty until it loads. */
    var qualities by mutableStateOf(listOf<Int>())
        private set
    /** The quality playing now (0 while loading). */
    var playingQuality by mutableIntStateOf(0)
        private set
    /** The best quality wanted (the last one picked); kept from video to video. Not used in [auto]. */
    var maxHeight by mutableIntStateOf(1080)
        private set
    /**
     * Auto quality: start at the best this screen can show, and step down when this computer can't keep up
     * (frames dropped, picture lagging behind the sound) or the download can't (playback stops to buffer).
     */
    var auto by mutableStateOf(true)
        private set
    /** A short message under the video (e.g. why Auto lowered the quality), cleared by the UI. */
    var hint by mutableStateOf<String?>(null)
    var description by mutableStateOf("")
        private set
    var volume by mutableIntStateOf(100)
        private set
    var fullscreen by mutableStateOf(false)
    /** A short message for the browse screens (e.g. live streams), cleared by the UI. */
    var notice by mutableStateOf<String?>(null)

    /** mpv draws in a window inside this. Clicks on the video: pause; double-click: fullscreen. */
    val canvas: Canvas = Canvas().apply {
        background = Color.BLACK
        isFocusable = false
        addMouseListener(object : MouseAdapter() {
            private var last = 0L to 0
            override fun mouseClicked(e: MouseEvent) {
                // mpv's window passes each mouse message on to this one, so a click can arrive twice
                if (e.`when` - last.first < 100 && e.clickCount == last.second) return
                last = e.`when` to e.clickCount
                when (e.clickCount) {
                    1 -> togglePause()
                    2 -> { togglePause(); fullscreen = !fullscreen } // undo the first click's pause
                }
            }
        })
    }

    /** All player work runs here, one step at a time, off the UI thread. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "player").apply { isDaemon = true } }
    @Volatile private var generation = 0
    private var info: MediaItemFormatInfo? = null
    private var stream: SabrStream? = null
    @Volatile private var offsetMs = 0L
    /** Between loadfile and mpv's file-loaded: ignore the previous file's end. */
    @Volatile private var loading = false
    private var lastStatsMs = 0L

    /** Auto: the best quality that has played smoothly so far (lowered when it struggles); this session only. */
    @Volatile private var autoCap = Int.MAX_VALUE
    // Auto's watch on playback: dropped frames since the last check, and how many bad checks in a row
    private var watchFrom = 0L
    private var lastDrops = -1L
    private var lastDropsAt = 0L
    private var badChecks = 0

    private val mpvLib by lazy { Mpv.load() }
    @Volatile private var mpvInstance: Mpv? = null

    /** The mpv player: created on first use (on the worker), and again if it shut down. Null without libmpv-2.dll. */
    private val mpv: Mpv?
        get() = mpvInstance?.takeIf { it.isAlive } ?: synchronized(this) {
            mpvInstance?.takeIf { it.isAlive } ?: newMpv()?.also { mpvInstance = it }
        }

    private fun newMpv(): Mpv? {
        val lib = mpvLib ?: return null
        return Mpv(lib, ::onMpvEvent).apply {
            option("config", "no")
            option("terminal", "no")
            option("osc", "no")
            option("osd-level", "0")
            option("load-scripts", "no")
            option("ytdl", "no")
            option("idle", "yes")
            option("keep-open", "no")
            option("hwdec", "auto-safe")
            option("audio-client-name", "SmartTube")
            option("cursor-autohide-fs-only", "yes")
            // Keyboard and mouse go to the app (PlayerScreen's shortcuts, the canvas's clicks)
            option("input-default-bindings", "no")
            option("input-builtin-bindings", "no") // incl. "quit when the window closes"
            option("input-vo-keyboard", "no")
            // Read ahead: up to a minute / 256 MB, so a slow answer from YouTube doesn't stall playback
            option("cache", "yes")
            option("demuxer-readahead-secs", "60")
            option("demuxer-max-bytes", "256MiB")
            start()
            observe("time-pos")
            observe("pause")
            observe("paused-for-cache")
        }
    }

    private fun onMpvEvent(e: Mpv.Event) {
        when (e) {
            is Mpv.Event.Property -> when (e.name) {
                "time-pos" -> e.value?.toDoubleOrNull()?.let { sec ->
                    positionMs = offsetMs + (sec * 1000).toLong()
                    stream?.let { bufferedMs = it.bufferedUntilMs }
                    logStats()
                    watchPlayback()
                }
                "pause" -> playing = e.value == "no" && !loading
                "paused-for-cache" -> if (e.value == "yes" && !loading) {
                    status = "Buffering..."
                    System.err.println("PlayerBuffering at t=$positionMs buffered=${stream?.bufferedUntilMs}")
                    if (System.currentTimeMillis() > watchFrom) lowerAuto("the download couldn't keep up")
                } else if (status == "Buffering...") status = ""
            }
            Mpv.Event.FileLoaded -> loading = false
            Mpv.Event.PlaybackRestart -> {
                loading = false
                status = ""
                // Starting up drops a few frames anyway: judge from 5 s in
                watchFrom = System.currentTimeMillis() + 5_000
                lastDrops = -1; badChecks = 0
                playing = mpv?.get("pause") == "no"
            }
            is Mpv.Event.EndFile -> if (!loading) when (e.reason) {
                0 -> { playing = false; ended = true }
                4 -> { playing = false; status = "Playback error" }
            }
            is Mpv.Event.Log -> System.err.println("mpv ${e.level} ${e.prefix}: ${e.text}")
        }
    }

    /** Every 5 s of playback: position, A/V offset, dropped frames, and how far ahead mpv / the download are. */
    private fun logStats() {
        val now = System.currentTimeMillis()
        if (now - lastStatsMs < 5_000) return
        lastStatsMs = now
        val m = mpv ?: return
        System.err.println("PlayerStats t=$positionMs avsync=${m.get("avsync")} drops=${m.get("frame-drop-count")} " +
            "decoderDrops=${m.get("decoder-frame-drop-count")} cacheAhead=${m.get("demuxer-cache-duration")} " +
            "downloaded=${stream?.bufferedUntilMs} hwdec=${m.get("hwdec-current")} " +
            "fps=${m.get("container-fps")} displayFps=${m.get("display-fps")}")
    }

    /** The screen's own quality (a 1920x1080 screen: 1080). Nothing above it would look any sharper. */
    private fun screenQuality(): Int = runCatching {
        val mode = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode
        smarttube.player.SabrSession.quality(mode.width, mode.height)
    }.getOrDefault(1080)

    /** The quality limit for the next stream. */
    private fun wantedQuality(): Int = if (auto) minOf(screenQuality(), autoCap) else maxHeight

    /**
     * Auto: every second or so of playback, look at the frames mpv had to drop. A screen slower than the video
     * (a 60 fps video on a 30 Hz screen) drops some anyway; more than that, or the picture lagging behind the
     * sound, on two checks in a row (a few seconds) = this computer can't keep up: one step down.
     */
    private fun watchPlayback() {
        if (!auto || loading) return
        val now = System.currentTimeMillis()
        if (now < watchFrom || now - lastDropsAt < 2_000) return
        val m = mpv ?: return
        val drops = m.get("frame-drop-count")?.toLongOrNull() ?: return
        val before = lastDrops
        val seconds = (now - lastDropsAt) / 1000.0
        lastDrops = drops; lastDropsAt = now
        if (before < 0) return
        val fps = m.get("container-fps")?.toDoubleOrNull() ?: return
        val screenFps = m.get("display-fps")?.toDoubleOrNull() ?: fps
        val extraDrops = (drops - before) / seconds - maxOf(0.0, fps - screenFps)
        val lag = kotlin.math.abs(m.get("avsync")?.toDoubleOrNull() ?: 0.0)
        badChecks = if (extraDrops > fps * 0.1 || lag > 0.2) badChecks + 1 else 0
        if (badChecks >= 2) lowerAuto("this computer couldn't keep up")
    }

    /** Auto: one step down from what's playing, from the same spot. */
    private fun lowerAuto(reason: String) {
        if (!auto) return
        val lower = qualities.filter { it < playingQuality }.maxOrNull() ?: return
        autoCap = lower
        badChecks = 0
        watchFrom = Long.MAX_VALUE // until the new stream plays
        System.err.println("PlayerAuto ${playingQuality}p -> ${lower}p: $reason")
        hint = "Auto: ${lower}p ($reason at ${playingQuality}p)"
        seekTo(positionMs)
    }

    fun open(media: MediaItem) {
        if (media.isLive || media.isUpcoming) {
            notice = "Live streams aren't supported yet"
            return
        }
        val gen = ++generation
        item = media
        title = media.title ?: media.videoId
        status = "Loading..."
        playing = false; ended = false
        positionMs = 0; durationMs = media.durationMs; bufferedMs = 0
        description = ""; qualities = emptyList(); playingQuality = 0
        worker.execute {
            if (gen != generation) return@execute
            stopStream()
            try {
                if (mpv == null) { status = "The video player (libmpv-2.dll) is missing"; return@execute }
                val service = runBlocking { Engine.service() }
                val formatInfo = service.mediaItemService.getFormatInfo(media.videoId)
                if (gen != generation) return@execute
                when {
                    formatInfo == null -> status = "Couldn't load this video"
                    formatInfo.isUnplayable -> status = formatInfo.playabilityReason ?: "This video can't be played"
                    !formatInfo.containsSabrFormats() -> status = "This video's format isn't supported yet"
                    else -> { info = formatInfo; startAt(0, gen) }
                }
            } catch (e: Exception) {
                if (gen == generation) status = "Playback failed: ${e.message}"
            }
        }
    }

    /** On the worker: a new stream from [ms], handed to mpv. */
    private fun startAt(ms: Long, gen: Int) {
        val formatInfo = info ?: return
        val m = mpv ?: return
        stopStream()
        if (gen != generation) return
        val s = try {
            SabrStream(formatInfo, ms, wantedQuality())
        } catch (e: Exception) {
            status = "Playback failed: ${e.message}"; return
        }
        stream = s
        offsetMs = ms
        positionMs = ms
        durationMs = s.durationMs
        qualities = s.qualities.filter { it >= 144 }
        playingQuality = s.quality
        description = s.description
        ended = false
        // The video panel may only just have been shown: mpv needs its native window
        val deadline = System.currentTimeMillis() + 5_000
        while (!canvas.isDisplayable && System.currentTimeMillis() < deadline) Thread.sleep(50)
        m.set("wid", Native.getComponentID(canvas).toString())
        m.set("volume", volume.toString())
        m.set("pause", "no")
        loading = true
        m.command("loadfile", s.url)
    }

    /** On the worker. */
    private fun stopStream() {
        loading = true
        if (stream != null) mpv?.command("stop")
        stream?.close()
        stream = null
    }

    fun seekTo(ms: Long) {
        if (info == null) return
        val target = ms.coerceIn(0, (durationMs - 2_000).coerceAtLeast(0))
        val gen = generation
        positionMs = target
        status = "Loading..."
        worker.execute { if (gen == generation) startAt(target, gen) }
    }

    fun seekBy(deltaMs: Long) = seekTo(positionMs + deltaMs)

    fun togglePause() {
        if (ended) { seekTo(0); return }
        worker.execute { mpv?.command("cycle", "pause") }
    }

    /** A fixed quality (turns Auto off). */
    fun setQuality(height: Int) {
        auto = false
        maxHeight = height
        if (height != playingQuality) seekTo(positionMs)
    }

    /** Auto quality, starting again from the best this screen can show. */
    fun setAuto() {
        auto = true
        autoCap = Int.MAX_VALUE
        val target = wantedQuality()
        val expected = qualities.filter { it <= target }.maxOrNull() ?: qualities.minOrNull()
        if (expected != null && expected != playingQuality) seekTo(positionMs)
    }

    fun changeVolume(value: Int) {
        volume = value.coerceIn(0, 100)
        val v = volume
        worker.execute { mpv?.set("volume", v.toString()) }
    }

    fun close() {
        generation++
        // Stop mpv now, before the video panel (mpv's window) goes away with the player screen
        if (stream != null) mpvInstance?.takeIf { it.isAlive }?.commandAsync("stop")
        item = null
        fullscreen = false
        playing = false
        status = ""
        worker.execute { stopStream(); info = null }
    }
}
