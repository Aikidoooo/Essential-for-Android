package jp.essential.app.feature.lovepdf

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 純粋 Kotlin による OOXML（Word .docx / PowerPoint .pptx / Excel .xlsx）
 * 生成・解析エンジン。外部ライブラリに依存せず、標準 ZIP + XML のみで完結する。
 */
internal object OoxmlDocumentEngine {

    private const val EMU_PER_PT = 12_700L
    private const val TWIPS_PER_PT = 20L

    // -------------------------------------------------------------------------
    // 共通中間ドキュメントモデル
    // -------------------------------------------------------------------------

    data class StructuredDocument(
        val pages: List<StructuredPage>,
    )

    data class StructuredPage(
        val widthPt: Float = 595f,
        val heightPt: Float = 842f,
        val title: String? = null,
        val backgroundColorArgb: Int? = null,
        val elements: List<StructuredElement> = emptyList(),
    )

    sealed class StructuredElement {
        data class Paragraph(
            val text: String,
            val fontSizePt: Float = 11f,
            val isBold: Boolean = false,
            val isItalic: Boolean = false,
            val colorArgb: Int = 0xFF1A1A1A.toInt(),
            val align: ScannedTextAlign = ScannedTextAlign.Left,
            val leftPt: Float? = null,
            val topPt: Float? = null,
            val widthPt: Float? = null,
            val heightPt: Float? = null,
            val fillColorArgb: Int? = null,
        ) : StructuredElement()

        data class Table(
            val rows: List<List<TableCell>>,
            val leftPt: Float? = null,
            val topPt: Float? = null,
            val colWidthsPt: List<Float>? = null,
        ) : StructuredElement()

        data class Picture(
            val imageBytes: ByteArray,
            val mimeType: String,
            val widthPx: Int,
            val heightPx: Int,
            val leftPt: Float? = null,
            val topPt: Float? = null,
            val widthPt: Float? = null,
            val heightPt: Float? = null,
        ) : StructuredElement()
    }

    data class TableCell(
        val text: String,
        val colSpan: Int = 1,
        val rowSpan: Int = 1,
        val isHeader: Boolean = false,
        val fillColorArgb: Int? = null,
        val align: ScannedTextAlign = ScannedTextAlign.Left,
    )

    // -------------------------------------------------------------------------
    // PDF 抽出レイアウト → 中間モデル変換
    // -------------------------------------------------------------------------

    fun fromPdfExtractedPages(pages: List<PdfBinaryEngine.ExtractedPageContent>): StructuredDocument {
        val structuredPages = pages.map { page ->
            val elements = buildStructuredElementsFromPage(page)
            StructuredPage(
                widthPt = page.widthPt,
                heightPt = page.heightPt,
                title = "Page ${page.pageIndex + 1}",
                elements = elements,
            )
        }
        return StructuredDocument(structuredPages)
    }

    private fun buildStructuredElementsFromPage(page: PdfBinaryEngine.ExtractedPageContent): List<StructuredElement> {
        if (page.spans.isEmpty()) return emptyList()
        // Y 座標で近いスパン同士を 1 行にまとめる。
        val sorted = page.spans.sortedWith(compareBy<PdfBinaryEngine.ExtractedTextSpan> { it.topPt }.thenBy { it.xPt })
        val lines = ArrayList<MutableList<PdfBinaryEngine.ExtractedTextSpan>>()
        for (span in sorted) {
            val lastLine = lines.lastOrNull()
            if (lastLine != null && abs(lastLine.first().topPt - span.topPt) <= max(4f, lastLine.first().fontSizePt * 0.55f)) {
                lastLine.add(span)
            } else {
                lines.add(mutableListOf(span))
            }
        }

        // 複数列の行が連続する箇所や罫線がある箇所を表候補としてまとめる。
        val elements = ArrayList<StructuredElement>()
        val hasTableLines = page.lines.count { abs(it.startYPt - it.endYPt) < 2f } >= 3 &&
            page.lines.count { abs(it.startXPt - it.endXPt) < 2f } >= 2

        val groupedLines = lines.map { rowSpans ->
            rowSpans.sortedBy { it.xPt }
        }

        if (hasTableLines && groupedLines.size >= 2) {
            // X 座標の列クラスタを作成して表化する。
            val colAnchors = clusterXColumns(groupedLines.flatten())
            if (colAnchors.size >= 2) {
                val tableRows = groupedLines.mapIndexed { rIdx, rowSpans ->
                    val cells = Array(colAnchors.size) { StringBuilder() }
                    for (sp in rowSpans) {
                        val colIdx = colAnchors.indices.minByOrNull { abs(colAnchors[it] - sp.xPt) } ?: 0
                        if (cells[colIdx].isNotEmpty()) cells[colIdx].append(' ')
                        cells[colIdx].append(sp.text.trim())
                    }
                    cells.map { sb -> TableCell(text = sb.toString(), isHeader = rIdx == 0) }
                }
                elements.add(StructuredElement.Table(rows = tableRows))
                return elements
            }
        }

        for (rowSpans in groupedLines) {
            val mergedText = buildString {
                var prevRight = -1f
                for (sp in rowSpans) {
                    if (isNotEmpty()) {
                        val gap = sp.xPt - prevRight
                        append(if (gap > sp.fontSizePt * 1.4f) "   " else " ")
                    }
                    append(sp.text.trim())
                    prevRight = sp.xPt + sp.text.length * sp.fontSizePt * 0.55f
                }
            }.trim()
            if (mergedText.isEmpty()) continue
            val first = rowSpans.first()
            val maxFont = rowSpans.maxOf { it.fontSizePt }
            val anyBold = rowSpans.any { it.isBold } || maxFont >= 16f
            elements.add(
                StructuredElement.Paragraph(
                    text = mergedText,
                    fontSizePt = maxFont,
                    isBold = anyBold,
                    leftPt = first.xPt.coerceAtLeast(0f),
                    topPt = first.topPt.coerceAtLeast(0f),
                    widthPt = (page.widthPt - first.xPt - 24f).coerceAtLeast(80f),
                    heightPt = (maxFont * 1.6f).coerceAtLeast(18f),
                ),
            )
        }
        return elements
    }

    private fun clusterXColumns(spans: List<PdfBinaryEngine.ExtractedTextSpan>): List<Float> {
        val xs = spans.map { it.xPt }.sorted()
        if (xs.isEmpty()) return emptyList()
        val clusters = ArrayList<MutableList<Float>>()
        for (x in xs) {
            val last = clusters.lastOrNull()
            if (last != null && abs(last.average().toFloat() - x) <= 28f) {
                last.add(x)
            } else {
                clusters.add(mutableListOf(x))
            }
        }
        return clusters.map { it.average().toFloat() }
    }

    // -------------------------------------------------------------------------
    // Word (.docx) 書き出し・読み込み
    // -------------------------------------------------------------------------

    fun writeDocx(doc: StructuredDocument, output: OutputStream) {
        val mediaItems = ArrayList<Pair<String, ByteArray>>() // zipPath -> bytes
        val relEntries = ArrayList<String>()
        var nextRelId = 2 // rId1 は styles.xml

        val bodyXml = StringBuilder()
        doc.pages.forEachIndexed { pageIndex, page ->
            if (pageIndex > 0) {
                bodyXml.append("""<w:p><w:r><w:br w:type="page"/></w:r></w:p>""")
            }
            for (elem in page.elements) {
                when (elem) {
                    is StructuredElement.Paragraph -> {
                        val alignVal = when (elem.align) {
                            ScannedTextAlign.Left -> "left"
                            ScannedTextAlign.Center -> "center"
                            ScannedTextAlign.Right -> "right"
                        }
                        val szHalfPt = (elem.fontSizePt * 2f).toInt().coerceIn(12, 144)
                        val hexColor = toRgbHex(elem.colorArgb)
                        bodyXml.append("<w:p><w:pPr><w:jc w:val=\"").append(alignVal).append("\"/></w:pPr>")
                        val lines = elem.text.split('\n')
                        lines.forEachIndexed { lineIdx, lineText ->
                            if (lineIdx > 0) bodyXml.append("<w:r><w:br/></w:r>")
                            bodyXml.append("<w:r><w:rPr>")
                            if (elem.isBold) bodyXml.append("<w:b/>")
                            if (elem.isItalic) bodyXml.append("<w:i/>")
                            bodyXml.append("<w:color w:val=\"").append(hexColor).append("\"/>")
                            bodyXml.append("<w:sz w:val=\"").append(szHalfPt).append("\"/>")
                            bodyXml.append("<w:szCs w:val=\"").append(szHalfPt).append("\"/>")
                            bodyXml.append("</w:rPr><w:t xml:space=\"preserve\">")
                            bodyXml.append(escapeXml(lineText))
                            bodyXml.append("</w:t></w:r>")
                        }
                        bodyXml.append("</w:p>")
                    }
                    is StructuredElement.Table -> {
                        if (elem.rows.isEmpty()) continue
                        val maxCols = elem.rows.maxOf { row -> row.sumOf { it.colSpan.coerceAtLeast(1) } }.coerceAtLeast(1)
                        val totalWidthTwips = ((page.widthPt - 80f).coerceAtLeast(320f) * TWIPS_PER_PT).toLong()
                        val colW = (totalWidthTwips / maxCols).coerceAtLeast(600L)
                        bodyXml.append("<w:tbl><w:tblPr>")
                        bodyXml.append("<w:tblW w:w=\"").append(totalWidthTwips).append("\" w:type=\"dxa\"/>")
                        bodyXml.append(
                            "<w:tblBorders>" +
                                "<w:top w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"444444\"/>" +
                                "<w:left w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"444444\"/>" +
                                "<w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"444444\"/>" +
                                "<w:right w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"444444\"/>" +
                                "<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"666666\"/>" +
                                "<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"666666\"/>" +
                                "</w:tblBorders>",
                        )
                        bodyXml.append("</w:tblPr><w:tblGrid>")
                        repeat(maxCols) { bodyXml.append("<w:gridCol w:w=\"").append(colW).append("\"/>") }
                        bodyXml.append("</w:tblGrid>")
                        for (row in elem.rows) {
                            bodyXml.append("<w:tr>")
                            for (cell in row) {
                                val span = cell.colSpan.coerceAtLeast(1)
                                bodyXml.append("<w:tc><w:tcPr>")
                                bodyXml.append("<w:tcW w:w=\"").append(colW * span).append("\" w:type=\"dxa\"/>")
                                if (span > 1) bodyXml.append("<w:gridSpan w:val=\"").append(span).append("\"/>")
                                cell.fillColorArgb?.let { bg ->
                                    bodyXml.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"").append(toRgbHex(bg)).append("\"/>")
                                }
                                bodyXml.append("</w:tcPr><w:p><w:r>")
                                if (cell.isHeader) bodyXml.append("<w:rPr><w:b/></w:rPr>")
                                bodyXml.append("<w:t xml:space=\"preserve\">").append(escapeXml(cell.text)).append("</w:t>")
                                bodyXml.append("</w:r></w:p></w:tc>")
                            }
                            bodyXml.append("</w:tr>")
                        }
                        bodyXml.append("</w:tbl>")
                    }
                    is StructuredElement.Picture -> {
                        val relId = "rId${nextRelId++}"
                        val ext = if (elem.mimeType.contains("jpeg")) "jpg" else "png"
                        val fileName = "image${mediaItems.size + 1}.$ext"
                        mediaItems.add("word/media/$fileName" to elem.imageBytes)
                        relEntries.add(
                            "<Relationship Id=\"$relId\" " +
                                "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" " +
                                "Target=\"media/$fileName\"/>",
                        )
                        val cx = ((elem.widthPt ?: 240f).coerceIn(24f, page.widthPt - 60f) * EMU_PER_PT).toLong()
                        val cy = ((elem.heightPt ?: 160f).coerceIn(24f, page.heightPt - 80f) * EMU_PER_PT).toLong()
                        val docPrId = mediaItems.size
                        bodyXml.append(docxDrawingXml(docPrId, relId, cx, cy))
                    }
                }
            }
        }

        val firstPage = doc.pages.firstOrNull()
        val pgW = ((firstPage?.widthPt ?: 595f) * TWIPS_PER_PT).toLong()
        val pgH = ((firstPage?.heightPt ?: 842f) * TWIPS_PER_PT).toLong()
        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
    xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
    xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">
  <w:body>
    $bodyXml
    <w:sectPr>
      <w:pgSz w:w="$pgW" w:h="$pgH"/>
      <w:pgMar w:top="720" w:right="720" w:bottom="720" w:left="720"/>
    </w:sectPr>
  </w:body>
</w:document>"""

        val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="png" ContentType="image/png"/>
  <Default Extension="jpg" ContentType="image/jpeg"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>"""

        val rootRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        val docRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  ${relEntries.joinToString("\n  ")}
</Relationships>"""

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
    <w:rPr>
      <w:rFonts w:ascii="Noto Sans JP" w:eastAsia="Noto Sans JP" w:hAnsi="Noto Sans JP"/>
      <w:sz w:val="22"/>
    </w:rPr>
  </w:style>
</w:styles>"""

        ZipOutputStream(output).use { zip ->
            writeZipText(zip, "[Content_Types].xml", contentTypesXml)
            writeZipText(zip, "_rels/.rels", rootRelsXml)
            writeZipText(zip, "word/document.xml", documentXml)
            writeZipText(zip, "word/_rels/document.xml.rels", docRelsXml)
            writeZipText(zip, "word/styles.xml", stylesXml)
            for ((path, bytes) in mediaItems) {
                writeZipBytes(zip, path, bytes)
            }
        }
    }

    fun parseDocx(input: InputStream): StructuredDocument {
        val entries = readAllZipEntries(input)
        val docBytes = entries["word/document.xml"] ?: error("Word 文書 (word/document.xml) が見つかりません")
        val rels = entries["word/_rels/document.xml.rels"]?.let { parseRelationships(it, "word") } ?: emptyMap()

        val xmlDoc = parseXml(docBytes)
        val body = firstChildNamed(xmlDoc.documentElement, "body")
            ?: return StructuredDocument(listOf(StructuredPage()))

        var pageWidth = 595f
        var pageHeight = 842f
        val sectPr = firstChildNamed(body, "sectPr")
        if (sectPr != null) {
            val pgSz = firstChildNamed(sectPr, "pgSz")
            pgSz?.getAttribute("w:w")?.toFloatOrNull()?.let { pageWidth = (it / TWIPS_PER_PT).coerceIn(200f, 2000f) }
            pgSz?.getAttribute("w:h")?.toFloatOrNull()?.let { pageHeight = (it / TWIPS_PER_PT).coerceIn(200f, 2000f) }
        }

        val pages = ArrayList<MutableList<StructuredElement>>()
        pages.add(mutableListOf())

        for (child in elementChildren(body)) {
            when (localName(child)) {
                "p" -> {
                    val hasPageBreak = descendantsNamed(child, "br").any { it.getAttribute("w:type") == "page" }
                    if (hasPageBreak && pages.last().isNotEmpty()) {
                        pages.add(mutableListOf())
                    }
                    // 画像描画要素があれば抽出する。
                    for (blip in descendantsNamed(child, "blip")) {
                        val rId = blip.getAttribute("r:embed").ifBlank { blip.getAttribute("r:link") }
                        val targetPath = rels[rId]
                        val imgBytes = targetPath?.let { entries[it] }
                        if (imgBytes != null) {
                            pages.last().add(
                                StructuredElement.Picture(
                                    imageBytes = imgBytes,
                                    mimeType = mimeFromPath(targetPath),
                                    widthPx = 0,
                                    heightPx = 0,
                                ),
                            )
                        }
                    }
                    val pPr = firstChildNamed(child, "pPr")
                    val jc = pPr?.let { firstChildNamed(it, "jc")?.getAttribute("w:val") }
                    val align = when (jc) {
                        "center" -> ScannedTextAlign.Center
                        "right", "end" -> ScannedTextAlign.Right
                        else -> ScannedTextAlign.Left
                    }
                    val pStyle = pPr?.let { firstChildNamed(it, "pStyle")?.getAttribute("w:val") }.orEmpty()
                    val isHeadingStyle = pStyle.startsWith("Heading", ignoreCase = true)

                    var fontPt = if (isHeadingStyle) 16f else 11f
                    var isBold = isHeadingStyle
                    var isItalic = false
                    var colorArgb = 0xFF1A1A1A.toInt()
                    val textBuilder = StringBuilder()

                    for (rNode in elementChildren(child)) {
                        if (localName(rNode) != "r") continue
                        val rPr = firstChildNamed(rNode, "rPr")
                        if (rPr != null) {
                            if (firstChildNamed(rPr, "b") != null) isBold = true
                            if (firstChildNamed(rPr, "i") != null) isItalic = true
                            firstChildNamed(rPr, "sz")?.getAttribute("w:val")?.toFloatOrNull()?.let {
                                fontPt = (it / 2f).coerceIn(6f, 72f)
                            }
                            firstChildNamed(rPr, "color")?.getAttribute("w:val")?.let { hex ->
                                parseHexColor(hex)?.let { colorArgb = it }
                            }
                        }
                        for (rc in elementChildren(rNode)) {
                            when (localName(rc)) {
                                "t" -> textBuilder.append(rc.textContent)
                                "tab" -> textBuilder.append("    ")
                                "br" -> if (rc.getAttribute("w:type") != "page") textBuilder.append('\n')
                            }
                        }
                    }
                    val text = textBuilder.toString()
                    if (text.isNotBlank()) {
                        pages.last().add(
                            StructuredElement.Paragraph(
                                text = text,
                                fontSizePt = fontPt,
                                isBold = isBold,
                                isItalic = isItalic,
                                colorArgb = colorArgb,
                                align = align,
                            ),
                        )
                    }
                }
                "tbl" -> {
                    val rows = ArrayList<List<TableCell>>()
                    for (tr in elementChildren(child)) {
                        if (localName(tr) != "tr") continue
                        val rowCells = ArrayList<TableCell>()
                        for (tc in elementChildren(tr)) {
                            if (localName(tc) != "tc") continue
                            val tcPr = firstChildNamed(tc, "tcPr")
                            val colSpan = tcPr?.let { firstChildNamed(it, "gridSpan")?.getAttribute("w:val")?.toIntOrNull() } ?: 1
                            val fillArgb = tcPr?.let { firstChildNamed(it, "shd")?.getAttribute("w:fill") }?.let(::parseHexColor)
                            val cellText = elementChildren(tc).filter { localName(it) == "p" }.joinToString("\n") { p ->
                                descendantsNamed(p, "t").joinToString("") { it.textContent }
                            }
                            rowCells.add(
                                TableCell(
                                    text = cellText,
                                    colSpan = colSpan.coerceAtLeast(1),
                                    isHeader = rows.isEmpty(),
                                    fillColorArgb = fillArgb,
                                ),
                            )
                        }
                        if (rowCells.isNotEmpty()) rows.add(rowCells)
                    }
                    if (rows.isNotEmpty()) {
                        pages.last().add(StructuredElement.Table(rows = rows))
                    }
                }
            }
        }
        return StructuredDocument(
            pages.map { elems -> StructuredPage(widthPt = pageWidth, heightPt = pageHeight, elements = elems) },
        )
    }

    // -------------------------------------------------------------------------
    // PowerPoint (.pptx) 書き出し・読み込み
    // -------------------------------------------------------------------------

    fun writePptx(doc: StructuredDocument, output: OutputStream) {
        val pages = doc.pages.ifEmpty { listOf(StructuredPage()) }
        val first = pages.first()
        val slideCx = (first.widthPt * EMU_PER_PT).toLong().coerceAtLeast(3_000_000L)
        val slideCy = (first.heightPt * EMU_PER_PT).toLong().coerceAtLeast(3_000_000L)

        val slideXmls = ArrayList<String>()
        val slideRelsXmls = ArrayList<String>()
        val mediaItems = ArrayList<Pair<String, ByteArray>>()
        val contentTypeOverrides = ArrayList<String>()
        val presRels = ArrayList<String>()
        val sldIdEntries = ArrayList<String>()

        pages.forEachIndexed { idx, page ->
            val slideNo = idx + 1
            val relsForSlide = ArrayList<String>()
            relsForSlide.add(
                """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>""",
            )
            var nextImageRelId = 2
            var shapeId = 2
            val shapesXml = StringBuilder()
            var fallbackTopPt = 36f

            for (elem in page.elements) {
                when (elem) {
                    is StructuredElement.Paragraph -> {
                        val x = ((elem.leftPt ?: 36f).coerceAtLeast(8f) * EMU_PER_PT).toLong()
                        val topVal = elem.topPt ?: fallbackTopPt
                        val y = (topVal.coerceAtLeast(8f) * EMU_PER_PT).toLong()
                        val cx = ((elem.widthPt ?: (page.widthPt - 72f)).coerceAtLeast(60f) * EMU_PER_PT).toLong()
                        val estHeight = elem.heightPt ?: max(24f, elem.fontSizePt * 1.6f * (elem.text.count { it == '\n' } + 1))
                        val cy = (estHeight * EMU_PER_PT).toLong()
                        fallbackTopPt = topVal + estHeight + 8f
                        val szHundredthPt = (elem.fontSizePt * 100f).toInt().coerceIn(800, 9600)
                        val boldAttr = if (elem.isBold) "1" else "0"
                        val alignAttr = when (elem.align) {
                            ScannedTextAlign.Left -> "l"
                            ScannedTextAlign.Center -> "ctr"
                            ScannedTextAlign.Right -> "r"
                        }
                        val colorHex = toRgbHex(elem.colorArgb)
                        shapesXml.append(
                            """
                            <p:sp>
                              <p:nvSpPr>
                                <p:cNvPr id="${shapeId++}" name="TextBox $shapeId"/>
                                <p:cNvSpPr txBox="1"/>
                                <p:nvPr/>
                              </p:nvSpPr>
                              <p:spPr>
                                <a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></a:xfrm>
                                <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                                ${elem.fillColorArgb?.let { "<a:solidFill><a:srgbClr val=\"${toRgbHex(it)}\"/></a:solidFill>" } ?: "<a:noFill/>"}
                              </p:spPr>
                              <p:txBody>
                                <a:bodyPr wrap="square" lIns="36000" tIns="18000" rIns="36000" bIns="18000"/>
                                <a:lstStyle/>
                                ${elem.text.split('\n').joinToString("") { line ->
                                "<a:p><a:pPr algn=\"$alignAttr\"/><a:r><a:rPr lang=\"ja-JP\" sz=\"$szHundredthPt\" b=\"$boldAttr\"><a:solidFill><a:srgbClr val=\"$colorHex\"/></a:solidFill></a:rPr><a:t>${escapeXml(line)}</a:t></a:r></a:p>"
                            }}
                              </p:txBody>
                            </p:sp>
                            """.trimIndent(),
                        )
                    }
                    is StructuredElement.Table -> {
                        if (elem.rows.isEmpty()) continue
                        val cols = elem.rows.maxOf { r -> r.sumOf { it.colSpan.coerceAtLeast(1) } }.coerceAtLeast(1)
                        val x = ((elem.leftPt ?: 36f) * EMU_PER_PT).toLong()
                        val topVal = elem.topPt ?: fallbackTopPt
                        val y = (topVal * EMU_PER_PT).toLong()
                        val tableWidthPt = (page.widthPt - 72f).coerceAtLeast(240f)
                        val cx = (tableWidthPt * EMU_PER_PT).toLong()
                        val colEmu = cx / cols
                        val rowHeightEmu = (26f * EMU_PER_PT).toLong()
                        val cy = rowHeightEmu * elem.rows.size
                        fallbackTopPt = topVal + elem.rows.size * 26f + 12f
                        shapesXml.append(
                            """
                            <p:graphicFrame>
                              <p:nvGraphicFramePr>
                                <p:cNvPr id="${shapeId++}" name="Table $shapeId"/>
                                <p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr>
                                <p:nvPr/>
                              </p:nvGraphicFramePr>
                              <p:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></p:xfrm>
                              <a:graphic>
                                <a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table">
                                  <a:tbl>
                                    <a:tblPr firstRow="1" bandRow="1"/>
                                    <a:tblGrid>${"<a:gridCol w=\"$colEmu\"/>".repeat(cols)}</a:tblGrid>
                                    ${elem.rows.joinToString("") { row ->
                                "<a:tr h=\"$rowHeightEmu\">" + row.joinToString("") { cell ->
                                    val spanAttr = if (cell.colSpan > 1) " gridSpan=\"${cell.colSpan}\"" else ""
                                    "<a:tc$spanAttr><a:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang=\"ja-JP\" sz=\"1000\" b=\"${if (cell.isHeader) 1 else 0}\"/><a:t>${escapeXml(cell.text)}</a:t></a:r></a:p></a:txBody><a:tcPr/></a:tc>"
                                } + "</a:tr>"
                            }}
                                  </a:tbl>
                                </a:graphicData>
                              </a:graphic>
                            </p:graphicFrame>
                            """.trimIndent(),
                        )
                    }
                    is StructuredElement.Picture -> {
                        val relId = "rId${nextImageRelId++}"
                        val ext = if (elem.mimeType.contains("jpeg")) "jpg" else "png"
                        val fileName = "image${mediaItems.size + 1}.$ext"
                        mediaItems.add("ppt/media/$fileName" to elem.imageBytes)
                        relsForSlide.add(
                            """<Relationship Id="$relId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/$fileName"/>""",
                        )
                        val x = ((elem.leftPt ?: 48f) * EMU_PER_PT).toLong()
                        val topVal = elem.topPt ?: fallbackTopPt
                        val y = (topVal * EMU_PER_PT).toLong()
                        val wPt = elem.widthPt ?: 220f
                        val hPt = elem.heightPt ?: 150f
                        val cx = (wPt * EMU_PER_PT).toLong()
                        val cy = (hPt * EMU_PER_PT).toLong()
                        fallbackTopPt = topVal + hPt + 12f
                        shapesXml.append(
                            """
                            <p:pic>
                              <p:nvPicPr>
                                <p:cNvPr id="${shapeId++}" name="Picture $shapeId"/>
                                <p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr>
                                <p:nvPr/>
                              </p:nvPicPr>
                              <p:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>
                              <p:spPr><a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
                            </p:pic>
                            """.trimIndent(),
                        )
                    }
                }
            }

            val slideXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld>
    <p:spTree>
      <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
      <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
      $shapesXml
    </p:spTree>
  </p:cSld>
</p:sld>"""
            slideXmls.add(slideXml)
            slideRelsXmls.add(
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  ${relsForSlide.joinToString("\n  ")}
</Relationships>""",
            )
            contentTypeOverrides.add(
                """<Override PartName="/ppt/slides/slide$slideNo.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>""",
            )
            val presRelId = "rId${slideNo + 2}"
            presRels.add(
                """<Relationship Id="$presRelId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide$slideNo.xml"/>""",
            )
            sldIdEntries.add("""<p:sldId id="${255 + slideNo}" r:id="$presRelId"/>""")
        }

        val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="png" ContentType="image/png"/>
  <Default Extension="jpg" ContentType="image/jpeg"/>
  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
  <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
  ${contentTypeOverrides.joinToString("\n  ")}
</Types>"""

        val rootRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
</Relationships>"""

        val presentationXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst>
  <p:sldIdLst>${sldIdEntries.joinToString("")}</p:sldIdLst>
  <p:sldSz cx="$slideCx" cy="$slideCy"/>
  <p:notesSz cx="6858000" cy="9144000"/>
</p:presentation>"""

        val presentationRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="theme/theme1.xml"/>
  ${presRels.joinToString("\n  ")}
</Relationships>"""

        val slideMasterXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
</p:sldMaster>"""

        val slideMasterRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
</Relationships>"""

        val slideLayoutXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank">
  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
</p:sldLayout>"""

        val slideLayoutRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
</Relationships>"""

        val themeXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="EssentialTheme">
  <a:themeElements>
    <a:clrScheme name="Essential">
      <a:dk1><a:srgbClr val="1A1A1A"/></a:dk1><a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
      <a:dk2><a:srgbClr val="334155"/></a:dk2><a:lt2><a:srgbClr val="F8FAFC"/></a:lt2>
      <a:accent1><a:srgbClr val="E5486D"/></a:accent1><a:accent2><a:srgbClr val="3B82F6"/></a:accent2>
      <a:accent3><a:srgbClr val="10B981"/></a:accent3><a:accent4><a:srgbClr val="F59E0B"/></a:accent4>
      <a:accent5><a:srgbClr val="8B5CF6"/></a:accent5><a:accent6><a:srgbClr val="06B6D4"/></a:accent6>
      <a:hlink><a:srgbClr val="2563EB"/></a:hlink><a:folHlink><a:srgbClr val="7C3AED"/></a:folHlink>
    </a:clrScheme>
    <a:fontScheme name="EssentialFonts">
      <a:majorFont><a:latin typeface="Noto Sans JP"/><a:ea typeface="Noto Sans JP"/><a:cs typeface="Noto Sans JP"/></a:majorFont>
      <a:minorFont><a:latin typeface="Noto Sans JP"/><a:ea typeface="Noto Sans JP"/><a:cs typeface="Noto Sans JP"/></a:minorFont>
    </a:fontScheme>
    <a:fmtScheme name="EssentialFmt"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme>
  </a:themeElements>
</a:theme>"""

        ZipOutputStream(output).use { zip ->
            writeZipText(zip, "[Content_Types].xml", contentTypesXml)
            writeZipText(zip, "_rels/.rels", rootRelsXml)
            writeZipText(zip, "ppt/presentation.xml", presentationXml)
            writeZipText(zip, "ppt/_rels/presentation.xml.rels", presentationRelsXml)
            writeZipText(zip, "ppt/slideMasters/slideMaster1.xml", slideMasterXml)
            writeZipText(zip, "ppt/slideMasters/_rels/slideMaster1.xml.rels", slideMasterRelsXml)
            writeZipText(zip, "ppt/slideLayouts/slideLayout1.xml", slideLayoutXml)
            writeZipText(zip, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", slideLayoutRelsXml)
            writeZipText(zip, "ppt/theme/theme1.xml", themeXml)
            slideXmls.forEachIndexed { i, xml ->
                writeZipText(zip, "ppt/slides/slide${i + 1}.xml", xml)
                writeZipText(zip, "ppt/slides/_rels/slide${i + 1}.xml.rels", slideRelsXmls[i])
            }
            for ((path, bytes) in mediaItems) {
                writeZipBytes(zip, path, bytes)
            }
        }
    }

    fun parsePptx(input: InputStream): StructuredDocument {
        val entries = readAllZipEntries(input)
        val presBytes = entries["ppt/presentation.xml"] ?: error("PowerPoint プレゼンテーションが見つかりません")
        val presDoc = parseXml(presBytes)
        val presRels = entries["ppt/_rels/presentation.xml.rels"]?.let { parseRelationships(it, "ppt") } ?: emptyMap()

        var slideWidthPt = 960f
        var slideHeightPt = 540f
        firstChildNamed(presDoc.documentElement, "sldSz")?.let { sz ->
            sz.getAttribute("cx").toLongOrNull()?.let { slideWidthPt = (it.toFloat() / EMU_PER_PT).coerceIn(200f, 2500f) }
            sz.getAttribute("cy").toLongOrNull()?.let { slideHeightPt = (it.toFloat() / EMU_PER_PT).coerceIn(150f, 2500f) }
        }

        val slidePaths = ArrayList<String>()
        val sldIdLst = firstChildNamed(presDoc.documentElement, "sldIdLst")
        if (sldIdLst != null) {
            for (sldId in elementChildren(sldIdLst)) {
                val rId = sldId.getAttribute("r:id")
                presRels[rId]?.let { slidePaths.add(it) }
            }
        }
        if (slidePaths.isEmpty()) {
            slidePaths.addAll(entries.keys.filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }.sorted())
        }

        val pages = slidePaths.mapNotNull { slidePath ->
            val slideBytes = entries[slidePath] ?: return@mapNotNull null
            val slideXml = parseXml(slideBytes)
            val relsPath = slidePath.substringBeforeLast('/') + "/_rels/" + slidePath.substringAfterLast('/') + ".rels"
            val slideRels = entries[relsPath]?.let { parseRelationships(it, slidePath.substringBeforeLast('/')) } ?: emptyMap()
            val cSld = firstChildNamed(slideXml.documentElement, "cSld")
            val bgColor = cSld?.let { firstChildNamed(it, "bg") }
                ?.let { descendantsNamed(it, "srgbClr").firstOrNull()?.getAttribute("val") }
                ?.let(::parseHexColor)
            val spTree = cSld?.let { firstChildNamed(it, "spTree") } ?: return@mapNotNull null
            val elems = ArrayList<StructuredElement>()

            for (node in elementChildren(spTree)) {
                when (localName(node)) {
                    "sp" -> parsePptxShape(node, elems)
                    "pic" -> parsePptxPicture(node, slideRels, entries, elems)
                    "graphicFrame" -> parsePptxTable(node, elems)
                }
            }
            StructuredPage(
                widthPt = slideWidthPt,
                heightPt = slideHeightPt,
                backgroundColorArgb = bgColor,
                elements = elems,
            )
        }
        return StructuredDocument(pages.ifEmpty { listOf(StructuredPage(slideWidthPt, slideHeightPt)) })
    }

    private fun parsePptxShape(sp: Element, out: MutableList<StructuredElement>) {
        val spPr = firstChildNamed(sp, "spPr")
        val xfrm = spPr?.let { firstChildNamed(it, "xfrm") }
        val (leftPt, topPt, wPt, hPt) = readEmuBounds(xfrm)
        val fillColor = spPr?.let { firstChildNamed(it, "solidFill") }
            ?.let { descendantsNamed(it, "srgbClr").firstOrNull()?.getAttribute("val") }
            ?.let(::parseHexColor)
        val txBody = firstChildNamed(sp, "txBody") ?: return

        val paragraphs = elementChildren(txBody).filter { localName(it) == "p" }
        var curTop = topPt ?: 32f
        for (p in paragraphs) {
            val algn = firstChildNamed(p, "pPr")?.getAttribute("algn")
            val align = when (algn) {
                "ctr" -> ScannedTextAlign.Center
                "r" -> ScannedTextAlign.Right
                else -> ScannedTextAlign.Left
            }
            var fontPt = 14f
            var isBold = false
            var colorArgb = 0xFF1A1A1A.toInt()
            val text = buildString {
                for (child in elementChildren(p)) {
                    if (localName(child) == "r") {
                        val rPr = firstChildNamed(child, "rPr")
                        if (rPr != null) {
                            if (rPr.getAttribute("b") == "1") isBold = true
                            rPr.getAttribute("sz").toFloatOrNull()?.let { fontPt = (it / 100f).coerceIn(6f, 96f) }
                            firstChildNamed(rPr, "solidFill")?.let { fill ->
                                descendantsNamed(fill, "srgbClr").firstOrNull()?.getAttribute("val")
                                    ?.let(::parseHexColor)?.let { colorArgb = it }
                            }
                        }
                        append(firstChildNamed(child, "t")?.textContent.orEmpty())
                    } else if (localName(child) == "br") {
                        append('\n')
                    }
                }
            }
            if (text.isNotBlank()) {
                val estH = max(fontPt * 1.45f, 18f)
                out.add(
                    StructuredElement.Paragraph(
                        text = text,
                        fontSizePt = fontPt,
                        isBold = isBold,
                        colorArgb = colorArgb,
                        align = align,
                        leftPt = leftPt,
                        topPt = curTop,
                        widthPt = wPt,
                        heightPt = hPt ?: estH,
                        fillColorArgb = fillColor,
                    ),
                )
                curTop += estH
            }
        }
    }

    private fun parsePptxPicture(
        pic: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        out: MutableList<StructuredElement>,
    ) {
        val blip = descendantsNamed(pic, "blip").firstOrNull() ?: return
        val rId = blip.getAttribute("r:embed").ifBlank { blip.getAttribute("r:link") }
        val targetPath = rels[rId] ?: return
        val bytes = entries[targetPath] ?: return
        val xfrm = firstChildNamed(pic, "spPr")?.let { firstChildNamed(it, "xfrm") }
        val (leftPt, topPt, wPt, hPt) = readEmuBounds(xfrm)
        out.add(
            StructuredElement.Picture(
                imageBytes = bytes,
                mimeType = mimeFromPath(targetPath),
                widthPx = 0,
                heightPx = 0,
                leftPt = leftPt,
                topPt = topPt,
                widthPt = wPt,
                heightPt = hPt,
            ),
        )
    }

    private fun parsePptxTable(frame: Element, out: MutableList<StructuredElement>) {
        val tbl = descendantsNamed(frame, "tbl").firstOrNull() ?: return
        val xfrm = firstChildNamed(frame, "xfrm")
        val (leftPt, topPt, _, _) = readEmuBounds(xfrm)
        val rows = ArrayList<List<TableCell>>()
        for (tr in elementChildren(tbl)) {
            if (localName(tr) != "tr") continue
            val row = ArrayList<TableCell>()
            for (tc in elementChildren(tr)) {
                if (localName(tc) != "tc") continue
                val colSpan = tc.getAttribute("gridSpan").toIntOrNull() ?: 1
                val text = descendantsNamed(tc, "t").joinToString("") { it.textContent }
                row.add(TableCell(text = text, colSpan = colSpan.coerceAtLeast(1), isHeader = rows.isEmpty()))
            }
            if (row.isNotEmpty()) rows.add(row)
        }
        if (rows.isNotEmpty()) {
            out.add(StructuredElement.Table(rows = rows, leftPt = leftPt, topPt = topPt))
        }
    }

    // -------------------------------------------------------------------------
    // Excel (.xlsx) 書き出し・読み込み
    // -------------------------------------------------------------------------

    fun writeXlsx(doc: StructuredDocument, output: OutputStream) {
        val pages = doc.pages.ifEmpty { listOf(StructuredPage()) }
        val sheetXmls = ArrayList<String>()
        val sheetInfos = ArrayList<Pair<Int, String>>() // index -> name

        pages.forEachIndexed { idx, page ->
            val sheetNo = idx + 1
            val rowsData = ArrayList<List<TableCell>>()
            for (elem in page.elements) {
                when (elem) {
                    is StructuredElement.Table -> rowsData.addAll(elem.rows)
                    is StructuredElement.Paragraph -> {
                        val parts = elem.text.split(Regex(" {3,}|\\t")).map { it.trim() }.filter { it.isNotEmpty() }
                        if (parts.isNotEmpty()) {
                            rowsData.add(parts.map { TableCell(text = it, isHeader = elem.isBold) })
                        }
                    }
                    is StructuredElement.Picture -> Unit
                }
            }
            if (rowsData.isEmpty()) rowsData.add(listOf(TableCell("")))

            val maxCols = rowsData.maxOf { it.size }.coerceAtLeast(1)
            val colMaxLens = IntArray(maxCols) { 10 }
            rowsData.forEach { row ->
                row.forEachIndexed { cIdx, cell ->
                    if (cIdx < maxCols) colMaxLens[cIdx] = max(colMaxLens[cIdx], min(48, cell.text.length + 4))
                }
            }
            val colsXml = buildString {
                append("<cols>")
                for (c in 0 until maxCols) {
                    append("""<col min="${c + 1}" max="${c + 1}" width="${colMaxLens[c] * 1.15}" customWidth="1"/>""")
                }
                append("</cols>")
            }
            val sheetDataXml = buildString {
                append("<sheetData>")
                rowsData.forEachIndexed { rIdx, row ->
                    val rowNum = rIdx + 1
                    append("<row r=\"$rowNum\">")
                    row.forEachIndexed { cIdx, cell ->
                        val ref = "${columnIndexToName(cIdx)}$rowNum"
                        val styleIdx = if (cell.isHeader) 1 else 0
                        val trimmed = cell.text.trim()
                        val numVal = trimmed.replace(",", "").toDoubleOrNull()
                        val isNumeric = numVal != null && numVal.isFinite() &&
                            (!trimmed.startsWith("0") || trimmed == "0" || trimmed.startsWith("0."))
                        if (isNumeric) {
                            val parsedNum = requireNotNull(numVal)
                            val numStr = if (parsedNum == parsedNum.toLong().toDouble()) parsedNum.toLong().toString() else parsedNum.toString()
                            append("<c r=\"$ref\" s=\"$styleIdx\"><v>$numStr</v></c>")
                        } else {
                            append("<c r=\"$ref\" s=\"$styleIdx\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${escapeXml(cell.text)}</t></is></c>")
                        }
                    }
                    append("</row>")
                }
                append("</sheetData>")
            }
            val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  $colsXml
  $sheetDataXml
</worksheet>"""
            sheetXmls.add(sheetXml)
            val rawTitle = page.title?.replace(Regex("[\\\\/?*\\[\\]:]"), "_")?.take(28).orEmpty().ifBlank { "Page$sheetNo" }
            sheetInfos.add(sheetNo to rawTitle)
        }

        val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
  ${sheetInfos.joinToString("\n  ") { (no, _) -> """<Override PartName="/xl/worksheets/sheet$no.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" }}
</Types>"""

        val rootRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    ${sheetInfos.joinToString("\n    ") { (no, name) -> """<sheet name="${escapeXml(name)}" sheetId="$no" r:id="rId${no + 1}"/>""" }}
  </sheets>
</workbook>"""

        val workbookRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  ${sheetInfos.joinToString("\n  ") { (no, _) -> """<Relationship Id="rId${no + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$no.xml"/>""" }}
</Relationships>"""

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Noto Sans JP"/></font>
    <font><b/><sz val="11"/><name val="Noto Sans JP"/></font>
  </fonts>
  <fills count="3">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFEFF3FA"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border/>
    <border><left style="thin"><color rgb="FFD0D7E2"/></left><right style="thin"><color rgb="FFD0D7E2"/></right><top style="thin"><color rgb="FFD0D7E2"/></top><bottom style="thin"><color rgb="FFD0D7E2"/></bottom></border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment wrapText="1" vertical="center"/></xf>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment wrapText="1" vertical="center"/></xf>
  </cellXfs>
</styleSheet>"""

        ZipOutputStream(output).use { zip ->
            writeZipText(zip, "[Content_Types].xml", contentTypesXml)
            writeZipText(zip, "_rels/.rels", rootRelsXml)
            writeZipText(zip, "xl/workbook.xml", workbookXml)
            writeZipText(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml)
            writeZipText(zip, "xl/styles.xml", stylesXml)
            sheetXmls.forEachIndexed { idx, xml ->
                writeZipText(zip, "xl/worksheets/sheet${idx + 1}.xml", xml)
            }
        }
    }

    fun parseXlsx(input: InputStream): StructuredDocument {
        val entries = readAllZipEntries(input)
        val wbBytes = entries["xl/workbook.xml"] ?: error("Excel ブック (xl/workbook.xml) が見つかりません")
        val wbDoc = parseXml(wbBytes)
        val wbRels = entries["xl/_rels/workbook.xml.rels"]?.let { parseRelationships(it, "xl") } ?: emptyMap()
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()

        val sheetTargets = ArrayList<Pair<String, String>>() // name -> zipPath
        val sheetsEl = firstChildNamed(wbDoc.documentElement, "sheets")
        if (sheetsEl != null) {
            for (s in elementChildren(sheetsEl)) {
                val name = s.getAttribute("name").ifBlank { "Sheet" }
                val rId = s.getAttribute("r:id")
                wbRels[rId]?.let { sheetTargets.add(name to it) }
            }
        }
        if (sheetTargets.isEmpty()) {
            entries.keys.filter { it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }.sorted().forEachIndexed { i, p ->
                sheetTargets.add("Sheet${i + 1}" to p)
            }
        }

        val pages = sheetTargets.mapNotNull { (sheetName, path) ->
            val bytes = entries[path] ?: return@mapNotNull null
            val xml = parseXml(bytes)
            val sheetData = firstChildNamed(xml.documentElement, "sheetData") ?: return@mapNotNull null
            val grid = LinkedHashMap<Int, MutableMap<Int, String>>()
            var maxCol = 0
            for (rowEl in elementChildren(sheetData)) {
                if (localName(rowEl) != "row") continue
                val rowIdx = rowEl.getAttribute("r").toIntOrNull()?.minus(1) ?: grid.size
                val rowMap = grid.getOrPut(rowIdx) { HashMap() }
                for (cEl in elementChildren(rowEl)) {
                    if (localName(cEl) != "c") continue
                    val ref = cEl.getAttribute("r")
                    val colIdx = if (ref.isNotBlank()) columnNameToIndex(ref) else rowMap.size
                    val cellType = cEl.getAttribute("t")
                    val value = when (cellType) {
                        "s" -> {
                            val idx = firstChildNamed(cEl, "v")?.textContent?.trim()?.toIntOrNull()
                            if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                        }
                        "inlineStr" -> {
                            val isNode = firstChildNamed(cEl, "is")
                            if (isNode != null) descendantsNamed(isNode, "t").joinToString("") { it.textContent } else ""
                        }
                        "b" -> if (firstChildNamed(cEl, "v")?.textContent?.trim() == "1") "TRUE" else "FALSE"
                        else -> firstChildNamed(cEl, "v")?.textContent.orEmpty()
                    }
                    if (value.isNotEmpty()) {
                        rowMap[colIdx] = value
                        if (colIdx > maxCol) maxCol = colIdx
                    }
                }
            }

            if (grid.isEmpty()) {
                return@mapNotNull StructuredPage(
                    widthPt = 842f,
                    heightPt = 595f,
                    title = sheetName,
                    elements = listOf(StructuredElement.Paragraph(sheetName, 14f, isBold = true)),
                )
            }
            val colCount = (maxCol + 1).coerceIn(1, 32)
            val sortedRows = grid.entries.sortedBy { it.key }.map { (rIdx, rowMap) ->
                (0 until colCount).map { cIdx ->
                    TableCell(text = rowMap[cIdx].orEmpty(), isHeader = rIdx == grid.keys.minOrNull())
                }
            }
            val landscape = colCount >= 5
            StructuredPage(
                widthPt = if (landscape) 842f else 595f,
                heightPt = if (landscape) 595f else 842f,
                title = sheetName,
                elements = listOf(
                    StructuredElement.Paragraph(sheetName, 13f, isBold = true),
                    StructuredElement.Table(rows = sortedRows),
                ),
            )
        }
        return StructuredDocument(pages.ifEmpty { listOf(StructuredPage()) })
    }

    // -------------------------------------------------------------------------
    // XML・ZIP ユーティリティ
    // -------------------------------------------------------------------------

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val doc = parseXml(bytes)
        val out = ArrayList<String>()
        for (si in elementChildren(doc.documentElement)) {
            if (localName(si) != "si") continue
            out.add(descendantsNamed(si, "t").joinToString("") { it.textContent })
        }
        return out
    }

    private fun parseRelationships(bytes: ByteArray, baseFolder: String): Map<String, String> {
        val doc = parseXml(bytes)
        val out = HashMap<String, String>()
        for (rel in elementChildren(doc.documentElement)) {
            if (localName(rel) != "Relationship") continue
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isBlank() || target.isBlank()) continue
            val resolved = normalizeZipPath(if (target.startsWith("/")) target.drop(1) else "$baseFolder/$target")
            out[id] = resolved
        }
        return out
    }

    private fun normalizeZipPath(path: String): String {
        val parts = ArrayList<String>()
        for (seg in path.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    private fun readAllZipEntries(input: InputStream): Map<String, ByteArray> {
        val maxEntries = 1_000
        val maxEntryBytes = 32L * 1024L * 1024L
        val maxTotalBytes = 96L * 1024L * 1024L
        val out = LinkedHashMap<String, ByteArray>()
        var grandTotal = 0L
        var entryCount = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val rawName = entry.name.orEmpty()
                // Zip Slip / パストラバーサルを含む不審なエントリをスキップする。
                val normalizedName = rawName.replace('\\', '/')
                val unsafePath = normalizedName.startsWith("/") ||
                    normalizedName.split('/').any { it == ".." }
                if (!entry.isDirectory && !unsafePath && normalizedName.isNotEmpty()) {
                    entryCount++
                    if (entryCount > maxEntries) {
                        throw IllegalArgumentException("ZIP 内のファイル数が上限を超えています")
                    }
                    val buf = ByteArrayOutputStream(4_096)
                    val tmp = ByteArray(16_384)
                    var total = 0L
                    while (true) {
                        val n = zip.read(tmp)
                        if (n <= 0) break
                        total += n
                        grandTotal += n
                        if (total > maxEntryBytes || grandTotal > maxTotalBytes) {
                            throw IllegalArgumentException("ZIP 展開サイズが安全上限を超えています")
                        }
                        buf.write(tmp, 0, n)
                    }
                    out[normalizedName] = buf.toByteArray()
                }
                zip.closeEntry()
            }
        }
        return out
    }

    private fun parseXml(bytes: ByteArray): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun localName(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

    private fun elementChildren(parent: Node): List<Element> {
        val list = ArrayList<Element>()
        var child = parent.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) list.add(child as Element)
            child = child.nextSibling
        }
        return list
    }

    private fun firstChildNamed(parent: Node, name: String): Element? {
        var child = parent.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE && localName(child) == name) return child as Element
            child = child.nextSibling
        }
        return null
    }

    private fun descendantsNamed(root: Element, name: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(n: Node) {
            var child = n.firstChild
            while (child != null) {
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val el = child as Element
                    if (localName(el) == name) out.add(el)
                    walk(el)
                }
                child = child.nextSibling
            }
        }
        walk(root)
        return out
    }

    private data class EmuBounds(val leftPt: Float?, val topPt: Float?, val widthPt: Float?, val heightPt: Float?)

    private fun readEmuBounds(xfrm: Element?): EmuBounds {
        if (xfrm == null) return EmuBounds(null, null, null, null)
        val off = firstChildNamed(xfrm, "off")
        val ext = firstChildNamed(xfrm, "ext")
        val x = off?.getAttribute("x")?.toFloatOrNull()?.div(EMU_PER_PT)
        val y = off?.getAttribute("y")?.toFloatOrNull()?.div(EMU_PER_PT)
        val cx = ext?.getAttribute("cx")?.toFloatOrNull()?.div(EMU_PER_PT)
        val cy = ext?.getAttribute("cy")?.toFloatOrNull()?.div(EMU_PER_PT)
        return EmuBounds(x, y, cx, cy)
    }

    private fun columnIndexToName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.toString()
    }

    private fun columnNameToIndex(cellRef: String): Int {
        var col = 0
        for (ch in cellRef) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun mimeFromPath(path: String): String =
        if (path.endsWith(".jpg", ignoreCase = true) || path.endsWith(".jpeg", ignoreCase = true)) "image/jpeg" else "image/png"

    private fun toRgbHex(argb: Int): String =
        String.format(java.util.Locale.US, "%06X", argb and 0xFFFFFF)

    private fun parseHexColor(raw: String): Int? {
        val hex = raw.trim().removePrefix("#")
        if (hex.equals("auto", ignoreCase = true) || hex.length < 6) return null
        val rgb = hex.takeLast(6).toIntOrNull(16) ?: return null
        return (0xFF shl 24) or rgb
    }

    private fun escapeXml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            val c = ch.code
            if (c < 0x20 && c != 0x09 && c != 0x0A && c != 0x0D) continue
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun writeZipText(zip: ZipOutputStream, entryName: String, content: String) {
        writeZipBytes(zip, entryName, content.toByteArray(Charsets.UTF_8))
    }

    private fun writeZipBytes(zip: ZipOutputStream, entryName: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun docxDrawingXml(docPrId: Int, relId: String, cx: Long, cy: Long): String = """
<w:p>
  <w:r>
    <w:drawing>
      <wp:inline distT="0" distB="0" distL="0" distR="0">
        <wp:extent cx="$cx" cy="$cy"/>
        <wp:docPr id="$docPrId" name="Image $docPrId"/>
        <a:graphic>
          <a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">
            <pic:pic>
              <pic:nvPicPr><pic:cNvPr id="$docPrId" name="Image $docPrId"/><pic:cNvPicPr/></pic:nvPicPr>
              <pic:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>
              <pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>
            </pic:pic>
          </a:graphicData>
        </a:graphic>
      </wp:inline>
    </w:drawing>
  </w:r>
</w:p>""".trimIndent()
}
