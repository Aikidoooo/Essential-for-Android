package jp.essential.app.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 安全にレンダリングするリリースノート用 Markdown ブロック。HTML・スクリプトは一切解釈しない。 */
internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class Bullet(val indent: Int, val text: String) : MarkdownBlock
    data class Numbered(val number: String, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class CodeBlock(val code: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

/** Markdown 文字列をブロック列へ変換する（純粋関数・単体テスト可能）。 */
internal object UpdateMarkdownParser {
    private val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
    private val bulletRegex = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val numberedRegex = Regex("^\\s*(\\d+\\.)\\s+(.*)$")
    private val dividerRegex = Regex("^\\s*([-*_]){3,}\\s*$")

    fun parse(raw: String): List<MarkdownBlock> {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.lines()
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraphLines = mutableListOf<String>()
        var inCode = false
        val codeLines = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphLines.isNotEmpty()) {
                val joined = paragraphLines.joinToString("\n").trim()
                if (joined.isNotEmpty()) blocks.add(MarkdownBlock.Paragraph(joined))
                paragraphLines.clear()
            }
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                if (inCode) {
                    blocks.add(MarkdownBlock.CodeBlock(codeLines.joinToString("\n")))
                    codeLines.clear()
                    inCode = false
                } else {
                    flushParagraph()
                    inCode = true
                }
                continue
            }
            if (inCode) {
                codeLines.add(line)
                continue
            }
            if (trimmed.isEmpty()) {
                flushParagraph()
                continue
            }
            if (dividerRegex.matches(line)) {
                flushParagraph()
                blocks.add(MarkdownBlock.Divider)
                continue
            }
            headingRegex.matchEntire(trimmed)?.let { match ->
                flushParagraph()
                blocks.add(MarkdownBlock.Heading(match.groupValues[1].length, match.groupValues[2].trim()))
                continue
            }
            if (trimmed.startsWith(">")) {
                flushParagraph()
                val quoteText = trimmed.removePrefix(">").trimStart()
                val prev = blocks.lastOrNull()
                if (prev is MarkdownBlock.Quote) {
                    blocks[blocks.lastIndex] = MarkdownBlock.Quote(prev.text + "\n" + quoteText)
                } else {
                    blocks.add(MarkdownBlock.Quote(quoteText))
                }
                continue
            }
            bulletRegex.matchEntire(line)?.let { match ->
                flushParagraph()
                val indentLevel = (match.groupValues[1].replace("\t", "  ").length / 2).coerceIn(0, 3)
                blocks.add(MarkdownBlock.Bullet(indentLevel, match.groupValues[2].trim()))
                continue
            }
            numberedRegex.matchEntire(line)?.let { match ->
                flushParagraph()
                blocks.add(MarkdownBlock.Numbered(match.groupValues[1], match.groupValues[2].trim()))
                continue
            }
            paragraphLines.add(trimmed)
        }
        if (inCode && codeLines.isNotEmpty()) {
            blocks.add(MarkdownBlock.CodeBlock(codeLines.joinToString("\n")))
        }
        flushParagraph()
        return blocks
    }
}

/**
 * インライン Markdown（`**太字**` / `*斜体*` / `` `コード` `` / `[文字](https://...)`）を
 * Compose `AnnotatedString` へ安全に変換する。
 */
internal fun parseInlineMarkdown(
    text: String,
    linkColor: Color,
    codeBgColor: Color,
    strongColor: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val len = text.length
    while (i < len) {
        // インラインコード `...`
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                val content = text.substring(i + 1, end)
                val start = length
                append(content)
                addStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBgColor,
                        fontSize = 13.sp,
                    ),
                    start,
                    length,
                )
                i = end + 1
                continue
            }
        }
        // 太字 **...**
        if (i + 1 < len && text[i] == '*' && text[i + 1] == '*') {
            val end = text.indexOf("**", i + 2)
            if (end > i + 2) {
                val content = text.substring(i + 2, end)
                val start = length
                append(content)
                addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = strongColor), start, length)
                i = end + 2
                continue
            }
        }
        // 斜体 *...*（単一アスタリスク）
        if (text[i] == '*' && (i + 1 >= len || text[i + 1] != '*')) {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1) {
                val content = text.substring(i + 1, end)
                val start = length
                append(content)
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                i = end + 1
                continue
            }
        }
        // リンク [label](https://...)
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < len && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen).trim()
                    val safeUrl = url.startsWith("https://", ignoreCase = true) ||
                        url.startsWith("http://", ignoreCase = true)
                    if (safeUrl) {
                        val start = length
                        append(label)
                        addStyle(
                            SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                            start,
                            length,
                        )
                        addStringAnnotation(tag = "URL", annotation = url, start = start, end = length)
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }
        append(text[i])
        i++
    }
}

/**
 * アップデート詳細画面および更新ダイアログで共通利用する Markdown 表示コンポーネント。
 */
@Composable
internal fun UpdateMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    prioritizeChanges: Boolean = false,
) {
    val blocks = remember(markdown, prioritizeChanges) {
        val source = if (prioritizeChanges) {
            val sections = markdown.trim().split(Regex("(?m)(?=^#{1,6} )")).filter(String::isNotBlank)
            val (changes, other) = sections.partition { section ->
                val heading = section.lineSequence().first()
                listOf("変更", "新機能", "改善", "Changelog", "What's new").any { heading.contains(it, ignoreCase = true) }
            }
            (changes + other).joinToString("\n\n")
        } else {
            markdown
        }
        UpdateMarkdownParser.parse(source)
    }

    val uriHandler = LocalUriHandler.current
    val primaryInk = MaterialTheme.colorScheme.onSurface
    val bodyInk = MaterialTheme.colorScheme.onSurfaceVariant
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    val quoteBar = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    if (index > 0) Spacer(Modifier.height(6.dp))
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    val annotated = remember(block.text, linkColor, codeBg, primaryInk) {
                        parseInlineMarkdown(block.text, linkColor, codeBg, primaryInk)
                    }
                    Text(
                        text = annotated,
                        style = style.copy(fontWeight = FontWeight.Bold, color = primaryInk),
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    val annotated = remember(block.text, linkColor, codeBg, primaryInk) {
                        parseInlineMarkdown(block.text, linkColor, codeBg, primaryInk)
                    }
                    @Suppress("DEPRECATION")
                    ClickableText(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium.copy(color = bodyInk),
                        onClick = { offset ->
                            annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                                .firstOrNull()?.let { runCatching { uriHandler.openUri(it.item) } }
                        },
                    )
                }

                is MarkdownBlock.Bullet -> {
                    val annotated = remember(block.text, linkColor, codeBg, primaryInk) {
                        parseInlineMarkdown(block.text, linkColor, codeBg, primaryInk)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indent * 14).dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = if (block.indent == 0) "•" else "◦",
                            style = MaterialTheme.typography.bodyMedium.copy(color = bodyInk),
                            modifier = Modifier.width(14.dp),
                        )
                        @Suppress("DEPRECATION")
                        ClickableText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(color = bodyInk),
                            modifier = Modifier.weight(1f),
                            onClick = { offset ->
                                annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                                    .firstOrNull()?.let { runCatching { uriHandler.openUri(it.item) } }
                            },
                        )
                    }
                }

                is MarkdownBlock.Numbered -> {
                    val annotated = remember(block.text, linkColor, codeBg, primaryInk) {
                        parseInlineMarkdown(block.text, linkColor, codeBg, primaryInk)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(
                            text = block.number,
                            style = MaterialTheme.typography.bodyMedium.copy(color = bodyInk),
                            modifier = Modifier.width(22.dp),
                        )
                        @Suppress("DEPRECATION")
                        ClickableText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(color = bodyInk),
                            modifier = Modifier.weight(1f),
                            onClick = { offset ->
                                annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                                    .firstOrNull()?.let { runCatching { uriHandler.openUri(it.item) } }
                            },
                        )
                    }
                }

                is MarkdownBlock.Quote -> {
                    val annotated = remember(block.text, linkColor, codeBg, primaryInk) {
                        parseInlineMarkdown(block.text, linkColor, codeBg, primaryInk)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(codeBg.copy(alpha = 0.35f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(quoteBar),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(color = bodyInk),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(codeBg)
                            .padding(12.dp),
                    ) {
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                color = primaryInk,
                            ),
                        )
                    }
                }

                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        color = dividerColor,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}
