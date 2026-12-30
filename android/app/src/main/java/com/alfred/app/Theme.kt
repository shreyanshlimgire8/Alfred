package com.alfred.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours, taken from the logo: black steel with a champagne light. */
object Manor {
    val Night = Color(0xFF0C0C0D)
    val Drawer = Color(0xFF121213)
    val Panel = Color(0xFF19191B)
    val PanelHigh = Color(0xFF252528)
    val Bubble = Color(0xFF222225)
    val Gold = Color(0xFFE6CBA0) // the accent
    val GoldDeep = Color(0xFF3A3123)
    val Ivory = Color(0xFFF4F1EA)
    val IvorySoft = Color(0xFFCDC9C0)
    val Muted = Color(0xFF8E8B84)
    val Hairline = Color(0xFF2C2C30)
    val Outline = Color(0xFF55534E)
    val Danger = Color(0xFFFF8A80)
}

val AccentBrush: Brush = Brush.linearGradient(listOf(Color(0xFFF3DFBB), Color(0xFFB89B6E)))

@OptIn(ExperimentalTextApi::class)
private fun variable(file: Int, weights: List<Int>) = FontFamily(
    weights.map {
        Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

/** Headlines and Alfred's replies: a bookish serif. */
val Serif = variable(R.font.newsreader, listOf(400, 500, 600, 700))

/** Everything else. */
val Sans = variable(R.font.figtree, listOf(400, 500, 600, 700))

private val base = Typography()

private fun TextStyle.sans(weight: FontWeight? = null) = copy(fontFamily = Sans, fontWeight = weight ?: fontWeight)

private val AlfredTypography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = Serif),
    displayMedium = base.displayMedium.copy(fontFamily = Serif),
    displaySmall = base.displaySmall.copy(fontFamily = Serif),
    headlineLarge = base.headlineLarge.copy(fontFamily = Serif),
    headlineMedium = base.headlineMedium.copy(fontFamily = Serif),
    headlineSmall = base.headlineSmall.copy(fontFamily = Serif),
    titleLarge = base.titleLarge.sans(FontWeight.Medium),
    titleMedium = base.titleMedium.sans(),
    titleSmall = base.titleSmall.sans(),
    bodyLarge = base.bodyLarge.sans().copy(lineHeight = 25.sp, letterSpacing = 0.sp),
    bodyMedium = base.bodyMedium.sans().copy(letterSpacing = 0.sp),
    bodySmall = base.bodySmall.sans(),
    labelLarge = base.labelLarge.sans(),
    labelMedium = base.labelMedium.sans(),
    labelSmall = base.labelSmall.sans(),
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

/** The logo. */
@Composable
fun Monogram(size: Dp, modifier: Modifier = Modifier) {
    // The drawing has room around it for the launcher's mask, so it is scaled up here.
    Image(
        painterResource(R.drawable.ic_alfred_fg), contentDescription = "Alfred",
        modifier = modifier.size(size).graphicsLayer(scaleX = 1.6f, scaleY = 1.6f),
    )
}

/** A line icon from a path drawn on a 24 by 24 grid. */
@Composable
fun LineIcon(path: String, tint: Color = Manor.Ivory, size: Dp = 22.dp) {
    val shape = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, Offset.Zero) {
            drawPath(shape, tint, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

object Icons24 {
    const val CAMERA = "M4 8h3l2-3h6l2 3h3v11H4z M12 10a3.5 3.5 0 1 0 0 7a3.5 3.5 0 1 0 0-7"
    const val TALK = "M4 12v0 M8 8v8 M12 4v16 M16 8v8 M20 12v0"
    const val GUIDE = "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18 M15.5 8.5l-2 5l-5 2l2-5z"
    const val SUN = "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8 M12 2v2 M12 20v2 M2 12h2 M20 12h2 M5 5l1.5 1.5 M17.5 17.5L19 19 M5 19l1.5-1.5 M17.5 6.5L19 5"
    const val GEAR = "M4 7h10 M18 7h2 M16 5a2 2 0 1 0 0 4a2 2 0 1 0 0-4 M4 17h2 M10 17h10 M8 15a2 2 0 1 0 0 4a2 2 0 1 0 0-4"
    const val COMPOSE = "M11 5H5v14h14v-6 M17 4l3 3l-8 8H9v-3z"
    const val SHIELD = "M12 3l8 3v6c0 5-3.5 8-8 9c-4.5-1-8-4-8-9V6z"
    const val SPARK = "M12 3l2.2 6.8L21 12l-6.8 2.2L12 21l-2.2-6.8L3 12l6.8-2.2z"
    const val PHONE = "M7 3h10v18H7z M11 18h2"
    const val CHIP = "M7 7h10v10H7z M10 3v4 M14 3v4 M10 17v4 M14 17v4 M3 10h4 M3 14h4 M17 10h4 M17 14h4"
    const val LIST = "M8 6h12 M8 12h12 M8 18h12 M4 6h0 M4 12h0 M4 18h0"
    const val OUT = "M10 4H5v16h5 M15 8l4 4l-4 4 M19 12H9"
    const val COPY = "M9 9h11v11H9z M5 15H4V4h11v1"
    const val EDIT = "M4 20h4L19 9l-4-4L4 16z M13 7l4 4"
    const val SPEAKER = "M4 9v6h4l5 4V5L8 9z M16 9c1.5 1.5 1.5 4.5 0 6 M18.5 6.5c3 3 3 8 0 11"
    const val SHARE = "M12 15V4 M8 8l4-4l4 4 M5 12v8h14v-8"
    const val RETRY = "M20 11a8 8 0 1 0-2 6 M20 5v6h-6"
    const val SEARCH = "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14 M16 16l4 4"
    const val DOWN = "M12 5v14 M6 13l6 6l6-6"
    const val CHEVRON = "M9 5l7 7l-7 7"
    const val BACK = "M19 12H5 M11 6l-6 6l6 6"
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
