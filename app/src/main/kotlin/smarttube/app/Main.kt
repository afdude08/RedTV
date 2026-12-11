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
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.unit.isSpecified
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem

val Accent = Color(0xFF1FB5BF)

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
    SETTINGS("Settings", Icons.Default.Settings),
}

/** A page opened from a card: a channel or a playlist. */
data class Opened(val item: MediaItem)

fun main(args: Array<String>) {
    // Started by Chrome for the "SmartTube links" add-on: take its link and quit
    if (ChromeLinks.isAddonCall(args)) { ChromeLinks.serveAddon(); return }
    // Started with a YouTube link (from the add-on, or a shortcut)
    val link = args.firstOrNull { Links.parse(it) != null }
    // Already open: hand the link to that window
    if (Instance.handOff(link)) return
    Instance.listen { l ->
        javax.swing.SwingUtilities.invokeLater { Nav.focusRequest++; l?.let { Nav.openLink(it) } }
    }
    link?.let { Nav.openLink(it) }
    Thread { ChromeLinks.setUp() }.start()

    // Windows: menus as separate windows, so they show above the video (the video is a native window on top of
    // everything else). macOS draws the video inside the window itself (MacVideo), so menus need nothing special.
    if (windows.Platform.WINDOWS) System.setProperty("compose.layers.type", "WINDOW")
    if (System.getProperty("smarttube.log") == null) System.setProperty("smarttube.log", "i")
    logToFile()
    Engine.start()
    Alerts.restart()
    Remote.restart()
    application {
        // Open where it was last closed (if that's still on a screen), else centered
        val windowState = remember {
            val place = Settings.windowPlace()
            if (place == null) WindowState(size = DpSize(1360.dp, 860.dp), position = WindowPosition(Alignment.Center))
            else WindowState(
                placement = if (place.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
                position = WindowPosition(place.x.dp, place.y.dp),
                size = DpSize(place.width.dp, place.height.dp),
            )
        }
        // The window's normal place, kept while it's floating (maximized and fullscreen move it elsewhere)
        var normalPlace by remember { mutableStateOf(Settings.windowPlace()) }
        LaunchedEffect(windowState) {
            snapshotFlow { Triple(windowState.placement, windowState.position, windowState.size) }.collect { (placement, pos, size) ->
                if (placement == WindowPlacement.Floating && !Player.fullscreen && !Player.mini && pos.isSpecified)
                    normalPlace = Settings.WindowPlace(pos.x.value, pos.y.value, size.width.value, size.height.value, false)
            }
        }
        Window(
            onCloseRequest = {
                normalPlace?.let { Settings.saveWindowPlace(it.copy(maximized = windowState.placement == WindowPlacement.Maximized)) }
                Player.close(); exitApplication()
            },
            title = "RedTV",
            icon = androidx.compose.ui.res.painterResource("smarttube.png"),
            state = windowState,
            onPreviewKeyEvent = { pasteLink(it) || playerKeys(it) },
        ) {
            LaunchedEffect(Player.fullscreen) { if (Player.fullscreen) Player.mini = false; Fullscreen.set(window, windowState, Player.fullscreen) }
            LaunchedEffect(windowState) { snapshotFlow { windowState.placement }.collect { Fullscreen.onPlacementChanged(it) } }
            MiniWindow(window, windowState)
            // A link from another program: show the window (restore it if minimized) and bring it to the front
            LaunchedEffect(Unit) { Nav.window = window }
            LaunchedEffect(Nav.focusRequest) {
                if (Nav.focusRequest == 0) return@LaunchedEffect
                if (windowState.isMinimized) windowState.isMinimized = false
                window.toFront(); window.requestFocus()
                // Windows won't let a background app take the focus; being on top for a moment brings it forward
                window.isAlwaysOnTop = true; window.isAlwaysOnTop = false
            }
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Accent,
                onPrimary = Color(0xFF00363A),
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
    val section = Nav.section
    val opened = remember { mutableStateListOf<Opened>() }

    val onOpen: (MediaItem) -> Unit = { item ->
        // A Mix (YouTube's own endless playlist, id "RD...") can't be listed, only played: start it like YouTube does
        val mix = item.playlistId?.startsWith("RD") == true && item.videoId != null
        when {
            mix -> Player.open(item)
            item.type == MediaItem.TYPE_CHANNEL || item.type == MediaItem.TYPE_PLAYLIST -> opened.add(Opened(item))
            else -> if (item.videoId != null) Player.open(item)
                    else if (item.channelId != null) opened.add(Opened(item))
        }
    }

    // A page asked for from elsewhere (the channel name in the player): leave the player and open it
    LaunchedEffect(Nav.openRequest) {
        Nav.openRequest?.let { Nav.openRequest = null; Player.close(); onOpen(it) }
    }

    Row(Modifier.fillMaxSize()) {
        if (!Player.fullscreen && !Player.mini) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Text("RedTV", color = Accent, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.padding(vertical = 14.dp))
            Section.entries.filter { it != Section.SEARCH }.forEach { s -> // search: the bar at the top
                NavigationRailItem(
                    selected = section == s && opened.isEmpty() && Player.item == null,
                    onClick = { Player.close(); Nav.section = s; opened.clear() },
                    icon = {
                        val avatar = Engine.account?.avatarImageUrl
                        if (s == Section.ACCOUNT && avatar != null) Thumbnail(avatar, Modifier.size(24.dp).clip(CircleShape))
                        else Icon(s.icon, s.label)
                    },
                    label = { Text(s.label, fontSize = 11.sp) },
                    colors = NavigationRailItemDefaults.colors(indicatorColor = Color(0xFF163A3D)),
                )
            }
        }
        Column(Modifier.fillMaxSize()) {
            // The search bar across the top; searching leaves the video or page that's open for the results
            if (!Player.fullscreen && !Player.mini) TopBar { Player.close(); opened.clear(); Nav.section = Section.SEARCH; SearchState.query = it }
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
            if (!Player.mini) NoticeBar()
        }
    }
    SaveToPlaylistDialog()
}

/**
 * The mini player: the window becomes a small one in the bottom right corner of its screen, on top of other
 * windows; back to where and how big it was when the mini player is closed.
 */
@Composable
private fun MiniWindow(window: java.awt.Window, state: WindowState) {
    var before by remember { mutableStateOf<Triple<WindowPlacement, WindowPosition, DpSize>?>(null) }
    LaunchedEffect(Player.mini) {
        if (Player.mini) {
            before = Triple(state.placement, state.position, state.size)
            state.placement = WindowPlacement.Floating
            val gc = window.graphicsConfiguration
            val area = gc.bounds.let { b ->
                val i = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
                java.awt.Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
            }
            val w = 480; val h = 270 + 96 // the video at 16:9, its controls and the title bar
            state.size = DpSize(w.dp, h.dp)
            state.position = WindowPosition((area.x + area.width - w - 16).dp, (area.y + area.height - h - 16).dp)
            window.isAlwaysOnTop = true
        } else {
            window.isAlwaysOnTop = false
            before?.let { (placement, position, size) -> state.size = size; state.position = position; state.placement = placement }
            before = null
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
        ChannelPage(item, onOpen)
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
        Section.TRENDING -> GroupsScreen(key, trendingRows(), onOpen)
        Section.MUSIC -> GroupsScreen(key, rows { it.contentService.musicObserve }, onOpen)
        Section.GAMING -> GroupsScreen(key, rows { it.contentService.gamingObserve }, onOpen)
        Section.NEWS -> GroupsScreen(key, rows { it.contentService.newsObserve }, onOpen)
        Section.ACCOUNT -> AccountScreen()
        Section.SETTINGS -> SettingsScreen()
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

/** Copies the log (stderr) to <data folder>/logs/app.log, so problems can be read when there is no console. */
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
        System.err.println("---- RedTV started ${java.time.LocalDateTime.now()} (dir ${System.getProperty("user.dir")})")
    }
}

/** Ctrl+V (Cmd+V on a Mac) with a YouTube link on the clipboard: open it (anything else is pasted as usual). */
private fun pasteLink(event: androidx.compose.ui.input.key.KeyEvent): Boolean {
    if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown || !(event.isCtrlPressed || event.isMetaPressed) ||
        event.key != androidx.compose.ui.input.key.Key.V) return false
    val text = runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
    }.getOrNull() ?: return false
    return Nav.openLink(text)
}
