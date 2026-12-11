package smarttube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment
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
 * [canvas] (Windows), or rendering frames that [MacVideo] draws (macOS). Seeking or changing quality starts a new SabrStream at that position.
 * State is Compose state, read by PlayerScreen.
 */
object Player {
    /** The video being shown; null = player closed. */
    var item by mutableStateOf<MediaItem?>(null)
        private set
    var title by mutableStateOf("")
        internal set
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
    var maxHeight by mutableIntStateOf(Settings.defaultQuality.takeIf { it > 0 } ?: 1080)
        private set
    /**
     * Auto quality: start at the best this screen can show, and step down when this computer can't keep up
     * (frames dropped, picture lagging behind the sound) or the download can't (playback stops to buffer).
     */
    var auto by mutableStateOf(Settings.defaultQuality == 0)
        private set
    /** A short message under the video (e.g. why Auto lowered the quality), cleared by the UI. */
    var hint by mutableStateOf<String?>(null)
    var description by mutableStateOf("")
        private set
    var volume by mutableIntStateOf(100)
        private set
    var fullscreen by mutableStateOf(false)
    /** The mini player: a small window in the corner of the screen, on top of the others. */
    var mini by mutableStateOf(false)
    /** A live stream (played from YouTube's HLS stream; no seek bar, qualities are its HLS variants). */
    var live by mutableStateOf(false)
        private set
    /** A short message for the browse screens (e.g. live streams), cleared by the UI. */
    var notice by mutableStateOf<String?>(null)

    /** Playback speed (1.0 = normal); remembered as the default for the next videos. Live streams play at 1.0. */
    var speed by mutableStateOf(Settings.defaultSpeed)
        private set

    /** The captions this video has, and the ones showing (null: off). */
    var captions by mutableStateOf(listOf<MediaSubtitle>())
        private set
    var caption by mutableStateOf<MediaSubtitle?>(null)

    /** YouTube's preview frames for the seek bar (sheets of small pictures), when the video has them. */
    var storyboard by mutableStateOf<MediaItemStoryboard?>(null)
        private set

    /** SponsorBlock's segments of this video that get skipped (start..end ms), for the seek bar. */
    var sponsorMarks by mutableStateOf(listOf<LongRange>())
        private set
    @Volatile private var segments = listOf<SponsorSegment>()
    private val skippedSegments = java.util.Collections.synchronizedSet(mutableSetOf<SponsorSegment>())

    /** Sleep timer: when playback pauses (wall clock ms; null: off), or [sleepAtEnd]: when this video ends. */
    var sleepAtMs by mutableStateOf<Long?>(null)
        private set
    var sleepAtEnd by mutableStateOf(false)
        private set
    /** Time left on the sleep timer, updated every second (0 when off). */
    var sleepLeftMs by mutableLongStateOf(0L)
        private set

    /** The video that plays next when this one has ended, and the seconds until it does. */
    var upNext by mutableStateOf<MediaItem?>(null)
        private set
    var upNextInSec by mutableIntStateOf(0)
        private set

    /**
     * Screen off: the screen goes black and only the sound plays (rain sounds to fall asleep to). mpv stops decoding the
     * picture, so Windows can also turn the display off at its usual time. A click or any key turns the picture back on.
     */
    var screenOff by mutableStateOf(false)
        private set
    private var fullscreenBefore = false
    internal val blankCursor = java.awt.Toolkit.getDefaultToolkit().createCustomCursor(
        java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "blank")

    fun turnScreenOff(on: Boolean, resume: Boolean = true) {
        if (on == screenOff || (on && item == null)) return
        screenOff = on
        if (on) { fullscreenBefore = fullscreen; fullscreen = true } else fullscreen = fullscreenBefore
        canvas.cursor = if (on) blankCursor else java.awt.Cursor.getDefaultCursor()
        worker.execute { mpv?.set("vid", if (on) "no" else "auto") }
        // mpv keeps no picture while it's off, so turning it back on would jump ahead to where the picture is:
        // reopen at this second instead (live: back at the live edge, which is where it is anyway)
        if (!on && resume && !live && !ended) seekTo(positionMs)
    }

    /** mpv draws in a window inside this (Windows only). Clicks on the video: pause; double-click: fullscreen. */
    val canvas: Canvas = Canvas().apply {
        background = Color.BLACK
        isFocusable = false
        addMouseListener(object : MouseAdapter() {
            private var last = 0L to 0
            override fun mouseClicked(e: MouseEvent) {
                // mpv's window passes each mouse message on to this one, so a click can arrive twice
                if (e.`when` - last.first < 100 && e.clickCount == last.second) return
                last = e.`when` to e.clickCount
                if (screenOff) { turnScreenOff(false); return }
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
    /** Live: mpv's video track id for each quality. */
    @Volatile private var liveMaster: LiveHls.Master? = null
    private var lastStatsMs = 0L

    /** Auto: the best quality that has played smoothly so far (lowered when it struggles); this session only. */
    @Volatile private var autoCap = Int.MAX_VALUE
    // Auto's watch on playback: dropped frames since the last check, and how many bad checks in a row
    private var watchFrom = 0L
    /** Times this video's stream ended before the video did and was opened again from there (a download that broke off). */
    private var earlyEnds = 0
    /** History: when this video was opened, and when its place was last reported to YouTube (0: not yet). */
    private var openedAt = 0L
    private var historyAt = 0L
    private val historyWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "history").apply { isDaemon = true } }
    /** It gave up on that: play opens it again from where it stopped. */
    private var brokeOff = false
    private var lastDrops = -1L
    private var lastDropsAt = 0L
    private var badChecks = 0

    private val mpvLib by lazy { Mpv.load() }
    @Volatile private var mpvInstance: Mpv? = null

    /** The mpv player: created on first use (on the worker), and again if it shut down. Null without libmpv. */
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
            option("audio-client-name", "RedTV")
            option("cursor-autohide-fs-only", "yes")
            // Keyboard and mouse go to the app (PlayerScreen's shortcuts, the canvas's clicks)
            option("input-default-bindings", "no")
            option("input-builtin-bindings", "no") // incl. "quit when the window closes"
            option("input-vo-keyboard", "no")
            // macOS: no window of mpv's own; it renders frames for the app to draw (MacVideo)
            if (windows.Platform.MAC) option("vo", "libmpv")
            // Read ahead: up to a minute / 256 MB, so a slow answer from YouTube doesn't stall playback
            option("cache", "yes")
            option("demuxer-readahead-secs", "60")
            option("demuxer-max-bytes", "256MiB")
            start()
            observe("time-pos")
            observe("pause")
            observe("paused-for-cache")
            if (windows.Platform.MAC) {
                observe("dwidth"); observe("dheight")
                MacVideo.attach(this, lib)
            }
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
                    reportHistory()
                    skipSponsor()
                }
                "pause" -> {
                    playing = e.value == "no" && !loading
                    if (e.value == "yes" && !loading) reportHistory(force = true)
                }
                "paused-for-cache" -> if (e.value == "yes" && !loading) {
                    status = "Buffering..."
                    System.err.println("PlayerBuffering at t=$positionMs buffered=${stream?.bufferedUntilMs}")
                    if (System.currentTimeMillis() > watchFrom) lowerAuto("the download couldn't keep up")
                } else if (status == "Buffering...") status = ""
                "dwidth" -> MacVideo.videoWidth = e.value?.toIntOrNull() ?: 0
                "dheight" -> MacVideo.videoHeight = e.value?.toIntOrNull() ?: 0
            }
            Mpv.Event.FileLoaded -> {
                loading = false
                worker.execute { applyCaption() } // a new file has none of the last one's captions
            }
            Mpv.Event.PlaybackRestart -> {
                loading = false
                status = ""
                // Starting up drops a few frames anyway: judge from 5 s in
                watchFrom = System.currentTimeMillis() + 5_000
                lastDrops = -1; badChecks = 0
                playing = mpv?.get("pause") == "no"
            }
            is Mpv.Event.EndFile -> if (!loading) when (e.reason) {
                0 -> if (endedEarly()) Unit else {
                    playing = false; ended = true
                    positionMs = durationMs.takeIf { it > 0 } ?: positionMs
                    reportHistory(force = true)
                    onEnded()
                }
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
            "fps=${m.get("container-fps")} displayFps=${m.get("display-fps")} " +
            // The sound's side, for "it went quiet": what mpv plays to, its own volume and mute, and where the sound is
            "audio=${m.get("aid")} ao=${m.get("current-ao")} device=${m.get("audio-device")} aoVolume=${m.get("ao-volume")} " +
            "aoMute=${m.get("ao-mute")} mute=${m.get("mute")} volume=${m.get("volume")} audioPts=${m.get("audio-pts")}")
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
        if (!auto || loading || screenOff) return
        val now = System.currentTimeMillis()
        if (now < watchFrom || now - lastDropsAt < 2_000) return
        val m = mpv ?: return
        val drops = m.get("frame-drop-count")?.toLongOrNull() ?: return
        val before = lastDrops
        val seconds = (now - lastDropsAt) / 1000.0
        lastDrops = drops; lastDropsAt = now
        if (before < 0) return
        val fps = (m.get("container-fps")?.toDoubleOrNull() ?: return) * (m.get("speed")?.toDoubleOrNull() ?: 1.0)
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
        applyQuality()
    }

    fun open(media: MediaItem, startMs: Long = 0) {
        if (media.isUpcoming) {
            notice = "This video hasn't started yet"
            return
        }
        reportHistory(force = true) // the video being left: where it was left
        val gen = ++generation
        earlyEnds = 0; brokeOff = false
        openedAt = System.currentTimeMillis(); historyAt = 0
        item = media
        title = media.title ?: media.videoId
        status = "Loading..."
        playing = false; ended = false
        positionMs = 0; durationMs = media.durationMs; bufferedMs = 0
        description = ""; qualities = emptyList(); playingQuality = 0; live = false; liveMaster = null
        captions = emptyList(); caption = null; storyboard = null
        segments = emptyList(); skippedSegments.clear(); sponsorMarks = emptyList()
        upNext = null
        Engagement.load(media)
        loadSponsorSegments(media, gen)
        worker.execute {
            if (gen != generation) return@execute
            stopStream()
            try {
                if (mpv == null) { status = "The video player (${Mpv.libraryName}) is missing"; return@execute }
                val service = runBlocking { Engine.service() }
                val formatInfo = service.mediaItemService.getFormatInfo(media.videoId)
                if (gen != generation) return@execute
                when {
                    formatInfo == null -> status = "Couldn't load this video"
                    formatInfo.isUnplayable -> status = formatInfo.playabilityReason ?: "This video can't be played"
                    formatInfo.isLive || media.isLive -> {
                        val url = formatInfo.hlsManifestUrl ?: formatInfo.dashManifestUrl ?: liveHlsUrl(media.videoId)
                        if (url.isNullOrEmpty()) status = "This live stream can't be played" else startLive(url, gen)
                    }
                    !formatInfo.containsSabrFormats() -> status = "This video's format isn't supported yet"
                    else -> {
                        info = formatInfo
                        captions = formatInfo.subtitles.orEmpty().filter { !it.baseUrl.isNullOrEmpty() }
                            .distinctBy { it.baseUrl } // a "translation" into the captions' own language is the same file
                        caption = if (Settings.captionsOn) preferredCaption(captions) else null
                        storyboard = runCatching { formatInfo.createStoryboard() }.getOrNull()
                        startAt(startMs.coerceAtLeast(0), gen)
                    }
                }
            } catch (e: Throwable) { // an Error too (e.g. a class Android has and Windows doesn't): say so, don't stay on "Loading"
                e.printStackTrace()
                if (gen == generation) status = "Playback failed: ${e.message ?: e.javaClass.simpleName}"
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
        attachWindow(m)
        m.set("volume", volume.toString())
        m.set("speed", speed.toString())
        m.set("pause", "no")
        loading = true
        m.command("loadfile", s.url)
    }

    /**
     * On the worker, Windows: mpv draws into [canvas]'s native window. The video panel may only just have been shown, so
     * wait for it. (macOS needs nothing here: mpv renders for MacVideo.)
     */
    private fun attachWindow(m: Mpv) {
        if (windows.Platform.MAC) return
        val deadline = System.currentTimeMillis() + 5_000
        while (!canvas.isDisplayable && System.currentTimeMillis() < deadline) Thread.sleep(50)
        m.set("wid", Native.getComponentID(canvas).toString())
    }

    /** On the worker: a live stream (YouTube's HLS address), played by mpv directly. */
    /**
     * The engine asks the TV client first, and for a live stream it answers with SABR only, which our SABR
     * reader can't follow live. These clients also give an HLS playlist; VISIONOS's is the one whose
     * segments play here, the others are fallbacks.
     */
    private fun liveHlsUrl(videoId: String?): String? {
        if (videoId.isNullOrEmpty()) return null
        return try {
            val service = com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService.instance()
            val clients = Class.forName("com.liskovsoft.youtubeapi.common.helpers.AppClient")
            val get = service.javaClass.getMethod("getVideoInfo", clients, String::class.java, String::class.java)
            listOf("VISIONOS", "ANDROID_VR", "TV_SIMPLY", "MWEB").firstNotNullOfOrNull { name ->
                val client = clients.enumConstants.first { (it as Enum<*>).name == name }
                val info = runCatching { get.invoke(service, client, videoId, null) }.getOrNull()
                        as com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo?
                info?.hlsManifestUrl?.also { System.err.println("PlayerLive: HLS from $name") }
            }
        } catch (e: Throwable) {
            System.err.println("PlayerLive: no HLS: $e")
            null
        }
    }

    private fun startLive(url: String, gen: Int) {
        val m = mpv ?: return
        stopStream()
        if (gen != generation) return
        info = null
        live = true
        offsetMs = 0; positionMs = 0; durationMs = 0
        description = "Live"
        ended = false
        attachWindow(m)
        m.set("volume", volume.toString())
        m.set("speed", "1")
        m.set("pause", "no")
        loading = true
        liveMaster = try { LiveHls.load(url) } catch (e: Exception) { System.err.println("PlayerLive: playlist: $e"); null }
        if (gen != generation) return
        val master = liveMaster
        if (master == null) { m.command("loadfile", url); return } // not a master playlist: mpv as it is
        qualities = master.variants.map { it.quality }.distinct().sortedDescending()
        playLiveVariant()
    }

    /** On the worker: (re)open the live stream at the variant for the wanted quality, at the live edge. */
    private fun playLiveVariant() {
        val m = mpv ?: return
        val master = liveMaster ?: return
        val v = master.pick(wantedQuality())
        playingQuality = v.quality
        description = "Live · ${v.quality}p"
        System.err.println("PlayerLive: ${v.quality}p (${v.bandwidth} bps)")
        loading = true
        m.command("loadfile", LiveHls.serve(master.playlistFor(v)))
    }

    /** Use the current quality setting: live switches track; otherwise a new stream from here. */
    private fun applyQuality() {
        if (live) worker.execute { playLiveVariant() } else seekTo(positionMs)
    }

    /** On the worker. */
    private fun stopStream() {
        loading = true
        mpvInstance?.takeIf { it.isAlive }?.command("stop")
        stream?.close()
        stream = null
    }

    fun seekTo(ms: Long) {
        if (info == null || live) return
        val target = ms.coerceIn(0, (durationMs - 2_000).coerceAtLeast(0))
        val gen = generation
        positionMs = target
        status = "Loading..."
        worker.execute { if (gen == generation) startAt(target, gen) }
    }

    fun seekBy(deltaMs: Long) {
        // Live: within what mpv has kept of the stream
        if (live) worker.execute { mpv?.command("seek", (deltaMs / 1000).toString(), "relative") }
        else seekTo(positionMs + deltaMs)
    }

    fun togglePause() {
        if (ended) { upNext = null; seekTo(0); return }
        if (brokeOff) { brokeOff = false; earlyEnds = 0; seekTo(positionMs); return }
        worker.execute { mpv?.command("cycle", "pause") }
    }

    /** A fixed quality (turns Auto off). */
    fun setQuality(height: Int) {
        auto = false
        maxHeight = height
        if (height != playingQuality) applyQuality()
    }

    /** Auto quality, starting again from the best this screen can show. */
    fun setAuto() {
        auto = true
        autoCap = Int.MAX_VALUE
        val target = wantedQuality()
        val expected = qualities.filter { it <= target }.maxOrNull() ?: qualities.minOrNull()
        if (expected != null && expected != playingQuality) applyQuality()
    }

    fun changeVolume(value: Int) {
        volume = value.coerceIn(0, 100)
        val v = volume
        worker.execute { mpv?.set("volume", v.toString()) }
    }

    /** A new speed for this and the next videos (remembered as the default). */
    fun changeSpeed(value: Double) {
        speed = value
        Settings.updateDefaultSpeed(value)
        if (!live) worker.execute { mpv?.set("speed", value.toString()) }
    }

    /** The quality default changed in Settings: the next video starts there. */
    fun applyDefaultQuality(q: Int) {
        autoCap = Int.MAX_VALUE
        if (q == 0) auto = true else { auto = false; maxHeight = q }
    }

    // --- Captions ---

    /** A machine translation of the video's captions (YouTube's tlang parameter). */
    fun isTranslation(c: MediaSubtitle) = c.baseUrl?.contains("tlang=") == true

    /** The captions in the preferred language: written, then automatic (vssId "a.xx"), then a translation into it. */
    private fun preferredCaption(list: List<MediaSubtitle>): MediaSubtitle? {
        val lang = Settings.captionLanguage
        val inLang = list.filter { it.languageCode == lang || it.languageCode?.substringBefore('-') == lang }
        val own = inLang.filter { !isTranslation(it) }
        return own.firstOrNull { it.vssId?.startsWith("a.") != true } ?: own.firstOrNull() ?: inLang.firstOrNull()
    }

    fun chooseCaption(c: MediaSubtitle?) {
        caption = c
        worker.execute { applyCaption() }
    }

    fun captionLabel(c: MediaSubtitle): String {
        val name = c.name?.removeSuffix("*")?.takeIf { it.isNotBlank() } ?: c.languageCode ?: "Captions"
        return when {
            isTranslation(c) -> "$name (translated)"
            c.vssId?.startsWith("a.") == true && !name.contains("auto", ignoreCase = true) -> "$name (auto-generated)"
            else -> name
        }
    }

    /** On the worker: show [caption] in mpv (a file mpv reads from YouTube), in step with this stream's start. */
    private fun applyCaption() {
        val m = mpv ?: return
        if (live) return
        m.set("sid", "no")
        val c = caption ?: return
        // The stream starts at offsetMs, the captions' times are from the video's start
        m.set("sub-delay", (-offsetMs / 1000.0).toString())
        if (m.command("sub-add", c.baseUrl, "select", captionLabel(c), c.languageCode ?: "") < 0 && caption == c) {
            // E.g. YouTube refusing a translation (HTTP 429): say so, show the menu as off
            caption = null
            hint = "YouTube didn't send those captions" + if (isTranslation(c)) " (translations are often refused; try the original)" else ""
        }
    }

    // --- SponsorBlock ---

    private fun loadSponsorSegments(media: MediaItem, gen: Int) {
        val id = media.videoId ?: return
        if (!Settings.sponsorBlock || Settings.sponsorCategories.isEmpty() || media.isLive) return
        Thread({
            val list = runCatching {
                runBlocking { Engine.service() }.mediaItemService.getSponsorSegments(id, Settings.sponsorCategories)
            }.onFailure { System.err.println("SponsorBlock: $it") }.getOrNull().orEmpty()
                .filter { (it.action == null || it.action == SponsorSegment.ACTION_SKIP) && it.endMs > it.startMs }
            if (gen != generation) return@Thread
            segments = list
            sponsorMarks = list.map { it.startMs..it.endMs }
            if (list.isNotEmpty()) System.err.println("SponsorBlock: ${list.size} segments for $id")
        }, "sponsorblock").apply { isDaemon = true }.start()
    }

    /** From mpv's position updates: in a segment not yet skipped, jump to its end (once; seeking back in plays it). */
    private fun skipSponsor() {
        if (loading || live || segments.isEmpty()) return
        val pos = positionMs
        val seg = segments.firstOrNull { pos >= it.startMs && pos < it.endMs - 500 && it !in skippedSegments } ?: return
        skippedSegments += seg
        hint = "Skipped: " + (Settings.categoryNames[seg.category] ?: "segment")
        System.err.println("SponsorBlock: skip ${seg.category} ${seg.startMs}..${seg.endMs} at $pos")
        seekTo(seg.endMs)
    }

    // --- Sleep timer and what plays next ---

    /** Pause after [minutes]; -1 = at the end of this video; null = off. */
    fun startSleepTimer(minutes: Int?) {
        restoreVolume()
        sleepAtEnd = minutes == -1
        sleepAtMs = if (minutes != null && minutes > 0) System.currentTimeMillis() + minutes * 60_000L else null
        sleepLeftMs = sleepAtMs?.let { it - System.currentTimeMillis() } ?: 0
    }

    private var fading = false
    private fun restoreVolume() {
        if (fading) { fading = false; val v = volume; worker.execute { mpv?.set("volume", v.toString()) } }
    }

    private val ticker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "player-ticker").apply { isDaemon = true } }.apply {
        scheduleAtFixedRate({ runCatching { tick() }.onFailure { System.err.println("Player tick: $it") } }, 1, 1, java.util.concurrent.TimeUnit.SECONDS)
    }

    /** Every second: the sleep timer (the sound fades out over its last 30 s), and the countdown to the next video. */
    private fun tick() {
        val at = sleepAtMs
        if (at != null) {
            val left = at - System.currentTimeMillis()
            sleepLeftMs = left.coerceAtLeast(0)
            if (left <= 0) {
                sleepAtMs = null
                worker.execute { mpv?.set("pause", "yes") }
                restoreVolume()
                hint = "Sleep timer: paused"
            } else if (left <= 30_000 && playing) {
                fading = true
                val v = (volume * left / 30_000.0).toInt()
                worker.execute { mpv?.set("volume", v.toString()) }
            }
        }
        val next = upNext
        if (next != null && ended) {
            if (upNextInSec <= 1) { upNext = null; open(next) } else upNextInSec--
        }
    }

    /**
     * Tells YouTube how far this video has been watched, so it's in the account's watch history (and its red "watched" bar
     * and "continue watching" place), as SmartTube does: after 5 s of it, every 30 s while it plays, and ([force]) on pause,
     * at its end, and on leaving it. Not for live streams, nor without a signed-in account.
     */
    private fun reportHistory(force: Boolean = false) {
        val videoId = item?.videoId ?: return
        if (live || Engine.account == null || openedAt == 0L) return
        val now = System.currentTimeMillis()
        if (now - openedAt < 5_000) return // opened by mistake, or skipped straight away: not watched
        if (!force && now - historyAt < 30_000) return
        historyAt = now
        val sec = positionMs / 1000f
        historyWorker.execute {
            runCatching { runBlocking { Engine.service() }.mediaItemService.updateHistoryPosition(videoId, sec) }
                .onSuccess { System.err.println("History: $videoId watched to ${sec.toInt()}s") }
                .onFailure { System.err.println("History: couldn't report $videoId at ${sec.toInt()}s: $it") }
        }
    }

    /**
     * The stream ran out before the video's end: the download of its picture or sound broke off (the connection dropped, or
     * YouTube stopped answering), and mpv took the end of what came as the end of the video, so the sound stopped and
     * then the picture. Open it again from here, up to 3 times; true when it does.
     */
    private fun endedEarly(): Boolean {
        if (live || stream == null || durationMs <= 0 || positionMs >= durationMs - 5_000) return false
        System.err.println("Player: stream ended at ${positionMs / 1000}s of ${durationMs / 1000}s " +
            "(downloaded to ${stream?.bufferedUntilMs?.div(1000)}s, error: ${stream?.error}); " +
            if (earlyEnds < 3) "opening it again from there" else "giving up")
        if (earlyEnds >= 3) {
            playing = false
            brokeOff = true
            status = "The video stopped downloading at ${formatDuration(positionMs)}. Press play to try again."
            return true
        }
        earlyEnds++
        seekTo(positionMs)
        return true
    }

    /** This video played to its end: stop (sleep timer), or count down to the next one. */
    private fun onEnded() {
        if (sleepAtEnd) {
            sleepAtEnd = false
            hint = "Sleep timer: stopped at the end of the video"
            return
        }
        val next = Engagement.nextVideo
        if (Settings.autoplayNext && !live && next?.videoId != null) {
            upNextInSec = 5
            upNext = next
        }
    }

    fun playUpNextNow() { upNext?.let { upNext = null; open(it) } }
    fun cancelUpNext() { upNext = null }

    fun close() {
        reportHistory(force = true)
        generation++
        upNext = null
        segments = emptyList(); sponsorMarks = emptyList()
        Engagement.clear()
        // Stop mpv now, before the video panel (mpv's window) goes away with the player screen
        if (stream != null || live) mpvInstance?.takeIf { it.isAlive }?.commandAsync("stop")
        if (screenOff) turnScreenOff(false, resume = false) // the next video with its picture
        item = null
        fullscreen = false
        mini = false
        playing = false
        status = ""
        worker.execute { stopStream(); info = null }
    }
}
