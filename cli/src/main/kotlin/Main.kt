package smarttube.cli

import android.content.Context
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.system.exitProcess

/**
 * Step 1 proof: SmartTube's own engine (MediaServiceCore), running on Windows.
 *
 *   smarttube-cli search <words>         search YouTube, list results
 *   smarttube-cli formats <videoId>      resolve playable streams and check one downloads
 *   smarttube-cli play <videoId>         same, then play it with ffplay (DASH manifest)
 *   smarttube-cli                        search "smarttube", then check the first result's streams
 */
fun main(args: Array<String>) {
    val context = Context()
    GlobalPreferences.instance(context)
    println("SmartTube engine on Windows - data folder: ${Context.homeDir()}")

    val service = YouTubeServiceManager.instance()
    val cmd = args.getOrNull(0) ?: "demo"
    val rest = args.drop(1).joinToString(" ")

    val ok = when (cmd) {
        "search" -> search(service, rest.ifBlank { "smarttube" }) != null
        "formats" -> formats(service, rest, play = false)
        "play" -> formats(service, rest, play = true)
        "demo" -> search(service, "smarttube")?.let { formats(service, it.videoId, play = false) } ?: false
        else -> { println("Unknown command: $cmd"); false }
    }
    exitProcess(if (ok) 0 else 1)
}

private fun search(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, query: String): MediaItem? {
    println("\n== Search: \"$query\"")
    val started = System.currentTimeMillis()
    val groups = service.contentService.getSearchObserve(query).blockingFirst()
    val videos = groups.flatMap { it.mediaItems ?: emptyList() }.filter { !it.videoId.isNullOrEmpty() }
    println("   ${videos.size} videos in ${System.currentTimeMillis() - started} ms")
    videos.take(10).forEachIndexed { i, v ->
        println("   ${i + 1}. [${v.videoId}] ${v.title}  -  ${v.author ?: ""}")
    }
    if (videos.isEmpty()) println("   FAILED: no results")
    return videos.firstOrNull()
}

private fun formats(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, videoId: String, play: Boolean): Boolean {
    if (videoId.isBlank()) { println("Give a video id"); return false }
    println("\n== Streams for $videoId")
    val started = System.currentTimeMillis()
    val info = service.mediaItemService.getFormatInfo(videoId)
    if (info == null) { println("   FAILED: no format info"); return false }
    println("   \"${info.title}\" by ${info.author}, ${info.lengthSeconds}s  (${System.currentTimeMillis() - started} ms)")
    println("   live=${info.isLive}  dash=${info.containsDashFormats()}  hls=${info.containsHlsUrl()}  sabr=${info.containsSabrFormats()}  urls=${info.containsUrlFormats()}")

    val adaptive = info.adaptiveFormats ?: emptyList()
    val video = adaptive.filter { it.mimeType?.startsWith("video") == true }.sortedByDescending { it.height }
    val audio = adaptive.filter { it.mimeType?.startsWith("audio") == true }.sortedByDescending { it.bitrate?.toLongOrNull() ?: 0 }
    println("   ${video.size} video formats, ${audio.size} audio formats, ${info.urlFormats?.size ?: 0} muxed")
    video.distinctBy { it.qualityLabel }.take(8).forEach {
        println("     video ${it.qualityLabel?.padEnd(8)} itag ${it.iTag?.padEnd(4)} ${it.mimeType}")
    }
    audio.take(3).forEach { println("     audio itag ${it.iTag?.padEnd(4)} ${it.bitrate} bps ${it.mimeType}") }

    // The real test: does YouTube actually hand over the bytes? (needs a solved signature/n-param + PoToken)
    if (info.containsSabrFormats())
        println("   Adaptive formats are SABR (YouTube's server-driven streaming): played by SmartTube's own SABR player, not plain URLs")
    val muxed = info.urlFormats?.firstOrNull { !it.url.isNullOrEmpty() }
    muxed?.let { println("     muxed ${it.qualityLabel?.padEnd(8)} itag ${it.iTag?.padEnd(4)} ${it.mimeType}") }
    val sample = video.firstOrNull { it.height in 1..1080 && !it.url.isNullOrEmpty() }?.url
        ?: muxed?.url ?: info.hlsManifestUrl
    if (sample == null) { println("   FAILED: no stream URL"); return false }
    val n = Regex("[?&]n=([^&]+)").find(sample)?.groupValues?.get(1)
    println("   Signed URL ready (n-challenge ${if (n != null) "solved -> $n" else "not needed"})")
    val status = probe(sample)
    val okStream = status == 200 || status == 206
    println("   Stream download check: HTTP $status ${if (okStream) "- OK, video bytes received" else "- BLOCKED"}")

    if (play && okStream) playWithFfplay(info)
    return okStream
}

private fun probe(url: String): Int = try {
    val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build()
    val req = HttpRequest.newBuilder(URI(url)).header("Range", "bytes=0-65535").timeout(Duration.ofSeconds(20)).GET().build()
    client.send(req, HttpResponse.BodyHandlers.discarding()).statusCode()
} catch (e: Exception) {
    println("   probe error: ${e.message}"); -1
}

private fun playWithFfplay(info: com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo) {
    val input = when {
        info.containsDashFormats() && !info.containsSabrFormats() -> File.createTempFile("smarttube", ".mpd").also { f ->
            info.createMpdStream().use { s -> f.outputStream().use { s.copyTo(it) } }
        }.absolutePath
        info.containsHlsUrl() -> info.hlsManifestUrl
        else -> info.urlFormats?.firstOrNull()?.url
    } ?: return println("   nothing to play")
    println("   Playing with ffplay (close the window to quit)...")
    ProcessBuilder("ffplay", "-hide_banner", "-loglevel", "error", "-window_title", info.title ?: "SmartTube",
        "-protocol_whitelist", "file,http,https,tcp,tls,crypto", input)
        .inheritIO().start().waitFor()
}
