package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liskovsoft.mediaserviceinterfaces.data.CommentGroup
import com.liskovsoft.mediaserviceinterfaces.data.CommentItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Dim = Color(0xFF9A9AA2)

/** One page of comments (or of a comment's replies) from the engine; null on failure. */
private suspend fun loadComments(key: String): CommentGroup? = withContext(Dispatchers.IO) {
    runCatching { Engine.service().commentsService.getCommentsObserve(key).blockingFirst(null) }
        .onFailure { System.err.println("Comments: loading failed: $it") }.getOrNull()
}

/** A list of comments that loads more pages as it's scrolled to the end. */
private class CommentPages(private val firstKey: String) {
    val items = mutableStateListOf<CommentItem>()
    var nextKey by mutableStateOf<String?>(firstKey)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)

    suspend fun loadNext(skipId: String? = null) {
        val key = nextKey ?: return
        if (loading) return
        loading = true
        val group = loadComments(key)
        loading = false
        if (group == null) { failed = true; nextKey = null; return }
        // A reply page can start with the comment it replies to: leave that out
        items += group.comments.orEmpty().filter { it.id != null && it.id != skipId && items.none { c -> c.id == it.id } }
        nextKey = group.nextCommentsKey?.takeIf { it != key && group.comments.orEmpty().isNotEmpty() }
    }
}

/** The comments beside the video: author, time, text, likes; replies open under each comment. */
@Composable
fun CommentsPanel(modifier: Modifier = Modifier) {
    val key = Engagement.commentsKey
    Column(modifier.background(Color(0xFF141417))) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp)) {
            Text("Comments", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { Engagement.showComments = false }) { Icon(Icons.Default.Close, "Close comments", tint = Color.White) }
        }
        if (key == null) {
            Box(Modifier.fillMaxSize().padding(16.dp)) {
                Text(if (Player.live) "Live streams have a live chat instead of comments" else "No comments here (or still loading)", color = Dim)
            }
            return@Column
        }
        val pages = remember(key) { CommentPages(key) }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(pages.items, key = { it.id!! }) { c -> CommentThread(c) }
            if (pages.nextKey != null) item {
                LaunchedEffect(pages.nextKey) { pages.loadNext() }
                Text("Loading comments...", color = Dim, modifier = Modifier.padding(16.dp))
            }
            if (pages.failed && pages.items.isEmpty()) item { Text("Couldn't load the comments", color = Dim, modifier = Modifier.padding(16.dp)) }
            item { Spacer(Modifier.size(16.dp)) }
        }
    }
}

@Composable
private fun CommentThread(c: CommentItem) {
    var open by remember(c.id) { mutableStateOf(false) }
    val replies = remember(c.id) { c.nestedCommentsKey?.let { CommentPages(it) } }
    Column(Modifier.padding(horizontal = 16.dp)) {
        CommentRow(c)
        val count = c.replyCount
        if (replies != null && !c.isEmpty && !count.isNullOrBlank()) {
            TextButton(onClick = { open = !open }, modifier = Modifier.padding(start = 36.dp)) {
                Text(if (open) "Hide replies" else count, color = Color(0xFF6EA8FE), fontSize = 13.sp)
            }
            if (open) {
                LaunchedEffect(Unit) { if (replies.items.isEmpty()) replies.loadNext(skipId = c.id) }
                Column(Modifier.padding(start = 44.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    replies.items.forEach { CommentRow(it, small = true) }
                    val scope = rememberCoroutineScope()
                    when {
                        replies.loading -> Text("Loading replies...", color = Dim, fontSize = 13.sp)
                        replies.nextKey != null && replies.items.isNotEmpty() ->
                            TextButton(onClick = { scope.launch { replies.loadNext(skipId = c.id) } }) {
                                Text("More replies", color = Color(0xFF6EA8FE), fontSize = 13.sp)
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(c: CommentItem, small: Boolean = false) {
    val scope = rememberCoroutineScope()
    var liked by remember(c.id) { mutableStateOf(c.isLiked) }
    Row {
        Thumbnail(c.authorPhoto, Modifier.size(if (small) 24.dp else 32.dp).clip(CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(c.authorName, c.publishedDate).joinToString("  ·  "), color = Dim, fontSize = 12.sp)
            SelectionContainer { Text(c.message.orEmpty(), color = Color.White, fontSize = 14.sp) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                val key = c.nestedCommentsKey
                Icon(
                    if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "Like comment",
                    tint = if (liked) Color.White else Dim,
                    modifier = Modifier.size(16.dp).clickable(enabled = key != null) {
                        if (Engine.account == null) { Player.hint = "Sign in (Account) to like comments"; return@clickable }
                        liked = !liked
                        scope.launch(Dispatchers.IO) {
                            runCatching { Engine.service().commentsService.toggleLikeObserve(key!!).blockingSubscribe() }
                                .onFailure { liked = !liked; Player.hint = "Couldn't like that comment" }
                        }
                    },
                )
                Spacer(Modifier.width(6.dp))
                Text(c.likeCount.orEmpty(), color = Dim, fontSize = 12.sp)
            }
        }
    }
}

/** A live stream's chat beside the video: the newest messages at the bottom, as they come in (the last 200). */
@Composable
fun LiveChatPanel(modifier: Modifier = Modifier) {
    val key = Engagement.liveChatKey ?: return
    val messages = remember(key) { mutableStateListOf<com.liskovsoft.mediaserviceinterfaces.data.ChatItem>() }
    var failed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        runCatching {
            Engine.service().liveChatService.openLiveChatObserve(key).asFlow().collect { c ->
                if (!c.message.isNullOrBlank() && messages.none { it.id != null && it.id == c.id }) {
                    messages += c
                    if (messages.size > 200) messages.removeRange(0, messages.size - 200)
                }
            }
        }.onFailure { if (it !is kotlinx.coroutines.CancellationException) { System.err.println("LiveChat: $it"); failed = true } }
    }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // Follow the newest message, unless the chat has been scrolled up to read
    LaunchedEffect(messages.size) {
        val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (messages.isNotEmpty() && last >= messages.size - 4) list.scrollToItem(messages.size - 1)
    }
    Column(modifier.background(Color(0xFF141417))) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp)) {
            Text("Live chat", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { Engagement.showComments = false }) { Icon(Icons.Default.Close, "Close chat", tint = Color.White) }
        }
        if (messages.isEmpty()) Text(if (failed) "Couldn't open the chat" else "Waiting for messages...", color = Dim, modifier = Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages.size) { i ->
                val c = messages[i]
                Row(Modifier.padding(horizontal = 16.dp)) {
                    Thumbnail(c.authorPhoto, Modifier.size(24.dp).clip(CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = Dim, fontWeight = FontWeight.SemiBold)); append(c.authorName.orEmpty()); pop()
                            append("  ")
                            append(c.message.orEmpty())
                        },
                        color = Color.White, fontSize = 13.sp,
                    )
                }
            }
        }
    }
}
