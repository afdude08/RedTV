package smarttube.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Downloads and caches thumbnails (most recent 400). */
object Thumbnails {
    private val client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val cache = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > 400
    }

    suspend fun load(rawUrl: String): ImageBitmap? {
        val url = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        synchronized(cache) { cache[url] }?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(20)).GET().build()
                val bytes = client.send(req, HttpResponse.BodyHandlers.ofByteArray()).body()
                SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
            }.getOrNull()?.also { synchronized(cache) { cache[url] = it } }
        }
    }
}

@Composable
fun Thumbnail(url: String?, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, url) { value = url?.let { Thumbnails.load(it) } }
    Box(modifier.background(Color(0xFF26262B))) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

const val CARD_WIDTH = 280

/** A video, channel or playlist card: thumbnail, title, channel. */
@Composable
fun MediaCard(item: MediaItem, onOpen: (MediaItem) -> Unit, modifier: Modifier = Modifier) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val isChannel = item.type == MediaItem.TYPE_CHANNEL
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) Color(0xFF2E2E35) else Color.Transparent)
            .hoverable(hover)
            .clickable { onOpen(item) }
            .padding(6.dp)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            if (isChannel) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1E1E22)))
                Thumbnail(item.cardImageUrl, Modifier.fillMaxHeight(0.8f).aspectRatio(1f).clip(CircleShape))
            } else {
                Thumbnail(item.cardImageUrl, Modifier.fillMaxSize())
                val badge = when {
                    item.isLive -> "LIVE"
                    item.type == MediaItem.TYPE_PLAYLIST -> item.badgeText?.takeIf { it.isNotBlank() } ?: "Playlist"
                    else -> item.badgeText?.takeIf { it.isNotBlank() } ?: item.durationMs.takeIf { it > 0 }?.let(::formatDuration)
                }
                if (badge != null) {
                    Text(
                        badge,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                            .background(if (item.isLive) Color(0xFFCC0000) else Color(0xCC000000), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (item.percentWatched > 0) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF)))
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(item.percentWatched.coerceIn(0, 100) / 100f).height(3.dp).background(Accent))
                }
            }
        }
        Text(
            item.title ?: "",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        val second = item.secondTitle?.toString()?.takeIf { it.isNotBlank() } ?: item.author
        if (!second.isNullOrBlank()) {
            Text(
                second,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
