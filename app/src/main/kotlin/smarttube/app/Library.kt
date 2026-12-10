package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Your playlists and Watch Later, "Not interested" and hidden channels: what a video's menu does. */
object Library {
    /** The video whose "Save to playlist" window is open (null: closed). */
    var saving by mutableStateOf<Pair<String, String>?>(null) // videoId to title

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    const val WATCH_LATER = "WL"

    private fun signedIn(what: String): Boolean {
        if (Engine.account != null) return true
        Player.notice = "Sign in (Account) to $what"; Player.hint = "Sign in (Account) to $what"
        return false
    }

    fun saveToPlaylist(videoId: String?, title: String?) {
        if (videoId == null || !signedIn("save videos to playlists")) return
        saving = videoId to (title ?: "")
    }

    fun watchLater(videoId: String?) {
        if (videoId == null || !signedIn("save videos to Watch Later")) return
        scope.launch {
            val msg = runCatching { Engine.service().mediaItemService.addToPlaylistObserve(WATCH_LATER, videoId).blockingSubscribe(); "Saved to Watch Later" }
                .getOrElse { System.err.println("Library: Watch Later failed: $it"); "Couldn't save to Watch Later" }
            tell(msg)
        }
    }

    fun notInterested(item: MediaItem) {
        val id = item.videoId ?: return
        Settings.markNotInterested(id)
        tell("Got it: you won't see that video again")
        val token = item.feedbackToken ?: return
        if (Engine.account == null) return
        scope.launch {
            runCatching { Engine.service().mediaItemService.markAsNotInterested(token) }
                .onFailure { System.err.println("Library: not interested failed: $it") }
        }
    }

    /** Hide a channel's videos everywhere; when a card doesn't say its channel's id, it's found from [videoId]. */
    fun hideChannel(channelId: String?, name: String?, videoId: String? = null) {
        scope.launch {
            var id = channelId
            var shownName = name?.takeIf { it.isNotBlank() }
            if (id == null && videoId != null) runCatching { Engine.service().mediaItemService.getMetadata(videoId) }.getOrNull()?.let { md ->
                id = md.channelId; if (shownName == null) shownName = md.author
            }
            val found = id ?: run { tell("Couldn't find that video's channel"); return@launch }
            javax.swing.SwingUtilities.invokeLater {
                Settings.hideChannel(found, shownName ?: found)
                tell("${shownName ?: "That channel"} is hidden (Settings > Videos shows it again)")
            }
        }
    }

    private fun tell(msg: String) { Player.notice = msg; if (Player.item != null) Player.hint = msg }

    suspend fun playlists(videoId: String): List<PlaylistInfo>? = withContext(Dispatchers.IO) {
        runCatching { Engine.service().mediaItemService.getPlaylistsInfo(videoId).orEmpty() }
            .onFailure { System.err.println("Library: playlists failed: $it") }.getOrNull()
    }

    suspend fun setInPlaylist(playlistId: String, videoId: String, inIt: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val s = Engine.service().mediaItemService
            if (inIt) s.addToPlaylistObserve(playlistId, videoId).blockingSubscribe() else s.removeFromPlaylist(playlistId, videoId)
        }.onFailure { System.err.println("Library: playlist change failed: $it") }.isSuccess
    }

    suspend fun newPlaylist(name: String, videoId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { Engine.service().mediaItemService.createPlaylistObserve(name, videoId).blockingSubscribe() }
            .onFailure { System.err.println("Library: new playlist failed: $it") }.isSuccess
    }
}

/** The ⋮ on a video card: Watch Later, Save to playlist, Not interested, Hide this channel. */
@Composable
fun CardMenu(item: MediaItem, channelName: String?, show: Boolean, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        // Only while the mouse is over the card, and while its menu is open (the mouse is on the menu then)
        if (show || open) IconButton(onClick = { open = true },
            modifier = Modifier.size(28.dp).clip(CircleShape).background(Color(0xCC000000), CircleShape)) {
            Icon(Icons.Default.MoreVert, "More", tint = Color.White)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (item.videoId != null) {
                DropdownMenuItem(text = { Text("Save to Watch Later") }, onClick = { open = false; Library.watchLater(item.videoId) })
                DropdownMenuItem(text = { Text("Save to playlist...") }, onClick = { open = false; Library.saveToPlaylist(item.videoId, item.title) })
                DropdownMenuItem(text = { Text("Not interested") }, onClick = { open = false; Library.notInterested(item) })
            }
            if (item.channelId != null || item.videoId != null) DropdownMenuItem(
                text = { Text("Hide this channel" + (channelName?.let { " ($it)" } ?: "")) },
                onClick = { open = false; Library.hideChannel(item.channelId, channelName, item.videoId) },
            )
        }
    }
}

/** "Save to playlist": tick the playlists the video is in (Watch Later first), or make a new one. */
@Composable
fun SaveToPlaylistDialog() {
    val (videoId, title) = Library.saving ?: return
    val scope = rememberCoroutineScope()
    var lists by remember(videoId) { mutableStateOf<List<PlaylistInfo>?>(null) }
    var failed by remember(videoId) { mutableStateOf(false) }
    // Ticks changed here, shown at once (playlist id -> in it)
    var ticks by remember(videoId) { mutableStateOf(mapOf<String, Boolean>()) }
    var newName by remember(videoId) { mutableStateOf("") }
    var busy by remember(videoId) { mutableStateOf(false) }
    var error by remember(videoId) { mutableStateOf<String?>(null) }
    LaunchedEffect(videoId) {
        val got = Library.playlists(videoId)
        if (got == null) failed = true
        else lists = got.sortedBy { if (it.playlistId == Library.WATCH_LATER) 0 else 1 }
    }
    val close = { Library.saving = null }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Save to playlist") },
        text = {
            Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (title.isNotBlank()) Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                val shown = lists
                when {
                    failed -> Text("Couldn't load your playlists", color = MaterialTheme.colorScheme.error)
                    shown == null -> CircularProgressIndicator(Modifier.size(24.dp).padding(4.dp), strokeWidth = 2.dp)
                    else -> Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        shown.forEach { p ->
                            val id = p.playlistId ?: return@forEach
                            val checked = ticks[id] ?: p.isSelected
                            val toggle = {
                                val want = !checked
                                ticks = ticks + (id to want)
                                scope.launch {
                                    if (!Library.setInPlaylist(id, videoId, want)) {
                                        ticks = ticks + (id to !want); error = "Couldn't change ${p.title ?: "that playlist"}"
                                    }
                                }
                                Unit
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { toggle() }) {
                                Checkbox(checked = checked, onCheckedChange = { toggle() })
                                Text(p.title ?: id)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("New playlist") }, modifier = Modifier.weight(1f))
                    TextButton(enabled = newName.isNotBlank() && !busy, onClick = {
                        busy = true; error = null
                        scope.launch {
                            val ok = Library.newPlaylist(newName.trim(), videoId)
                            busy = false
                            if (ok) { Player.notice = "Saved to ${newName.trim()}"; close() } else error = "Couldn't make that playlist"
                        }
                    }) { Text("Create") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}
