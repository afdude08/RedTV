package smarttube.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment
import java.io.File
import java.util.Properties

/**
 * The app's settings, kept in %APPDATA%/RedTV/settings.properties. Compose state, so the player and the
 * Settings page see each change at once; every change is saved straight away.
 */
object Settings {
    private val file = File(android.content.Context.homeDir(), "settings.properties")
    private val props = Properties().apply { runCatching { file.inputStream().use { load(it) } } }

    /** The quality new videos start at: 0 = Auto, else a height (1080, 720, ...). */
    var defaultQuality by mutableStateOf(props.getProperty("defaultQuality")?.toIntOrNull() ?: 0)
        private set
    /** The speed new videos start at (the player's speed menu changes it for the video playing). */
    var defaultSpeed by mutableStateOf(props.getProperty("defaultSpeed")?.toDoubleOrNull() ?: 1.0)
        private set
    /** When a video ends, play the next one (the playlist's next, or YouTube's "up next"). */
    var autoplayNext by mutableStateOf(props.getProperty("autoplayNext")?.toBoolean() ?: true)
        private set
    /** Captions on for every video that has them, in [captionLanguage] when there is one. */
    var captionsOn by mutableStateOf(props.getProperty("captionsOn")?.toBoolean() ?: false)
        private set
    /** A language code (en, es, de, ...): the captions picked first. */
    var captionLanguage by mutableStateOf(props.getProperty("captionLanguage") ?: java.util.Locale.getDefault().language.ifEmpty { "en" })
        private set
    var sponsorBlock by mutableStateOf(props.getProperty("sponsorBlock")?.toBoolean() ?: true)
        private set
    /** Shorts left out everywhere: Home, Subscriptions, search results, channels... */
    var hideShorts by mutableStateOf(props.getProperty("hideShorts")?.toBoolean() ?: false)
        private set
    /** DeArrow: titles and thumbnails written by its community in place of clickbait ones. */
    var deArrow by mutableStateOf(props.getProperty("deArrow")?.toBoolean() ?: false)
        private set
    /** A notice when a channel you're subscribed to posts a video (checked every 15 minutes while RedTV is open). */
    var newVideoAlerts by mutableStateOf(props.getProperty("newVideoAlerts")?.toBoolean() ?: true)
        private set
    /** Phones linked with a TV code can send videos here and control the player (YouTube's "Watch on TV"). */
    var phoneRemote by mutableStateOf(props.getProperty("phoneRemote")?.toBoolean() ?: false)
        private set
    /** Channels whose videos are left out everywhere: id -> name (kept in hidden-channels.txt). */
    var hiddenChannels by mutableStateOf(loadHidden())
        private set
    /** Videos marked "Not interested" this session (YouTube remembers them; this hides them at once). */
    var notInterested by mutableStateOf(setOf<String>())
        private set

    /** The kinds of segments skipped (SponsorBlock's categories). */
    var sponsorCategories by mutableStateOf(
        props.getProperty("sponsorCategories")?.split(',')?.filter { it.isNotBlank() }?.toSet()
            ?: setOf(SponsorSegment.CATEGORY_SPONSOR, SponsorSegment.CATEGORY_SELF_PROMO, SponsorSegment.CATEGORY_INTERACTION)
    )
        private set

    fun updateDefaultQuality(v: Int) { defaultQuality = v; save("defaultQuality", v); Player.applyDefaultQuality(v) }
    fun updateDefaultSpeed(v: Double) { defaultSpeed = v; save("defaultSpeed", v) }
    fun updateAutoplayNext(v: Boolean) { autoplayNext = v; save("autoplayNext", v) }
    fun updateCaptionsOn(v: Boolean) { captionsOn = v; save("captionsOn", v) }
    fun updateCaptionLanguage(v: String) { captionLanguage = v; save("captionLanguage", v) }
    fun updateSponsorBlock(v: Boolean) { sponsorBlock = v; save("sponsorBlock", v) }
    fun updateHideShorts(v: Boolean) { hideShorts = v; save("hideShorts", v) }
    fun updateDeArrow(v: Boolean) { deArrow = v; save("deArrow", v) }
    fun updateNewVideoAlerts(v: Boolean) { newVideoAlerts = v; save("newVideoAlerts", v); Alerts.restart() }
    fun updatePhoneRemote(v: Boolean) { phoneRemote = v; save("phoneRemote", v); Remote.restart() }
    fun hideChannel(id: String, name: String) { hiddenChannels = hiddenChannels + (id to name); saveHidden() }
    fun unhideChannel(id: String) { hiddenChannels = hiddenChannels - id; saveHidden() }
    fun markNotInterested(videoId: String) { notInterested = notInterested + videoId }

    private val hiddenFile = File(android.content.Context.homeDir(), "hidden-channels.txt")
    private fun loadHidden(): Map<String, String> = runCatching {
        hiddenFile.readLines().mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] } }.toMap()
    }.getOrDefault(emptyMap())
    @Synchronized
    private fun saveHidden() {
        runCatching { hiddenFile.writeText(hiddenChannels.entries.joinToString("") { "${it.key}\t${it.value.replace('\n', ' ')}\n" }) }
            .onFailure { System.err.println("Settings: couldn't save hidden channels: $it") }
    }
    fun updateSponsorCategory(category: String, on: Boolean) {
        sponsorCategories = if (on) sponsorCategories + category else sponsorCategories - category
        save("sponsorCategories", sponsorCategories.joinToString(","))
    }

    /** Where the window was when the app was last closed: x, y, width, height (dp), and whether it was maximized. */
    data class WindowPlace(val x: Float, val y: Float, val width: Float, val height: Float, val maximized: Boolean)

    /** The saved window place, if it's still on one of the screens (a monitor may have been unplugged since). */
    fun windowPlace(): WindowPlace? {
        val v = props.getProperty("window")?.split(',') ?: return null
        val place = runCatching {
            WindowPlace(v[0].toFloat(), v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), v[4].toBoolean())
        }.getOrNull() ?: return null
        if (place.width < 400 || place.height < 300) return null
        // At least a good part of the title bar must be on a screen, so the window can be grabbed
        val titleBar = java.awt.Rectangle(place.x.toInt() + 40, place.y.toInt(), (place.width - 80).toInt().coerceAtLeast(1), 30)
        val screens = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            .map { it.defaultConfiguration.bounds }
        return place.takeIf { screens.any { it.intersects(titleBar) } }
    }

    fun saveWindowPlace(place: WindowPlace) =
        save("window", with(place) { "$x,$y,$width,$height,$maximized" })

    @Synchronized
    private fun save(key: String, value: Any) {
        props.setProperty(key, value.toString())
        runCatching {
            file.parentFile.mkdirs()
            file.outputStream().use { props.store(it, "RedTV settings") }
        }.onFailure { System.err.println("Settings: couldn't save: $it") }
    }

    val speeds = listOf(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)
    val qualityChoices = listOf(0, 2160, 1440, 1080, 720, 480, 360, 240, 144)

    /** SponsorBlock's categories, as the settings page names them. */
    val categoryNames = linkedMapOf(
        SponsorSegment.CATEGORY_SPONSOR to "Sponsors",
        SponsorSegment.CATEGORY_SELF_PROMO to "Self-promotion and merch",
        SponsorSegment.CATEGORY_INTERACTION to "Reminders to like and subscribe",
        SponsorSegment.CATEGORY_INTRO to "Intros and intermissions",
        SponsorSegment.CATEGORY_OUTRO to "End cards and credits",
        SponsorSegment.CATEGORY_PREVIEW_RECAP to "Previews and recaps",
        SponsorSegment.CATEGORY_MUSIC_OFF_TOPIC to "Non-music parts of music videos",
        SponsorSegment.CATEGORY_FILLER to "Filler and tangents",
    )

    /** Common caption languages for the settings page (any code works; these are the menu's). */
    val languages = linkedMapOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
        "pt" to "Portuguese", "ru" to "Russian", "uk" to "Ukrainian", "pl" to "Polish", "nl" to "Dutch",
        "tr" to "Turkish", "ar" to "Arabic", "hi" to "Hindi", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese",
    )
}

fun speedLabel(s: Double) = if (s == 1.0) "Normal" else "${s.toString().removeSuffix(".0")}×"
fun qualityLabel(q: Int) = if (q == 0) "Auto" else "${q}p"

@Composable
fun SettingsScreen() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        Heading("Playback")
        Choice("Default quality", qualityLabel(Settings.defaultQuality), Settings.qualityChoices.map { qualityLabel(it) to { Settings.updateDefaultQuality(it) } })
        Choice("Default speed", speedLabel(Settings.defaultSpeed), Settings.speeds.map { speedLabel(it) to { Player.changeSpeed(it) } })
        Toggle("Play the next video when one ends", "The playlist's next video, or YouTube's \"up next\"", Settings.autoplayNext, Settings::updateAutoplayNext)

        Heading("Videos")
        Toggle("Hide Shorts", "Leave Shorts out of Home, Subscriptions, search results and channels", Settings.hideShorts, Settings::updateHideShorts)

        Toggle("DeArrow: better titles and thumbnails", "Titles and thumbnails written by DeArrow's community in place of clickbait ones (dearrow.ajay.app)", Settings.deArrow, Settings::updateDeArrow)
        Toggle("New-video alerts", "A notice in the corner of the screen when a channel you're subscribed to posts a video (while RedTV is open)", Settings.newVideoAlerts, Settings::updateNewVideoAlerts)
        HiddenChannels()

        PhoneRemoteSettings()

        Heading("Captions")
        Toggle("Show captions", "On every video that has them (the CC button in the player changes it for one video)", Settings.captionsOn, Settings::updateCaptionsOn)
        Choice(
            "Caption language",
            Settings.languages[Settings.captionLanguage] ?: Settings.captionLanguage,
            Settings.languages.map { (code, name) -> name to { Settings.updateCaptionLanguage(code) } },
        )

        LinksSettings()

        Heading("SponsorBlock")
        Toggle("Skip sponsored segments", "Parts of videos marked by SponsorBlock's community (sponsor.ajay.app)", Settings.sponsorBlock, Settings::updateSponsorBlock)
        if (Settings.sponsorBlock) Settings.categoryNames.forEach { (category, name) ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp).clickable {
                Settings.updateSponsorCategory(category, category !in Settings.sponsorCategories)
            }) {
                Checkbox(checked = category in Settings.sponsorCategories, onCheckedChange = { Settings.updateSponsorCategory(category, it) })
                Text(name)
            }
        }

        Heading("About")
        Text("RedTV ${System.getProperty("jpackage.app-version") ?: ""}".trim(), fontWeight = FontWeight.SemiBold)
        Text("Built on SmartTube by Yuriy Liskov (github.com/yuliskov/SmartTube), open source under the MIT license.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Something not working: RedTV's log as a file on the Desktop, ready to send to whoever helps
        var report by remember { mutableStateOf<String?>(null) }
        OutlinedButton(onClick = { report = ProblemReport.saveToDesktop() }, modifier = Modifier.padding(top = 8.dp)) {
            Text("Save a problem report to the Desktop")
        }
        Text(report ?: "Something not working? This puts a file on your Desktop to send to whoever helps you with RedTV.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.padding(8.dp))
    }
}

/** YouTube links clicked anywhere (Discord, email...) open in SmartTube, through the Chrome add-on. */
@Composable
private fun LinksSettings() {
    Heading("Links")
    if (!windows.Platform.WINDOWS) { // the Chrome add-on is set up through Windows' registry
        Text("Copy a YouTube link and press ⌘V in RedTV to play it.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    var works by remember { mutableStateOf(ChromeLinks.addonWorks) }
    var message by remember { mutableStateOf<String?>(null) }
    // The add-on is installed outside the app: look again now and then while this page is open
    LaunchedEffect(Unit) { while (!works) { kotlinx.coroutines.delay(2000); works = ChromeLinks.addonWorks } }
    val hint = Modifier.widthIn(max = 720.dp)
    Text("Open YouTube links in RedTV")
    Text(
        if (works) "On: YouTube links you click in other apps and on websites play here. " +
            "The RedTV button in Chrome's toolbar turns it off and on."
        else "YouTube links you click in Discord, email or on a website then play here (they go through Chrome for a moment). " +
            "Every other link opens in Chrome as usual. It needs RedTV's add-on in Chrome, set up once:",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hint,
    )
    if (!works) {
        listOf(
            "1. Open Chrome's extensions page and turn on \"Developer mode\" (top right).",
            "2. Click \"Load unpacked\", paste the add-on's folder (copied by the button below) and click Select Folder.",
            "3. Click a YouTube link anywhere: it opens here.",
        ).forEach { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hint.padding(start = 8.dp)) }
        Row(Modifier.padding(vertical = 4.dp)) {
            OutlinedButton(onClick = {
                message = if (ChromeLinks.openChromeExtensions()) null else "Couldn't find Chrome. Open chrome://extensions in it yourself."
            }) { Text("Open Chrome's extensions") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                val dir = ChromeLinks.addonDir
                message = if (dir == null) "The add-on's folder is missing from this copy of RedTV."
                else {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(dir.path), null)
                    "Copied: ${dir.path}"
                }
            }) { Text("Copy the add-on's folder") }
        }
        message?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Text("Or copy a YouTube link and press Ctrl+V in RedTV.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The channels hidden with "Hide this channel", each with a button to show it again. */
@Composable
private fun HiddenChannels() {
    val hidden = Settings.hiddenChannels
    if (hidden.isEmpty()) return
    Text("Hidden channels", modifier = Modifier.padding(top = 6.dp))
    hidden.entries.sortedBy { it.value.lowercase() }.forEach { (id, name) ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 12.dp)) {
            Text(name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.TextButton(onClick = { Settings.unhideChannel(id) }) { Text("Show again") }
        }
    }
}

/** Phone as a remote: link the YouTube app on a phone with a TV code, then send videos here from it. */
@Composable
private fun PhoneRemoteSettings() {
    Heading("Phone remote")
    Toggle("Use your phone as a remote", "Pick videos in the YouTube app on your phone and play them here; pause, seek and change the volume from the phone",
        Settings.phoneRemote, Settings::updatePhoneRemote)
    if (!Settings.phoneRemote) return
    val code = Remote.pairingCode
    val hint = Modifier.widthIn(max = 720.dp)
    listOf(
        "1. In the YouTube app on your phone: tap your picture, then Settings > Watch on TV > Link with TV code.",
        "2. Type in this code and tap Link:",
    ).forEach { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hint.padding(start = 8.dp)) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
        Text(code ?: "Getting a code...", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Accent)
        Spacer(Modifier.width(16.dp))
        OutlinedButton(onClick = { Remote.newCode() }) { Text("New code") }
    }
    Text("3. Then tap the cast button in the YouTube app and pick ${Remote.screenName}. The phone stays linked.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hint.padding(start = 8.dp))
    Remote.connected?.let { Text("Connected: $it", fontSize = 12.sp, color = Accent, modifier = Modifier.padding(start = 8.dp)) }
}

@Composable
private fun Heading(text: String) {
    Spacer(Modifier.padding(4.dp))
    HorizontalDivider(color = Color(0x22FFFFFF))
    Text(text, color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Toggle(title: String, detail: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun Choice(title: String, current: String, options: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(vertical = 4.dp)) {
        Text(title, Modifier.weight(1f))
        androidx.compose.foundation.layout.Box {
            OutlinedButton(onClick = { open = true }) { Text(current) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (label, pick) ->
                    DropdownMenuItem(text = { Text(label + if (label == current) "  ✓" else "") }, onClick = { open = false; pick() })
                }
            }
        }
    }
}
