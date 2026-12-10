package smarttube.app

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** YouTube links: what one points to (a video, maybe at a time or in a playlist; a playlist; a channel). */
object Links {
    data class Target(
        val videoId: String? = null,
        val playlistId: String? = null,
        val startMs: Long = 0,
        val channelId: String? = null,
        /** A channel by name (@handle, /c/, /user/): its page, to find the channel's id. */
        val channelUrl: String? = null,
    )

    private val hosts = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "gaming.youtube.com",
        "youtu.be", "www.youtu.be", "youtube-nocookie.com", "www.youtube-nocookie.com",
    )
    private val videoIdPattern = Regex("^[A-Za-z0-9_-]{11}$")
    private fun videoId(s: String?) = s?.takeIf { videoIdPattern.matches(it) }

    /** The YouTube thing a link points to, or null if it isn't a YouTube link we can show (those go to the browser). */
    fun parse(raw: String): Target? {
        val text = raw.trim().removeSurrounding("\"")
        if (text.startsWith("vnd.youtube:")) return videoId(text.removePrefix("vnd.youtube:").trimStart('/').take(11))?.let { Target(it) }
        if (text.any { it.isWhitespace() }) return null
        val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in hosts) return null
        val query = (uri.rawQuery.orEmpty().split('&') + uri.rawFragment.orEmpty().split('&'))
            .mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { (k, v) -> k to URLDecoder.decode(v, Charsets.UTF_8) } }
            .toMap()
        val path = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val start = parseTime(query["t"] ?: query["start"] ?: query["time_continue"])
        val list = query["list"]?.takeIf { it.isNotBlank() }

        if (host.endsWith("youtu.be")) return videoId(path.firstOrNull())?.let { Target(it, list, start) }
        videoId(query["v"])?.let { return Target(it, list, start) }
        val first = path.firstOrNull()?.lowercase()
        return when {
            first in setOf("shorts", "live", "embed", "v", "e") -> videoId(path.getOrNull(1))?.let { Target(it, list, start) }
            first == "playlist" && list != null -> Target(playlistId = list)
            first == "watch" && list != null -> Target(playlistId = list)
            first == "channel" && path.size >= 2 -> Target(channelId = path[1])
            path.firstOrNull()?.startsWith("@") == true -> Target(channelUrl = "https://www.youtube.com/${path[0]}")
            (first == "c" || first == "user") && path.size >= 2 -> Target(channelUrl = "https://www.youtube.com/$first/${path[1]}")
            else -> null // the home page, search, account pages...: the browser shows those
        }
    }

    /** "90", "90s", "1m30s", "1h2m3s" -> ms. */
    private fun parseTime(t: String?): Long {
        if (t.isNullOrBlank()) return 0
        t.toLongOrNull()?.let { return it * 1000 }
        var sec = 0L
        Regex("(\\d+)([hms])").findAll(t.lowercase()).forEach { m ->
            val n = m.groupValues[1].toLong()
            sec += when (m.groupValues[2]) { "h" -> n * 3600; "m" -> n * 60; else -> n }
        }
        return sec * 1000
    }

    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()

    /** A channel's page (https://www.youtube.com/@name) -> its id and name, read from the page. */
    fun resolveChannel(url: String): Pair<String, String?>? = runCatching {
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(15))
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .GET().build()
        val html = http.send(req, HttpResponse.BodyHandlers.ofString()).body()
        val id = Regex("\"externalId\":\"(UC[A-Za-z0-9_-]{22})\"").find(html)?.groupValues?.get(1)
            ?: Regex("<link rel=\"canonical\" href=\"https://www\\.youtube\\.com/channel/(UC[A-Za-z0-9_-]{22})\"").find(html)?.groupValues?.get(1)
            ?: return@runCatching null
        val name = Regex("<meta property=\"og:title\" content=\"([^\"]*)\"").find(html)?.groupValues?.get(1)
            ?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&#39;", "'")
        id to name
    }.getOrNull()
}

/**
 * One SmartTube at a time: a link clicked while it's open goes to the open window instead of starting another.
 * The open app listens on a loopback port (written to a file in its data folder); a new one sends it the link and quits.
 */
object Instance {
    private val portFile = File(android.content.Context.homeDir(), "instance.port")

    /** True if a running SmartTube took [link] (or was just brought to the front, for no link). */
    fun handOff(link: String?): Boolean {
        val port = runCatching { portFile.readText().trim().toInt() }.getOrNull() ?: return false
        return runCatching {
            java.net.Socket().use { s ->
                s.connect(java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), 1500)
                s.getOutputStream().write(((link ?: "") + "\n").toByteArray())
                s.getOutputStream().flush()
                s.getInputStream().read() // wait for the answer, so this one doesn't quit before the other has it
            }
            true
        }.getOrDefault(false)
    }

    /** In the app that stays: take links from new ones. [onLink] runs on a background thread (null = just come to the front). */
    fun listen(onLink: (String?) -> Unit) {
        val server = runCatching {
            java.net.ServerSocket(0, 10, java.net.InetAddress.getLoopbackAddress())
        }.getOrNull() ?: return
        runCatching { portFile.parentFile.mkdirs(); portFile.writeText(server.localPort.toString()) }
        Thread({
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    s.use {
                        it.soTimeout = 3000
                        val line = it.getInputStream().bufferedReader().readLine()?.trim().orEmpty()
                        it.getOutputStream().write(1)
                        // Only YouTube links
                        onLink(line.takeIf { l -> Links.parse(l) != null })
                    }
                }
            }
        }, "instance-listener").apply { isDaemon = true; start() }
    }
}
