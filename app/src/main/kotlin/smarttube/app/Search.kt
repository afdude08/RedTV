package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextButton
import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.filled.Mic
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.material.icons.filled.History
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What's typed in the search box and what was searched for (shared by Home's box and the Search page). */
object SearchState {
    var text by mutableStateOf("")
    var query by mutableStateOf("")
    /** The filters (kept from one search to the next until changed). */
    var length by mutableStateOf(SearchLength.ANY)
    var uploaded by mutableStateOf(SearchUploaded.ANY)
    var sort by mutableStateOf(SearchSort.RELEVANCE)

    /** For the engine (SearchOptions flags). */
    val options: Int get() = length.flag or uploaded.flag or sort.flag
    val filtered: Boolean get() = length != SearchLength.ANY || uploaded != SearchUploaded.ANY || sort != SearchSort.RELEVANCE
}

enum class SearchLength(val label: String, val flag: Int) {
    ANY("Any length", 0),
    SHORT("Under 4 minutes", SearchOptions.DURATION_UNDER_4),
    MEDIUM("4 - 20 minutes", SearchOptions.DURATION_BETWEEN_4_20),
    LONG("Over 20 minutes", SearchOptions.DURATION_OVER_20),
}

enum class SearchUploaded(val label: String, val flag: Int) {
    ANY("Any time", 0),
    HOUR("Last hour", SearchOptions.UPLOAD_DATE_LAST_HOUR),
    TODAY("Today", SearchOptions.UPLOAD_DATE_TODAY),
    WEEK("This week", SearchOptions.UPLOAD_DATE_THIS_WEEK),
    MONTH("This month", SearchOptions.UPLOAD_DATE_THIS_MONTH),
    YEAR("This year", SearchOptions.UPLOAD_DATE_THIS_YEAR),
}

/**
 * Newest / oldest first are sorted here, by the age each video shows: YouTube's search ignores its own "upload date"
 * (and "rating") order now. They sort the results loaded so far (more load as you scroll down).
 */
enum class SearchSort(val label: String, val flag: Int, val order: Comparator<MediaItem>?) {
    RELEVANCE("Most relevant", 0, null),
    VIEWS("Most viewed", SearchOptions.SORT_BY_VIEW_COUNT, null),
    NEWEST("Newest first", 0, compareBy { it.ageSeconds() ?: Long.MAX_VALUE }),
    OLDEST("Oldest first", 0, compareByDescending { it.ageSeconds() ?: -1L }),
}

/** Searches typed before, newest first (kept in the data folder; each can be removed from the search list). */
object SearchHistory {
    private val file = java.io.File(android.content.Context.homeDir(), "search-history.txt")
    var items by mutableStateOf(runCatching { file.readLines(Charsets.UTF_8).filter { it.isNotBlank() } }.getOrDefault(emptyList()))
        private set

    fun add(query: String) = save(listOf(query) + items.filterNot { it.equals(query, ignoreCase = true) })
    fun remove(query: String) = save(items.filterNot { it == query })
    private fun save(list: List<String>) {
        items = list.take(100)
        runCatching { file.parentFile.mkdirs(); file.writeText(items.joinToString("\n"), Charsets.UTF_8) }
    }
}

/** The Search page: the results of what was searched for in the bar at the top. */
@Composable
fun SearchScreen(onOpen: (MediaItem) -> Unit) {
    val query = SearchState.query
    if (query.isNotEmpty()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 18.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Results for \"$query\"", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                FilterMenu(SearchState.length, SearchLength.entries, { it.label }, SearchLength.ANY) { SearchState.length = it }
                FilterMenu(SearchState.uploaded, SearchUploaded.entries, { it.label }, SearchUploaded.ANY) { SearchState.uploaded = it }
                FilterMenu(SearchState.sort, SearchSort.entries, { it.label }, SearchSort.RELEVANCE) { SearchState.sort = it }
                if (SearchState.filtered) TextButton(onClick = {
                    SearchState.length = SearchLength.ANY; SearchState.uploaded = SearchUploaded.ANY; SearchState.sort = SearchSort.RELEVANCE
                }) { Text("Clear filters") }
            }
            val options = SearchState.options
            val order = SearchState.sort.order
            GroupsScreen("search:$query:$options:${SearchState.sort}", rows { it.contentService.getSearchObserve(query, options) }, onOpen,
                if (SearchState.filtered) "No results for \"$query\" with these filters" else "No results for \"$query\"", grid = true, order = order)
        }
    } else {
        Message("Type in the search bar at the top and press Enter")
    }
}

/** A filter's button: its current choice (highlighted when not the default); a click lists the choices. */
@Composable
private fun <T> FilterMenu(current: T, choices: List<T>, label: (T) -> String, default: T, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = current != default,
            onClick = { open = true },
            label = { Text(label(current)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { c ->
                DropdownMenuItem(
                    text = { Text(label(c), fontWeight = if (c == current) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { open = false; if (c != current) onPick(c) },
                )
            }
        }
    }
}

/** The bar across the top of every page: the search box, centered. */
@Composable
fun TopBar(onSearch: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        SearchBox(onSearch, Modifier.widthIn(max = 720.dp).fillMaxWidth())
    }
}

/**
 * A search box. Clicking it lists past searches (those that match what's typed, each with an X to remove it), then
 * YouTube's suggestions for what's typed. Pick one with the mouse, or the arrow keys and Enter.
 * A pasted YouTube link opens it, instead of searching for it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SearchBox(onSearch: (String) -> Unit, modifier: Modifier = Modifier, autoFocus: Boolean = false) {
    var value by remember { mutableStateOf(TextFieldValue(SearchState.text, TextRange(SearchState.text.length))) }
    var suggestions by remember { mutableStateOf(listOf<String>()) }
    var highlighted by remember { mutableStateOf(-1) }
    var open by remember { mutableStateOf(false) } // the list shows (clicking or typing opens it; searching or Escape closes it)
    var focused by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var listening by remember { mutableStateOf(false) } // voice typing was started from the microphone button
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
    // Another box (or a link) changed the search: show it here too
    LaunchedEffect(SearchState.text) {
        if (SearchState.text != value.text) value = TextFieldValue(SearchState.text, TextRange(SearchState.text.length))
    }

    // YouTube's suggestions, once typing pauses
    LaunchedEffect(value.text, open) {
        val typed = value.text.trim()
        if (!open || typed.isEmpty()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(150)
        val found = withContext(Dispatchers.IO) {
            runCatching { Engine.service().contentService.getSearchTagsObserve(typed).blockingFirst() }
                .onFailure { System.err.println("Search: suggestions failed: $it") }.getOrNull()
        }
        suggestions = found.orEmpty().filter { it.isNotBlank() }.take(10)
        highlighted = -1
    }

    // Past searches first: all of the latest when nothing is typed, else those containing what's typed
    val typed = value.text.trim()
    val past = SearchHistory.items.filter { typed.isEmpty() || it.contains(typed, ignoreCase = true) }.take(if (typed.isEmpty()) 10 else 5)
    val entries = past.map { it to true } + suggestions.filterNot { s -> past.any { it.equals(s, ignoreCase = true) } }.map { it to false }

    fun search(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        value = TextFieldValue(q, TextRange(q.length))
        SearchState.text = q
        SearchHistory.add(q)
        open = false
        onSearch(q)
    }

    // Voice typing: search once the words stop coming (and give up if nothing comes)
    LaunchedEffect(value.text, listening) {
        if (!listening) return@LaunchedEffect
        if (value.text.isBlank()) { delay(20_000); listening = false; return@LaunchedEffect }
        delay(1_600)
        listening = false
        val words = value.text.trim().trimEnd('.', '?', '!')
        search(words)
        focusManager.clearFocus() // ends voice typing
    }

    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { v ->
                if (v.text != value.text && Links.parse(v.text) != null && Nav.openLink(v.text)) {
                    value = TextFieldValue(""); SearchState.text = ""; return@OutlinedTextField
                }
                if (v.text != value.text) { open = true; highlighted = -1 }
                value = v
                SearchState.text = v.text
            },
            singleLine = true,
            placeholder = {
                Text(if (listening) "Listening... say what to search for" else "Search YouTube, or paste a YouTube link",
                    color = if (listening) Accent else Color.Unspecified)
            },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (value.text.isNotEmpty()) IconButton(onClick = { value = TextFieldValue(""); SearchState.text = ""; open = true; focus.requestFocus() }) {
                        Icon(Icons.Default.Close, "Clear")
                    }
                    // Search by voice: Windows' speech recognition hears it, then it's searched for. Windows only: on a
                    // Mac, the system's own Dictation (the microphone key, or Fn twice) types into the box as usual.
                    if (windows.Platform.WINDOWS) IconButton(onClick = {
                        // Windows voice typing types what's said into the box (searched once the words stop)
                        value = TextFieldValue(""); SearchState.text = ""; open = false
                        Player.notice = null
                        focus.requestFocus()
                        listening = true
                        scope.launch {
                            delay(150) // the box has the cursor first
                            withContext(Dispatchers.IO) { Voice.startVoiceTyping() }
                        }
                    }) {
                        Icon(Icons.Default.Mic, "Search by voice", tint = if (listening) Color(0xFFFF4D4D) else LocalContentColor.current)
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search(value.text) }),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
                .onSizeChanged { size = it }
                .focusRequester(focus)
                .onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { open = true }
                .onFocusChanged { f ->
                    focused = f.isFocused
                    if (f.isFocused) open = true
                    // Leaving the box closes the list (a moment later, so a click in the list still counts)
                    else scope.launch { delay(250); if (!focused) open = false }
                }
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val showing = open && entries.isNotEmpty()
                    when (it.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            search(if (showing && highlighted in entries.indices) entries[highlighted].first else value.text); true
                        }
                        Key.DirectionDown -> {
                            if (!open) { open = true; true }
                            else if (showing) { highlighted = (highlighted + 1).coerceAtMost(entries.lastIndex); true } else false
                        }
                        Key.DirectionUp -> if (showing) { highlighted = (highlighted - 1).coerceAtLeast(-1); true } else false
                        Key.Escape -> if (open) { open = false; true } else false
                        else -> false
                    }
                },
        )
        if (open && focused && entries.isNotEmpty()) {
            val width = with(LocalDensity.current) { size.width.toDp() }
            Popup(offset = IntOffset(0, size.height + 4), properties = PopupProperties(focusable = false)) {
                // The list is its own small window: it mustn't take the keyboard from the search box
                androidx.compose.runtime.DisposableEffect(Unit) {
                    Nav.searchListOpen = true
                    onDispose { Nav.searchListOpen = false }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = 8.dp,
                    modifier = Modifier.width(width),
                ) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        entries.forEachIndexed { i, (s, isPast) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .background(if (i == highlighted) Color(0x22FFFFFF) else Color.Transparent)
                                    .clickable { search(s) }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(start = 16.dp, end = 4.dp)
                                    .heightIn(min = 38.dp),
                            ) {
                                Icon(if (isPast) Icons.Default.History else Icons.Default.Search, null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                // What was typed plain, the rest in bold (like YouTube); past searches in the accent color
                                Text(
                                    buildAnnotatedString {
                                        if (typed.isNotEmpty() && s.startsWith(typed, ignoreCase = true)) {
                                            append(s.substring(0, typed.length))
                                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(typed.length)) }
                                        } else append(s)
                                    },
                                    color = if (isPast) Accent else Color.Unspecified,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(start = 14.dp),
                                )
                                if (isPast) IconButton(
                                    onClick = { SearchHistory.remove(s); highlighted = -1; focus.requestFocus() },
                                    modifier = Modifier.size(34.dp),
                                ) { Icon(Icons.Default.Close, "Remove from search history", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
