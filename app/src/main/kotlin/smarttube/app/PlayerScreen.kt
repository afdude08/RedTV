package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Popup
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon

/** Video on top, controls underneath (mpv draws in a native window, so nothing can be drawn over the video). */
@Composable
fun PlayerScreen() {
    // Screen off: keep the computer from going to sleep while the sound plays (the display may still turn off)
    val keepAwake = Player.screenOff && Player.playing
    DisposableEffect(keepAwake) {
        Power.keepSystemAwake(keepAwake)
        onDispose { Power.keepSystemAwake(false) }
    }
    // One layout for the full and mini player: mpv draws into the video panel's window, and a new panel would be a
    // new window (the picture would stop)
    val mini = Player.mini
    Row(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (!Player.fullscreen && !mini) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 4.dp, end = 8.dp)) {
                    IconButton(onClick = { Player.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(Player.title, style = MaterialTheme.typography.titleMedium, color = Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // The channel: click to see all its videos
                        val channelId = Engagement.channelId
                        val author = Engagement.author
                        if (channelId != null && !author.isNullOrBlank()) ChannelName(author, channelId, color = Accent, fontSize = 14.sp)
                    }
                    Text(Player.description, fontSize = 12.sp, color = Color(0xFF9A9AA2), modifier = Modifier.padding(horizontal = 8.dp))
                    SubscribeButton()
                    RatingButtons()
                    SaveButton()
                    TextButton(onClick = { Engagement.showComments = !Engagement.showComments }) {
                        Icon(Icons.Outlined.ChatBubbleOutline, null, tint = Color.White, modifier = Modifier.padding(end = 6.dp))
                        Text(when {
                            Player.live -> "Live chat"
                            Engagement.commentsKey != null -> listOfNotNull("Comments", Engagement.commentsCount).joinToString("  ")
                            Engagement.loaded -> "Comments off"
                            else -> "Comments"
                        }, color = Color.White)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (windows.Platform.MAC) MacVideo.VideoPanel()
                else SwingPanel(background = Color.Black, modifier = Modifier.fillMaxSize(), factory = { Player.canvas })
            }
            if (mini) MiniControls() else if (!Player.screenOff) Controls()
            if (!Player.fullscreen && !mini) DescriptionBox()
        }
        if (Engagement.showComments && !Player.fullscreen && !mini) {
            if (Player.live && Engagement.liveChatKey != null) LiveChatPanel(Modifier.width(400.dp).fillMaxHeight())
            else CommentsPanel(Modifier.width(400.dp).fillMaxHeight())
        }
    }
}

/** Save: to Watch Later, or to one of your playlists. */
@Composable
private fun SaveButton() {
    val videoId = Player.item?.videoId ?: return
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = Color.White, modifier = Modifier.padding(end = 6.dp))
            Text("Save", color = Color.White)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Watch Later") }, onClick = { open = false; Library.watchLater(videoId) })
            DropdownMenuItem(text = { Text("Save to playlist...") }, onClick = { open = false; Library.saveToPlaylist(videoId, Player.title) })
        }
    }
}

/**
 * The mini player: the window shrinks to a small one in the corner of the screen that stays on top of other
 * windows, with only the video and a few controls. The button with the arrows makes it big again.
 */
@Composable
private fun MiniControls() {
    run {
        Column(Modifier.fillMaxWidth().background(Color(0xFF0E0E10)).padding(horizontal = 4.dp)) {
            if (!Player.live) {
                val duration = Player.durationMs.coerceAtLeast(1)
                var dragging by remember { mutableStateOf<Float?>(null) }
                Slider(
                    value = dragging ?: (Player.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { Player.seekTo((it * duration).toLong()) }; dragging = null },
                    colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0x44FFFFFF)),
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Player.seekBy(-10_000) }) { Icon(Icons.Default.Replay10, "Back 10 seconds", tint = Color.White) }
                IconButton(onClick = { Player.togglePause() }) {
                    Icon(if (Player.ended) Icons.Default.Replay else if (Player.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause", tint = Color.White)
                }
                IconButton(onClick = { Player.seekBy(10_000) }) { Icon(Icons.Default.Forward10, "Forward 10 seconds", tint = Color.White) }
                Text(if (Player.live) "LIVE" else formatDuration(Player.positionMs), color = Color.White, fontSize = 12.sp)
                Text(Player.title, color = Color(0xFFB0B0B8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                IconButton(onClick = { Player.mini = false }) { Icon(Icons.Default.OpenInFull, "Back to the full window", tint = Color.White) }
                IconButton(onClick = { Player.close() }) { Icon(Icons.Default.Close, "Close the video", tint = Color.White) }
            }
        }
    }
}

/** Subscribe / Subscribed, for the video's channel. */
@Composable
private fun SubscribeButton() {
    if (Engagement.channelId == null) return
    val subscribed = Engagement.subscribed
    FilledTonalButton(
        onClick = { Engagement.toggleSubscribe() },
        colors = if (subscribed) ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFF2A2A30), contentColor = Color(0xFFB0B0B8))
                 else ButtonDefaults.filledTonalButtonColors(containerColor = Color.White, contentColor = Color.Black),
        modifier = Modifier.padding(horizontal = 6.dp),
    ) { Text(if (subscribed) "Subscribed" else "Subscribe", fontWeight = FontWeight.SemiBold) }
}

/** Like / dislike, with the counts (dislikes as estimated by Return YouTube Dislike). */
@Composable
private fun RatingButtons() {
    val liked = Engagement.likeStatus == com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata.LIKE_STATUS_LIKE
    val disliked = Engagement.likeStatus == com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata.LIKE_STATUS_DISLIKE
    TextButton(onClick = { Engagement.toggleLike() }) {
        Icon(if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "Like", tint = Color.White)
        Engagement.likeCount?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color.White, modifier = Modifier.padding(start = 6.dp)) }
    }
    TextButton(onClick = { Engagement.toggleDislike() }) {
        Icon(if (disliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown, "Dislike", tint = Color.White)
        Engagement.dislikeCount?.takeIf { it.isNotBlank() }?.let { Text(it, color = Color.White, modifier = Modifier.padding(start = 6.dp)) }
    }
}

@Composable
private fun Controls() {
    val draggingState = remember { mutableStateOf<Float?>(null) }
    val dragging by draggingState
    val duration = Player.durationMs.coerceAtLeast(1)
    val shown = dragging?.let { (it * duration).toLong() } ?: Player.positionMs

    Column(Modifier.fillMaxWidth().background(Color(0xFF0E0E10)).padding(horizontal = 12.dp)) {
        if (!Player.live) SeekBar(duration, draggingState)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
            IconButton(onClick = { Player.seekBy(-10_000) }) { Icon(Icons.Default.Replay10, "Back 10 seconds", tint = Color.White) }
            IconButton(onClick = { Player.togglePause() }) {
                val icon = when {
                    Player.ended -> Icons.Default.Replay
                    Player.playing -> Icons.Default.Pause
                    else -> Icons.Default.PlayArrow
                }
                Icon(icon, "Play/pause", tint = Color.White)
            }
            IconButton(onClick = { Player.seekBy(10_000) }) { Icon(Icons.Default.Forward10, "Forward 10 seconds", tint = Color.White) }
            Spacer(Modifier.width(8.dp))
            if (Player.live) Text("LIVE", color = Color(0xFFFF4E45), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            else Text("${formatDuration(shown)} / ${formatDuration(Player.durationMs)}", color = Color.White, fontSize = 13.sp)
            // The chapter playing (or under the seek bar's thumb while dragging)
            Engagement.chapters.lastOrNull { it.second <= shown }?.let { (name, _) ->
                Text("  ·  $name", color = Color(0xFFD0D0D8), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 260.dp))
            }
            Spacer(Modifier.width(16.dp))
            Player.hint?.let { h -> LaunchedEffect(h) { kotlinx.coroutines.delay(8_000); if (Player.hint == h) Player.hint = null } }
            val next = Player.upNext
            if (next != null) {
                Text("Up next in ${Player.upNextInSec} s: ${next.title ?: ""}", color = Color.White, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { Player.playUpNextNow() }) { Text("Play now", color = Accent) }
                TextButton(onClick = { Player.cancelUpNext() }) { Text("Cancel", color = Color.White) }
            } else Text(Player.status.ifEmpty { Player.hint ?: "" }, color = Color(0xFFB0B0B8), fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            QualityMenu()
            CaptionsMenu()
            SpeedMenu()
            SleepTimerMenu()
            IconButton(onClick = { Player.turnScreenOff(true) }) {
                Icon(Icons.Default.Bedtime, "Screen off (sound only)", tint = Color.White)
            }
            IconButton(onClick = { Player.changeVolume(if (Player.volume > 0) 0 else 100) }) {
                Icon(if (Player.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute", tint = Color.White)
            }
            Slider(
                value = Player.volume / 100f,
                onValueChange = { Player.changeVolume((it * 100).toInt()) },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x44FFFFFF)),
                modifier = Modifier.width(110.dp),
            )
            if (!Player.fullscreen) IconButton(onClick = { Player.mini = true }) {
                Icon(Icons.Default.PictureInPictureAlt, "Mini player (small window on top)", tint = Color.White)
            }
            IconButton(onClick = { Player.fullscreen = !Player.fullscreen }) {
                Icon(if (Player.fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, "Fullscreen", tint = Color.White)
            }
        }
    }
}

/**
 * The seek bar, with a preview above it while the mouse is over it or the thumb is dragged: the picture at that
 * point (YouTube's storyboard), its time and its chapter.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SeekBar(duration: Long, draggingState: androidx.compose.runtime.MutableState<Float?>) {
    // Read through the state, not a copy: a quick click lets go before the screen is redrawn, and a copy taken
    // before the press would still say "not dragging", so the click didn't seek
    var dragging by draggingState
    var hoverX by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableStateOf(1) }
    var height by remember { mutableStateOf(0) }
    val inset = with(LocalDensity.current) { 10.dp.toPx() } // the track runs between the thumb's half-widths
    val trackFraction = { x: Float -> ((x - inset) / (width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f) }
    Box(
        Modifier.fillMaxWidth()
            .onSizeChanged { width = it.width; height = it.height }
            .onPointerEvent(PointerEventType.Enter, PointerEventPass.Initial) { hoverX = it.changes.first().position.x }
            .onPointerEvent(PointerEventType.Move, PointerEventPass.Initial) { hoverX = it.changes.first().position.x }
            .onPointerEvent(PointerEventType.Exit, PointerEventPass.Initial) { hoverX = null }
    ) {
        Slider(
            value = dragging ?: (Player.positionMs.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { Player.seekTo((it * duration).toLong()) }; dragging = null },
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0x44FFFFFF)),
            modifier = Modifier.fillMaxWidth(),
        )
        SeekBarMarks(duration, Modifier.matchParentSize())
        val fraction = dragging ?: hoverX?.let(trackFraction)
        if (fraction != null && Player.durationMs > 0) {
            val ms = (fraction * duration).toLong()
            val x = inset + fraction * (width - 2 * inset)
            val previewWidth = with(LocalDensity.current) { 200.dp.toPx() }
            val left = (x - previewWidth / 2).coerceIn(0f, (width - previewWidth).coerceAtLeast(0f))
            Popup(alignment = Alignment.BottomStart, offset = IntOffset(left.toInt(), -height + with(LocalDensity.current) { 6.dp.toPx() }.toInt())) {
                SeekPreview(ms)
            }
        }
    }
}

/** The frame at [ms] from the storyboard (if any), with its time and chapter. */
@Composable
private fun SeekPreview(ms: Long) {
    val sb = Player.storyboard
    Column(
        Modifier.width(200.dp).background(Color(0xE6101014), RoundedCornerShape(6.dp)).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val groupMs = sb?.groupDurationMS ?: 0
        if (sb != null && groupMs > 0) {
            val size = sb.groupSize
            val cols = size.colCount.coerceAtLeast(1)
            val rows = size.rowCount.coerceAtLeast(1)
            val eachMs = size.durationEachMS.takeIf { it > 0 } ?: (groupMs / (cols * rows)).coerceAtLeast(1)
            val url = runCatching { sb.getGroupUrl((ms / groupMs).toInt()) }.getOrNull()
            val pos = ((ms % groupMs) / eachMs).toInt().coerceIn(0, cols * rows - 1)
            var sheet by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
            LaunchedEffect(url) { url?.let { u -> Thumbnails.load(u)?.let { sheet = u to it } } }
            val img = sheet?.takeIf { it.first == url }?.second
            val tileW = if (size.width > 0) size.width else (img?.width ?: 160) / cols
            val tileH = if (size.height > 0) size.height else (img?.height ?: 90) / rows
            Canvas(Modifier.size(192.dp, (192f * tileH / tileW.coerceAtLeast(1)).dp).background(Color.Black)) {
                if (img != null) drawImage(
                    img,
                    srcOffset = IntOffset((pos % cols) * tileW, (pos / cols) * tileH),
                    srcSize = IntSize(tileW, tileH),
                    dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt()),
                )
            }
        }
        Text(formatDuration(ms), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 2.dp))
        Engagement.chapters.lastOrNull { it.second <= ms }?.let { (name, _) ->
            Text(name, color = Color(0xFFD0D0D8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** On the seek bar: SponsorBlock's segments (green) and the chapters' starts (gaps). */
@Composable
private fun SeekBarMarks(duration: Long, modifier: Modifier) {
    val marks = Player.sponsorMarks
    val chapters = Engagement.chapters
    if (marks.isEmpty() && chapters.size < 2) return
    // Inside the slider's track: it runs between the thumb's half-widths
    Canvas(modifier.padding(horizontal = 10.dp)) {
        val y = size.height / 2
        marks.forEach { r ->
            val x0 = size.width * r.first / duration
            val x1 = size.width * r.last / duration
            drawRect(Color(0xFF00D400), Offset(x0, y - 2.dp.toPx()), Size((x1 - x0).coerceAtLeast(2f), 4.dp.toPx()))
        }
        chapters.drop(1).forEach { (_, start) ->
            val x = size.width * start / duration
            drawRect(Color(0xFF0E0E10), Offset(x - 1.5f, y - 3.dp.toPx()), Size(3f, 6.dp.toPx()))
        }
    }
}

/** CC: off, or one of the video's captions. */
@Composable
private fun CaptionsMenu() {
    if (Player.live || Player.captions.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(if (Player.caption != null) Icons.Default.ClosedCaption else Icons.Default.ClosedCaptionOff, "Captions", tint = Color.White)
        }
        var translations by remember { mutableStateOf(false) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false; translations = false }) {
            val (translated, own) = Player.captions.partition { Player.isTranslation(it) }
            val pick: (com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle?) -> Unit = { open = false; translations = false; Player.chooseCaption(it) }
            if (!translations) {
                DropdownMenuItem(text = { Text("Off" + if (Player.caption == null) "  ✓" else "") }, onClick = { pick(null) })
                own.forEach { c -> DropdownMenuItem(text = { Text(Player.captionLabel(c) + if (c == Player.caption) "  ✓" else "") }, onClick = { pick(c) }) }
                if (translated.isNotEmpty()) DropdownMenuItem(
                    text = { Text("Translate to…" + (Player.caption?.takeIf { it in translated }?.let { "  (" + Player.captionLabel(it).removeSuffix(" (translated)") + ")" } ?: "")) },
                    onClick = { translations = true },
                )
            } else {
                DropdownMenuItem(text = { Text("‹ Back") }, onClick = { translations = false })
                translated.sortedBy { Player.captionLabel(it) }.forEach { c ->
                    DropdownMenuItem(text = { Text(Player.captionLabel(c).removeSuffix(" (translated)") + if (c == Player.caption) "  ✓" else "") }, onClick = { pick(c) })
                }
            }
        }
    }
}

@Composable
private fun SpeedMenu() {
    if (Player.live) return
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(if (Player.speed == 1.0) "1×" else speedLabel(Player.speed), color = Color.White, fontWeight = FontWeight.SemiBold)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Settings.speeds.forEach { v ->
                DropdownMenuItem(text = { Text(speedLabel(v) + if (v == Player.speed) "  ✓" else "") }, onClick = { open = false; Player.changeSpeed(v) })
            }
        }
    }
}

/** Sleep timer: pause after a while (the sound fades out over the last 30 s), or at the end of this video. */
@Composable
private fun SleepTimerMenu() {
    var open by remember { mutableStateOf(false) }
    val on = Player.sleepAtMs != null || Player.sleepAtEnd
    Box {
        TextButton(onClick = { open = true }) {
            Icon(if (on) Icons.Filled.Timer else Icons.Outlined.Timer, "Sleep timer", tint = if (on) Accent else Color.White)
            val left = when {
                Player.sleepAtEnd -> "End"
                Player.sleepAtMs != null -> sleepLeftText(Player.sleepLeftMs)
                else -> null
            }
            if (left != null) Text(left, color = Accent, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text("Sleep timer", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            listOf(null to "Off", 15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "1 hour", 120 to "2 hours", -1 to "End of this video")
                .forEach { (minutes, label) ->
                    val current = when (minutes) { null -> !on; -1 -> Player.sleepAtEnd; else -> false }
                    DropdownMenuItem(text = { Text(label + if (current) "  ✓" else "") }, onClick = { open = false; Player.startSleepTimer(minutes) })
                }
        }
    }
}

private fun sleepLeftText(ms: Long): String {
    val min = (ms + 59_999) / 60_000
    return if (min >= 60) "${min / 60}:%02d".format(min % 60) else "${min}m"
}

@Composable
private fun QualityMenu() {
    var open by remember { mutableStateOf(false) }
    if (Player.playingQuality == 0) return // still loading: nothing to choose from yet
    Box {
        TextButton(onClick = { open = true }) {
            Text((if (Player.auto) "Auto · " else "") + "${Player.playingQuality}p", color = Color.White, fontWeight = FontWeight.SemiBold)
        }
        // Auto, then only the qualities this video has
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Auto" + if (Player.auto) "  ✓" else "") },
                onClick = { open = false; Player.setAuto() },
            )
            Player.qualities.forEach { h ->
                DropdownMenuItem(
                    text = { Text("${h}p" + if (!Player.auto && h == Player.playingQuality) "  ✓" else "") },
                    onClick = { open = false; Player.setQuality(h) },
                )
            }
        }
    }
}

/** Keyboard: Space/K pause, left/right ±10 s, up/down volume, F fullscreen, B screen off, Esc leaves fullscreen. */
fun playerKeys(event: KeyEvent): Boolean {
    if (Player.item == null || event.type != KeyEventType.KeyDown) return false
    if (Player.screenOff) { Player.turnScreenOff(false); return true } // any key: the picture back
    when (event.key) {
        Key.B -> Player.turnScreenOff(true)
        Key.C -> if (Player.captions.isNotEmpty()) Player.chooseCaption(if (Player.caption == null) Player.captions.first() else null)
        Key.Spacebar, Key.K -> Player.togglePause()
        Key.DirectionLeft, Key.J -> Player.seekBy(-10_000)
        Key.DirectionRight, Key.L -> Player.seekBy(10_000)
        Key.F -> Player.fullscreen = !Player.fullscreen
        Key.DirectionUp -> Player.changeVolume(Player.volume + 10)
        Key.DirectionDown -> Player.changeVolume(Player.volume - 10)
        Key.Escape -> if (Player.fullscreen) Player.fullscreen = false else return false
        else -> return false
    }
    return true
}
