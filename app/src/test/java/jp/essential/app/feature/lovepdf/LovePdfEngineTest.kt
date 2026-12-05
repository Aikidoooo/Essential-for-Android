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
}
