package smarttube.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.runtime.produceState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import io.reactivex.Observable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a screen's groups come from. */
typealias GroupsLoader = (ServiceManager) -> Flow<List<MediaGroup>>

/** The items worth a card: drops empty placeholders (no title, video, channel or playlist), and Shorts if hidden. */
fun MediaGroup.cards(): List<MediaItem> =
    if (Settings.hideShorts && type == MediaGroup.TYPE_SHORTS) emptyList()
    else mediaItems.orEmpty().filter { it.worthACard() }

fun MediaItem.worthACard(): Boolean =
    (!title.isNullOrBlank() || videoId != null || channelId != null || playlistId != null) && !(Settings.hideShorts && isShorts) &&
        !(type != MediaItem.TYPE_CHANNEL && fromHiddenChannel()) &&
        !(videoId != null && videoId in Settings.notInterested)

/** By a hidden channel: its id when the card has it, else the channel's name at the start of its line. */
private fun MediaItem.fromHiddenChannel(): Boolean {
    val hidden = Settings.hiddenChannels
    if (hidden.isEmpty()) return false
    channelId?.let { return it in hidden }
    val name = (author ?: secondTitle?.toString())?.substringBefore(" • ")?.substringBefore(" · ")?.trim() ?: return false
    return hidden.values.any { it.equals(name, ignoreCase = true) }
}

/**
 * How long ago a video came out, in seconds, from its line ("1.2M views • 3 years ago", "Streamed 5 days ago");
 * null when it doesn't say. For sorting by date: YouTube's search no longer sorts by upload date itself.
 */
fun MediaItem.ageSeconds(): Long? {
    val text = secondTitle ?: return null
    val m = Regex("""(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago""").find(text) ?: return null
    val unit = when (m.groupValues[2]) {
        "second" -> 1L; "minute" -> 60L; "hour" -> 3_600L; "day" -> 86_400L
        "week" -> 604_800L; "month" -> 2_629_800L; else -> 31_557_600L
    }
    return m.groupValues[1].toLong() * unit
}

fun rows(load: (ServiceManager) -> Observable<List<MediaGroup>>): GroupsLoader = { load(it).asFlow() }
fun single(load: (ServiceManager) -> Observable<MediaGroup>): GroupsLoader = { s -> load(s).asFlow().map { listOf(it) } }

/**
 * Loads groups and shows them: several groups as rows (like the TV home screen),
 * a single group as a grid that loads more as you scroll.
 */
@Composable
fun GroupsScreen(key: Any, load: GroupsLoader, onOpen: (MediaItem) -> Unit, emptyText: String = "Nothing here yet", grid: Boolean = false,
                 order: Comparator<MediaItem>? = null) {
    var groups by remember(key) { mutableStateOf(listOf<MediaGroup>()) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var done by remember(key) { mutableStateOf(false) }
    var attempt by remember(key) { mutableStateOf(0) }

    LaunchedEffect(key, attempt) {
        groups = emptyList(); error = null; done = false
        try {
            load(Engine.service()).collect { batch ->
                groups = groups + batch.filter { it.cards().isNotEmpty() }
            }
        } catch (e: Throwable) {
            error = e.message ?: e.toString()
        }
        done = true
    }

    when {
        groups.isEmpty() && error != null -> Message("Couldn't load this page", error) { attempt++ }
        groups.isEmpty() && done -> Message(emptyText)
        groups.isEmpty() -> Loading()
        groups.size == 1 && done -> GroupGrid(key, groups, onOpen, order)
        // All the groups' videos in one grid that scrolls down (e.g. search results), loading more of the first
        grid && done -> GroupGrid(key, groups, onOpen, order)
        grid -> Loading()
        else -> GroupRows(groups, onOpen)
    }
}

@Composable
private fun GroupRows(groups: List<MediaGroup>, onOpen: (MediaItem) -> Unit) {
    // Each group's videos wrap onto as many lines as they need to fit the window's width (none off the screen)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = ((maxWidth - 36.dp + 4.dp) / (CARD_WIDTH.dp + 4.dp)).toInt().coerceAtLeast(1)
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
            groups.forEachIndexed { g, group ->
                if (group.cards().isEmpty()) return@forEachIndexed // e.g. the Shorts row, with Shorts hidden
                group.title?.takeIf { it.isNotBlank() }?.let { title ->
                    item(key = "title$g") {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 24.dp, top = if (g == 0) 0.dp else 18.dp, bottom = 6.dp))
                    }
                }
                group.cards().chunked(columns).forEachIndexed { r, line ->
                    item(key = "line$g-$r") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            line.forEach { MediaCard(it, onOpen, Modifier.weight(1f)) }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupGrid(key: Any, groups: List<MediaGroup>, onOpen: (MediaItem) -> Unit, order: Comparator<MediaItem>? = null) {
    // One card per video (a video can be in more than one group)
    fun id(i: MediaItem) = i.videoId ?: i.playlistId ?: i.channelId ?: i.title
    val items = remember(key) { mutableStateListOf<MediaItem>().apply { addAll(groups.flatMap { it.cards() }.distinctBy(::id)) } }
    var next by remember(key) { mutableStateOf<MediaGroup?>(groups.first()) }
    var loadingMore by remember(key) { mutableStateOf(false) }
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(key) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last ->
                val group = next
                if (group != null && !loadingMore && last >= items.count { it.worthACard() } - 8) {
                    loadingMore = true
                    scope.launch {
                        val more = runCatching {
                            Engine.service().contentService.continueGroupObserve(group).asFlow().firstOrNull()
                        }.getOrNull()
                        next = more
                        more?.let { m -> val seen = items.map(::id).toSet(); items.addAll(m.cards().filter { id(it) !in seen }) }
                        loadingMore = false
                    }
                }
            }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(CARD_WIDTH.dp),
        state = state,
        contentPadding = PaddingValues(18.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Shorts hidden (also from what loads later), and in the chosen order
        val shown = items.filter { it.worthACard() }.let { if (order != null) it.sortedWith(order) else it }
        items(shown.size) { i -> MediaCard(shown[i], onOpen) }
    }
}

@Composable
fun AccountScreen() {
    val account = Engine.account
    var code by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember(code) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    // Signing in: shows the code, then waits until it has been entered (also for adding a second account)
    fun signIn() {
        busy = true; error = null
        scope.launch {
            try {
                val s = Engine.service()
                val before = withContext(Dispatchers.IO) { s.signInService.accounts.orEmpty().size }
                // Emits the code, then completes once the user has signed in
                s.signInService.signInObserve().asFlow().collect { code = it }
                withContext(Dispatchers.IO) {
                    val deadline = System.currentTimeMillis() + 15_000
                    while ((s.signInService.selectedAccount == null || s.signInService.accounts.orEmpty().size <= before) &&
                        System.currentTimeMillis() < deadline) Thread.sleep(200)
                }
                Engine.refreshAccount(s)
            } catch (e: Throwable) {
                error = e.message ?: e.toString()
            }
            code = null; busy = false
        }
    }
    // The accounts signed in on this computer (the one in use first), reloaded when it changes
    val accounts by produceState(emptyList<com.liskovsoft.mediaserviceinterfaces.oauth.Account>(), Engine.accountVersion) {
        value = withContext(Dispatchers.IO) { runCatching { Engine.service().signInService.accounts.orEmpty() }.getOrDefault(emptyList()) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (account != null && code == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(account.avatarImageUrl, Modifier.size(72.dp).clip(CircleShape))
                Spacer(Modifier.width(20.dp))
                Column {
                    Text(account.name ?: "Signed in", style = MaterialTheme.typography.headlineSmall)
                    account.email?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(enabled = !busy, onClick = { signIn() }) { Text("Add another account") }
                OutlinedButton(onClick = {
                    scope.launch {
                        val s = Engine.service()
                        withContext(Dispatchers.IO) {
                            s.signInService.selectedAccount?.let { s.signInService.removeAccount(it) }
                            // Another account left: use that one
                            if (s.signInService.selectedAccount == null) s.signInService.accounts.orEmpty().firstOrNull()?.let { s.signInService.selectAccount(it) }
                        }
                        Engine.refreshAccount(s)
                    }
                }) { Text(if (accounts.size > 1) "Sign out of this account" else "Sign out") }
            }
            val others = accounts.filter { it.id != account.id || it.name != account.name }
            if (others.isNotEmpty()) {
                Text("Switch account", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                others.forEach { other ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Thumbnail(other.avatarImageUrl, Modifier.size(40.dp).clip(CircleShape))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.width(320.dp)) {
                            Text(other.name ?: "Account")
                            other.email?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }
                        }
                        Button(onClick = {
                            scope.launch {
                                val s = Engine.service()
                                withContext(Dispatchers.IO) { s.signInService.selectAccount(other) }
                                Engine.refreshAccount(s)
                            }
                        }) { Text("Switch") }
                    }
                }
            }
        } else if (code != null) {
            // Google's page with the code already filled in: it only asks to check that it matches
            val activateUrl = "https://www.youtube.com/activate?user_code=" + java.net.URLEncoder.encode(code!!, "UTF-8")
            fun openSite() = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(activateUrl)) }
            Text("Sign in to YouTube", style = MaterialTheme.typography.headlineSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("1.  On this computer: click Open site. On your phone: scan the QR code.", fontSize = 18.sp)
                    Text("2.  Sign in with your Google account, check the code matches this one, and press Continue:", fontSize = 18.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        SelectionContainer {
                            Text(code!!, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Accent, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        Text("Open site", fontSize = 20.sp, color = Accent, fontWeight = FontWeight.SemiBold,
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                            modifier = Modifier.clickable { openSite() }
                                .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(code!!)); copied = true }) { Text("Copy code") }
                        if (copied) Text("Copied - paste it with Ctrl+V", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QrCode(activateUrl, Modifier.size(200.dp))
                    Text("Scan with your phone's camera", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Waiting for you to finish...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text("Not signed in", style = MaterialTheme.typography.headlineSmall)
            Text("Sign in to see your subscriptions, history and recommendations.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled = !busy, onClick = { signIn() }) { Text("Sign in") }
        }
        error?.let { Text("Sign-in failed: $it", color = MaterialTheme.colorScheme.error) }
    }
}

/** [text] as a QR code: black squares on white, with the quiet margin phones need to find it. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 2))
    }
    androidx.compose.foundation.Canvas(modifier.background(androidx.compose.ui.graphics.Color.White)) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix.get(x, y)) drawRect(androidx.compose.ui.graphics.Color.Black,
                androidx.compose.ui.geometry.Offset(x * cell, y * cell), androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
}

@Composable
fun Message(title: String, detail: String? = null, onRetry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, modifier = Modifier.fillMaxWidth(0.6f))
            }
            onRetry?.let {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = it) { Text("Try again") }
            }
        }
    }
}

/**
 * Trending: YouTube took down its Trending page (it answers "invalid argument" now), so this gathers the rows of
 * what's popular right now from the topic pages that still work: News, Gaming and Music.
 */
fun trendingRows(): GroupsLoader = { s ->
    kotlinx.coroutines.flow.flow {
        val pick = Regex("trending|top|popular|biggest|hits|new music|live now|breaking", RegexOption.IGNORE_CASE)
        val cs = s.contentService
        for (source in listOf(cs.newsObserve, cs.gamingObserve, cs.musicObserve)) {
            val groups = runCatching { source.asFlow().toList().flatten() }
                .onFailure { System.err.println("Trending: a source failed: $it") }.getOrNull().orEmpty()
                .filter { !it.title.isNullOrBlank() && it.mediaItems.orEmpty().isNotEmpty() }
            // The popular rows; a page with none of those gives its first two rows
            emit(groups.filter { pick.containsMatchIn(it.title) }.ifEmpty { groups.take(2) })
        }
    }
}
