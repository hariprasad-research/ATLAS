package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceHighlight
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val text: String) : MarkdownBlock
    data class OrderedItem(val marker: String, val text: String) : MarkdownBlock
    data class Blockquote(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
}

internal fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphLines = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphLines.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraphLines.joinToString("\n")))
            paragraphLines.clear()
        }
    }

    var idx = 0
    val headingRegex = Regex("^(#{1,4})\\s+(.+)$")
    val bulletRegex = Regex("^\\s*[-*•]\\s+(.+)$")
    val orderedRegex = Regex("^\\s*(\\d+\\.)\\s+(.+)$")

    while (idx < lines.size) {
        val rawLine = lines[idx]
        val trimmed = rawLine.trim()

        if (trimmed.startsWith("```")) {
            flushParagraph()
            val language = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            idx++
            while (idx < lines.size && !lines[idx].trim().startsWith("```")) {
                codeLines.add(lines[idx])
                idx++
            }
            if (idx < lines.size && lines[idx].trim().startsWith("```")) {
                idx++
            }
            blocks.add(MarkdownBlock.CodeBlock(language = language, code = codeLines.joinToString("\n")))
            continue
        }

        if (trimmed.isEmpty()) {
            flushParagraph()
            idx++
            continue
        }

        val headingMatch = headingRegex.matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2].trim()
                )
            )
            idx++
            continue
        }

        val bulletMatch = bulletRegex.matchEntire(rawLine)
        if (bulletMatch != null) {
            flushParagraph()
            blocks.add(MarkdownBlock.BulletItem(bulletMatch.groupValues[1].trim()))
            idx++
            continue
        }

        val orderedMatch = orderedRegex.matchEntire(rawLine)
        if (orderedMatch != null) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.OrderedItem(
                    marker = orderedMatch.groupValues[1],
                    text = orderedMatch.groupValues[2].trim()
                )
            )
            idx++
            continue
        }

        if (trimmed.startsWith(">")) {
            flushParagraph()
            blocks.add(MarkdownBlock.Blockquote(trimmed.removePrefix(">").trim()))
            idx++
            continue
        }

        paragraphLines.add(rawLine)
        idx++
    }

    flushParagraph()
    return blocks
}

internal fun parseInlineMarkdown(
    text: String,
    codeBg: Color = SurfaceHighlight,
    codeFg: Color = CyanPrimary,
    linkColor: Color = CyanPrimary
): AnnotatedString = buildAnnotatedString {
    appendInlineMarkdown(text = text, codeBg = codeBg, codeFg = codeFg, linkColor = linkColor)
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    codeBg: Color,
    codeFg: Color,
    linkColor: Color
) {
    var i = 0
    val len = text.length
    while (i < len) {
        val ch = text[i]

        // Escaped markdown characters
        if (ch == '\\' && i + 1 < len && text[i + 1] in charArrayOf('*', '_', '`', '#', '[', ']')) {
            append(text[i + 1])
            i += 2
            continue
        }

        // Inline code: preserve contents literally (including **)
        if (ch == '`') {
            val end = text.indexOf('`', startIndex = i + 1)
            if (end > i) {
                val codeContent = text.substring(i + 1, end)
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBg,
                        color = codeFg
                    )
                ) {
                    append(" $codeContent ")
                }
                i = end + 1
                continue
            }
        }

        // Bold **text**
        if (text.startsWith("**", startIndex = i)) {
            val end = text.indexOf("**", startIndex = i + 2)
            if (end > i + 2) {
                val inner = text.substring(i + 2, end)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendInlineMarkdown(inner, codeBg, codeFg, linkColor)
                }
                i = end + 2
                continue
            }
        }

        // Bold __text__ (word-boundary guarded)
        if (text.startsWith("__", startIndex = i) && (i == 0 || !text[i - 1].isLetterOrDigit())) {
            val end = text.indexOf("__", startIndex = i + 2)
            if (end > i + 2 && (end + 2 == len || !text[end + 2].isLetterOrDigit())) {
                val inner = text.substring(i + 2, end)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendInlineMarkdown(inner, codeBg, codeFg, linkColor)
                }
                i = end + 2
                continue
            }
        }

        // Italic *text*
        if (ch == '*' && !text.startsWith("**", startIndex = i) &&
            i + 1 < len && !text[i + 1].isWhitespace()
        ) {
            val end = findClosingSingleDelimiter(text, '*', startIndex = i + 1)
            if (end > i + 1 && !text[end - 1].isWhitespace()) {
                val inner = text.substring(i + 1, end)
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendInlineMarkdown(inner, codeBg, codeFg, linkColor)
                }
                i = end + 1
                continue
            }
        }

        // Italic _text_ (word-boundary guarded so snake_case identifiers stay intact)
        if (ch == '_' && !text.startsWith("__", startIndex = i) &&
            (i == 0 || !text[i - 1].isLetterOrDigit()) &&
            i + 1 < len && !text[i + 1].isWhitespace()
        ) {
            val end = findClosingUnderscoreDelimiter(text, startIndex = i + 1)
            if (end > i + 1 && !text[end - 1].isWhitespace()) {
                val inner = text.substring(i + 1, end)
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    appendInlineMarkdown(inner, codeBg, codeFg, linkColor)
                }
                i = end + 1
                continue
            }
        }

        // Markdown link [label](url)
        if (ch == '[') {
            val closeBracket = text.indexOf(']', startIndex = i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < len && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', startIndex = closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen)
                    if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                        withStyle(
                            SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline
                            )
                        ) {
                            append(label)
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }

        append(ch)
        i++
    }
}

private fun findClosingSingleDelimiter(text: String, delimiter: Char, startIndex: Int): Int {
    var idx = startIndex
    while (idx < text.length) {
        if (text[idx] == delimiter) {
            val isDouble = idx + 1 < text.length && text[idx + 1] == delimiter
            val prevSame = idx > 0 && text[idx - 1] == delimiter
            if (!isDouble && !prevSame) return idx
        }
        idx++
    }
    return -1
}

private fun findClosingUnderscoreDelimiter(text: String, startIndex: Int): Int {
    var idx = startIndex
    while (idx < text.length) {
        if (text[idx] == '_') {
            val isDouble = idx + 1 < text.length && text[idx + 1] == '_'
            val prevSame = idx > 0 && text[idx - 1] == '_'
            val nextBoundary = idx + 1 == text.length || !text[idx + 1].isLetterOrDigit()
            if (!isDouble && !prevSame && nextBoundary) return idx
        }
        idx++
    }
    return -1
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    baseTextStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    textColor: Color = TextPrimary
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        else -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = remember(block.text) { parseInlineMarkdown(block.text) },
                        style = headingStyle,
                        color = textColor
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = remember(block.text) { parseInlineMarkdown(block.text) },
                        style = baseTextStyle,
                        color = textColor
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            style = baseTextStyle.copy(fontWeight = FontWeight.Bold),
                            color = CyanPrimary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = remember(block.text) { parseInlineMarkdown(block.text) },
                            style = baseTextStyle,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.OrderedItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            style = baseTextStyle.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            ),
                            color = CyanPrimary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = remember(block.text) { parseInlineMarkdown(block.text) },
                            style = baseTextStyle,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.Blockquote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(CyanPrimary.copy(alpha = 0.7f), RoundedCornerShape(2.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = remember(block.text) { parseInlineMarkdown(block.text) },
                            style = baseTextStyle,
                            color = TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("markdown_code_block"),
                        color = SurfaceDark,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.75.dp, BorderSubtle)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            if (block.language.isNotBlank()) {
                                Text(
                                    text = block.language.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = TextMuted
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                            Text(
                                text = block.code,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 19.sp
                                ),
                                color = TextPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            )
                        }
                    }
                }
            }
        }
    }
}
