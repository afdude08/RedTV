package smarttube.app

import androidx.compose.foundation.layout.Arrangement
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
