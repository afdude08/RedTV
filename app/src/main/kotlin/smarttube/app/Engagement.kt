package smarttube.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The open video's likes, dislikes and comments key, from the engine's metadata (dislike counts from Return
 * YouTube Dislike, as in SmartTube). Liking/disliking needs a signed-in account.
 */
object Engagement {
    var likeStatus by mutableIntStateOf(MediaItemMetadata.LIKE_STATUS_INDIFFERENT)
        private set
    var likeCount by mutableStateOf<String?>(null)
        private set
    var dislikeCount by mutableStateOf<String?>(null)
        private set
    /** Opens the video's comments (null: none, turned off, or not loaded yet). */
    var commentsKey by mutableStateOf<String?>(null)
        private set
    /** The same comments, newest first (null: not offered). */
    var newestCommentsKey by mutableStateOf<String?>(null)
        private set
    /** How many comments, as YouTube shows it ("2.4M"). */
    var commentsCount by mutableStateOf<String?>(null)
        private set
    /** The video's details have come: no comments key now means its comments are turned off. */
    var loaded by mutableStateOf(false)
        private set
    var showComments by mutableStateOf(false)
    /** A live stream's chat (null: not live, chat turned off, or not loaded yet). */
    var liveChatKey by mutableStateOf<String?>(null)
        private set
    /** The channel's id and name, and whether the signed-in account is subscribed to it. */
    var channelId by mutableStateOf<String?>(null)
        private set
    var author by mutableStateOf<String?>(null)
        private set
    var subscribed by mutableStateOf(false)
        private set
    /** What plays when this video ends: the playlist's next video, or YouTube's "up next". */
    var nextVideo by mutableStateOf<MediaItem?>(null)
        private set
    /** The video's chapters (title, start), in order; empty when it has none. */
    var chapters by mutableStateOf(listOf<Pair<String, Long>>())
        private set

    /** The video's description, views and upload date, for the box under the video. */
    var description by mutableStateOf<String?>(null)
        private set
    var viewCount by mutableStateOf<String?>(null)
        private set
    var publishedDate by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var item: MediaItem? = null

    fun load(media: MediaItem) {
        item = media
        likeStatus = MediaItemMetadata.LIKE_STATUS_INDIFFERENT
        likeCount = null; dislikeCount = null; commentsKey = null; liveChatKey = null
        newestCommentsKey = null; commentsCount = null; loaded = false
        channelId = media.channelId; author = media.author; subscribed = false; nextVideo = null; chapters = emptyList()
        description = null; viewCount = null; publishedDate = null
        job?.cancel()
        job = scope.launch {
            val service = Engine.service()
            val md = runCatching { service.mediaItemService.getMetadata(media) }
                .onFailure { System.err.println("Engagement: metadata failed: $it") }.getOrNull() ?: return@launch
            if (item !== media) return@launch
            likeStatus = md.likeStatus
            likeCount = md.likeCount
            dislikeCount = md.dislikeCount
            commentsKey = md.commentsKey
            newestCommentsKey = md.newestCommentsKey
            commentsCount = md.commentsCount?.takeIf { it.isNotBlank() }
            loaded = true
            liveChatKey = md.liveChatKey?.takeIf { it.isNotBlank() }
            channelId = md.channelId ?: channelId
            author = md.author ?: author
            // Opened from a link: only the id was known, the title comes now
            if (media.title.isNullOrBlank()) md.title?.takeIf { it.isNotBlank() }?.let { Player.title = it }
            subscribed = md.isSubscribed
            description = md.description?.takeIf { it.isNotBlank() }
            viewCount = md.viewCount?.takeIf { it.isNotBlank() }
            publishedDate = md.publishedDate?.takeIf { it.isNotBlank() }
            nextVideo = md.nextVideo
            chapters = md.chapters.orEmpty().mapNotNull { c -> c.title?.let { it to c.startTimeMs } }.sortedBy { it.second }
            if (dislikeCount.isNullOrBlank()) launch {
                runCatching { service.mediaItemService.getDislikeDataObserve(media.videoId).blockingFirst() }
                    .getOrNull()?.let { if (item === media) { dislikeCount = it.dislikeCount; if (likeCount.isNullOrBlank()) likeCount = it.likeCount } }
            }
        }
    }

    fun clear() {
        item = null
        job?.cancel()
        likeCount = null; dislikeCount = null; commentsKey = null; liveChatKey = null
        newestCommentsKey = null; commentsCount = null; loaded = false
        nextVideo = null; chapters = emptyList()
        description = null; viewCount = null; publishedDate = null
    }

    /** Subscribe to (or unsubscribe from) this video's channel. Shown at once; undone if YouTube refuses. */
    fun toggleSubscribe() {
        val id = channelId ?: return
        if (Engine.account == null) { Player.hint = "Sign in (Account) to subscribe"; return }
        val after = !subscribed
        subscribed = after
        scope.launch {
            try {
                val s = Engine.service().mediaItemService
                if (after) s.subscribe(id) else s.unsubscribe(id)
            } catch (e: Exception) {
                System.err.println("Engagement: subscribe failed: $e")
                if (channelId == id) { subscribed = !after; Player.hint = "Couldn't save that (${e.message ?: "error"})" }
            }
        }
    }

    fun toggleLike() = rate(MediaItemMetadata.LIKE_STATUS_LIKE)
    fun toggleDislike() = rate(MediaItemMetadata.LIKE_STATUS_DISLIKE)

    /** Like or dislike (or take it back when it's already set). Shown at once; undone if YouTube refuses. */
    private fun rate(status: Int) {
        val media = item ?: return
        if (Engine.account == null) { Player.hint = "Sign in (Account) to like or dislike videos"; return }
        val before = likeStatus
        val after = if (before == status) MediaItemMetadata.LIKE_STATUS_INDIFFERENT else status
        likeStatus = after
        if (before == MediaItemMetadata.LIKE_STATUS_LIKE) likeCount = bump(likeCount, -1)
        if (after == MediaItemMetadata.LIKE_STATUS_LIKE) likeCount = bump(likeCount, +1)
        if (before == MediaItemMetadata.LIKE_STATUS_DISLIKE) dislikeCount = bump(dislikeCount, -1)
        if (after == MediaItemMetadata.LIKE_STATUS_DISLIKE) dislikeCount = bump(dislikeCount, +1)
        scope.launch {
            val s = Engine.service().mediaItemService
            try {
                when {
                    after == MediaItemMetadata.LIKE_STATUS_LIKE -> s.setLike(media)
                    after == MediaItemMetadata.LIKE_STATUS_DISLIKE -> s.setDislike(media)
                    before == MediaItemMetadata.LIKE_STATUS_LIKE -> s.removeLike(media)
                    else -> s.removeDislike(media)
                }
            } catch (e: Exception) {
                System.err.println("Engagement: rating failed: $e")
                if (item === media) { load(media); Player.hint = "Couldn't save that (${e.message ?: "error"})" }
            }
        }
    }

    /** "1234" -> "1235"; counts like "1.2K" are left alone (YouTube rounds them). */
    private fun bump(count: String?, by: Int): String? {
        val digits = count?.replace(",", "")?.trim() ?: return count
        val n = digits.toLongOrNull() ?: return count
        return "%,d".format((n + by).coerceAtLeast(0))
    }
}
