package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Forward10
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

/** Video on top, controls underneath (mpv draws in a native window, so nothing can be drawn over the video). */
@Composable
fun PlayerScreen() {
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        if (!Player.fullscreen) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 4.dp, end = 16.dp)) {
                IconButton(onClick = { Player.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(Player.title, style = MaterialTheme.typography.titleMedium, color = Color.White,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(Player.description, fontSize = 12.sp, color = Color(0xFF9A9AA2))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SwingPanel(background = Color.Black, modifier = Modifier.fillMaxSize(), factory = { Player.canvas })
        }
        Controls()
    }
}

@Composable
private fun Controls() {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = Player.durationMs.coerceAtLeast(1)
    val shown = dragging?.let { (it * duration).toLong() } ?: Player.positionMs

    Column(Modifier.fillMaxWidth().background(Color(0xFF0E0E10)).padding(horizontal = 12.dp)) {
        Slider(
            value = dragging ?: (Player.positionMs.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { Player.seekTo((it * duration).toLong()) }; dragging = null },
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0x44FFFFFF)),
            modifier = Modifier.fillMaxWidth(),
        )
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
            Text("${formatDuration(shown)} / ${formatDuration(Player.durationMs)}", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.width(16.dp))
            Player.hint?.let { h -> LaunchedEffect(h) { kotlinx.coroutines.delay(8_000); if (Player.hint == h) Player.hint = null } }
            Text(Player.status.ifEmpty { Player.hint ?: "" }, color = Color(0xFFB0B0B8), fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            QualityMenu()
            IconButton(onClick = { Player.changeVolume(if (Player.volume > 0) 0 else 100) }) {
                Icon(if (Player.volume == 0) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, "Mute", tint = Color.White)
            }
            Slider(
                value = Player.volume / 100f,
                onValueChange = { Player.changeVolume((it * 100).toInt()) },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x44FFFFFF)),
                modifier = Modifier.width(110.dp),
            )
            IconButton(onClick = { Player.fullscreen = !Player.fullscreen }) {
                Icon(if (Player.fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, "Fullscreen", tint = Color.White)
            }
        }
    }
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

/** Keyboard: Space/K pause, left/right ±10 s, up/down volume, F fullscreen, Esc leaves fullscreen. */
fun playerKeys(event: KeyEvent): Boolean {
    if (Player.item == null || event.type != KeyEventType.KeyDown) return false
    when (event.key) {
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
