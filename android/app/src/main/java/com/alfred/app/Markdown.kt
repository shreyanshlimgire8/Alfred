package com.alfred.app

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A reply, set out as paragraphs, headings, lists, quotes, tables and code blocks. */
@Composable
fun Markdown(text: String) {
    val blocks = remember(text) { blocks(text) }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is Block.Code -> CodeBlock(block)
                    is Block.Table -> Table(block.rows)
                    is Block.Media -> if (block.path.startsWith("slideshow:")) Slideshow(block.path.substringAfter(':')) else MediaTile(block.path, block.label)
                    is Block.Heading -> Text(
                        inline(block.text), fontFamily = Serif, fontWeight = FontWeight.SemiBold,
                        fontSize = 21.sp, lineHeight = 27.sp, color = Manor.Gold,
                    )
                    is Block.Item -> Row(Modifier.padding(start = (block.depth * 16).dp)) {
                        Text(block.mark, color = Manor.Gold, fontSize = 16.sp, lineHeight = 27.sp, modifier = Modifier.width(26.dp))
                        Prose(block.text)
                    }
                    is Block.Quote -> Text(
                        inline(block.text), fontFamily = Serif, fontStyle = FontStyle.Italic, fontSize = 17.sp,
                        lineHeight = 27.sp, color = Manor.IvorySoft,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Manor.Panel).padding(14.dp),
                    )
                    is Block.Paragraph -> Prose(block.text)
                }
            }
        }
    }
}

@Composable
private fun Prose(text: String) {
    Text(inline(text), fontFamily = Serif, fontSize = 18.sp, lineHeight = 28.sp, color = Manor.Ivory)
}

@Composable
private fun CodeBlock(code: Block.Code) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Manor.Drawer).border(1.dp, Manor.Hairline, shape)) {
        Row(Modifier.fillMaxWidth().background(Manor.PanelHigh).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(code.language.ifEmpty { "code" }, color = Manor.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                "Copy code", color = Manor.Gold, fontSize = 12.sp,
                modifier = Modifier.clickable {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("code", code.text))
                },
            )
        }
        Text(
            code.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = Manor.Ivory,
            softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(14.dp),
        )
    }
}

@Composable
private fun Table(rows: List<List<String>>) {
    val shape = RoundedCornerShape(12.dp)
    val columns = rows.maxOf { it.size }
    Column(Modifier.horizontalScroll(rememberScrollState()).clip(shape).border(1.dp, Manor.Hairline, shape)) {
        rows.forEachIndexed { index, row ->
            Row(Modifier.background(if (index == 0) Manor.PanelHigh else Manor.Night)) {
                for (i in 0 until columns) {
                    Text(
                        inline(row.getOrElse(i) { "" }), fontSize = 14.sp, color = Manor.Ivory,
                        fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.width(132.dp).padding(10.dp),
                    )
                }
            }
        }
    }
}

private sealed interface Block {
    data class Paragraph(val text: String) : Block
    data class Heading(val text: String) : Block
    data class Item(val mark: String, val text: String, val depth: Int) : Block
    data class Quote(val text: String) : Block
    data class Code(val language: String, val text: String) : Block
    data class Table(val rows: List<List<String>>) : Block
    data class Media(val path: String, val label: String) : Block
}

private val BULLET_LINE = Regex("^(\\s*)[-*+]\\s+(.*)$")
private val NUMBER_LINE = Regex("^(\\s*)(\\d{1,3}[.)])\\s+(.*)$")
private val HEADING_LINE = Regex("^#{1,6}\\s+(.*)$")
private val RULE_CELL = Regex("^:?-{2,}:?$")

private fun blocks(text: String): List<Block> {
    val out = mutableListOf<Block>()
    val paragraph = StringBuilder()
    fun flush() {
        if (paragraph.isNotBlank()) out.add(Block.Paragraph(paragraph.toString().trim()))
        paragraph.setLength(0)
    }
    val lines = text.split("\n")
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        val bullet = BULLET_LINE.find(line)
        val number = NUMBER_LINE.find(line)
        val heading = HEADING_LINE.find(trimmed)
        when {
            trimmed.startsWith("```") -> {
                flush()
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) code.add(lines[i++])
                out.add(Block.Code(trimmed.drop(3).trim(), code.joinToString("\n")))
            }
            trimmed.startsWith("|") -> {
                flush()
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val cells = lines[i].trim().trim('|').split("|").map { it.trim() }
                    if (!cells.all { RULE_CELL.matches(it) }) rows.add(cells)
                    i++
                }
                i--
                if (rows.isNotEmpty()) out.add(Block.Table(rows))
            }
            trimmed.startsWith("[[media:") && trimmed.endsWith("]]") -> {
                flush()
                val inside = trimmed.removePrefix("[[media:").removeSuffix("]]")
                out.add(Block.Media(inside.substringBeforeLast('|'), inside.substringAfterLast('|')))
            }
            heading != null -> {
                flush()
                out.add(Block.Heading(heading.groupValues[1]))
            }
            bullet != null -> {
                flush()
                out.add(Block.Item("\u2022", bullet.groupValues[2], bullet.groupValues[1].length / 2))
            }
            number != null -> {
                flush()
                out.add(Block.Item(number.groupValues[2], number.groupValues[3], number.groupValues[1].length / 2))
            }
            trimmed.startsWith(">") -> {
                flush()
                out.add(Block.Quote(trimmed.drop(1).trim()))
            }
            trimmed.isEmpty() -> flush()
            else -> paragraph.append(line).append('\n')
        }
        i++
    }
    flush()
    return out
}

private val INLINE = Regex(
    "\\*\\*(.+?)\\*\\*|`([^`]+)`|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(https?://[^\\s)]+[^\\s).,!?])|\\*([^*\\s][^*]*)\\*",
)

private val LINK = TextLinkStyles(SpanStyle(color = Manor.Gold, textDecoration = TextDecoration.Underline))

private fun inline(text: String): AnnotatedString = buildAnnotatedString {
    var at = 0
    INLINE.findAll(text).forEach { match ->
        append(text.substring(at, match.range.first))
        val (bold, code, label, target, bare, italic) = match.destructured
        when {
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
            code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = Manor.PanelHigh)) {
                append(code)
            }
            label.isNotEmpty() -> withLink(LinkAnnotation.Url(target, LINK)) { append(label) }
            bare.isNotEmpty() -> withLink(LinkAnnotation.Url(bare, LINK)) { append(bare) }
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
        }
        at = match.range.last + 1
    }
    append(text.substring(at))
}
