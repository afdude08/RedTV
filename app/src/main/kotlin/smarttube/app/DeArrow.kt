package smarttube.app

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * DeArrow (dearrow.ajay.app, by SponsorBlock's makers): titles and thumbnails its community wrote in place of
 * clickbait ones, through the engine (one look-up per video, as in SmartTube). Remembered for the session.
 */
object DeArrow {
    data class Branding(val title: String?, val thumbnailUrl: String?)

    /** videoId -> what DeArrow has (both null when it has nothing). Compose state, so cards change when it comes. */
    private val known = mutableStateMapOf<String, Branding>()
    private val asked = java.util.Collections.synchronizedSet(HashSet<String>())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(6) // a few at a time, so a page of cards doesn't hammer the site

    /** DeArrow's branding for [videoId], looked up the first time it's asked for (null until it's known, or when it's off). */
    fun of(videoId: String?): Branding? {
        if (!Settings.deArrow || videoId == null) return null
        known[videoId]?.let { return it }
        if (asked.add(videoId)) scope.launch {
            gate.withPermit {
                val d = runCatching { Engine.service().mediaItemService.getDeArrowDataObserve(videoId).blockingFirst(null) }.getOrNull()
                known[videoId] = Branding(d?.title?.takeIf { it.isNotBlank() }, d?.thumbnailUrl?.takeIf { it.isNotBlank() })
            }
        }
        return null
    }
}
