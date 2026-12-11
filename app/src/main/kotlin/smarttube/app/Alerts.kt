package smarttube.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * New-video alerts: every 15 minutes while RedTV is open, look at the Subscriptions feed; a video that wasn't
 * there before shows a Windows notice ("New from <channel>"), and clicking it plays the video. YouTube's own
 * notifications list refuses the engine's request, so the feed is what's watched.
 * The videos already seen are kept in alerts-seen.txt, so starting the app again doesn't announce old ones.
 */
object Alerts {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val seenFile = File(android.content.Context.homeDir(), "alerts-seen.txt")
    private var tray: java.awt.TrayIcon? = null
    /** The video the last notice was about: clicking the notice plays it. */
    @Volatile private var lastVideo: String? = null

    @Synchronized
    fun restart() {
        job?.cancel()
        if (!Settings.newVideoAlerts) { removeTray(); return }
        // (macOS: notices go through Notification Center, see notifyMac; no tray icon)
        job = scope.launch {
            delay(60_000) // let the app start first
            while (true) {
                runCatching { check() }.onFailure { System.err.println("Alerts: check failed: $it") }
                delay(15 * 60_000)
            }
        }
    }

    private suspend fun check() {
        if (Engine.account == null) return
        val service = Engine.service()
        val items = service.contentService.subscriptionsObserve.blockingFirst(null)?.mediaItems.orEmpty()
            .filter { it.videoId != null && !it.isShorts && it.worthACard() }
        if (items.isEmpty()) return
        val seen = runCatching { seenFile.readLines().toSet() }.getOrDefault(emptySet())
        // Only what came out in the last day, so a video that just moved up the feed isn't news
        val fresh = if (seen.isEmpty()) emptyList()
            else items.filter { it.videoId !in seen && (it.ageSeconds() ?: Long.MAX_VALUE) <= 24 * 3600 }
        runCatching { seenFile.writeText((items.map { it.videoId!! } + seen).distinct().take(1000).joinToString("\n")) }
        if (fresh.isEmpty()) return
        val first = fresh.first()
        lastVideo = first.videoId
        val channel = (first.author ?: first.secondTitle?.toString())?.substringBefore(" • ")?.substringBefore(" · ")?.trim()
        if (fresh.size == 1) notify("New from ${channel ?: "a channel you follow"}", first.title ?: "")
        else notify("${fresh.size} new videos from your subscriptions", "${channel?.let { "$it: " } ?: ""}${first.title ?: ""}")
        System.err.println("Alerts: ${fresh.size} new: ${fresh.map { it.videoId }}")
    }

    private fun notify(title: String, text: String) {
        if (windows.Platform.MAC) { notifyMac(title, text); return }
        javax.swing.SwingUtilities.invokeLater {
            val icon = tray ?: runCatching { addTray() }.onFailure { System.err.println("Alerts: no tray: $it") }.getOrNull() ?: return@invokeLater
            icon.displayMessage(title, text, java.awt.TrayIcon.MessageType.INFO)
        }
    }

    /**
     * macOS: a notice from the system's Notification Center (no icon in the menu bar). Clicking it can't play the video
     * (macOS opens Script Editor for these), so it only tells: the video is at the top of Subscriptions.
     */
    private fun notifyMac(title: String, text: String) {
        fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        runCatching {
            ProcessBuilder("/usr/bin/osascript", "-e", "display notification ${quote(text)} with title ${quote(title)} subtitle \"RedTV\"")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        }.onFailure { System.err.println("Alerts: no notice: $it") }
    }

    /** The RedTV icon by the clock: needed for Windows to show the notices. Clicking it (or a notice) plays the video. */
    private fun addTray(): java.awt.TrayIcon? {
        if (!java.awt.SystemTray.isSupported()) return null
        val image = javax.imageio.ImageIO.read(Alerts::class.java.getResourceAsStream("/smarttube.png") ?: return null)
        val icon = java.awt.TrayIcon(image, "RedTV").apply {
            isImageAutoSize = true
            addActionListener {
                Nav.focusRequest++
                lastVideo?.let { Nav.openVideo(it, null, 0) }
            }
        }
        java.awt.SystemTray.getSystemTray().add(icon)
        tray = icon
        return icon
    }

    private fun removeTray() {
        val icon = tray ?: return
        tray = null
        javax.swing.SwingUtilities.invokeLater { runCatching { java.awt.SystemTray.getSystemTray().remove(icon) } }
    }
}
