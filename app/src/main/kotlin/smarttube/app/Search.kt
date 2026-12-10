package smarttube.app

import androidx.compose.foundation.background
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
}

/** The Search page: the box, and the results of what was searched for. */
@Composable
fun SearchScreen(onOpen: (MediaItem) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        SearchBox({ SearchState.query = it }, Modifier.padding(horizontal = 24.dp, vertical = 12.dp).fillMaxWidth(0.6f), autoFocus = true)
        val query = SearchState.query
        if (query.isNotEmpty()) {
            GroupsScreen("search:$query", rows { it.contentService.getSearchObserve(query) }, onOpen, "No results for \"$query\"")
        } else {
            Message("Type something and press Enter")
        }
    }
}

/** Home: the search box above the videos. Searching goes to the Search page with the results. */
@Composable
fun HomeScreen(key: String, onOpen: (MediaItem) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        SearchBox(
            { SearchState.query = it; Nav.section = Section.SEARCH },
            Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp).fillMaxWidth(0.6f),
        )
        GroupsScreen(key, rows { it.contentService.homeObserve }, onOpen)
    }
}

/**
 * A search box with YouTube's suggestions for what's typed, in a list under it (pick one with the mouse, or the
 * arrow keys and Enter). A pasted YouTube link opens it, instead of searching for it.
 */
@Composable
fun SearchBox(onSearch: (String) -> Unit, modifier: Modifier = Modifier, autoFocus: Boolean = false) {
    var value by remember { mutableStateOf(TextFieldValue(SearchState.text, TextRange(SearchState.text.length))) }
    var suggestions by remember { mutableStateOf(listOf<String>()) }
    var highlighted by remember { mutableStateOf(-1) }
    var open by remember { mutableStateOf(false) } // the list shows (typing opens it; searching or Escape closes it)
    var focused by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }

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

    fun search(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        value = TextFieldValue(q, TextRange(q.length))
        SearchState.text = q
        open = false
        onSearch(q)
    }

    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { v ->
                if (v.text != value.text && Links.parse(v.text) != null && Nav.openLink(v.text)) {
                    value = TextFieldValue(""); SearchState.text = ""; return@OutlinedTextField
                }
                if (v.text != value.text) open = true
                value = v
                SearchState.text = v.text
            },
            singleLine = true,
            placeholder = { Text("Search YouTube, or paste a YouTube link") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = if (value.text.isEmpty()) null else {
                { IconButton(onClick = { value = TextFieldValue(""); SearchState.text = ""; focus.requestFocus() }) { Icon(Icons.Default.Close, "Clear") } }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search(value.text) }),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
                .onSizeChanged { size = it }
                .focusRequester(focus)
                .onFocusChanged { f ->
                    focused = f.isFocused
                    // Leaving the box closes the list (a moment later, so a click on a suggestion still counts)
                    if (!f.isFocused) scope.launch { delay(250); if (!focused) open = false }
                }
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val showing = open && suggestions.isNotEmpty()
                    when (it.key) {
                        Key.Enter, Key.NumPadEnter -> {
                            search(if (showing && highlighted in suggestions.indices) suggestions[highlighted] else value.text); true
                        }
                        Key.DirectionDown -> {
                            if (!open) { open = true; true }
                            else if (showing) { highlighted = (highlighted + 1).coerceAtMost(suggestions.lastIndex); true } else false
                        }
                        Key.DirectionUp -> if (showing) { highlighted = (highlighted - 1).coerceAtLeast(-1); true } else false
                        Key.Escape -> if (open) { open = false; true } else false
                        else -> false
                    }
                },
        )
        if (open && suggestions.isNotEmpty()) {
            val width = with(LocalDensity.current) { size.width.toDp() }
            Popup(offset = IntOffset(0, size.height + 4), properties = PopupProperties(focusable = false)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = 8.dp,
                    modifier = Modifier.width(width),
                ) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        val typed = value.text.trim()
                        suggestions.forEachIndexed { i, s ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .background(if (i == highlighted) Color(0x22FFFFFF) else Color.Transparent)
                                    .clickable { search(s) }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp))
                                // What was typed plain, the rest of the suggestion in bold (like YouTube)
                                Text(
                                    buildAnnotatedString {
                                        if (typed.isNotEmpty() && s.startsWith(typed, ignoreCase = true)) {
                                            append(s.substring(0, typed.length))
                                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(typed.length)) }
                                        } else append(s)
                                    },
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
