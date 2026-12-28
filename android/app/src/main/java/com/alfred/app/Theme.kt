package com.alfred.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours: warm charcoal with a terracotta accent. */
object Manor {
    val Night = Color(0xFF262624)
    val Drawer = Color(0xFF1F1E1D)
    val Panel = Color(0xFF30302E)
    val PanelHigh = Color(0xFF3A3936)
    val Bubble = Color(0xFF141413)
    val Gold = Color(0xFFD97757) // the accent
    val GoldDeep = Color(0xFF4A2F25)
    val Ivory = Color(0xFFFAF9F5)
    val IvorySoft = Color(0xFFD6D3CA)
    val Muted = Color(0xFF9C9A92)
    val Hairline = Color(0xFF45443F)
    val Outline = Color(0xFF5E5C55)
    val Danger = Color(0xFFFF8A80)
}

val AccentBrush: Brush = Brush.linearGradient(listOf(Color(0xFFD97757), Color(0xFFE39A7F)))

private val base = Typography()

private val AlfredTypography = base.copy(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Light),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Light),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium),
    bodyLarge = base.bodyLarge.copy(lineHeight = 26.sp),
)

/** Always dark. */
@Composable
fun AlfredTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Manor.Gold,
        onPrimary = Manor.Night,
        primaryContainer = Manor.GoldDeep,
        onPrimaryContainer = Manor.Ivory,
        secondary = Manor.Gold,
        onSecondary = Manor.Night,
        secondaryContainer = Manor.PanelHigh,
        onSecondaryContainer = Manor.Ivory,
        tertiary = Manor.Gold,
        background = Manor.Night,
        onBackground = Manor.Ivory,
        surface = Manor.Night,
        onSurface = Manor.Ivory,
        surfaceVariant = Manor.Panel,
        onSurfaceVariant = Manor.IvorySoft,
        surfaceContainerLowest = Manor.Night,
        surfaceContainerLow = Manor.Panel,
        surfaceContainer = Manor.Panel,
        surfaceContainerHigh = Manor.PanelHigh,
        surfaceContainerHighest = Manor.PanelHigh,
        outline = Manor.Outline,
        outlineVariant = Manor.Hairline,
        error = Manor.Danger,
    )
    MaterialTheme(colorScheme = scheme, typography = AlfredTypography, content = content)
}

/** The "A" in a gradient ring. */
@Composable
fun Monogram(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(AccentBrush).padding(1.5.dp)
            .clip(CircleShape).background(Manor.Night),
        contentAlignment = Alignment.Center,
    ) {
        Text("A", color = Manor.Ivory, fontWeight = FontWeight.Light, fontSize = (size.value * 0.46f).sp)
    }
}

/** A round tappable area for the icons below. */
@Composable
fun IconTap(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun MenuIcon(tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val stroke = 1.8.dp.toPx()
        val left = 2.dp.toPx()
        drawLine(tint, Offset(left, size.height * 0.36f), Offset(size.width - left, size.height * 0.36f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(left, size.height * 0.64f), Offset(size.width * 0.66f, size.height * 0.64f), stroke, StrokeCap.Round)
    }
}

@Composable
fun PlusIcon(tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val stroke = 1.8.dp.toPx()
        val c = size.width / 2
        drawLine(tint, Offset(3.dp.toPx(), c), Offset(size.width - 3.dp.toPx(), c), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(c, 3.dp.toPx()), Offset(c, size.height - 3.dp.toPx()), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun MicIcon(tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 2.dp.toPx()
        drawRoundRect(tint, Offset(w * 0.36f, h * 0.06f), Size(w * 0.28f, h * 0.50f), CornerRadius(w * 0.14f))
        drawArc(
            tint, 0f, 180f, false, Offset(w * 0.22f, h * 0.22f), Size(w * 0.56f, h * 0.48f),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        drawLine(tint, Offset(w * 0.5f, h * 0.70f), Offset(w * 0.5f, h * 0.90f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.36f, h * 0.90f), Offset(w * 0.64f, h * 0.90f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun StopIcon(tint: Color) {
    Canvas(Modifier.size(18.dp)) {
        drawRoundRect(
            tint, Offset(size.width * 0.18f, size.height * 0.18f), Size(size.width * 0.64f, size.height * 0.64f),
            CornerRadius(3.dp.toPx()),
        )
    }
}

@Composable
fun SendIcon(tint: Color) {
    Canvas(Modifier.size(20.dp)) {
        val stroke = 2.2.dp.toPx()
        val x = size.width / 2
        drawLine(tint, Offset(x, size.height * 0.88f), Offset(x, size.height * 0.14f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(x, size.height * 0.14f), Offset(size.width * 0.18f, size.height * 0.46f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(x, size.height * 0.14f), Offset(size.width * 0.82f, size.height * 0.46f), stroke, StrokeCap.Round)
    }
}

// ---- a little markdown for Alfred's replies ----

private val BULLET = Regex("^\\s*[-*]\\s+")
private val HEADING = Regex("^#{1,6}\\s+")

/** Bold, italic, code, bullets and headings; anything it does not understand is shown as written. */
fun markdownText(text: String, accent: Color, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    val lines = text.split("\n")
    lines.forEachIndexed { index, raw ->
        var line = raw
        BULLET.find(line)?.let {
            append("\u2022  ")
            line = line.removeRange(it.range)
        }
        val heading = HEADING.find(line)
        if (heading != null) line = line.removeRange(heading.range)
        val start = length
        appendInline(line, codeBackground)
        if (heading != null) addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = accent), start, length)
        if (index < lines.lastIndex) append("\n")
    }
}

private fun AnnotatedString.Builder.appendInline(s: String, codeBackground: Color) {
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (s.startsWith("**", i)) {
            val end = s.indexOf("**", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, end)) }
                i = end + 2
                continue
            }
        } else if (c == '`') {
            val end = s.indexOf('`', i + 1)
            if (end > i + 1) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) { append(s.substring(i + 1, end)) }
                i = end + 1
                continue
            }
        } else if (c == '*' && i + 1 < s.length && s[i + 1] != ' ') {
            val end = s.indexOf('*', i + 1)
            if (end > i + 1) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, end)) }
                i = end + 1
                continue
            }
        }
        append(c)
        i++
    }
}

/** A pill-shaped tappable suggestion. */
@Composable
fun Suggestion(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.clip(shape).border(1.dp, Manor.Hairline, shape).clickable(onClick = onClick)) {
        Text(text, color = Manor.IvorySoft, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    }
}
