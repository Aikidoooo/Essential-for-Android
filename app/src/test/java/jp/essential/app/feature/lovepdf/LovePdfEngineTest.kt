package jp.essential.app.feature.lovepdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * PdfBinaryEngine / OoxmlDocumentEngine / HtmlToPdfEngine の純粋 JVM 単体テスト。
 */
class LovePdfEngineTest {

    /** 最小構成の有効なベクターテキスト付き PDF バイト列を組み立てる。 */
    private fun createSimpleVectorPdf(text: String, rotate: Int = 0): ByteArray {
        val streamBody = "BT /F1 14 Tf 72 720 Td ($text) Tj ET"
        val streamBytes = streamBody.toByteArray(StandardCharsets.ISO_8859_1)
        val objs = listOf(
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Rotate $rotate /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>\nendobj\n",
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
            "5 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n$streamBody\nendstream\nendobj\n",
        )
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(StandardCharsets.ISO_8859_1))
        val offsets = IntArray(objs.size)
        objs.forEachIndexed { idx, obj ->
            offsets[idx] = out.size()
            out.write(obj.toByteArray(StandardCharsets.ISO_8859_1))
        }
        val xrefPos = out.size()
        out.write("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n".toByteArray(StandardCharsets.ISO_8859_1))
        for (off in offsets) {
            out.write(String.format(java.util.Locale.US, "%010d 00000 n \n", off).toByteArray(StandardCharsets.ISO_8859_1))
        }
        out.write("trailer\n<< /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n".toByteArray(StandardCharsets.ISO_8859_1))
        return out.toByteArray()
    }

    @Test
    fun mergePdfBytesPreservesOrderAndText() {
        val p1 = createSimpleVectorPdf("FirstPageDoc")
        val p2 = createSimpleVectorPdf("SecondPageDoc")
        val merged = PdfBinaryEngine.mergePdfBytesList(listOf(p1, p2))
        assertNotNull(merged)
        val extracted = PdfBinaryEngine.extractDocumentLayouts(merged!!)
        assertNotNull(extracted)
        assertEquals(2, extracted!!.size)
        assertTrue(extracted[0].spans.any { it.text.contains("FirstPageDoc") })
        assertTrue(extracted[1].spans.any { it.text.contains("SecondPageDoc") })
    }

    @Test
    fun rotatePdfBytesUpdatesTargetPages() {
        val p1 = createSimpleVectorPdf("PageOne", rotate = 0)
        val p2 = createSimpleVectorPdf("PageTwo", rotate = 90)
        val merged = PdfBinaryEngine.mergePdfBytesList(listOf(p1, p2))!!

        val rotatedAll = PdfBinaryEngine.rotatePdfBytes(merged, 90)!!
        val readerAll = PdfBinaryEngine.PdfDocumentReader(rotatedAll)
        val pagesAll = readerAll.collectPages()
        assertEquals(90, pagesAll[0].inheritedRotate)
        assertEquals(180, pagesAll[1].inheritedRotate)

        val rotatedOnlyFirst = PdfBinaryEngine.rotatePdfBytes(merged, 180, targetZeroBasedPages = setOf(0))!!
        val readerOne = PdfBinaryEngine.PdfDocumentReader(rotatedOnlyFirst)
        val pagesOne = readerOne.collectPages()
        assertEquals(180, pagesOne[0].inheritedRotate)
        assertEquals(90, pagesOne[1].inheritedRotate)
    }

    @Test
    fun compressPdfBytesPreservesVectorTextAndReducesUncompressedStreams() {
        val longText = "Essential Love PDF Vector Stream ".repeat(40)
        val raw = createSimpleVectorPdf(longText)
        val compressed = PdfBinaryEngine.compressPdfBytes(raw, PdfCompressionQuality.Lossless)
        assertNotNull(compressed)
        assertTrue(compressed!!.size < raw.size)
        val extracted = PdfBinaryEngine.extractDocumentLayouts(compressed)!!
        assertEquals(1, extracted.size)
        assertTrue(extracted[0].spans.any { it.text.contains("Essential Love PDF") })
    }

    @Test
    fun ooxmlRoundTripWordPowerPointExcel() {
        val doc = OoxmlDocumentEngine.StructuredDocument(
            pages = listOf(
                OoxmlDocumentEngine.StructuredPage(
                    widthPt = 595f,
                    heightPt = 842f,
                    title = "Report",
                    elements = listOf(
                        OoxmlDocumentEngine.StructuredElement.Paragraph(
                            text = "売上集計レポート",
                            fontSizePt = 18f,
                            isBold = true,
                        ),
                        OoxmlDocumentEngine.StructuredElement.Table(
                            rows = listOf(
                                listOf(
                                    OoxmlDocumentEngine.TableCell("項目", isHeader = true),
                                    OoxmlDocumentEngine.TableCell("金額", isHeader = true),
                                ),
                                listOf(
                                    OoxmlDocumentEngine.TableCell("開発費"),
                                    OoxmlDocumentEngine.TableCell("120000"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val docxBytes = ByteArrayOutputStream().also { OoxmlDocumentEngine.writeDocx(doc, it) }.toByteArray()
        val parsedDocx = OoxmlDocumentEngine.parseDocx(ByteArrayInputStream(docxBytes))
        val docxTexts = parsedDocx.pages.flatMap { it.elements }.filterIsInstance<OoxmlDocumentEngine.StructuredElement.Paragraph>().map { it.text }
        val docxTables = parsedDocx.pages.flatMap { it.elements }.filterIsInstance<OoxmlDocumentEngine.StructuredElement.Table>()
        assertTrue(docxTexts.any { it.contains("売上集計レポート") })
        assertEquals(1, docxTables.size)
        assertEquals("開発費", docxTables[0].rows[1][0].text)

        val pptxBytes = ByteArrayOutputStream().also { OoxmlDocumentEngine.writePptx(doc, it) }.toByteArray()
        val parsedPptx = OoxmlDocumentEngine.parsePptx(ByteArrayInputStream(pptxBytes))
        val pptxTexts = parsedPptx.pages.flatMap { it.elements }.filterIsInstance<OoxmlDocumentEngine.StructuredElement.Paragraph>().map { it.text }
        val pptxTables = parsedPptx.pages.flatMap { it.elements }.filterIsInstance<OoxmlDocumentEngine.StructuredElement.Table>()
        assertTrue(pptxTexts.any { it.contains("売上集計レポート") })
        assertEquals(1, pptxTables.size)

        val xlsxBytes = ByteArrayOutputStream().also { OoxmlDocumentEngine.writeXlsx(doc, it) }.toByteArray()
        val parsedXlsx = OoxmlDocumentEngine.parseXlsx(ByteArrayInputStream(xlsxBytes))
        val xlsxTables = parsedXlsx.pages.flatMap { it.elements }.filterIsInstance<OoxmlDocumentEngine.StructuredElement.Table>()
        assertEquals(1, xlsxTables.size)
        assertEquals("売上集計レポート", xlsxTables[0].rows[0][0].text)
        assertEquals("項目", xlsxTables[0].rows[1][0].text)
        assertEquals("120000", xlsxTables[0].rows[2][1].text)
    }

    @Test
    fun htmlPageSlicesRespectElementBoundaries() {
        val slices = HtmlToPdfEngine.computePageSlices(
            totalHeightPx = 2200,
            breakCandidates = listOf(400, 980, 1400, 1950),
        )
        assertTrue(slices.size >= 2)
        assertEquals(0, slices.first().first)
        assertEquals(980, slices.first().second)
        assertEquals(980, slices[1].first)
        assertEquals(2200, slices.last().second)
    }

    @Test
    fun detectDocumentQuadFromLumaFindsTiltedPaperAndRejectsFlatScene() {
        val w = 120
        val h = 160
        // 暗い机 (35) の中央に明るい紙 (235) をわずかに傾けて配置する。
        val paperScene = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val leftBound = 20f + (y - 24f) * 0.06f
            val rightBound = 98f - (y - 24f) * 0.04f
            val topBound = 24f + (x - 20f) * 0.03f
            val bottomBound = 136f - (x - 20f) * 0.02f
            if (x >= leftBound && x <= rightBound && y >= topBound && y <= bottomBound) 235f else 35f
        }
        val quad = PdfScanProEngine.detectDocumentQuadFromLuma(paperScene, w, h, requireStrictDocument = true)
        assertNotNull(quad)
        assertTrue(quad!!.topLeftX in 0.10f..0.28f)
        assertTrue(quad.topRightX in 0.72f..0.90f)
        assertTrue(quad.bottomRightY in 0.76f..0.92f)
        assertTrue(quad.bottomLeftY in 0.76f..0.92f)

        // 無地の均一背景では誤検出せず null を返す。
        val flatWall = FloatArray(w * h) { 180f }
        val flatResult = PdfScanProEngine.detectDocumentQuadFromLuma(flatWall, w, h, requireStrictDocument = true)
        assertEquals(null, flatResult)

        // 上側・右上に明るい下敷きと小物の凹凸があり、紙との境界に影の段差がある悪条件シーンでも
        // 偽の右上端 (0.99, 0.01) へ引っ張られず実際の書類 4 辺を捉える。
        val rw = 180
        val rh = 240
        val clutteredScene = FloatArray(rw * rh) { idx ->
            val x = idx % rw
            val y = idx / rw
            // 本物のプリント領域: x in 26..146 (傾き微あり), y in 52..192
            val pLeft = 26f + (y - 52f) * 0.02f
            val pRight = 148f - (y - 52f) * 0.03f
            val pTop = 52f + (x - 26f) * 0.02f
            val pBot = 192f - (x - 26f) * 0.015f
            val inPaper = x >= pLeft && x <= pRight && y >= pTop && y <= pBot
            when {
                inPaper -> {
                    // 境界から 2px 以内は紙厚の影線として少し暗くする
                    val nearEdge = (x - pLeft < 2.2f) || (pRight - x < 2.2f) || (y - pTop < 2.2f) || (pBot - y < 2.2f)
                    if (nearEdge) 142f else 222f
                }
                // 右上に白いクリアファイル（輝度 196）と上側の置物（暗め斑点）を配置
                y < 52 && x in 95..178 -> 196f
                y < 50 && x in 22..90 -> if (((x / 9 + y / 7) % 2) == 0) 95f else 155f
                // 下側は暗いテーブル
                y > 192 -> 28f
                else -> 110f
            }
        }
        val clutteredQuad = PdfScanProEngine.detectDocumentQuadFromLuma(clutteredScene, rw, rh, requireStrictDocument = true)
        assertNotNull(clutteredQuad)
        // 右上が偽の画面端 (0.99, 0.01) に飛び出さず、実紙の上辺 (~0.22) に収まる。
        assertTrue("topLeftY=${clutteredQuad!!.topLeftY}", clutteredQuad.topLeftY in 0.16f..0.28f)
        assertTrue("topRightY=${clutteredQuad.topRightY}", clutteredQuad.topRightY in 0.16f..0.29f)
        assertTrue("topRightX=${clutteredQuad.topRightX}", clutteredQuad.topRightX in 0.76f..0.88f)
        assertTrue("bottomLeftY=${clutteredQuad.bottomLeftY}", clutteredQuad.bottomLeftY in 0.74f..0.86f)
    }

    @Test
    fun mapNormalizedQuadToFillCenterAccountsForCenterCrop() {
        // 4:3 画像 (1200x1600) を 1080x2400 縦長画面に FILL_CENTER 表示すると横が中央クロップされる。
        val quad = NormalizedQuad(0.25f, 0.25f, 0.75f, 0.25f, 0.75f, 0.75f, 0.25f, 0.75f)
        val pts = PdfScanProEngine.mapNormalizedQuadToFillCenter(
            quad = quad,
            sourceWidth = 1200,
            sourceHeight = 1600,
            viewWidth = 1080f,
            viewHeight = 2400f,
        )
        // scale = max(1080/1200=0.9, 2400/1600=1.5) = 1.5 -> drawnW = 1800, offsetX = -360
        assertEquals(90f, pts[0].first, 0.5f)
        assertEquals(600f, pts[0].second, 0.5f)
        assertEquals(990f, pts[1].first, 0.5f)
        assertEquals(1800f, pts[2].second, 0.5f)
    }
}
