package smarttube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.liskovsoft.mediaserviceinterfaces.RemoteControlService
import com.liskovsoft.mediaserviceinterfaces.data.Command
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The phone as a remote, as on SmartTube for TVs: the YouTube app on a phone links to RedTV with a TV code
 * (Settings > Watch on TV > Link with TV code), then casting a video plays it here, and the phone's play/pause,
 * seek bar and volume control this player. RedTV tells the phone what's playing, so its controls stay in step.
 */
object Remote {
    /** The code to type into the phone ("123 456 789 012"); null while it's being fetched. */
    var pairingCode by mutableStateOf<String?>(null)
        private set
    /** The phone connected now (its name), if any. */
    var connected by mutableStateOf<String?>(null)
        private set
    /** What phones see this computer as. */
    val screenName = "${windows.Platform.computerName() ?: if (windows.Platform.MAC) "Mac" else "Windows PC"} (RedTV)"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: io.reactivex.disposables.Disposable? = null
    private var reporter: Job? = null

    @Synchronized
    fun restart() {
        listener?.dispose(); listener = null
        reporter?.cancel(); reporter = null
        connected = null
        if (!Settings.phoneRemote) return
        scope.launch {
            val rc = Engine.service().remoteControlService
            if (pairingCode == null) fetchCode(rc)
            synchronized(this@Remote) {
                if (!Settings.phoneRemote || listener != null) return@launch
                listener = rc.commandObserve.subscribe(
                    { c -> javax.swing.SwingUtilities.invokeLater { onCommand(c) } },
                    { e -> System.err.println("Remote: listening stopped: $e") },
                )
            }
        }
        reporter = scope.launch { reportState() }
    }

    /** A new TV code (the old one keeps working for phones already linked). */
    fun newCode() {
        pairingCode = null
        scope.launch { fetchCode(Engine.service().remoteControlService) }
    }

    private fun fetchCode(rc: RemoteControlService) {
        pairingCode = runCatching { rc.pairingCode }.onFailure { System.err.println("Remote: no pairing code: $it") }.getOrNull()
            ?: "Couldn't get a code (try New code)"
    }

    /** On the UI thread: what the phone asked for. */
    private fun onCommand(c: Command) {
        System.err.println("Remote: command ${c.type} video=${c.videoId} t=${c.currentTimeMs} from ${c.deviceName}")
        when (c.type) {
            Command.TYPE_CONNECTED -> { connected = c.deviceName ?: "a phone"; Player.notice = "Phone connected: ${connected}" }
            Command.TYPE_DISCONNECTED -> { Player.notice = "Phone disconnected: ${connected ?: c.deviceName ?: ""}"; connected = null }
            Command.TYPE_OPEN_VIDEO, Command.TYPE_UPDATE_PLAYLIST -> {
                val id = c.videoId ?: return
                if (c.type == Command.TYPE_UPDATE_PLAYLIST && Player.item?.videoId == id) return
                Nav.focusRequest++
                Nav.openVideo(id, c.playlistId?.takeIf { it.isNotBlank() }, c.currentTimeMs.coerceAtLeast(0))
            }
            Command.TYPE_SEEK -> Player.seekTo(c.currentTimeMs)
            Command.TYPE_PLAY -> if (!Player.playing) Player.togglePause()
            Command.TYPE_PAUSE -> if (Player.playing) Player.togglePause()
            Command.TYPE_VOLUME -> if (c.volume >= 0) Player.changeVolume(c.volume)
            Command.TYPE_STOP -> Player.close()
            Command.TYPE_NEXT -> Engagement.nextVideo?.let { Player.open(it) }
            Command.TYPE_GET_STATE -> post(newVideo = true)
        }
    }

    /** Tell the phone what's playing: when the video, play/pause or position changes, and every 10 s while it plays. */
    private suspend fun reportState() {
        scope.launch {
            var lastVideo: String? = null
            snapshotFlow { Triple(Player.item?.videoId, Player.playing, Player.status.isEmpty()) }.distinctUntilChanged().collect { (id, _, _) ->
                post(newVideo = id != lastVideo)
                lastVideo = id
            }
        }
        while (true) {
            delay(10_000)
            if (connected != null && Player.playing) post(newVideo = false)
        }
    }

    private fun post(newVideo: Boolean) {
        if (connected == null) return
        val id = Player.item?.videoId
        val pos = Player.positionMs
        val dur = if (Player.live) -1 else Player.durationMs
        val state = if (Player.playing) RemoteControlService.STATE_PLAYING else RemoteControlService.STATE_PAUSED
        scope.launch {
            runCatching {
                val rc = Engine.service().remoteControlService
                if (id == null) rc.postStateChangeObserve(0, 0, -1).blockingSubscribe()
                else if (newVideo) rc.postStartPlayingObserve(id, pos, dur, state).blockingSubscribe()
                else rc.postStateChangeObserve(pos, dur, state).blockingSubscribe()
            }.onFailure { System.err.println("Remote: couldn't tell the phone: $it") }
        }
    }
}
