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
 *   smarttube-cli sabr <videoId> [sec] [maxHeight]   fetch the first [sec] seconds over SABR into build/sabr-test
 *   smarttube-cli signin                 sign in with a YouTube account (code at yt.be/activate)
 *   smarttube-cli account / signout      show / remove the signed-in account
 *   smarttube-cli                        search "smarttube", then check the first result's streams
 */
fun main(args: Array<String>) {
    val context = Context()
    GlobalPreferences.instance(context)
    println("SmartTube engine on Windows - data folder: ${Context.homeDir()}")

    val service = YouTubeServiceManager.instance()
    awaitSavedAccount(service)
    val cmd = args.getOrNull(0) ?: "demo"
    val rest = args.drop(1).joinToString(" ")

    val ok = when (cmd) {
        "search" -> search(service, rest.ifBlank { "smarttube" }) != null
        "formats" -> formats(service, rest, play = false)
        "play" -> formats(service, rest, play = true)
        "paced" -> pacedTest(service, args.getOrNull(1) ?: "", args.getOrNull(2)?.toDoubleOrNull() ?: 1.0, args.getOrNull(3)?.toLongOrNull() ?: 0)
        "mux" -> muxTest(service, args.getOrNull(1) ?: "", args.getOrNull(2)?.toIntOrNull() ?: 30)
        "sabr" -> sabrTest(service, args.getOrNull(1) ?: "", args.getOrNull(2)?.toIntOrNull() ?: 20, args.getOrNull(3)?.toIntOrNull() ?: 1080)
        "clients" -> clientsTest(args.getOrNull(1) ?: "")
        "rawnext" -> rawNext(service, args.getOrNull(1) ?: "", args.getOrNull(2) ?: "TV")
        "channel" -> channelTest(service, args.getOrNull(1) ?: "")
        "playlists" -> service.contentService.getSearchObserve(rest).blockingFirst().flatMap { it.mediaItems.orEmpty() }
            .filter { it.playlistId != null }.take(5)
            .forEach { println("${it.title} | list=${it.playlistId} | key=${it.reloadPageKey} | type=${it.type}") }.let { true }
        "group" -> service.contentService.getGroupObserve(args.getOrNull(1) ?: "").blockingFirst().let { g ->
            println("${g.title}: ${g.mediaItems?.size} items, e.g. ${g.mediaItems?.firstOrNull()?.title} [${g.mediaItems?.firstOrNull()?.videoId}]"); true }
        // filtered <options number> <query>: the search code sent and the first results (length, age)
        "filtered" -> {
            val opts = args.getOrNull(1)?.toIntOrNull() ?: 0
            val q = args.drop(2).joinToString(" ")
            println("   " + Regex("\"params\":\"[^\"]*\"").find(com.liskovsoft.youtubeapi.search.SearchApiHelper.getSearchQuery(q, opts))?.value)
            service.contentService.getSearchObserve(q, opts).blockingFirst().flatMap { it.mediaItems.orEmpty() }.take(8)
                .forEach { println("   ${it.durationMs / 1000}s  ${it.isShorts}  ${it.title}  |  ${it.secondTitle}") }
            true
        }
        // more <query>: the second page of results (what loads on scrolling): each one's info line
        "more" -> {
            val opts = args.getOrNull(1)?.toIntOrNull()
            val q = if (opts != null) args.drop(2).joinToString(" ") else rest
            val g = service.contentService.getSearchObserve(q, opts ?: 0).blockingFirst().first()
            val next = service.contentService.continueGroupObserve(g).blockingFirst()
            next.mediaItems.orEmpty().take(6).forEach { println("   author=${it.author}  |  second=${it.secondTitle}  |  ch=${it.channelId}") }
            true
        }
        // groups <options> <query>: every group of the first page, and its items without an info line
        "groups" -> {
            val opts = args.getOrNull(1)?.toIntOrNull() ?: 0
            service.contentService.getSearchObserve(args.drop(2).joinToString(" "), opts).blockingFirst().forEach { g ->
                val items = g.mediaItems.orEmpty()
                println("   GROUP '${g.title}' type=${g.type}: ${items.size} items, ${items.count { it.secondTitle.isNullOrBlank() }} without info")
                items.filter { it.secondTitle.isNullOrBlank() }.take(4).forEach { println("      - ${it.title} | video=${it.videoId} list=${it.playlistId} ch=${it.channelId} type=${it.type} dur=${it.durationMs}") }
            }
            true
        }
        // find <text>: Home and Music cards whose title has the text, with what kind of card each is
        "find" -> {
            for ((where, obs) in listOf("home" to service.contentService.homeObserve, "music" to service.contentService.musicObserve))
                runCatching { obs.blockingIterable().flatten() }.getOrDefault(emptyList()).forEach { g ->
                    g.mediaItems.orEmpty().filter { it.title.orEmpty().contains(rest, true) || it.author.orEmpty().contains(rest, true) }.forEach {
                        println("   $where/'${g.title}': ${it.title} | type=${it.type} video=${it.videoId} list=${it.playlistId} ch=${it.channelId} author=${it.author}")
                    }
                }
            true
        }
        // tryclients <continuation>: which YouTube client interfaces take the TV sign-in for reading comments (status, size, has reply params)
        "tryclients" -> {
            com.liskovsoft.youtubeapi.service.YouTubeSignInService.instance().checkAuth()
            val auth = YouTubeSignInAuth.header()
            println("   signed in: ${auth != null}")
            val http = java.net.http.HttpClient.newHttpClient()
            for ((name, ver) in listOf("WEB" to "2.20250101.00.00", "MWEB" to "2.20250101.01.00", "ANDROID" to "19.44.38", "IOS" to "19.45.4", "TVHTML5" to "7.20250101.10.00")) {
                val body = """{"context":{"client":{"clientName":"$name","clientVersion":"$ver","hl":"en","gl":"US"}},"continuation":"${args.getOrNull(1)}"}"""
                val req = java.net.http.HttpRequest.newBuilder(java.net.URI("https://www.youtube.com/youtubei/v1/next?prettyPrint=false"))
                    .header("Content-Type", "application/json").header("Authorization", auth ?: "")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build()
                val res = http.send(req, java.net.http.HttpResponse.BodyHandlers.ofString())
                val text = res.body()
                java.io.File("build/try-$name.json").writeText(text)
                println("   $name: ${res.statusCode()} ${text.length} bytes, replyParams=${text.contains("createReplyParams")}, signInModal=${text.contains("Sign in to continue")}, err=${Regex("\"message\":\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)}")
            }
            true
        }
        // dataapi: what the sign-in's token is allowed (its scopes) and whether the YouTube Data API takes it (a read only)
        "dataapi" -> {
            com.liskovsoft.youtubeapi.service.YouTubeSignInService.instance().checkAuth()
            val auth = YouTubeSignInAuth.header() ?: ""
            val http = java.net.http.HttpClient.newHttpClient()
            fun get(url: String, withAuth: Boolean) = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI(url))
                .apply { if (withAuth) header("Authorization", auth) }.GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString())
            val info = get("https://oauth2.googleapis.com/tokeninfo?access_token=${auth.substringAfter(' ')}", false)
            println("   tokeninfo ${info.statusCode()}: " + Regex("\"(scope|azp|expires_in)\":\\s*\"([^\"]+)\"").findAll(info.body()).joinToString("; ") { "${it.groupValues[1]}=${it.groupValues[2]}" })
            val r = get("https://www.googleapis.com/youtube/v3/commentThreads?part=snippet&videoId=dQw4w9WgXcQ&maxResults=1", true)
            println("   commentThreads ${r.statusCode()}: ${r.body().take(400).replace("\n", " ")}")
            true
        }
        // tvreply: does the TV interface take a reply at all? Sent to a made-up video and comment, so nothing can be posted
        "tvreply" -> {
            com.liskovsoft.youtubeapi.service.YouTubeSignInService.instance().checkAuth()
            val auth = YouTubeSignInAuth.header() ?: ""
            fun pb(field: Int, s: String) = byteArrayOf(((field shl 3) or 2).toByte(), s.length.toByte()) + s.toByteArray()
            val params = java.util.Base64.getUrlEncoder().encodeToString(pb(2, "zzzzzzzzzzz") + pb(4, "UgzNOTAREALCOMMENTxxxxxxxx") + byteArrayOf(0x2a, 2, 8, 0))
            val http = java.net.http.HttpClient.newHttpClient()
            for (path in listOf("comment/create_comment_reply", "comment/create_comment")) {
                val field = if (path.endsWith("reply")) "createReplyParams" else "createCommentParams"
                val body = """{"context":{"client":{"clientName":"TVHTML5","clientVersion":"7.20250101.10.00","hl":"en","gl":"US"}},"$field":"$params","commentText":"test"}"""
                val res = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI("https://www.youtube.com/youtubei/v1/$path?prettyPrint=false"))
                    .header("Content-Type", "application/json").header("Authorization", auth)
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build(), java.net.http.HttpResponse.BodyHandlers.ofString())
                println("   $path: ${res.statusCode()} ${res.body().take(300)}")
            }
            true
        }
        // watched <videoId> <seconds>: report watching it to that point (what the app does while playing), as YouTube history
        "watched" -> {
            val id = args.getOrNull(1) ?: ""
            service.mediaItemService.updateHistoryPosition(id, args.getOrNull(2)?.toFloatOrNull() ?: 30f)
            println("   reported $id"); true
        }
        // thread <videoId> <text>: the top comment containing the text, and all its replies as YouTube has them now
        "thread" -> {
            val md = service.mediaItemService.getMetadataObserve(args.getOrNull(1) ?: "").blockingFirst()
            val want = args.drop(2).joinToString(" ")
            var key: String? = md.commentsKey
            var top: com.liskovsoft.mediaserviceinterfaces.data.CommentItem? = null
            var pages = 0
            while (top == null && key != null && pages++ < 10) {
                val g = service.commentsService.getCommentsObserve(key).blockingFirst()
                top = g.comments.orEmpty().firstOrNull { it.message.orEmpty().contains(want, true) }
                key = g.nextCommentsKey
            }
            println("   top: ${top?.authorName}: ${top?.message} (${top?.replyCount})")
            var rk = top?.nestedCommentsKey
            var n = 0
            while (rk != null && n++ < 10) {
                val g = service.commentsService.getCommentsObserve(rk).blockingFirst()
                g.comments.orEmpty().forEach { println("     - ${it.authorName} (${it.publishedDate}): ${it.message}") }
                rk = g.nextCommentsKey?.takeIf { it != rk && g.comments.orEmpty().isNotEmpty() }
            }
            true
        }
        "history" -> service.contentService.historyObserve.blockingFirst().mediaItems.orEmpty().take(12)
            .forEach { println("   [${it.videoId}] ${it.title}  (${it.durationMs / 1000}s)") }.let { true }
        "pair" -> {
            val rc = service.remoteControlService
            println("Pairing code: " + rc.pairingCode)
            val secs = args.getOrNull(1)?.toLongOrNull() ?: 0
            if (secs > 0) {
                val d = rc.commandObserve.subscribe({ c -> println("  command type=${c.type} video=${c.videoId} t=${c.currentTimeMs} device=${c.deviceName}") }, { println("  error: $it") })
                Thread.sleep(secs * 1000); d.dispose()
            }
            true
        }
        "notifications" -> service.notificationsService.notificationItems?.mediaItems.orEmpty().take(10)
            .forEach { println("   [${it.videoId}] ${it.title} | ${it.secondTitle}") }.let { true }
        "dearrow" -> service.mediaItemService.getDeArrowDataObserve(args.drop(1)).blockingIterable()
            .forEach { println("   ${it.videoId}: ${it.title} | ${it.thumbnailUrl}") }.let { true }
        "plinfo" -> service.mediaItemService.getPlaylistsInfo(args.getOrNull(1) ?: "").orEmpty()
            .forEach { println("   [${it.playlistId}] ${it.title} selected=${it.isSelected} size=${it.size}") }.let { true }
        "accounts" -> service.signInService.accounts.orEmpty()
            .forEach { println("   ${it.id} ${it.name} selected=${it.isSelected}") }.let { true }
        "chat" -> {
            val arg = args.drop(1).joinToString(" ")
            val vid = if (arg.length == 11 && ' ' !in arg) arg else service.contentService.getSearchObserve(arg, 4096).blockingFirst()
                .flatMap { it.mediaItems.orEmpty() }.first { it.isLive }.also { println("live: [${it.videoId}] ${it.title}") }.videoId
            val md = service.mediaItemService.getMetadata(vid)
            println("live=${md?.isLive} chatKey=${md?.liveChatKey?.take(40)}")
            md?.liveChatKey?.let { key ->
                val d = service.liveChatService.openLiveChatObserve(key).subscribe({ c -> println("  ${c.authorName}: ${c.message}") }, { println("  error: $it") })
                Thread.sleep(15_000); d.dispose()
            }
            true
        }
        "signin" -> signIn(service)
        "account" -> showAccount(service)
        "signout" -> signOut(service)
        "demo" -> search(service, "smarttube")?.let { formats(service, it.videoId, play = false) } ?: false
        else -> { println("Unknown command: $cmd"); false }
    }
    exitProcess(if (ok) 0 else 1)
}

/** What the engine gives for a channel: its home rows, its sort options (and their first pages), its uploads group. */
private fun channelTest(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, channelId: String): Boolean {
    val cs = service.contentService
    println("== Channel $channelId: home rows")
    runCatching { cs.getChannelObserve(channelId).blockingFirst() }.onFailure { println("   failed: $it") }.getOrNull()
        ?.forEach { g -> println("   ${g.title}: ${g.mediaItems?.size ?: 0} items, type ${g.type}, next=${g.nextPageKey != null}") }
    println("== Sorting options")
    runCatching { cs.getChannelSortingOptionsObserve(channelId).blockingFirst() }.onFailure { println("   failed: $it") }.getOrNull()
        ?.forEach { g ->
            val page = runCatching { cs.continueGroupObserve(g).blockingFirst() }.getOrNull()
            println("   ${g.title}: first page ${page?.mediaItems?.size ?: 0} items, e.g. ${page?.mediaItems?.firstOrNull()?.title}, next=${page?.nextPageKey != null}")
        }
    println("== Uploads (getGroupObserve)")
    val item = com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem().apply { setChannelId(channelId) }
    runCatching { cs.getGroupObserve(item).blockingFirst() }.onFailure { println("   failed: $it") }.getOrNull()
        ?.let { g -> println("   ${g.title}: ${g.mediaItems?.size ?: 0} items, e.g. ${g.mediaItems?.firstOrNull()?.title}, next=${g.nextPageKey != null}") }
    return true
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

    if (play && info.containsSabrFormats()) {
        val title = info.title ?: runCatching { service.mediaItemService.getMetadata(videoId)?.title }.getOrNull() ?: videoId
        println("\n== Playing \"$title\" (close the window to stop)")
        val record = System.getProperty("smarttube.record")?.let { File(it) }
        val start = (System.getProperty("smarttube.start")?.toLongOrNull() ?: 0) * 1000
        return smarttube.player.SabrPlayer(info, title).play(recordTo = record, startMs = start)
    }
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

private fun sabrTest(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, videoId: String, seconds: Int, maxHeight: Int): Boolean {
    if (videoId.isBlank()) { println("Give a video id"); return false }
    println("\n== SABR test for $videoId: first ${seconds}s, up to ${maxHeight}p")
    val info = service.mediaItemService.getFormatInfo(videoId) ?: return false.also { println("   FAILED: no format info") }
    if (!info.containsSabrFormats()) println("   (this video isn't SABR; trying anyway)")

    val session = smarttube.player.SabrSession(info)
    val video = session.pickVideo(maxHeight, "avc1") ?: return false.also { println("   FAILED: no video format") }
    val audio = session.pickAudio() ?: return false.also { println("   FAILED: no audio format") }
    println("   video: ${video.height}p${video.frameRate.toInt()} ${video.codecs} (${video.id})   audio: ${audio.codecs} ${audio.bitrate / 1000} kbps (${audio.id})")

    val dir = File("build/sabr-test").apply { mkdirs() }
    fun ext(f: com.google.android.exoplayer2.Format) = if (f.containerMimeType?.contains("webm") == true) "webm" else "mp4"
    val vFile = File(dir, "video.${ext(video)}"); val aFile = File(dir, "audio.${ext(audio)}")
    val loaders = listOf(
        session.loader(com.google.android.exoplayer2.C.TRACK_TYPE_VIDEO, video, vFile.outputStream().buffered()),
        session.loader(com.google.android.exoplayer2.C.TRACK_TYPE_AUDIO, audio, aFile.outputStream().buffered()),
    )
    val started = System.currentTimeMillis()
    val threads = loaders.map { Thread(it, "sabr-" + it.format.id).apply { start() } }
    while (threads.any { it.isAlive } && System.currentTimeMillis() - started < 120_000) {
        Thread.sleep(500)
        if (loaders.all { it.bufferedUntilMs >= seconds * 1000L || it.finished || it.error != null }) break
    }
    loaders.forEach { it.stop() }
    threads.forEach { it.join(20_000) }

    val took = (System.currentTimeMillis() - started) / 1000.0
    loaders.forEach { l ->
        println("   ${if (l.format.height > 0) "video" else "audio"}: ${l.bytesWritten / 1024} KB, up to ${l.bufferedUntilMs / 1000}s${l.error?.let { "  ERROR ${it.javaClass.simpleName}: ${it.message}" } ?: ""}")
    }
    println("   took ${"%.1f".format(took)}s; files: ${vFile.absolutePath}, ${aFile.absolutePath}")
    return loaders.all { it.error == null && it.bytesWritten > 0 }
}

/**
 * Reads SabrStream's joined output at [rate] x playback speed (as a player would, with ffmpeg -readrate) into
 * build/sabr-test/paced.mkv, printing how far each part got every 5 s: for finding where a track stops.
 */
private fun pacedTest(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, videoId: String, rate: Double, startSec: Long): Boolean {
    val info = service.mediaItemService.getFormatInfo(videoId) ?: return false.also { println("   FAILED: no format info") }
    val s = smarttube.player.SabrStream(info, startSec * 1000)
    println("   ${s.description}, ${s.durationMs / 1000}s, read at ${rate}x")
    val out = File("build/sabr-test/paced.mkv").apply { parentFile.mkdirs() }
    val ffmpeg = smarttube.player.SabrStream.findTool("ffmpeg") ?: return false
    val p = ProcessBuilder(ffmpeg, "-hide_banner", "-loglevel", "warning", "-readrate", rate.toString(), "-i", s.url,
        "-c", "copy", "-y", out.absolutePath).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
    val started = System.currentTimeMillis()
    while (p.isAlive) {
        Thread.sleep(5_000)
        println("   [${(System.currentTimeMillis() - started) / 1000}s] downloaded to ${s.bufferedUntilMs / 1000}s" + (s.error?.let { "  ERROR $it" } ?: ""))
    }
    s.close()
    println("   ffmpeg exit ${p.exitValue()}; ${out.length() / 1024} KB -> ${out.absolutePath}")
    return true
}

/** Saves SabrStream's joined output as-is (what the app's player reads) for [seconds] of wall time. */
private fun muxTest(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, videoId: String, seconds: Int): Boolean {
    val info = service.mediaItemService.getFormatInfo(videoId) ?: return false.also { println("   FAILED: no format info") }
    val s = smarttube.player.SabrStream(info)
    println("   ${s.description}")
    val out = File("build/sabr-test/mux.mkv").apply { parentFile.mkdirs() }
    val started = System.currentTimeMillis()
    out.outputStream().use { o ->
        val buf = ByteArray(1 shl 16)
        while (System.currentTimeMillis() - started < seconds * 1000L) {
            val n = s.output.read(buf); if (n < 0) break
            o.write(buf, 0, n)
        }
    }
    s.close()
    println("   ${out.length() / 1024} KB in ${(System.currentTimeMillis() - started) / 1000}s -> ${out.absolutePath}")
    return true
}

private fun showAccount(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager): Boolean {
    val signIn = service.signInService
    val account = signIn.selectedAccount
    if (account == null) println("\nNot signed in") else println("\nSigned in as: ${account.name ?: "?"} ${account.email ?: ""}".trimEnd())
    return true
}

private fun signIn(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager): Boolean {
    println("\n== Sign in")
    try {
        service.signInService.signInObserve().blockingForEach { code ->
            println("   1. On your phone or computer, open:  https://yt.be/activate")
            println("   2. Enter this code:  $code")
            println("   3. Pick your Google account and allow access.")
            println("   Waiting for you to finish (the code expires in a few minutes)...")
        }
    } catch (e: Exception) {
        println("   FAILED: ${e.message}")
        return false
    }
    // The account list is filled in after the token is saved
    repeat(20) {
        if (service.signInService.selectedAccount != null) return showAccount(service)
        Thread.sleep(500)
    }
    println("   Signed in (account details not loaded yet)")
    return true
}

private fun signOut(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager): Boolean {
    val signIn = service.signInService
    val accounts = signIn.accounts ?: emptyList()
    accounts.forEach { signIn.removeAccount(it) }
    println("\nSigned out (${accounts.size} account(s) removed from this PC)")
    return true
}

/** The engine loads a saved account on a background thread at startup: wait for it, so requests go out signed in. */
private fun awaitSavedAccount(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager) {
    val saved = File(Context.homeDir(), "files/global_prefs/media_service_account_data")
    if (!saved.isFile || saved.length() == 0L) return
    val deadline = System.currentTimeMillis() + 10_000
    while (service.signInService.selectedAccount == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
}


/** Diagnostic: what each player client returns for one video (live streams need an HLS or DASH manifest). */
private fun clientsTest(videoId: String): Boolean {
    val svc = com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService.instance()
    val cls = Class.forName("com.liskovsoft.youtubeapi.common.helpers.AppClient")
    val get = svc.javaClass.getMethod("getVideoInfo", cls, String::class.java, String::class.java)
    for (c in cls.enumConstants) {
        val r = try { get.invoke(svc, c, videoId, null) as com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo? } catch (e: Throwable) { println("   $c: ${e.javaClass.simpleName} ${e.message}"); continue }
        if (r == null) { println("   $c: null"); continue }
        println("   $c: status=${r.playabilityStatusName} reason=${r.playabilityReason} live=${r.isLive} hls=${r.hlsManifestUrl != null} dash=${r.dashManifestUrl != null} adaptive=${r.adaptiveFormats?.size ?: 0} sabr=${r.serverAbrStreamingUrl != null}")
        if (System.getenv("SHOW_HLS") != null && r.hlsManifestUrl != null) println("     HLS ${r.hlsManifestUrl}")
    }
    return true
}


interface RawApi {
    @retrofit2.http.Headers("Content-Type: application/json")
    @retrofit2.http.POST("https://www.youtube.com/youtubei/v1/next")
    fun next(@retrofit2.http.Body body: String): retrofit2.Call<com.google.gson.JsonObject?>
}

/** Diagnostic: the raw comments answer for a video (as the engine asks for it), saved to build/rawnext-<client>.json. */
private fun rawNext(service: com.liskovsoft.mediaserviceinterfaces.ServiceManager, videoId: String, client: String): Boolean {
    val api = com.liskovsoft.googlecommon.common.helpers.RetrofitHelper.buildRetrofit(
        com.liskovsoft.googlecommon.common.converters.gson.GsonConverterFactory.create()).create(RawApi::class.java)
    val ph = com.liskovsoft.youtubeapi.common.helpers.PostDataHelper::class.java
    com.liskovsoft.youtubeapi.service.YouTubeSignInService.instance().checkAuth()
    val body = if (client == "TVW") {
        com.liskovsoft.youtubeapi.common.helpers.PostDataHelper.createQueryTV("\"videoId\":\"$videoId\"")
    } else if (client == "TV") {
        val meta = service.mediaItemService.getMetadataObserve(videoId).blockingFirst()
        println("   commentsKey=${meta.commentsKey?.take(40)} count=${meta.commentsCount} newest=${meta.newestCommentsKey?.take(20)}")
        com.liskovsoft.youtubeapi.common.helpers.PostDataHelper.createQueryTV("\"continuation\":\"${meta.commentsKey}\"")
    } else if (videoId.length > 20) { // a continuation token
        com.liskovsoft.youtubeapi.common.helpers.PostDataHelper.createQueryWeb("\"continuation\":\"$videoId\"")
    } else {
        com.liskovsoft.youtubeapi.common.helpers.PostDataHelper.createQueryWeb("\"videoId\":\"$videoId\"")
    }
    val json = com.liskovsoft.googlecommon.common.helpers.RetrofitHelper.get(api.next(body))
    val out = java.io.File("build/rawnext-$client-${videoId.take(11)}.json")
    out.writeText(com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(json))
    println("   saved ${out.absolutePath} (${out.length()} bytes)")
    return json != null
}

/** The sign-in header the engine sends (its helper is internal to the engine). */
private object YouTubeSignInAuth {
    fun header(): String? {
        val c = Class.forName("com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper")
        @Suppress("UNCHECKED_CAST")
        val map = c.getMethod("getAuthHeaders").invoke(c.getField("INSTANCE").get(null)) as Map<String, String>
        return map["Authorization"]
    }
}
