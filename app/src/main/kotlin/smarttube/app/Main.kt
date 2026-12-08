package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem

val Accent = Color(0xFFE53935)

enum class Section(val label: String, val icon: ImageVector, val needsAccount: Boolean = false) {
    HOME("Home", Icons.Default.Home),
    SEARCH("Search", Icons.Default.Search),
    SUBSCRIPTIONS("Subscriptions", Icons.Default.Subscriptions, needsAccount = true),
    HISTORY("History", Icons.Default.History, needsAccount = true),
    TRENDING("Trending", Icons.Default.Whatshot),
    MUSIC("Music", Icons.Default.MusicNote),
    GAMING("Gaming", Icons.Default.SportsEsports),
    NEWS("News", Icons.Default.Newspaper),
    ACCOUNT("Account", Icons.Default.AccountCircle),
}

/** A page opened from a card: a channel or a playlist. */
data class Opened(val item: MediaItem)

fun main() {
    // Menus as separate windows, so they show above the video (the video is a native window on top of everything else)
    System.setProperty("compose.layers.type", "WINDOW")
    if (System.getProperty("smarttube.log") == null) System.setProperty("smarttube.log", "i")
    logToFile()
    Engine.start()
    application {
        val windowState = rememberWindowState(size = DpSize(1360.dp, 860.dp))
        Window(
            onCloseRequest = { Player.close(); exitApplication() },
            title = "SmartTube",
            state = windowState,
            onPreviewKeyEvent = ::playerKeys,
        ) {
            LaunchedEffect(Player.fullscreen) { Fullscreen.set(window, Player.fullscreen) }
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Accent,
                background = Color(0xFF141417),
                surface = Color(0xFF141417),
                surfaceContainer = Color(0xFF1B1B1F),
                onSurfaceVariant = Color(0xFFA8A8B0),
            )) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App() }
            }
        }
    }
}

@Composable
fun App() {
    var section by remember { mutableStateOf(Section.HOME) }
    val opened = remember { mutableStateListOf<Opened>() }

    val onOpen: (MediaItem) -> Unit = { item ->
        when (item.type) {
            MediaItem.TYPE_CHANNEL, MediaItem.TYPE_PLAYLIST -> opened.add(Opened(item))
            else -> if (item.videoId != null) Player.open(item)
                    else if (item.channelId != null) opened.add(Opened(item))
        }
    }

    Row(Modifier.fillMaxSize()) {
        if (!Player.fullscreen) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Text("SmartTube", color = Accent, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.padding(vertical = 14.dp))
            Section.entries.forEach { s ->
                NavigationRailItem(
                    selected = section == s && opened.isEmpty() && Player.item == null,
                    onClick = { Player.close(); section = s; opened.clear() },
                    icon = {
                        val avatar = Engine.account?.avatarImageUrl
                        if (s == Section.ACCOUNT && avatar != null) Thumbnail(avatar, Modifier.size(24.dp).clip(CircleShape))
                        else Icon(s.icon, s.label)
                    },
                    label = { Text(s.label, fontSize = 11.sp) },
                    colors = NavigationRailItemDefaults.colors(indicatorColor = Color(0xFF3A1F1F)),
                )
            }
        }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val page = opened.lastOrNull()
                if (Player.item != null) {
                    PlayerScreen()
                } else if (page != null) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) {
                            IconButton(onClick = { opened.removeAt(opened.lastIndex) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                            }
                            Text(page.item.title ?: page.item.author ?: "", style = MaterialTheme.typography.titleLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OpenedPage(page, onOpen)
                    }
                } else {
                    SectionPage(section, onOpen)
                }
            }
            NoticeBar()
        }
    }
}

@Composable
private fun OpenedPage(page: Opened, onOpen: (MediaItem) -> Unit) {
    val item = page.item
    val key = "opened:${item.type}:${item.channelId}:${item.playlistId}:${item.videoId}:${Engine.accountVersion}"
    if (item.type == MediaItem.TYPE_PLAYLIST) {
        GroupsScreen(key, single { it.contentService.getGroupObserve(item) }, onOpen)
    } else {
        GroupsScreen(key, rows { it.contentService.getChannelObserve(item) }, onOpen)
    }
}

@Composable
private fun SectionPage(section: Section, onOpen: (MediaItem) -> Unit) {
    if (section.needsAccount && Engine.account == null) {
        Message("Sign in to see your ${section.label.lowercase()}", "Use the Account button on the left.")
        return
    }
    val key = "${section.name}:${Engine.accountVersion}"
    when (section) {
        Section.HOME -> GroupsScreen(key, rows { it.contentService.homeObserve }, onOpen)
        Section.SEARCH -> SearchScreen(onOpen)
        Section.SUBSCRIPTIONS -> GroupsScreen(key, single { it.contentService.subscriptionsObserve }, onOpen)
        Section.HISTORY -> GroupsScreen(key, single { it.contentService.historyObserve }, onOpen)
        Section.TRENDING -> GroupsScreen(key, rows { it.contentService.trendingObserve }, onOpen)
        Section.MUSIC -> GroupsScreen(key, rows { it.contentService.musicObserve }, onOpen)
        Section.GAMING -> GroupsScreen(key, rows { it.contentService.gamingObserve }, onOpen)
        Section.NEWS -> GroupsScreen(key, rows { it.contentService.newsObserve }, onOpen)
        Section.ACCOUNT -> AccountScreen()
    }
}

/** A short message (e.g. "Live streams aren't supported yet") that goes away by itself. */
@Composable
private fun NoticeBar() {
    val notice = Player.notice ?: return
    LaunchedEffect(notice) { kotlinx.coroutines.delay(4_000); Player.notice = null }
    Row(
        Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(notice, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Copies the log (stderr) to %APPDATA%/SmartTube/logs/app.log, so problems can be read when there is no console. */
private fun logToFile() {
    runCatching {
        val dir = java.io.File(android.content.Context.homeDir(), "logs").apply { mkdirs() }
        val file = java.io.File(dir, "app.log")
        if (file.length() > 5_000_000) file.renameTo(java.io.File(dir, "app.old.log"))
        val out = java.io.FileOutputStream(file, true)
        val console = System.err
        val tee = object : java.io.OutputStream() {
            override fun write(b: Int) { console.write(b); out.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) { console.write(b, off, len); out.write(b, off, len) }
            override fun flush() { console.flush(); out.flush() }
        }
        System.setErr(java.io.PrintStream(tee, true, "UTF-8"))
        System.err.println("---- SmartTube started ${java.time.LocalDateTime.now()} (dir ${System.getProperty("user.dir")})")
    }
}
