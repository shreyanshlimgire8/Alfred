package com.alfred.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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

/** The colours of Wayne Manor at night: charcoal, brass and ivory. */
object Manor {
    val Night = Color(0xFF0D0F12)
    val Panel = Color(0xFF171A20)
    val PanelHigh = Color(0xFF1F232B)
    val Gold = Color(0xFFC8A45C)
    val GoldDeep = Color(0xFF2B2415)
    val Ivory = Color(0xFFEDE6D6)
    val IvorySoft = Color(0xFFCFC8B8)
    val Muted = Color(0xFF9A9486)
    val Hairline = Color(0xFF2B2F38)
    val Outline = Color(0xFF4A4F5A)
    val Danger = Color(0xFFE5736F)
}

private val base = Typography()

private val AlfredTypography = base.copy(
    displaySmall = base.displaySmall.copy(fontFamily = FontFamily.Serif, letterSpacing = 4.sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.Serif),
    titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif),
    titleMedium = base.titleMedium.copy(fontFamily = FontFamily.Serif),
)

/** Always dark: a butler's study, not a bright screen. */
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

/** The brass "A" in a ring that stands in for a crest. */
@Composable
fun Monogram(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(Manor.GoldDeep).border(1.dp, Manor.Gold.copy(alpha = 0.7f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("A", color = Manor.Gold, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.52f).sp)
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
        val stroke = 2.dp.toPx()
        for (i in 0..2) {
            val y = size.height * (0.28f + 0.22f * i)
            drawLine(tint, Offset(2.dp.toPx(), y), Offset(size.width - 2.dp.toPx(), y), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun PlusIcon(tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val stroke = 2.dp.toPx()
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
        drawRoundRect(tint, Offset(w * 0.36f, h * 0.06f), Size(w * 0.28f, h * 0.50f), androidx.compose.ui.geometry.CornerRadius(w * 0.14f))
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
        drawRoundRect(tint, Offset(size.width * 0.18f, size.height * 0.18f), Size(size.width * 0.64f, size.height * 0.64f), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
    }
}

@Composable
fun SendIcon(tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.12f)
            lineTo(size.width * 0.92f, size.height * 0.5f)
            lineTo(size.width * 0.12f, size.height * 0.88f)
            lineTo(size.width * 0.28f, size.height * 0.5f)
            close()
        }
        drawPath(path, tint)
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
        if (heading != null) addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, color = accent), start, length)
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
        Text(text, color = Manor.IvorySoft, fontSize = 14.sp, modifier = androidx.compose.ui.Modifier.then(Modifier.size(width = androidx.compose.ui.unit.Dp.Unspecified, height = androidx.compose.ui.unit.Dp.Unspecified)))
    }
}
