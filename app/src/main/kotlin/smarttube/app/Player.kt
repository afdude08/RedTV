package smarttube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import kotlinx.coroutines.runBlocking
import smarttube.player.SabrStream
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.log.LogLevel
import uk.co.caprica.vlcj.log.NativeLog
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.embedded.EmbeddedMediaPlayer
import java.awt.Canvas
import java.awt.Color
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.Executors

/**
 * The player inside the app window: SabrStream (SmartTube's SABR code + ffmpeg) -> VLC (libvlc, via vlcj)
 * drawing into [canvas]. Seeking or changing quality starts a new SabrStream at that position.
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
    var heights by mutableStateOf(listOf<Int>())
        private set
    var maxHeight by mutableIntStateOf(1080)
        private set
    var description by mutableStateOf("")
        private set
    var volume by mutableIntStateOf(100)
        private set
    var fullscreen by mutableStateOf(false)
    /** A short message for the browse screens (e.g. live streams), cleared by the UI. */
    var notice by mutableStateOf<String?>(null)

    /** VLC draws here; the player screen shows it. Clicks: pause; double-click: fullscreen. */
    val canvas: Canvas = Canvas().apply {
        background = Color.BLACK
        isFocusable = false
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) fullscreen = !fullscreen else if (e.clickCount == 1) togglePause()
            }
        })
    }

    /** All player work runs here, one step at a time, off the UI thread. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "player").apply { isDaemon = true } }
    @Volatile private var generation = 0
    private var info: MediaItemFormatInfo? = null
    private var stream: SabrStream? = null
    @Volatile private var offsetMs = 0L

    private val vlc: EmbeddedMediaPlayer? by lazy {
        if (!NativeDiscovery().discover()) return@lazy null
        val factory = MediaPlayerFactory(
            "--no-video-title-show", "--quiet",
            // Don't drop "late" frames when playback (re)starts: dropping reference frames smears the picture until the next keyframe
            "--no-avcodec-hurry-up", "--avcodec-skip-frame=0", "--avcodec-skip-idct=0", "--no-drop-late-frames", "--no-skip-frames",
        )
        // VLC's own warnings go to the app log (with -Dsmarttube.vlclog=debug, everything)
        vlcLog = factory.application().newLog().apply {
            setLevel(if (System.getProperty("smarttube.vlclog") == "debug") LogLevel.DEBUG else LogLevel.WARNING)
            addLogListener { level, module, _, _, _, _, _, message -> System.err.println("VLC $level $module: $message") }
        }
        factory.mediaPlayers().newEmbeddedMediaPlayer().apply {
            videoSurface().set(factory.videoSurfaces().newVideoSurface(canvas))
            input().enableKeyInputHandling(false)
            input().enableMouseInputHandling(false)
            events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun playing(mediaPlayer: MediaPlayer) { playing = true; status = "" }
                override fun paused(mediaPlayer: MediaPlayer) { playing = false }
                override fun stopped(mediaPlayer: MediaPlayer) { playing = false }
                override fun finished(mediaPlayer: MediaPlayer) { playing = false; ended = true }
                override fun error(mediaPlayer: MediaPlayer) { playing = false; status = "Playback error" }
                override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                    positionMs = offsetMs + newTime
                    stream?.let { bufferedMs = it.bufferedUntilMs }
                    logStats(mediaPlayer, newTime)
                }
            })
        }
    }

    private var vlcLog: NativeLog? = null
    private var lastStatsMs = 0L

    /** Every 5 s of playback: where VLC is, what's downloaded, and VLC's frame/audio counters. */
    private fun logStats(p: MediaPlayer, vlcTimeMs: Long) {
        val now = System.currentTimeMillis()
        if (now - lastStatsMs < 5_000) return
        lastStatsMs = now
        val st = p.media().info()?.statistics() ?: return
        System.err.println("PlayerStats t=${offsetMs + vlcTimeMs} buffered=${stream?.bufferedUntilMs} " +
            "decodedV=${st.decodedVideo()} shown=${st.picturesDisplayed()} lostPics=${st.picturesLost()} " +
            "decodedA=${st.decodedAudio()} playedA=${st.audioBuffersPlayed()} lostA=${st.audioBuffersLost()} " +
            "rate=${p.status().rate()} vouts=${p.status().videoOutputs()}")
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
        description = ""
        worker.execute {
            if (gen != generation) return@execute
            stopStream()
            try {
                if (vlc == null) { status = "VLC media player is needed to play videos (videolan.org)"; return@execute }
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

    /** On the worker: a new stream from [ms], handed to VLC. */
    private fun startAt(ms: Long, gen: Int) {
        val formatInfo = info ?: return
        stopStream()
        if (gen != generation) return
        val s = try {
            SabrStream(formatInfo, ms, maxHeight)
        } catch (e: Exception) {
            status = "Playback failed: ${e.message}"; return
        }
        stream = s
        offsetMs = ms
        positionMs = ms
        durationMs = s.durationMs
        heights = s.heights.filter { it >= 144 }
        description = s.description
        ended = false
        vlc?.media()?.play(s.url)
        vlc?.audio()?.setVolume(volume)
    }

    /** On the worker. */
    private fun stopStream() {
        vlc?.controls()?.stop()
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
        val p = vlc ?: return
        if (ended) { seekTo(0); return }
        worker.execute { p.controls().setPause(p.status().isPlaying) }
    }

    fun setQuality(height: Int) {
        if (height == maxHeight) return
        maxHeight = height
        seekTo(positionMs)
    }

    fun changeVolume(value: Int) {
        volume = value.coerceIn(0, 100)
        val v = volume
        worker.execute { vlc?.audio()?.setVolume(v) }
    }

    fun close() {
        generation++
        item = null
        fullscreen = false
        playing = false
        status = ""
        worker.execute { stopStream(); info = null }
    }
}
