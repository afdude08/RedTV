package smarttube.app

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * A live stream's HLS master playlist, one quality at a time.
 *
 * YouTube's live playlist lists a variant per quality and keeps the sound in separate audio renditions. mpv, handed the whole
 * playlist, opens only one variant (the best, without its sound, or with hls-bitrate=no the first). So the app reads the variants
 * itself and gives mpv a playlist with just the chosen one and its audio, served from 127.0.0.1.
 */
internal object LiveHls {
    class Variant(val quality: Int, val bandwidth: Long, val streamInf: String, val uri: String, val audioGroup: String?)
    class Master(val variants: List<Variant>, private val audio: Map<String, String>) {
        /** The playlist mpv gets: the variant and its audio rendition (both still YouTube's own URLs). */
        fun playlistFor(v: Variant): String = buildString {
            append("#EXTM3U\n#EXT-X-INDEPENDENT-SEGMENTS\n")
            v.audioGroup?.let { audio[it] }?.let { append(it).append('\n') }
            append(v.streamInf).append('\n').append(v.uri).append('\n')
        }

        /** The best variant at or under [maxQuality] (the lowest if all are above); for equal qualities the higher bitrate. */
        fun pick(maxQuality: Int): Variant =
            variants.filter { it.quality <= maxQuality }.maxWithOrNull(compareBy({ it.quality }, { it.bandwidth }))
                ?: variants.minWith(compareBy({ it.quality }, { -it.bandwidth }))
    }

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build()
    private val ATTR = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    /** Null when [url] isn't a master playlist with variants (mpv can then be handed [url] itself). */
    fun load(url: String): Master? {
        val response = http.send(HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) return null
        return parse(response.body(), URI(url))
    }

    fun parse(text: String, base: URI): Master? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val audio = mutableMapOf<String, String>()
        val variants = mutableListOf<Variant>()
        for ((i, line) in lines.withIndex()) {
            when {
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val a = attrs(line)
                    val uri = a["URI"] ?: continue
                    if (a["TYPE"] != "AUDIO") continue
                    val group = a["GROUP-ID"] ?: continue
                    // Absolute, since mpv reads the playlist from 127.0.0.1
                    audio.putIfAbsent(group, line.replace("URI=\"$uri\"", "URI=\"${base.resolve(uri)}\""))
                }
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    val uri = lines.getOrNull(i + 1)?.takeIf { !it.startsWith("#") } ?: continue
                    val a = attrs(line)
                    val (w, h) = a["RESOLUTION"]?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: continue
                    variants += Variant(
                        smarttube.player.SabrSession.quality(w, h), a["BANDWIDTH"]?.toLongOrNull() ?: 0,
                        line, base.resolve(uri).toString(), a["AUDIO"],
                    )
                }
            }
        }
        return if (variants.isEmpty()) null else Master(variants, audio)
    }

    private fun attrs(line: String): Map<String, String> =
        ATTR.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }

    // The playlist being played, served at a new path each time so mpv never reuses an old one
    @Volatile private var current = ""
    @Volatile private var serial = 0
    private val server: HttpServer by lazy {
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/live/") { ex ->
                val body = current.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            useDaemonThread(this)
            start()
        }
    }

    private fun useDaemonThread(s: HttpServer) {
        s.executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "live-hls").apply { isDaemon = true } }
    }

    /** The local URL mpv plays [playlist] from. */
    fun serve(playlist: String): String {
        current = playlist
        return "http://127.0.0.1:${server.address.port}/live/${++serial}.m3u8"
    }
}
