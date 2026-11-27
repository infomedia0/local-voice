package com.localvoice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Minimal Markdown renderer for Gemma output (no extra dependency):
 * headings, bullet/numbered lists (nested), quotes, rules, **bold**, *italic*, `code`.
 */
@Composable
fun MarkdownText(md: String, modifier: Modifier = Modifier) {
    val blocks = remember(md) { parseBlocks(md) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        for (b in blocks) when (b) {
            is Block.Heading -> Text(
                inline(b.text, codeBg),
                style = when (b.level) { 1 -> MaterialTheme.typography.titleMedium; 2 -> MaterialTheme.typography.titleSmall
                    else -> MaterialTheme.typography.labelLarge },
                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp),
            )
            is Block.Item -> Row(Modifier.padding(start = (b.indent * 14).dp)) {
                Text(b.marker, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(if (b.marker.length > 2) 26.dp else 16.dp))
                Text(inline(b.text, codeBg), style = MaterialTheme.typography.bodyMedium)
            }
            is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
                Text(inline(b.text, codeBg), style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic,
                    modifier = Modifier.padding(start = 8.dp))
            }
            Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Block.Gap -> Spacer(Modifier.height(4.dp))
            is Block.Para -> Text(inline(b.text, codeBg), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Item(val indent: Int, val marker: String, val text: String) : Block
    data class Quote(val text: String) : Block
    data class Para(val text: String) : Block
    data object Rule : Block
    data object Gap : Block
}

private val heading = Regex("^(#{1,6})\\s+(.*)$")
private val bullet = Regex("^(\\s*)[-*+•]\\s+(.*)$")
private val numbered = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

private fun parseBlocks(md: String): List<Block> {
    val out = mutableListOf<Block>()
    for (raw in md.replace("\r", "").lines()) {
        val line = raw.trimEnd()
        when {
            line.isBlank() -> if (out.isNotEmpty() && out.last() != Block.Gap) out += Block.Gap
            rule.matches(line) -> out += Block.Rule
            heading.matches(line) -> heading.find(line)!!.let { out += Block.Heading(it.groupValues[1].length, it.groupValues[2].trimEnd('#', ' ')) }
            numbered.matches(line) -> numbered.find(line)!!.let {
                out += Block.Item(indent(it.groupValues[1]), "${it.groupValues[2]}.", it.groupValues[3]) }
            bullet.matches(line) -> bullet.find(line)!!.let {
                out += Block.Item(indent(it.groupValues[1]), "•", it.groupValues[2]) }
            line.startsWith(">") -> out += Block.Quote(line.trimStart('>', ' '))
            // Join wrapped lines: a list item's continuation (indented or not, no blank line between) and paragraphs.
            out.lastOrNull() is Block.Item -> (out.last() as Block.Item).let { out[out.lastIndex] = it.copy(text = it.text + " " + line.trim()) }
            out.lastOrNull() is Block.Para -> out[out.lastIndex] = Block.Para((out.last() as Block.Para).text + " " + line.trim())
            else -> out += Block.Para(line.trim())
        }
    }
    while (out.lastOrNull() == Block.Gap) out.removeAt(out.lastIndex)
    return out
}

private fun indent(ws: String) = (ws.replace("\t", "    ").length / 2).coerceAtMost(4)

/** Inline spans: **bold** / __bold__, *italic* / _italic_, `code`. Unmatched markers are kept as text. */
private fun inline(s: String, codeBg: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '`') {
            val end = s.indexOf('`', i + 1)
            if (end > i) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(s.substring(i + 1, end)) }
                i = end + 1; continue
            }
        }
        if ((c == '*' || c == '_') && i + 1 < s.length && s[i + 1] == c) {
            val end = s.indexOf("$c$c", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inline(s.substring(i + 2, end), codeBg)) }
                i = end + 2; continue
            }
        }
        if ((c == '*' || c == '_') && i + 1 < s.length && s[i + 1] != ' ' && (c == '*' || i == 0 || !s[i - 1].isLetterOrDigit())) {
            val end = s.indexOf(c, i + 1)
            if (end > i + 1 && s[end - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inline(s.substring(i + 1, end), codeBg)) }
                i = end + 1; continue
            }
        }
        append(c); i++
    }
}
