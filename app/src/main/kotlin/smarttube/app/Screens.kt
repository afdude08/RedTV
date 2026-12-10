package smarttube.app

import androidx.compose.foundation.layout.Arrangement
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

/** The items worth a card: drops empty placeholders (no title, video, channel or playlist). */
fun MediaGroup.cards(): List<MediaItem> = mediaItems.orEmpty().filter {
    !it.title.isNullOrBlank() || it.videoId != null || it.channelId != null || it.playlistId != null
}

fun rows(load: (ServiceManager) -> Observable<List<MediaGroup>>): GroupsLoader = { load(it).asFlow() }
fun single(load: (ServiceManager) -> Observable<MediaGroup>): GroupsLoader = { s -> load(s).asFlow().map { listOf(it) } }

/**
 * Loads groups and shows them: several groups as rows (like the TV home screen),
 * a single group as a grid that loads more as you scroll.
 */
@Composable
fun GroupsScreen(key: Any, load: GroupsLoader, onOpen: (MediaItem) -> Unit, emptyText: String = "Nothing here yet", grid: Boolean = false) {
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
        groups.size == 1 && done -> GroupGrid(key, groups, onOpen)
        // All the groups' videos in one grid that scrolls down (e.g. search results), loading more of the first
        grid && done -> GroupGrid(key, groups, onOpen)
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
private fun GroupGrid(key: Any, groups: List<MediaGroup>, onOpen: (MediaItem) -> Unit) {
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
                if (group != null && !loadingMore && last >= items.size - 8) {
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
        items(items.size) { i -> MediaCard(items[i], onOpen) }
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

    Column(Modifier.fillMaxSize().padding(40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (account != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(account.avatarImageUrl, Modifier.size(72.dp).clip(CircleShape))
                Spacer(Modifier.width(20.dp))
                Column {
                    Text(account.name ?: "Signed in", style = MaterialTheme.typography.headlineSmall)
                    account.email?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            OutlinedButton(onClick = {
                scope.launch {
                    val s = Engine.service()
                    withContext(Dispatchers.IO) { s.signInService.accounts.orEmpty().forEach { s.signInService.removeAccount(it) } }
                    Engine.refreshAccount(s)
                }
            }) { Text("Sign out") }
        } else if (code != null) {
            Text("Sign in to YouTube", style = MaterialTheme.typography.headlineSmall)
            Text("1.  On your phone or computer, go to  yt.be/activate  (or use the button below)", fontSize = 18.sp)
            Text("2.  Sign in with your Google account and enter this code:", fontSize = 18.sp)
            SelectionContainer {
                Text(code!!, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Accent, modifier = Modifier.padding(vertical = 8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    clipboard.setText(AnnotatedString(code!!))
                    copied = true
                    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI("https://yt.be/activate")) }
                }) { Text("Copy code & open sign-in page") }
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(code!!)); copied = true }) { Text("Copy code") }
                if (copied) Text("Copied - paste it with Ctrl+V", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Waiting for you to finish...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text("Not signed in", style = MaterialTheme.typography.headlineSmall)
            Text("Sign in to see your subscriptions, history and recommendations.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled = !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val s = Engine.service()
                        // Emits the code, then completes once the user has signed in
                        s.signInService.signInObserve().asFlow().collect { code = it }
                        withContext(Dispatchers.IO) {
                            val deadline = System.currentTimeMillis() + 15_000
                            while (s.signInService.selectedAccount == null && System.currentTimeMillis() < deadline) Thread.sleep(200)
                        }
                        Engine.refreshAccount(s)
                    } catch (e: Throwable) {
                        error = e.message ?: e.toString()
                    }
                    code = null; busy = false
                }
            }) { Text("Sign in") }
        }
        error?.let { Text("Sign-in failed: $it", color = MaterialTheme.colorScheme.error) }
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
