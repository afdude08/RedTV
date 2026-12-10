package smarttube.app

import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import kotlinx.coroutines.flow.firstOrNull

/** Something asked for a page to open from outside the page list (e.g. the channel name in the player). */
object Nav {
    /** The app's window (lists that open as their own small windows hand the keyboard back to it). */
    var window: java.awt.Window? = null

    /** The search list is showing: windows of the app other than the main one may not take the keyboard. */
    @Volatile var searchListOpen = false
        set(v) { field = v; if (v) guardKeyboard }

    /**
     * The search list is its own small window (so it shows over the video). Windows would hand it the keyboard when it
     * appears, and typing would stop reaching the search box: while it's showing, refuse that move.
     */
    private val guardKeyboard: Unit by lazy {
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addVetoableChangeListener { e ->
            if (!searchListOpen) return@addVetoableChangeListener
            val main = window ?: return@addVetoableChangeListener
            val to = when (val v = e.newValue) {
                is java.awt.Window -> v
                is java.awt.Component -> javax.swing.SwingUtilities.getWindowAncestor(v)
                else -> null
            }
            if (e.propertyName in setOf("focusedWindow", "activeWindow", "focusOwner", "permanentFocusOwner") &&
                to != null && to !== main && to.owner === main) {
                throw java.beans.PropertyVetoException("the search list keeps the keyboard in the main window", e)
            }
        }
    }

    /** The page picked on the left (Home, Search...). */
    var section by mutableStateOf(Section.HOME)

    var openRequest by mutableStateOf<MediaItem?>(null)

    /** Bring the window to the front (a link came from another program). */
    var focusRequest by mutableStateOf(0)

    /**
     * Open a YouTube link: a video (at its time, in its playlist), a playlist, or a channel.
     * False if it isn't a YouTube link we can show.
     */
    fun openLink(text: String): Boolean {
        val t = Links.parse(text) ?: return false
        Thread({
            when {
                t.videoId != null -> openVideo(t.videoId, t.playlistId, t.startMs)
                t.playlistId != null -> {
                    // A playlist on its own: play it from its first video (the player goes on through the playlist)
                    val first = runCatching {
                        kotlinx.coroutines.runBlocking { Engine.service() }.mediaItemService.getMetadata(null, t.playlistId, 0, null)?.videoId
                    }.getOrNull()
                    if (first != null) openVideo(first, t.playlistId, 0) else Player.notice = "Couldn't open that playlist"
                }
                t.channelId != null -> openChannel(t.channelId, null)
                t.channelUrl != null -> Links.resolveChannel(t.channelUrl)?.let { (id, name) -> openChannel(id, name) }
                    ?: run { Player.notice = "Couldn't find that channel" }
            }
        }, "open-link").apply { isDaemon = true; start() }
        return true
    }

    private fun openVideo(videoId: String, playlistId: String?, startMs: Long) {
        val item = YouTubeMediaItem().apply { setVideoId(videoId); playlistId?.let { setPlaylistId(it) } }
        javax.swing.SwingUtilities.invokeLater { Player.open(item, startMs) }
    }

    /** Open the channel of a video whose channel id isn't known yet (e.g. a search result): it's in the video's details. */
    fun openChannelOf(videoId: String, name: String?) {
        Thread({
            val md = runCatching {
                kotlinx.coroutines.runBlocking { Engine.service() }.mediaItemService.getMetadata(videoId)
            }.getOrNull()
            val id = md?.channelId
            if (id != null) javax.swing.SwingUtilities.invokeLater { openChannel(id, md.author ?: name) }
            else Player.notice = "Couldn't find that channel"
        }, "open-channel").apply { isDaemon = true; start() }
    }

    /** Open a channel by its id (the player knows the id and name, not a channel card). */
    fun openChannel(channelId: String, name: String?) {
        openRequest = YouTubeMediaItem().apply { setChannelId(channelId); setTitle(name); setAuthor(name) }
    }
}

/**
 * A channel: all its videos in a grid that loads more as you scroll (newest, most popular or oldest first),
 * or the channel's home page as YouTube arranges it (rows).
 */
@Composable
fun ChannelPage(item: MediaItem, onOpen: (MediaItem) -> Unit) {
    var tab by remember(item) { mutableStateOf(0) } // 0 = Videos, 1 = Home
    var sort by remember(item) { mutableStateOf(0) }
    val channelId = item.channelId
    // YouTube's sort choices for the channel's videos (Latest, Popular, Oldest); each one is the start of a list
    val sorts by produceState<List<MediaGroup>?>(null, channelId) {
        value = if (channelId == null) emptyList() else runCatching {
            Engine.service().contentService.getChannelSortingOptionsObserve(channelId).asFlow().firstOrNull()
        }.getOrNull().orEmpty()
    }

    Column {
        channelId?.let { ChannelHeader(it, item.author ?: item.title) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Chip("Videos", tab == 0) { tab = 0 }
            Chip("Home", tab == 1) { tab = 1 }
            if (tab == 0 && !sorts.isNullOrEmpty()) {
                Spacer(Modifier.width(16.dp))
                sorts!!.forEachIndexed { i, g -> Chip(g.title ?: "Sort ${i + 1}", sort == i) { sort = i } }
            }
        }
        val key = "channel:$channelId:${item.videoId}:${Engine.accountVersion}"
        val options = sorts
        when {
            tab == 1 -> GroupsScreen("$key:home", rows { it.contentService.getChannelObserve(item) }, onOpen)
            options == null -> Loading()
            options.isNotEmpty() -> {
                val option = options[sort.coerceIn(0, options.lastIndex)]
                GroupsScreen("$key:sort:$sort", single { it.contentService.continueGroupObserve(option) }, onOpen,
                    emptyText = "This channel has no videos")
            }
            // No sort choices: the channel's uploads as one list
            else -> GroupsScreen("$key:uploads", single { it.contentService.getGroupObserve(item) }, onOpen,
                emptyText = "This channel has no videos")
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = Accent, selectedLabelColor = Color(0xFF00363A),
            labelColor = Color.White,
        ),
    )
}

/** A channel's header, as on its YouTube page: banner, picture, name, @handle and counts, description. */
data class ChannelInfo(
    val name: String?, val handle: String?, val stats: List<String>, val description: String?,
    val avatar: String?, val banner: String?,
)

object ChannelInfos {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ChannelInfo>()
    private val http = java.net.http.HttpClient.newBuilder().followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build()

    /** From the channel's page (the engine has no banners); null if it couldn't be read. */
    fun load(channelId: String): ChannelInfo? = cache[channelId] ?: runCatching {
        val req = java.net.http.HttpRequest.newBuilder(java.net.URI("https://www.youtube.com/channel/$channelId"))
            .timeout(java.time.Duration.ofSeconds(15))
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", "CONSENT=YES+1")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .GET().build()
        val html = http.send(req, java.net.http.HttpResponse.BodyHandlers.ofString()).body()
        val start = html.indexOf("var ytInitialData = ").takeIf { it >= 0 } ?: return@runCatching null
        val json = html.substring(start + 20, html.indexOf(";</script>", start))
        val vm = com.google.gson.JsonParser.parseString(json).at("header", "pageHeaderRenderer", "content", "pageHeaderViewModel")
            ?: return@runCatching null
        val parts = vm.at("metadata", "contentMetadataViewModel", "metadataRows")?.asJsonArray.orEmptyList()
            .flatMap { row -> row.at("metadataParts")?.asJsonArray.orEmptyList().mapNotNull { it.at("text", "content")?.asString } }
        ChannelInfo(
            name = vm.at("title", "dynamicTextViewModel", "text", "content")?.asString,
            handle = parts.firstOrNull { it.startsWith("@") },
            stats = parts.filterNot { it.startsWith("@") },
            description = vm.at("description", "descriptionPreviewViewModel", "description", "content")?.asString?.trim(),
            avatar = vm.at("image", "decoratedAvatarViewModel", "avatar", "avatarViewModel", "image", "sources")?.asJsonArray
                ?.lastOrNull()?.at("url")?.asString,
            banner = vm.at("banner", "imageBannerViewModel", "image", "sources")?.asJsonArray?.lastOrNull()?.at("url")?.asString,
        ).also { cache[channelId] = it }
    }.onFailure { System.err.println("Channel header: $it") }.getOrNull()

    private fun com.google.gson.JsonElement.at(vararg keys: String): com.google.gson.JsonElement? {
        var e: com.google.gson.JsonElement? = this
        for (k in keys) e = (e as? com.google.gson.JsonObject)?.get(k) ?: return null
        return e
    }
    private fun com.google.gson.JsonArray?.orEmptyList(): List<com.google.gson.JsonElement> = this?.toList().orEmpty()
}

@Composable
private fun ChannelHeader(channelId: String, fallbackName: String?) {
    val info by produceState<ChannelInfo?>(null, channelId) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ChannelInfos.load(channelId) }
    }
    // Whether the signed-in account is subscribed (from its list of subscribed channels)
    var subscribed by remember(channelId) { mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.LaunchedEffect(channelId, Engine.accountVersion) {
        subscribed = if (Engine.account == null) false else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                Engine.service().contentService.subscribedChannelsObserve.blockingFirst().mediaItems.orEmpty().any { it.channelId == channelId }
            }.getOrDefault(false)
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        info?.banner?.let { url ->
            Thumbnail(url, Modifier.fillMaxWidth().aspectRatio(6.2f).heightIn(max = 170.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp)) {
            info?.avatar?.let { Thumbnail(it, Modifier.size(84.dp).clip(androidx.compose.foundation.shape.CircleShape)) }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(info?.name ?: fallbackName ?: "", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                val line = listOfNotNull(info?.handle) + info?.stats.orEmpty()
                if (line.isNotEmpty()) Text(line.joinToString("  ·  "), fontSize = 13.sp, color = Color(0xFFAAAAB2))
                info?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 13.sp, color = Color(0xFFAAAAB2), maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            val isSub = subscribed == true
            androidx.compose.material3.FilledTonalButton(
                onClick = {
                    if (Engine.account == null) { Player.notice = "Sign in (Account) to subscribe"; return@FilledTonalButton }
                    val after = !isSub
                    subscribed = after
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { Engine.service().mediaItemService.let { if (after) it.subscribe(channelId) else it.unsubscribe(channelId) } }
                            .onFailure { subscribed = !after; Player.notice = "Couldn't save that (${it.message ?: "error"})" }
                    }
                },
                colors = if (isSub) androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFF2A2A30), contentColor = Color(0xFFB0B0B8))
                         else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = Color.White, contentColor = Color.Black),
                modifier = Modifier.padding(start = 16.dp),
            ) { Text(if (isSub) "Subscribed" else "Subscribe", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
        }
    }
}
