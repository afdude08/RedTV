package smarttube.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import io.reactivex.Observable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import smarttube.player.SabrPlayer
import java.io.File
import kotlin.concurrent.thread

/** SmartTube's engine (MediaServiceCore), started in the background when the window opens. */
object Engine {
    private val ready = CompletableDeferred<ServiceManager>()

    /** Changes whenever the signed-in account changes, so screens reload. */
    var accountVersion by mutableIntStateOf(0)
        private set
    var account by mutableStateOf<Account?>(null)
        private set

    fun start() {
        thread(isDaemon = true, name = "engine-init") {
            try {
                GlobalPreferences.instance(Context())
                val service = YouTubeServiceManager.instance()
                awaitSavedAccount(service)
                account = service.signInService.selectedAccount
                System.err.println("Engine ready; signed in: ${account != null}")
                ready.complete(service)
            } catch (e: Throwable) {
                e.printStackTrace()
                ready.completeExceptionally(e)
            }
        }
    }

    suspend fun service(): ServiceManager = ready.await()

    /** The engine restores a saved account on a background thread; wait for it so the first screen is personal. */
    private fun awaitSavedAccount(service: ServiceManager) {
        val saved = File(Context.homeDir(), "files/global_prefs/media_service_account_data")
        if (!saved.isFile || saved.length() == 0L) return
        val deadline = System.currentTimeMillis() + 10_000
        while (service.signInService.selectedAccount == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
    }

    fun refreshAccount(service: ServiceManager) {
        account = service.signInService.selectedAccount
        accountVersion++
    }
}

/** An engine Observable as a Flow; the (blocking) engine work runs on the IO dispatcher. */
fun <T : Any> Observable<T>.asFlow(): Flow<T> = callbackFlow {
    val d = subscribe({ trySend(it) }, { close(it) }, { close() })
    awaitClose { d.dispose() }
}.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

/** One video at a time, in the SABR player window; state is shown in the app's bottom bar. */
object Playback {
    var title by mutableStateOf<String?>(null)
        private set
    var status by mutableStateOf("")
        private set
    @Volatile private var current: SabrPlayer? = null
    @Volatile private var generation = 0

    fun play(item: MediaItem) {
        stop()
        val gen = ++generation
        title = item.title ?: item.videoId
        if (item.isLive || item.isUpcoming) {
            status = "Live streams aren't supported yet"
            return
        }
        status = "Loading..."
        thread(isDaemon = true, name = "playback") {
            try {
                val service = kotlinx.coroutines.runBlocking { Engine.service() }
                val info = service.mediaItemService.getFormatInfo(item.videoId)
                if (gen != generation) return@thread
                when {
                    info == null -> status = "Couldn't load this video"
                    info.isUnplayable -> status = info.playabilityReason ?: "This video can't be played"
                    !info.containsSabrFormats() -> status = "This video's format isn't supported yet"
                    else -> {
                        val player = SabrPlayer(info, title ?: item.videoId)
                        current = player
                        player.play(status = { if (gen == generation) status = it.trim() })
                        if (gen == generation) { current = null; title = null; status = "" }
                    }
                }
            } catch (e: Exception) {
                if (gen == generation) status = "Playback failed: ${e.message}"
            }
        }
    }

    fun stop() {
        generation++
        current?.stop()
        current = null
        title = null
        status = ""
    }
}
