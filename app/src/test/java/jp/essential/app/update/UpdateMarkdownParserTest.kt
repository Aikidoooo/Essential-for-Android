package jp.essential.app.update

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** アップデート詳細の Markdown パーサー・インライン装飾を検証する単体テスト。 */
class UpdateMarkdownParserTest {

    @Test fun parsesHeadingsBulletsCodeQuotesAndDividers() {
        val raw = """
            ## 変更点
            - **新機能**: `β1` に対応
              - サブ項目
            1. 最初の手順
            > 注意事項
            ```
            val a = 1
            ```
            ---
            詳細はこちら [リンク](https://example.com)
        """.trimIndent()

        val blocks = UpdateMarkdownParser.parse(raw)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(2, (blocks[0] as MarkdownBlock.Heading).level)
        assertEquals(0, (blocks[1] as MarkdownBlock.Bullet).indent)
        assertEquals(1, (blocks[2] as MarkdownBlock.Bullet).indent)
        assertEquals("1.", (blocks[3] as MarkdownBlock.Numbered).number)
        assertEquals("注意事項", (blocks[4] as MarkdownBlock.Quote).text)
        assertEquals("val a = 1", (blocks[5] as MarkdownBlock.CodeBlock).code)
        assertEquals(MarkdownBlock.Divider, blocks[6])
        assertTrue(blocks[7] is MarkdownBlock.Paragraph)
    }

    @Test fun parsesInlineBoldCodeAndSafeLinksOnly() {
        val safe = parseInlineMarkdown(
            text = "**重要** `code` [公式](https://example.com) [危険](javascript:alert(1))",
            linkColor = Color.Blue,
            codeBgColor = Color.Gray,
            strongColor = Color.Black,
        )
        assertTrue(safe.text.contains("重要"))
        assertTrue(safe.text.contains("code"))
        val urls = safe.getStringAnnotations(tag = "URL", start = 0, end = safe.length)
        assertEquals(1, urls.size)
        assertEquals("https://example.com", urls.first().item)
    }
}
