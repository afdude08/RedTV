package smarttube.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The box under the video, like YouTube's: views and upload date, then the description, two lines of it until
 * clicked. Links in it work (YouTube links open here, others in the browser) and times (1:23) jump there.
 */
@Composable
fun DescriptionBox() {
    val description = Engagement.description
    val stats = listOfNotNull(Engagement.viewCount, Engagement.publishedDate).joinToString("  ·  ")
    if (description == null && stats.isEmpty()) return
    var expanded by remember(Player.item) { mutableStateOf(false) }
    val text = remember(description) { description?.let { linkify(it) } ?: AnnotatedString("") }

    Column(
        Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp).fillMaxWidth()
            .background(Color(0xFF1E1E22), RoundedCornerShape(10.dp))
            .then(if (expanded) Modifier else Modifier.clickable { expanded = true }.pointerHoverIcon(PointerIcon.Hand))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        if (stats.isNotEmpty()) Text(stats, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        if (expanded) {
            // Long descriptions scroll inside the box, so the video keeps most of the window
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(text, color = Color(0xFFDDDDE2), fontSize = 13.sp, lineHeight = 19.sp) }
            }
            Text("Show less", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                modifier = Modifier.padding(top = 8.dp).clickable { expanded = false }.pointerHoverIcon(PointerIcon.Hand))
        } else if (description != null) {
            Text(description, color = Color(0xFFDDDDE2), fontSize = 13.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("...more", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

private val LINK = Regex("""https?://[^\s<>"]+|\b(?:\d{1,2}:)?\d{1,2}:\d{2}\b""")
private val linkStyle = TextLinkStyles(SpanStyle(color = Accent))

/** The description with its web links and times made clickable. */
private fun linkify(text: String): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in LINK.findAll(text)) {
        append(text.substring(at, m.range.first))
        val found = m.value.trimEnd('.', ',', ')', '!', '?', ';', ':')
        val onClick: () -> Unit = if (found.startsWith("http")) {
            { openUrl(found) }
        } else {
            val ms = found.split(':').fold(0L) { acc, p -> acc * 60 + p.toLong() } * 1000
            ({ Player.seekTo(ms) })
        }
        withLink(LinkAnnotation.Clickable(found, linkStyle) { onClick() }) { append(found) }
        append(m.value.substring(found.length))
        at = m.range.last + 1
    }
    append(text.substring(at))
}

/** A YouTube link opens in SmartTube; any other in the browser. */
private fun openUrl(url: String) {
    if (Links.parse(url) != null && Nav.openLink(url)) return
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
}
