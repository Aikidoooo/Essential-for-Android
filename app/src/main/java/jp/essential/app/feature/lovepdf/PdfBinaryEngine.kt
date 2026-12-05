package jp.essential.app.feature.lovepdf

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 純粋 Kotlin による PDF バイナリ構造パーサー／ライター。
 * 非暗号化の標準 PDF（XRef テーブルおよび PDF 1.5+ の XRef ストリーム・ObjStm を含む）に対して、
 * ベクター・文字情報を保ったまま結合・回転・最適化圧縮・テキスト抽出を行う。
 */
internal object PdfBinaryEngine {

    private val LATIN1: Charset = Charsets.ISO_8859_1

    /** PDF 内の画像ストリーム再圧縮フックへ渡すメタ情報。 */
    data class ImageStreamMeta(
        val width: Int,
        val height: Int,
        val colorSpace: String,
        val filter: String,
        val bitsPerComponent: Int,
    )

    /** 画像ストリーム再圧縮の結果（JPEG /DCTDecode 置き換え等）。 */
    data class OptimizedImageStream(
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
        val colorSpace: String,
        val filter: String,
        val bitsPerComponent: Int,
    )

    /** PDF の 1 ページから抽出した構造化コンテンツ（Word/PPT/Excel 変換用）。 */
    data class ExtractedPageContent(
        val pageIndex: Int,
        val widthPt: Float,
        val heightPt: Float,
        val spans: List<ExtractedTextSpan>,
        val lines: List<ExtractedVectorLine>,
    )

    data class ExtractedTextSpan(
        val text: String,
        val xPt: Float,
        val topPt: Float,
        val fontSizePt: Float,
        val isBold: Boolean,
    )

    data class ExtractedVectorLine(
        val startXPt: Float,
        val startYPt: Float,
        val endXPt: Float,
        val endYPt: Float,
        val strokeWidthPt: Float,
    )

    /** 複数 PDF バイト列を結合する。解析不能または暗号化 PDF を含む場合は null を返す。 */
    fun mergePdfBytesList(inputs: List<ByteArray>): ByteArray? {
        if (inputs.isEmpty()) return null
        val docs = inputs.map { bytes ->
            val doc = runCatching { PdfDocumentReader(bytes) }.getOrNull() ?: return null
            if (doc.isEncrypted) return null
            doc
        }
        val writer = PdfDocumentWriter()
        val pageRefs = mutableListOf<PdfObj.Ref>()
        for (doc in docs) {
            val pages = doc.collectPages()
            if (pages.isEmpty()) return null
            for (page in pages) {
                val newPageRef = writer.copyPage(doc, page)
                pageRefs.add(newPageRef)
            }
        }
        return writer.buildPdf(pageRefs)
    }

    /** 指定ページ（emptySet の場合は全ページ）を時計回り deltaDegrees 度回転する。 */
    fun rotatePdfBytes(
        input: ByteArray,
        deltaDegrees: Int,
        targetZeroBasedPages: Set<Int> = emptySet(),
    ): ByteArray? {
        val doc = runCatching { PdfDocumentReader(input) }.getOrNull() ?: return null
        if (doc.isEncrypted) return null
        val pages = doc.collectPages()
        if (pages.isEmpty()) return null

        val writer = PdfDocumentWriter()
        val pageRefs = mutableListOf<PdfObj.Ref>()
        pages.forEachIndexed { index, page ->
            val applyRotation = targetZeroBasedPages.isEmpty() || index in targetZeroBasedPages
            val nextRotate = if (applyRotation) {
                val base = page.inheritedRotate
                (((base + deltaDegrees) % 360) + 360) % 360
            } else {
                page.inheritedRotate
            }
            val newPageRef = writer.copyPage(doc, page, overrideRotate = nextRotate)
            pageRefs.add(newPageRef)
        }
        return writer.buildPdf(pageRefs)
    }

    /**
     * PDF 構造とストリームを最適化する。
     * テキストとベクター図形は劣化させず、到達可能オブジェクトのみへ整理した上で
     * ストリームを最高圧縮率（および必要に応じた安全画像最適化）で再構築する。
     */
    fun compressPdfBytes(
        input: ByteArray,
        quality: PdfCompressionQuality,
        imageOptimizer: ((ByteArray, ImageStreamMeta) -> OptimizedImageStream?)? = null,
    ): ByteArray? {
        val doc = runCatching { PdfDocumentReader(input) }.getOrNull() ?: return null
        if (doc.isEncrypted) return null
        val pages = doc.collectPages()
        if (pages.isEmpty()) return null

        val writer = PdfDocumentWriter(
            compressAllStreams = true,
            stripAuxiliaryMetadata = quality != PdfCompressionQuality.Lossless,
            imageOptimizer = if (quality == PdfCompressionQuality.Lossless) null else imageOptimizer,
        )
        val pageRefs = pages.map { page -> writer.copyPage(doc, page) }
        return writer.buildPdf(pageRefs)
    }

    /** 全ページのテキスト片（座標・フォントサイズ付き）と罫線情報を抽出する。 */
    fun extractDocumentLayouts(input: ByteArray): List<ExtractedPageContent>? {
        val doc = runCatching { PdfDocumentReader(input) }.getOrNull() ?: return null
        if (doc.isEncrypted) return null
        val pages = doc.collectPages()
        if (pages.isEmpty()) return null
        return pages.mapIndexed { index, page ->
            extractSinglePageLayout(doc, page, index)
        }
    }

    /** 最小限の有効 PDF かどうかをヘッダ・末尾で簡易判定する。 */
    fun looksLikePdf(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        val head = String(bytes, 0, min(bytes.size, 1024), LATIN1)
        return head.contains("%PDF-")
    }

    // -------------------------------------------------------------------------
    // PDF オブジェクトモデル
    // -------------------------------------------------------------------------

    internal sealed class PdfObj {
        data object Null : PdfObj()
        data class Bool(val value: Boolean) : PdfObj()
        data class IntNum(val value: Long) : PdfObj()
        data class RealNum(val value: Double) : PdfObj()
        data class Name(val name: String) : PdfObj()
        data class Str(val bytes: ByteArray, val isHex: Boolean = false) : PdfObj()
        data class Ref(val objNum: Int, val genNum: Int) : PdfObj()
        data class Arr(val items: List<PdfObj>) : PdfObj()
        open class Dict(val map: LinkedHashMap<String, PdfObj>) : PdfObj() {
            operator fun get(key: String): PdfObj? = map[key]
        }
        class Stream(
            map: LinkedHashMap<String, PdfObj>,
            val rawBytes: ByteArray,
        ) : Dict(map)
    }

    internal data class ResolvedPage(
        val originalRef: PdfObj.Ref?,
        val dict: PdfObj.Dict,
        val mediaBox: List<Double>,
        val cropBox: List<Double>?,
        val inheritedResources: PdfObj?,
        val inheritedRotate: Int,
    )

    // -------------------------------------------------------------------------
    // XRef + ObjStm 対応リーダー
    // -------------------------------------------------------------------------

    private sealed class XRefEntry {
        data class InUse(val offset: Int, val gen: Int) : XRefEntry()
        data class Compressed(val objStmNum: Int, val indexInStm: Int) : XRefEntry()
    }

    internal class PdfDocumentReader(private val data: ByteArray) {
        private val entries = HashMap<Int, XRefEntry>()
        private val objectCache = HashMap<Int, PdfObj>()
        private val objStmCache = HashMap<Int, Map<Int, PdfObj>>()
        val trailerDict: PdfObj.Dict
        val isEncrypted: Boolean

        init {
            val headText = String(data, 0, min(data.size, 2048), LATIN1)
            require(headText.contains("%PDF-")) { "有効なPDFヘッダが見つかりません" }
            val startXrefOffset = findStartXrefOffset(data)
            require(startXrefOffset in 0 until data.size) { "startxref オフセットが不正です" }
            trailerDict = loadXRefChain(startXrefOffset)
            isEncrypted = trailerDict["Encrypt"] != null
        }

        fun resolve(obj: PdfObj?): PdfObj? {
            var current = obj ?: return null
            var guard = 0
            while (current is PdfObj.Ref && guard++ < 16) {
                current = readIndirectObject(current.objNum) ?: return null
            }
            return current
        }

        fun readIndirectObject(objNum: Int): PdfObj? {
            objectCache[objNum]?.let { return it }
            val entry = entries[objNum] ?: return null
            val parsed = when (entry) {
                is XRefEntry.InUse -> parseIndirectAt(entry.offset)
                is XRefEntry.Compressed -> readFromObjectStream(entry.objStmNum, objNum)
            } ?: return null
            objectCache[objNum] = parsed
            return parsed
        }

        fun collectPages(): List<ResolvedPage> {
            val rootObj = resolve(trailerDict["Root"]) as? PdfObj.Dict ?: return emptyList()
            val pagesRoot = resolve(rootObj["Pages"]) as? PdfObj.Dict ?: return emptyList()
            val result = mutableListOf<ResolvedPage>()
            walkPagesNode(
                nodeObj = rootObj["Pages"],
                nodeDict = pagesRoot,
                inheritedMediaBox = null,
                inheritedCropBox = null,
                inheritedResources = null,
                inheritedRotate = 0,
                out = result,
                visitedNodes = HashSet(),
            )
            return result
        }

        private fun walkPagesNode(
            nodeObj: PdfObj?,
            nodeDict: PdfObj.Dict,
            inheritedMediaBox: List<Double>?,
            inheritedCropBox: List<Double>?,
            inheritedResources: PdfObj?,
            inheritedRotate: Int,
            out: MutableList<ResolvedPage>,
            visitedNodes: MutableSet<Int>,
        ) {
            if (nodeObj is PdfObj.Ref && !visitedNodes.add(nodeObj.objNum)) return

            val mediaBox = readNumberArray(resolve(nodeDict["MediaBox"])) ?: inheritedMediaBox
            val cropBox = readNumberArray(resolve(nodeDict["CropBox"])) ?: inheritedCropBox
            val resources = nodeDict["Resources"] ?: inheritedResources
            val rotate = (resolve(nodeDict["Rotate"]) as? PdfObj.IntNum)?.value?.toInt() ?: inheritedRotate

            val typeName = (resolve(nodeDict["Type"]) as? PdfObj.Name)?.name
            val kidsArr = resolve(nodeDict["Kids"]) as? PdfObj.Arr
            if (typeName == "Page" || (kidsArr == null && nodeDict["Contents"] != null)) {
                out.add(
                    ResolvedPage(
                        originalRef = nodeObj as? PdfObj.Ref,
                        dict = nodeDict,
                        mediaBox = mediaBox ?: listOf(0.0, 0.0, 595.0, 842.0),
                        cropBox = cropBox,
                        inheritedResources = resources,
                        inheritedRotate = ((rotate % 360) + 360) % 360,
                    ),
                )
                return
            }

            kidsArr?.items?.forEach { kid ->
                val kidDict = resolve(kid) as? PdfObj.Dict ?: return@forEach
                walkPagesNode(
                    nodeObj = kid,
                    nodeDict = kidDict,
                    inheritedMediaBox = mediaBox,
                    inheritedCropBox = cropBox,
                    inheritedResources = resources,
                    inheritedRotate = rotate,
                    out = out,
                    visitedNodes = visitedNodes,
                )
            }
        }

        private fun readNumberArray(obj: PdfObj?): List<Double>? {
            val arr = obj as? PdfObj.Arr ?: return null
            if (arr.items.size < 4) return null
            return arr.items.take(4).mapNotNull { item ->
                when (val resolved = resolve(item)) {
                    is PdfObj.IntNum -> resolved.value.toDouble()
                    is PdfObj.RealNum -> resolved.value
                    else -> null
                }
            }.takeIf { it.size == 4 }
        }

        private fun findStartXrefOffset(bytes: ByteArray): Int {
            val scanStart = max(0, bytes.size - 8192)
            val tail = String(bytes, scanStart, bytes.size - scanStart, LATIN1)
            val idx = tail.lastIndexOf("startxref")
            if (idx < 0) {
                val full = String(bytes, LATIN1)
                val fullIdx = full.lastIndexOf("startxref")
                require(fullIdx >= 0) { "startxref が見つかりません" }
                return parseIntAfterKeyword(full, fullIdx + "startxref".length)
            }
            return parseIntAfterKeyword(tail, idx + "startxref".length)
        }

        private fun parseIntAfterKeyword(text: String, fromIndex: Int): Int {
            var p = fromIndex
            while (p < text.length && text[p].isWhitespace()) p++
            val start = p
            while (p < text.length && text[p].isDigit()) p++
            return text.substring(start, p).toIntOrNull() ?: -1
        }

        private fun loadXRefChain(firstOffset: Int): PdfObj.Dict {
            var latestTrailer: PdfObj.Dict? = null
            var nextOffset: Int? = firstOffset
            val seenOffsets = HashSet<Int>()
            while (nextOffset != null && nextOffset in 0 until data.size && seenOffsets.add(nextOffset)) {
                val lexer = PdfLexer(data, nextOffset)
                lexer.skipWhitespaceAndComments()
                val currentTrailer: PdfObj.Dict
                if (lexer.startsWithKeyword("xref")) {
                    currentTrailer = parseClassicXRefSection(lexer)
                } else {
                    val obj = parseIndirectObjectBody(lexer)
                    val stream = obj as? PdfObj.Stream
                        ?: error("XRef テーブルまたはストリームが見つかりません (offset=$nextOffset)")
                    parseXRefStreamEntries(stream)
                    currentTrailer = stream
                }
                if (latestTrailer == null) latestTrailer = currentTrailer
                val prevNum = (currentTrailer["Prev"] as? PdfObj.IntNum)?.value?.toInt()
                nextOffset = prevNum
            }
            return latestTrailer ?: error("Trailer を読み込めません")
        }

        private fun parseClassicXRefSection(lexer: PdfLexer): PdfObj.Dict {
            lexer.pos += 4 // "xref"
            while (true) {
                lexer.skipWhitespaceAndComments()
                if (lexer.startsWithKeyword("trailer")) {
                    lexer.pos += "trailer".length
                    lexer.skipWhitespaceAndComments()
                    return lexer.readObject(this) as? PdfObj.Dict
                        ?: error("trailer 辞書が不正です")
                }
                val startObj = lexer.readIntToken() ?: error("xref 開始番号が不正です")
                val count = lexer.readIntToken() ?: error("xref 件数が不正です")
                for (i in 0 until count.toInt()) {
                    lexer.skipWhitespaceAndComments()
                    val offset = lexer.readIntToken()?.toInt() ?: break
                    val gen = lexer.readIntToken()?.toInt() ?: break
                    val flag = lexer.readWordToken()
                    val objNum = startObj.toInt() + i
                    if (flag == "n" && !entries.containsKey(objNum) && offset > 0) {
                        entries[objNum] = XRefEntry.InUse(offset, gen)
                    }
                }
            }
        }

        private fun parseXRefStreamEntries(stream: PdfObj.Stream) {
            val decoded = decodeStreamBytes(stream)
            val size = (stream["Size"] as? PdfObj.IntNum)?.value?.toInt() ?: return
            val wArr = (stream["W"] as? PdfObj.Arr)?.items?.mapNotNull {
                (it as? PdfObj.IntNum)?.value?.toInt()
            } ?: return
            if (wArr.size < 3) return
            val w0 = wArr[0]
            val w1 = wArr[1]
            val w2 = wArr[2]
            val rowSize = w0 + w1 + w2
            if (rowSize <= 0) return

            val indexList = (stream["Index"] as? PdfObj.Arr)?.items?.mapNotNull {
                (it as? PdfObj.IntNum)?.value?.toInt()
            } ?: listOf(0, size)

            var bytePos = 0
            for (pairIdx in indexList.indices step 2) {
                if (pairIdx + 1 >= indexList.size) break
                val startNum = indexList[pairIdx]
                val count = indexList[pairIdx + 1]
                for (i in 0 until count) {
                    if (bytePos + rowSize > decoded.size) return
                    val type = if (w0 == 0) 1 else readBigEndianInt(decoded, bytePos, w0)
                    val field2 = readBigEndianInt(decoded, bytePos + w0, w1)
                    val field3 = readBigEndianInt(decoded, bytePos + w0 + w1, w2)
                    bytePos += rowSize
                    val objNum = startNum + i
                    if (!entries.containsKey(objNum)) {
                        when (type) {
                            1 -> if (field2 > 0) entries[objNum] = XRefEntry.InUse(field2, field3)
                            2 -> entries[objNum] = XRefEntry.Compressed(field2, field3)
                        }
                    }
                }
            }
        }

        private fun readBigEndianInt(bytes: ByteArray, offset: Int, len: Int): Int {
            var acc = 0
            for (i in 0 until len) {
                acc = (acc shl 8) or (bytes[offset + i].toInt() and 0xFF)
            }
            return acc
        }

        private fun parseIndirectAt(offset: Int): PdfObj? {
            if (offset !in 0 until data.size) return null
            val lexer = PdfLexer(data, offset)
            return parseIndirectObjectBody(lexer)
        }

        private fun parseIndirectObjectBody(lexer: PdfLexer): PdfObj? {
            lexer.skipWhitespaceAndComments()
            lexer.readIntToken() ?: return null
            lexer.readIntToken() ?: return null
            lexer.skipWhitespaceAndComments()
            if (!lexer.startsWithKeyword("obj")) return null
            lexer.pos += 3
            return lexer.readObject(this)
        }

        private fun readFromObjectStream(objStmNum: Int, targetObjNum: Int): PdfObj? {
            val cached = objStmCache[objStmNum]
            if (cached != null) return cached[targetObjNum]

            val stmEntry = entries[objStmNum] as? XRefEntry.InUse ?: return null
            val stmObj = parseIndirectAt(stmEntry.offset) as? PdfObj.Stream ?: return null
            val n = (resolve(stmObj["N"]) as? PdfObj.IntNum)?.value?.toInt() ?: return null
            val first = (resolve(stmObj["First"]) as? PdfObj.IntNum)?.value?.toInt() ?: return null
            val decoded = decodeStreamBytes(stmObj)
            if (first > decoded.size) return null

            val headerLexer = PdfLexer(decoded, 0)
            val pairs = ArrayList<Pair<Int, Int>>(n)
            for (i in 0 until n) {
                val id = headerLexer.readIntToken()?.toInt() ?: break
                val relOffset = headerLexer.readIntToken()?.toInt() ?: break
                pairs.add(id to (first + relOffset))
            }
            val parsedMap = HashMap<Int, PdfObj>(pairs.size)
            for ((id, pos) in pairs) {
                if (pos in 0 until decoded.size) {
                    val objLexer = PdfLexer(decoded, pos)
                    objLexer.readObject(this)?.let { parsedMap[id] = it }
                }
            }
            objStmCache[objStmNum] = parsedMap
            return parsedMap[targetObjNum]
        }

        /** ストリームデータを解凍・逆予測して返す。 */
        fun decodeStreamBytes(stream: PdfObj.Stream): ByteArray {
            val filters = extractFilterNames(stream["Filter"])
            var bytes = stream.rawBytes
            if (filters.isEmpty()) return bytes
            for (filter in filters) {
                if (filter == "FlateDecode" || filter == "Fl") {
                    bytes = inflateFlate(bytes)
                    val parms = resolve(stream["DecodeParms"]) as? PdfObj.Dict
                        ?: (resolve(stream["DecodeParms"]) as? PdfObj.Arr)?.items?.firstOrNull()?.let { resolve(it) as? PdfObj.Dict }
                    if (parms != null) {
                        val predictor = (resolve(parms["Predictor"]) as? PdfObj.IntNum)?.value?.toInt() ?: 1
                        if (predictor >= 10) {
                            val columns = (resolve(parms["Columns"]) as? PdfObj.IntNum)?.value?.toInt() ?: 1
                            val colors = (resolve(parms["Colors"]) as? PdfObj.IntNum)?.value?.toInt() ?: 1
                            val bpc = (resolve(parms["BitsPerComponent"]) as? PdfObj.IntNum)?.value?.toInt() ?: 8
                            bytes = decodePngPredictor(bytes, columns, colors, bpc)
                        }
                    }
                } else {
                    // DCTDecode 等の画像フィルタは解凍せず生データを保持する。
                    return bytes
                }
            }
            return bytes
        }

        fun extractFilterNames(filterObj: PdfObj?): List<String> {
            return when (val resolved = resolve(filterObj)) {
                is PdfObj.Name -> listOf(resolved.name)
                is PdfObj.Arr -> resolved.items.mapNotNull { (resolve(it) as? PdfObj.Name)?.name }
                else -> emptyList()
            }
        }
    }

    // -------------------------------------------------------------------------
    // PDF 字句・構文解析器
    // -------------------------------------------------------------------------

    private class PdfLexer(private val bytes: ByteArray, var pos: Int = 0) {

        fun skipWhitespaceAndComments() {
            while (pos < bytes.size) {
                val b = bytes[pos].toInt() and 0xFF
                if (isWhitespace(b)) {
                    pos++
                } else if (b == '%'.code) {
                    while (pos < bytes.size) {
                        val c = bytes[pos].toInt() and 0xFF
                        pos++
                        if (c == '\n'.code || c == '\r'.code) break
                    }
                } else {
                    break
                }
            }
        }

        fun startsWithKeyword(kw: String): Boolean {
            if (pos + kw.length > bytes.size) return false
            for (i in kw.indices) {
                if ((bytes[pos + i].toInt() and 0xFF) != kw[i].code) return false
            }
            if (pos + kw.length < bytes.size) {
                val next = bytes[pos + kw.length].toInt() and 0xFF
                if (!isWhitespace(next) && !isDelimiter(next)) return false
            }
            return true
        }

        fun readIntToken(): Long? {
            skipWhitespaceAndComments()
            val start = pos
            if (pos < bytes.size && (bytes[pos] == '+'.code.toByte() || bytes[pos] == '-'.code.toByte())) pos++
            val digitStart = pos
            while (pos < bytes.size && bytes[pos].toInt() in '0'.code..'9'.code) pos++
            if (pos == digitStart) {
                pos = start
                return null
            }
            return String(bytes, start, pos - start, LATIN1).toLongOrNull()
        }

        fun readWordToken(): String {
            skipWhitespaceAndComments()
            val start = pos
            while (pos < bytes.size) {
                val b = bytes[pos].toInt() and 0xFF
                if (isWhitespace(b) || isDelimiter(b)) break
                pos++
            }
            return String(bytes, start, pos - start, LATIN1)
        }

        fun readObject(reader: PdfDocumentReader?): PdfObj? {
            skipWhitespaceAndComments()
            if (pos >= bytes.size) return null
            val b = bytes[pos].toInt() and 0xFF
            return when {
                b == '<'.code -> {
                    if (pos + 1 < bytes.size && (bytes[pos + 1].toInt() and 0xFF) == '<'.code) {
                        readDictOrStream(reader)
                    } else {
                        readHexString()
                    }
                }
                b == '['.code -> readArray(reader)
                b == '('.code -> readLiteralString()
                b == '/'.code -> readName()
                b == 't'.code && startsWithKeyword("true") -> { pos += 4; PdfObj.Bool(true) }
                b == 'f'.code && startsWithKeyword("false") -> { pos += 5; PdfObj.Bool(false) }
                b == 'n'.code && startsWithKeyword("null") -> { pos += 4; PdfObj.Null }
                b == '+'.code || b == '-'.code || b == '.'.code || b in '0'.code..'9'.code -> readNumberOrRef()
                else -> null
            }
        }

        private fun readNumberOrRef(): PdfObj? {
            val saved = pos
            val num1 = readNumberToken() ?: return null
            if (num1 is PdfObj.IntNum && num1.value >= 0) {
                val afterFirst = pos
                skipWhitespaceAndComments()
                val num2 = readNumberToken()
                if (num2 is PdfObj.IntNum && num2.value >= 0) {
                    skipWhitespaceAndComments()
                    if (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 'R'.code) {
                        val afterR = pos + 1
                        if (afterR >= bytes.size || isWhitespace(bytes[afterR].toInt() and 0xFF) || isDelimiter(bytes[afterR].toInt() and 0xFF)) {
                            pos = afterR
                            return PdfObj.Ref(num1.value.toInt(), num2.value.toInt())
                        }
                    }
                }
                pos = afterFirst
                return num1
            }
            if (num1 == null) pos = saved
            return num1
        }

        private fun readNumberToken(): PdfObj? {
            val start = pos
            var hasDot = false
            if (pos < bytes.size && (bytes[pos] == '+'.code.toByte() || bytes[pos] == '-'.code.toByte())) pos++
            val bodyStart = pos
            var hasDigit = false
            while (pos < bytes.size) {
                val b = bytes[pos].toInt() and 0xFF
                if (b in '0'.code..'9'.code) {
                    hasDigit = true
                    pos++
                } else if (b == '.'.code && !hasDot) {
                    hasDot = true
                    pos++
                } else {
                    break
                }
            }
            if (!hasDigit || pos == bodyStart) {
                pos = start
                return null
            }
            val text = String(bytes, start, pos - start, LATIN1)
            return if (hasDot) {
                text.toDoubleOrNull()?.let { PdfObj.RealNum(it) }
            } else {
                text.toLongOrNull()?.let { PdfObj.IntNum(it) }
            }
        }

        private fun readName(): PdfObj.Name {
            pos++ // skip '/'
            val out = StringBuilder()
            while (pos < bytes.size) {
                val b = bytes[pos].toInt() and 0xFF
                if (isWhitespace(b) || isDelimiter(b)) break
                if (b == '#'.code && pos + 2 < bytes.size) {
                    val h1 = hexValue(bytes[pos + 1].toInt() and 0xFF)
                    val h2 = hexValue(bytes[pos + 2].toInt() and 0xFF)
                    if (h1 >= 0 && h2 >= 0) {
                        out.append(((h1 shl 4) or h2).toChar())
                        pos += 3
                        continue
                    }
                }
                out.append(b.toChar())
                pos++
            }
            return PdfObj.Name(out.toString())
        }

        private fun readLiteralString(): PdfObj.Str {
            pos++ // skip '('
            val out = ByteArrayOutputStream()
            var depth = 1
            while (pos < bytes.size && depth > 0) {
                val b = bytes[pos++].toInt() and 0xFF
                when (b) {
                    '('.code -> {
                        depth++
                        out.write(b)
                    }
                    ')'.code -> {
                        depth--
                        if (depth > 0) out.write(b)
                    }
                    '\\'.code -> {
                        if (pos >= bytes.size) break
                        val esc = bytes[pos++].toInt() and 0xFF
                        when (esc) {
                            'n'.code -> out.write('\n'.code)
                            'r'.code -> out.write('\r'.code)
                            't'.code -> out.write('\t'.code)
                            'b'.code -> out.write('\b'.code)
                            'f'.code -> out.write('\u000C'.code)
                            '\r'.code -> {
                                if (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == '\n'.code) pos++
                            }
                            '\n'.code -> Unit
                            in '0'.code..'7'.code -> {
                                var oct = esc - '0'.code
                                repeat(2) {
                                    if (pos < bytes.size) {
                                        val next = bytes[pos].toInt() and 0xFF
                                        if (next in '0'.code..'7'.code) {
                                            oct = (oct shl 3) or (next - '0'.code)
                                            pos++
                                        }
                                    }
                                }
                                out.write(oct and 0xFF)
                            }
                            else -> out.write(esc)
                        }
                    }
                    else -> out.write(b)
                }
            }
            return PdfObj.Str(out.toByteArray(), isHex = false)
        }

        private fun readHexString(): PdfObj.Str {
            pos++ // skip '<'
            val out = ByteArrayOutputStream()
            var high = -1
            while (pos < bytes.size) {
                val b = bytes[pos++].toInt() and 0xFF
                if (b == '>'.code) break
                if (isWhitespace(b)) continue
                val v = hexValue(b)
                if (v < 0) continue
                if (high < 0) {
                    high = v
                } else {
                    out.write((high shl 4) or v)
                    high = -1
                }
            }
            if (high >= 0) out.write(high shl 4)
            return PdfObj.Str(out.toByteArray(), isHex = true)
        }

        private fun readArray(reader: PdfDocumentReader?): PdfObj.Arr {
            pos++ // skip '['
            val list = ArrayList<PdfObj>()
            while (pos < bytes.size) {
                skipWhitespaceAndComments()
                if (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == ']'.code) {
                    pos++
                    break
                }
                val item = readObject(reader) ?: break
                list.add(item)
            }
            return PdfObj.Arr(list)
        }

        private fun readDictOrStream(reader: PdfDocumentReader?): PdfObj {
            pos += 2 // skip '<<'
            val map = LinkedHashMap<String, PdfObj>()
            while (pos < bytes.size) {
                skipWhitespaceAndComments()
                if (pos + 1 < bytes.size &&
                    (bytes[pos].toInt() and 0xFF) == '>'.code &&
                    (bytes[pos + 1].toInt() and 0xFF) == '>'.code
                ) {
                    pos += 2
                    break
                }
                val keyObj = readObject(reader)
                val key = (keyObj as? PdfObj.Name)?.name ?: break
                val valObj = readObject(reader) ?: break
                map[key] = valObj
            }
            val dict = PdfObj.Dict(map)
            val afterDict = pos
            skipWhitespaceAndComments()
            if (startsWithKeyword("stream")) {
                pos += "stream".length
                // PDF 仕様により stream 直後は CRLF または LF の 1 改行のみ消費する。
                if (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == '\r'.code) pos++
                if (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == '\n'.code) pos++
                val lengthVal = when (val rawLen = dict["Length"]) {
                    is PdfObj.IntNum -> rawLen.value.toInt()
                    is PdfObj.Ref -> (reader?.resolve(rawLen) as? PdfObj.IntNum)?.value?.toInt()
                    else -> null
                }
                val streamBytes = if (lengthVal != null && lengthVal >= 0 && pos + lengthVal <= bytes.size) {
                    val slice = bytes.copyOfRange(pos, pos + lengthVal)
                    pos += lengthVal
                    slice
                } else {
                    val endIdx = findEndStreamOffset(pos)
                    val slice = bytes.copyOfRange(pos, endIdx)
                    pos = endIdx
                    slice
                }
                skipWhitespaceAndComments()
                if (startsWithKeyword("endstream")) pos += "endstream".length
                return PdfObj.Stream(map, streamBytes)
            }
            pos = afterDict
            return dict
        }

        private fun findEndStreamOffset(fromPos: Int): Int {
            val needle = "endstream".toByteArray(LATIN1)
            for (i in fromPos..(bytes.size - needle.size)) {
                var match = true
                for (j in needle.indices) {
                    if (bytes[i + j] != needle[j]) {
                        match = false
                        break
                    }
                }
                if (match) {
                    var end = i
                    if (end > fromPos && bytes[end - 1] == '\n'.code.toByte()) end--
                    if (end > fromPos && bytes[end - 1] == '\r'.code.toByte()) end--
                    return end
                }
            }
            return bytes.size
        }

        private fun isWhitespace(b: Int): Boolean =
            b == 0 || b == 9 || b == 10 || b == 12 || b == 13 || b == 32

        private fun isDelimiter(b: Int): Boolean =
            b == '('.code || b == ')'.code || b == '<'.code || b == '>'.code ||
                b == '['.code || b == ']'.code || b == '{'.code || b == '}'.code ||
                b == '/'.code || b == '%'.code

        private fun hexValue(b: Int): Int = when (b) {
            in '0'.code..'9'.code -> b - '0'.code
            in 'a'.code..'f'.code -> b - 'a'.code + 10
            in 'A'.code..'F'.code -> b - 'A'.code + 10
            else -> -1
        }
    }

    // -------------------------------------------------------------------------
    // PDF グラフコピー・再構築ライター
    // -------------------------------------------------------------------------

    private class PdfDocumentWriter(
        private val compressAllStreams: Boolean = false,
        private val stripAuxiliaryMetadata: Boolean = false,
        private val imageOptimizer: ((ByteArray, ImageStreamMeta) -> OptimizedImageStream?)? = null,
    ) {
        private val objects = ArrayList<PdfObj?>()
        // 各ドキュメントインスタンスごとの (旧objNum -> 新objNum) マップ。
        private val docMaps = java.util.IdentityHashMap<PdfDocumentReader, HashMap<Int, Int>>()

        // 1: Catalog, 2: Pages
        init {
            objects.add(null) // Catalog placeholder
            objects.add(null) // Pages placeholder
        }

        private val pagesRootRef = PdfObj.Ref(2, 0)

        fun copyPage(
            reader: PdfDocumentReader,
            page: ResolvedPage,
            overrideRotate: Int? = null,
        ): PdfObj.Ref {
            val newPageId = reserveObject()
            val objMap = docMaps.getOrPut(reader) { HashMap() }
            page.originalRef?.let { objMap[it.objNum] = newPageId }

            val copiedMap = LinkedHashMap<String, PdfObj>()
            for ((key, value) in page.dict.map) {
                if (key == "Parent" || key == "B" || key == "StructParents") continue
                if (stripAuxiliaryMetadata && (key == "Metadata" || key == "PieceInfo" || key == "Thumb")) continue
                copiedMap[key] = rewriteValue(reader, value, objMap)
            }
            copiedMap["Type"] = PdfObj.Name("Page")
            copiedMap["Parent"] = pagesRootRef
            copiedMap["MediaBox"] = PdfObj.Arr(page.mediaBox.map { PdfObj.RealNum(it) })
            if (copiedMap["CropBox"] == null && page.cropBox != null) {
                copiedMap["CropBox"] = PdfObj.Arr(page.cropBox.map { PdfObj.RealNum(it) })
            }
            if (copiedMap["Resources"] == null && page.inheritedResources != null) {
                copiedMap["Resources"] = rewriteValue(reader, page.inheritedResources, objMap)
            }
            val finalRotate = overrideRotate ?: page.inheritedRotate
            if (finalRotate != 0) {
                copiedMap["Rotate"] = PdfObj.IntNum(finalRotate.toLong())
            } else {
                copiedMap.remove("Rotate")
            }

            objects[newPageId - 1] = PdfObj.Dict(copiedMap)
            return PdfObj.Ref(newPageId, 0)
        }

        private fun reserveObject(): Int {
            objects.add(null)
            return objects.size
        }

        private fun copyIndirectObject(reader: PdfDocumentReader, oldObjNum: Int, objMap: HashMap<Int, Int>): PdfObj.Ref {
            objMap[oldObjNum]?.let { return PdfObj.Ref(it, 0) }
            val newId = reserveObject()
            objMap[oldObjNum] = newId
            val resolved = reader.readIndirectObject(oldObjNum) ?: PdfObj.Null
            objects[newId - 1] = rewriteIndirectRoot(reader, resolved, objMap)
            return PdfObj.Ref(newId, 0)
        }

        private fun rewriteIndirectRoot(reader: PdfDocumentReader, obj: PdfObj, objMap: HashMap<Int, Int>): PdfObj {
            if (obj is PdfObj.Stream) {
                return rewriteStream(reader, obj, objMap)
            }
            return rewriteValue(reader, obj, objMap)
        }

        private fun rewriteStream(reader: PdfDocumentReader, stream: PdfObj.Stream, objMap: HashMap<Int, Int>): PdfObj.Stream {
            val subtype = (reader.resolve(stream["Subtype"]) as? PdfObj.Name)?.name
            val filters = reader.extractFilterNames(stream["Filter"])
            val newMap = LinkedHashMap<String, PdfObj>()
            for ((k, v) in stream.map) {
                if (k == "Length") continue
                newMap[k] = rewriteValue(reader, v, objMap)
            }

            val optimizer = imageOptimizer
            if (subtype == "Image" && optimizer != null &&
                stream["SMask"] == null && stream["Mask"] == null && stream["Decode"] == null
            ) {
                val width = (reader.resolve(stream["Width"]) as? PdfObj.IntNum)?.value?.toInt() ?: 0
                val height = (reader.resolve(stream["Height"]) as? PdfObj.IntNum)?.value?.toInt() ?: 0
                val bpc = (reader.resolve(stream["BitsPerComponent"]) as? PdfObj.IntNum)?.value?.toInt() ?: 8
                val colorSpace = (reader.resolve(stream["ColorSpace"]) as? PdfObj.Name)?.name.orEmpty()
                val singleFilter = filters.singleOrNull().orEmpty()
                if (width > 0 && height > 0 && (colorSpace == "DeviceRGB" || colorSpace == "DeviceGray")) {
                    val rawPayload = if (singleFilter == "FlateDecode" || singleFilter == "Fl") {
                        runCatching { reader.decodeStreamBytes(stream) }.getOrNull()
                    } else if (singleFilter.isEmpty() || singleFilter == "DCTDecode") {
                        stream.rawBytes
                    } else null

                    if (rawPayload != null) {
                        val optimized = runCatching {
                            optimizer.invoke(
                                rawPayload,
                                ImageStreamMeta(width, height, colorSpace, singleFilter, bpc),
                            )
                        }.getOrNull()
                        if (optimized != null && optimized.bytes.size < stream.rawBytes.size) {
                            newMap["Width"] = PdfObj.IntNum(optimized.width.toLong())
                            newMap["Height"] = PdfObj.IntNum(optimized.height.toLong())
                            newMap["ColorSpace"] = PdfObj.Name(optimized.colorSpace)
                            newMap["BitsPerComponent"] = PdfObj.IntNum(optimized.bitsPerComponent.toLong())
                            newMap["Filter"] = PdfObj.Name(optimized.filter)
                            newMap.remove("DecodeParms")
                            newMap["Length"] = PdfObj.IntNum(optimized.bytes.size.toLong())
                            return PdfObj.Stream(newMap, optimized.bytes)
                        }
                    }
                }
            }

            // 非画像ストリームや無劣化圧縮時の再圧縮。
            val canRecompressFlate = compressAllStreams &&
                (filters.isEmpty() || (filters.size == 1 && (filters[0] == "FlateDecode" || filters[0] == "Fl")))
            if (canRecompressFlate && subtype != "Image") {
                val plain = runCatching { reader.decodeStreamBytes(stream) }.getOrNull()
                if (plain != null) {
                    val deflated = deflateBest(plain)
                    if (filters.isEmpty() || deflated.size < stream.rawBytes.size) {
                        newMap["Filter"] = PdfObj.Name("FlateDecode")
                        newMap.remove("DecodeParms")
                        newMap["Length"] = PdfObj.IntNum(deflated.size.toLong())
                        return PdfObj.Stream(newMap, deflated)
                    }
                }
            } else if (compressAllStreams && subtype == "Image" && filters.isEmpty()) {
                val deflated = deflateBest(stream.rawBytes)
                if (deflated.size < stream.rawBytes.size) {
                    newMap["Filter"] = PdfObj.Name("FlateDecode")
                    newMap["Length"] = PdfObj.IntNum(deflated.size.toLong())
                    return PdfObj.Stream(newMap, deflated)
                }
            }

            newMap["Length"] = PdfObj.IntNum(stream.rawBytes.size.toLong())
            return PdfObj.Stream(newMap, stream.rawBytes)
        }

        private fun rewriteValue(reader: PdfDocumentReader, obj: PdfObj, objMap: HashMap<Int, Int>): PdfObj {
            return when (obj) {
                is PdfObj.Ref -> copyIndirectObject(reader, obj.objNum, objMap)
                is PdfObj.Arr -> PdfObj.Arr(obj.items.map { rewriteValue(reader, it, objMap) })
                is PdfObj.Stream -> rewriteStream(reader, obj, objMap)
                is PdfObj.Dict -> {
                    val map = LinkedHashMap<String, PdfObj>()
                    for ((k, v) in obj.map) {
                        if (k == "Parent" && (obj["Type"] as? PdfObj.Name)?.name == "Page") continue
                        map[k] = rewriteValue(reader, v, objMap)
                    }
                    PdfObj.Dict(map)
                }
                else -> obj
            }
        }

        fun buildPdf(pageRefs: List<PdfObj.Ref>): ByteArray {
            val catalogMap = LinkedHashMap<String, PdfObj>().apply {
                put("Type", PdfObj.Name("Catalog"))
                put("Pages", pagesRootRef)
            }
            val pagesMap = LinkedHashMap<String, PdfObj>().apply {
                put("Type", PdfObj.Name("Pages"))
                put("Kids", PdfObj.Arr(pageRefs))
                put("Count", PdfObj.IntNum(pageRefs.size.toLong()))
            }
            objects[0] = PdfObj.Dict(catalogMap)
            objects[1] = PdfObj.Dict(pagesMap)

            val out = ByteArrayOutputStream()
            out.write("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n".toByteArray(LATIN1))
            val offsets = IntArray(objects.size)
            for (i in objects.indices) {
                offsets[i] = out.size()
                out.write("${i + 1} 0 obj\n".toByteArray(LATIN1))
                writeObject(out, objects[i] ?: PdfObj.Null)
                out.write("\nendobj\n".toByteArray(LATIN1))
            }
            val xrefOffset = out.size()
            out.write("xref\n0 ${objects.size + 1}\n".toByteArray(LATIN1))
            out.write("0000000000 65535 f \n".toByteArray(LATIN1))
            for (offset in offsets) {
                out.write(String.format(java.util.Locale.US, "%010d 00000 n \n", offset).toByteArray(LATIN1))
            }
            out.write("trailer\n".toByteArray(LATIN1))
            val trailer = PdfObj.Dict(
                LinkedHashMap<String, PdfObj>().apply {
                    put("Size", PdfObj.IntNum((objects.size + 1).toLong()))
                    put("Root", PdfObj.Ref(1, 0))
                },
            )
            writeObject(out, trailer)
            out.write("\nstartxref\n$xrefOffset\n%%EOF\n".toByteArray(LATIN1))
            return out.toByteArray()
        }

        private fun writeObject(out: ByteArrayOutputStream, obj: PdfObj) {
            when (obj) {
                is PdfObj.Null -> out.write("null".toByteArray(LATIN1))
                is PdfObj.Bool -> out.write(if (obj.value) "true".toByteArray(LATIN1) else "false".toByteArray(LATIN1))
                is PdfObj.IntNum -> out.write(obj.value.toString().toByteArray(LATIN1))
                is PdfObj.RealNum -> {
                    val v = obj.value
                    val formatted = if (v == v.toLong().toDouble() && abs(v) < 1e12) {
                        v.toLong().toString()
                    } else {
                        String.format(java.util.Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
                    }
                    out.write(formatted.toByteArray(LATIN1))
                }
                is PdfObj.Name -> {
                    out.write('/'.code)
                    for (ch in obj.name) {
                        val c = ch.code
                        if (c <= 0x20 || c >= 0x7F || c == '#'.code || c == '/'.code || c == '('.code || c == ')'.code ||
                            c == '<'.code || c == '>'.code || c == '['.code || c == ']'.code || c == '%'.code
                        ) {
                            out.write(String.format(java.util.Locale.US, "#%02X", c and 0xFF).toByteArray(LATIN1))
                        } else {
                            out.write(c)
                        }
                    }
                }
                is PdfObj.Str -> {
                    if (obj.isHex) {
                        out.write('<'.code)
                        for (b in obj.bytes) {
                            out.write(String.format(java.util.Locale.US, "%02X", b.toInt() and 0xFF).toByteArray(LATIN1))
                        }
                        out.write('>'.code)
                    } else {
                        out.write('('.code)
                        for (b in obj.bytes) {
                            val c = b.toInt() and 0xFF
                            when (c) {
                                '('.code -> out.write("\\(".toByteArray(LATIN1))
                                ')'.code -> out.write("\\)".toByteArray(LATIN1))
                                '\\'.code -> out.write("\\\\".toByteArray(LATIN1))
                                '\n'.code -> out.write("\\n".toByteArray(LATIN1))
                                '\r'.code -> out.write("\\r".toByteArray(LATIN1))
                                else -> out.write(c)
                            }
                        }
                        out.write(')'.code)
                    }
                }
                is PdfObj.Ref -> out.write("${obj.objNum} ${obj.genNum} R".toByteArray(LATIN1))
                is PdfObj.Arr -> {
                    out.write('['.code)
                    obj.items.forEachIndexed { idx, item ->
                        if (idx > 0) out.write(' '.code)
                        writeObject(out, item)
                    }
                    out.write(']'.code)
                }
                is PdfObj.Stream -> {
                    writeDictMap(out, obj.map)
                    out.write("\nstream\n".toByteArray(LATIN1))
                    out.write(obj.rawBytes)
                    out.write("\nendstream".toByteArray(LATIN1))
                }
                is PdfObj.Dict -> writeDictMap(out, obj.map)
            }
        }

        private fun writeDictMap(out: ByteArrayOutputStream, map: Map<String, PdfObj>) {
            out.write("<<".toByteArray(LATIN1))
            for ((k, v) in map) {
                out.write(' '.code)
                writeObject(out, PdfObj.Name(k))
                out.write(' '.code)
                writeObject(out, v)
            }
            out.write(" >>".toByteArray(LATIN1))
        }
    }

    // -------------------------------------------------------------------------
    // PDF テキスト・罫線抽出（Office 変換および検索データ用）
    // -------------------------------------------------------------------------

    private data class FontDecoder(
        val isBold: Boolean,
        val toUnicodeSingle: Map<Int, String>,
        val toUnicodeRanges: List<Triple<Int, Int, Int>>,
        val differences: Map<Int, String>,
        val twoByteLikely: Boolean,
    ) {
        fun decode(raw: ByteArray): String {
            if (raw.isEmpty()) return ""
            // UTF-16BE BOM の場合はそのまま Unicode へデコードする。
            if (raw.size >= 2 && (raw[0].toInt() and 0xFF) == 0xFE && (raw[1].toInt() and 0xFF) == 0xFF) {
                return String(raw, 2, raw.size - 2, Charsets.UTF_16BE)
            }
            val sb = StringBuilder()
            if (twoByteLikely && raw.size % 2 == 0) {
                var i = 0
                while (i + 1 < raw.size) {
                    val code = ((raw[i].toInt() and 0xFF) shl 8) or (raw[i + 1].toInt() and 0xFF)
                    val mapped = lookupUnicode(code)
                    if (mapped != null) {
                        sb.append(mapped)
                    } else if (code in 0x20..0x7E) {
                        sb.append(code.toChar())
                    }
                    i += 2
                }
                if (sb.isNotEmpty()) return sb.toString()
            }
            for (b in raw) {
                val code = b.toInt() and 0xFF
                val mapped = lookupUnicode(code) ?: differences[code]
                if (mapped != null) {
                    sb.append(mapped)
                } else {
                    sb.append(winAnsiChar(code))
                }
            }
            return sb.toString()
        }

        private fun lookupUnicode(code: Int): String? {
            toUnicodeSingle[code]?.let { return it }
            for ((lo, hi, baseOut) in toUnicodeRanges) {
                if (code in lo..hi) {
                    val cp = baseOut + (code - lo)
                    return String(Character.toChars(cp))
                }
            }
            return null
        }
    }

    private fun extractSinglePageLayout(
        reader: PdfDocumentReader,
        page: ResolvedPage,
        pageIndex: Int,
    ): ExtractedPageContent {
        val x0 = page.mediaBox[0].toFloat()
        val y0 = page.mediaBox[1].toFloat()
        val x1 = page.mediaBox[2].toFloat()
        val y1 = page.mediaBox[3].toFloat()
        val pageWidth = abs(x1 - x0).coerceAtLeast(1f)
        val pageHeight = abs(y1 - y0).coerceAtLeast(1f)

        val resources = reader.resolve(page.inheritedResources ?: page.dict["Resources"]) as? PdfObj.Dict
        val fontsDict = resources?.let { reader.resolve(it["Font"]) as? PdfObj.Dict }
        val fontDecoders = HashMap<String, FontDecoder>()
        if (fontsDict != null) {
            for ((fontKey, fontRef) in fontsDict.map) {
                val fontObj = reader.resolve(fontRef) as? PdfObj.Dict ?: continue
                fontDecoders[fontKey] = buildFontDecoder(reader, fontObj)
            }
        }

        val contentStreamBytes = ByteArrayOutputStream()
        when (val contents = reader.resolve(page.dict["Contents"])) {
            is PdfObj.Stream -> contentStreamBytes.write(runCatching { reader.decodeStreamBytes(contents) }.getOrDefault(ByteArray(0)))
            is PdfObj.Arr -> {
                for (item in contents.items) {
                    val stm = reader.resolve(item) as? PdfObj.Stream ?: continue
                    contentStreamBytes.write(runCatching { reader.decodeStreamBytes(stm) }.getOrDefault(ByteArray(0)))
                    contentStreamBytes.write('\n'.code)
                }
            }
            else -> Unit
        }

        val tokens = tokenizeContentStream(contentStreamBytes.toByteArray())
        val spans = ArrayList<ExtractedTextSpan>()
        val vectorLines = ArrayList<ExtractedVectorLine>()

        // 簡易グラフィックス／テキスト状態
        val ctmStack = ArrayDeque<FloatArray>()
        var ctm = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        var textMatrix = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        var lineMatrix = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        var currentFontName = ""
        var currentFontSize = 11f
        var leading = 14f
        var inTextObject = false
        var lineWidth = 1f
        var curPathStartX = 0f
        var curPathStartY = 0f
        var curPathX = 0f
        var curPathY = 0f
        val pendingPathLines = ArrayList<ExtractedVectorLine>()
        val operands = ArrayList<Any>()

        for (tok in tokens) {
            when (tok) {
                is ContentToken.Value -> operands.add(tok.obj)
                is ContentToken.Operator -> {
                    when (tok.op) {
                        "q" -> ctmStack.addLast(ctm.copyOf())
                        "Q" -> if (ctmStack.isNotEmpty()) ctm = ctmStack.removeLast()
                        "cm" -> if (operands.size >= 6) {
                            val m = readFloatMatrix(operands, operands.size - 6)
                            if (m != null) ctm = concatMatrix(m, ctm)
                        }
                        "w" -> {
                            val w = (operands.lastOrNull() as? Number)?.toFloat()
                            if (w != null && w > 0f) lineWidth = w
                        }
                        "BT" -> {
                            inTextObject = true
                            textMatrix = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
                            lineMatrix = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
                        }
                        "ET" -> inTextObject = false
                        "Tf" -> if (operands.size >= 2) {
                            val name = operands[operands.size - 2] as? String
                            val sz = (operands.last() as? Number)?.toFloat()
                            if (name != null) currentFontName = name
                            if (sz != null && sz > 0f) currentFontSize = sz
                        }
                        "TL" -> {
                            val tl = (operands.lastOrNull() as? Number)?.toFloat()
                            if (tl != null) leading = tl
                        }
                        "Tm" -> if (operands.size >= 6) {
                            val m = readFloatMatrix(operands, operands.size - 6)
                            if (m != null) {
                                textMatrix = m.copyOf()
                                lineMatrix = m.copyOf()
                            }
                        }
                        "Td" -> if (operands.size >= 2) {
                            val tx = (operands[operands.size - 2] as? Number)?.toFloat() ?: 0f
                            val ty = (operands.last() as? Number)?.toFloat() ?: 0f
                            lineMatrix = translateMatrix(lineMatrix, tx, ty)
                            textMatrix = lineMatrix.copyOf()
                        }
                        "TD" -> if (operands.size >= 2) {
                            val tx = (operands[operands.size - 2] as? Number)?.toFloat() ?: 0f
                            val ty = (operands.last() as? Number)?.toFloat() ?: 0f
                            leading = -ty
                            lineMatrix = translateMatrix(lineMatrix, tx, ty)
                            textMatrix = lineMatrix.copyOf()
                        }
                        "T*" -> {
                            lineMatrix = translateMatrix(lineMatrix, 0f, -leading)
                            textMatrix = lineMatrix.copyOf()
                        }
                        "Tj", "'", "\"" -> if (inTextObject) {
                            if (tok.op == "'" || tok.op == "\"") {
                                lineMatrix = translateMatrix(lineMatrix, 0f, -leading)
                                textMatrix = lineMatrix.copyOf()
                            }
                            val raw = operands.lastOrNull() as? ByteArray
                            if (raw != null) {
                                appendDecodedSpan(
                                    rawBytesList = listOf(raw),
                                    decoder = fontDecoders[currentFontName],
                                    ctm = ctm,
                                    textMatrix = textMatrix,
                                    fontSize = currentFontSize,
                                    x0 = x0,
                                    y1 = y1,
                                    out = spans,
                                )
                            }
                        }
                        "TJ" -> if (inTextObject) {
                            val arr = operands.lastOrNull() as? List<*>
                            if (arr != null) {
                                val rawList = arr.filterIsInstance<ByteArray>()
                                appendDecodedSpan(
                                    rawBytesList = rawList,
                                    decoder = fontDecoders[currentFontName],
                                    ctm = ctm,
                                    textMatrix = textMatrix,
                                    fontSize = currentFontSize,
                                    x0 = x0,
                                    y1 = y1,
                                    out = spans,
                                )
                            }
                        }
                        "m" -> if (operands.size >= 2) {
                            val x = (operands[operands.size - 2] as? Number)?.toFloat() ?: 0f
                            val y = (operands.last() as? Number)?.toFloat() ?: 0f
                            curPathStartX = x
                            curPathStartY = y
                            curPathX = x
                            curPathY = y
                        }
                        "l" -> if (operands.size >= 2) {
                            val nx = (operands[operands.size - 2] as? Number)?.toFloat() ?: 0f
                            val ny = (operands.last() as? Number)?.toFloat() ?: 0f
                            val p1 = applyMatrix(ctm, curPathX, curPathY)
                            val p2 = applyMatrix(ctm, nx, ny)
                            pendingPathLines.add(
                                ExtractedVectorLine(
                                    startXPt = p1.first - x0,
                                    startYPt = y1 - p1.second,
                                    endXPt = p2.first - x0,
                                    endYPt = y1 - p2.second,
                                    strokeWidthPt = lineWidth,
                                ),
                            )
                            curPathX = nx
                            curPathY = ny
                        }
                        "h" -> {
                            val p1 = applyMatrix(ctm, curPathX, curPathY)
                            val p2 = applyMatrix(ctm, curPathStartX, curPathStartY)
                            pendingPathLines.add(
                                ExtractedVectorLine(
                                    startXPt = p1.first - x0,
                                    startYPt = y1 - p1.second,
                                    endXPt = p2.first - x0,
                                    endYPt = y1 - p2.second,
                                    strokeWidthPt = lineWidth,
                                ),
                            )
                        }
                        "re" -> if (operands.size >= 4) {
                            val rx = (operands[operands.size - 4] as? Number)?.toFloat() ?: 0f
                            val ry = (operands[operands.size - 3] as? Number)?.toFloat() ?: 0f
                            val rw = (operands[operands.size - 2] as? Number)?.toFloat() ?: 0f
                            val rh = (operands.last() as? Number)?.toFloat() ?: 0f
                            val bl = applyMatrix(ctm, rx, ry)
                            val tr = applyMatrix(ctm, rx + rw, ry + rh)
                            val left = min(bl.first, tr.first) - x0
                            val right = max(bl.first, tr.first) - x0
                            val top = y1 - max(bl.second, tr.second)
                            val bottom = y1 - min(bl.second, tr.second)
                            if (abs(right - left) > 2f && abs(bottom - top) <= 4f) {
                                pendingPathLines.add(ExtractedVectorLine(left, top, right, top, max(lineWidth, abs(bottom - top))))
                            } else if (abs(bottom - top) > 2f && abs(right - left) <= 4f) {
                                pendingPathLines.add(ExtractedVectorLine(left, top, left, bottom, max(lineWidth, abs(right - left))))
                            } else if (abs(right - left) > 4f && abs(bottom - top) > 4f) {
                                pendingPathLines.add(ExtractedVectorLine(left, top, right, top, lineWidth))
                                pendingPathLines.add(ExtractedVectorLine(left, bottom, right, bottom, lineWidth))
                                pendingPathLines.add(ExtractedVectorLine(left, top, left, bottom, lineWidth))
                                pendingPathLines.add(ExtractedVectorLine(right, top, right, bottom, lineWidth))
                            }
                        }
                        "S", "s", "B", "b", "f", "F", "f*" -> {
                            vectorLines.addAll(pendingPathLines)
                            pendingPathLines.clear()
                        }
                        "n" -> pendingPathLines.clear()
                    }
                    operands.clear()
                }
            }
        }
        return ExtractedPageContent(
            pageIndex = pageIndex,
            widthPt = pageWidth,
            heightPt = pageHeight,
            spans = spans,
            lines = vectorLines,
        )
    }

    private fun appendDecodedSpan(
        rawBytesList: List<ByteArray>,
        decoder: FontDecoder?,
        ctm: FloatArray,
        textMatrix: FloatArray,
        fontSize: Float,
        x0: Float,
        y1: Float,
        out: MutableList<ExtractedTextSpan>,
    ) {
        val text = buildString {
            for (raw in rawBytesList) {
                val part = decoder?.decode(raw) ?: String(raw, LATIN1)
                append(part)
            }
        }
        if (text.isBlank()) return
        val combined = concatMatrix(textMatrix, ctm)
        val scaleY = kotlin.math.hypot(combined[2].toDouble(), combined[3].toDouble()).toFloat().coerceAtLeast(0.1f)
        val effectiveSize = (fontSize * scaleY).coerceIn(4f, 120f)
        val xPt = combined[4] - x0
        val topPt = (y1 - combined[5]) - effectiveSize * 0.85f
        out.add(
            ExtractedTextSpan(
                text = text,
                xPt = xPt,
                topPt = topPt,
                fontSizePt = effectiveSize,
                isBold = decoder?.isBold ?: false,
            ),
        )
    }

    private fun buildFontDecoder(reader: PdfDocumentReader, fontDict: PdfObj.Dict): FontDecoder {
        val baseFont = (reader.resolve(fontDict["BaseFont"]) as? PdfObj.Name)?.name.orEmpty()
        val isBold = baseFont.contains("Bold", ignoreCase = true) || baseFont.contains("Heavy", ignoreCase = true)
        val subtype = (reader.resolve(fontDict["Subtype"]) as? PdfObj.Name)?.name.orEmpty()
        val single = HashMap<Int, String>()
        val ranges = ArrayList<Triple<Int, Int, Int>>()

        val toUnicodeStream = reader.resolve(fontDict["ToUnicode"]) as? PdfObj.Stream
        if (toUnicodeStream != null) {
            val cmap = String(runCatching { reader.decodeStreamBytes(toUnicodeStream) }.getOrDefault(ByteArray(0)), LATIN1)
            parseCMap(cmap, single, ranges)
        }

        val differences = HashMap<Int, String>()
        val enc = reader.resolve(fontDict["Encoding"]) as? PdfObj.Dict
        if (enc != null) {
            val diffArr = reader.resolve(enc["Differences"]) as? PdfObj.Arr
            var curCode = 0
            diffArr?.items?.forEach { item ->
                when (val resolved = reader.resolve(item)) {
                    is PdfObj.IntNum -> curCode = resolved.value.toInt()
                    is PdfObj.Name -> {
                        glyphNameToString(resolved.name)?.let { differences[curCode] = it }
                        curCode++
                    }
                    else -> Unit
                }
            }
        }

        val twoByteLikely = subtype == "Type0" || single.keys.any { it > 0xFF } || ranges.any { it.second > 0xFF }
        return FontDecoder(isBold, single, ranges, differences, twoByteLikely)
    }

    private fun parseCMap(
        cmap: String,
        single: MutableMap<Int, String>,
        ranges: MutableList<Triple<Int, Int, Int>>,
    ) {
        val bfCharBlock = Regex("beginbfchar\\s+(.*?)\\s+endbfchar", RegexOption.DOT_MATCHES_ALL)
        val bfPair = Regex("<([0-9A-Fa-f]+)>\\s+<([0-9A-Fa-f]+)>")
        bfCharBlock.findAll(cmap).forEach { block ->
            bfPair.findAll(block.groupValues[1]).forEach { m ->
                val src = m.groupValues[1].toIntOrNull(16) ?: return@forEach
                val dstHex = m.groupValues[2]
                val sb = StringBuilder()
                var i = 0
                while (i + 3 < dstHex.length) {
                    val cp = dstHex.substring(i, i + 4).toIntOrNull(16) ?: 0
                    if (cp > 0) sb.append(cp.toChar())
                    i += 4
                }
                if (sb.isNotEmpty()) single[src] = sb.toString()
            }
        }

        val bfRangeBlock = Regex("beginbfrange\\s+(.*?)\\s+endbfrange", RegexOption.DOT_MATCHES_ALL)
        val bfRange = Regex("<([0-9A-Fa-f]+)>\\s+<([0-9A-Fa-f]+)>\\s+<([0-9A-Fa-f]+)>")
        bfRangeBlock.findAll(cmap).forEach { block ->
            bfRange.findAll(block.groupValues[1]).forEach { m ->
                val lo = m.groupValues[1].toIntOrNull(16) ?: return@forEach
                val hi = m.groupValues[2].toIntOrNull(16) ?: return@forEach
                val base = m.groupValues[3].toIntOrNull(16) ?: return@forEach
                if (hi >= lo) ranges.add(Triple(lo, hi, base))
            }
        }
    }

    private sealed class ContentToken {
        data class Value(val obj: Any) : ContentToken()
        data class Operator(val op: String) : ContentToken()
    }

    private fun tokenizeContentStream(bytes: ByteArray): List<ContentToken> {
        val result = ArrayList<ContentToken>()
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b <= 0x20) {
                i++
                continue
            }
            if (b == '%'.code) {
                while (i < bytes.size && bytes[i] != '\n'.code.toByte() && bytes[i] != '\r'.code.toByte()) i++
                continue
            }
            when (b) {
                '('.code -> {
                    val lexer = PdfLexer(bytes, i)
                    val s = lexer.readObject(null) as? PdfObj.Str
                    i = lexer.pos
                    if (s != null) result.add(ContentToken.Value(s.bytes))
                }
                '<'.code -> {
                    if (i + 1 < bytes.size && (bytes[i + 1].toInt() and 0xFF) == '<'.code) {
                        val lexer = PdfLexer(bytes, i)
                        lexer.readObject(null)
                        i = lexer.pos
                    } else {
                        val lexer = PdfLexer(bytes, i)
                        val s = lexer.readObject(null) as? PdfObj.Str
                        i = lexer.pos
                        if (s != null) result.add(ContentToken.Value(s.bytes))
                    }
                }
                '['.code -> {
                    val lexer = PdfLexer(bytes, i)
                    val arr = lexer.readObject(null) as? PdfObj.Arr
                    i = lexer.pos
                    if (arr != null) {
                        val list = arr.items.map { item ->
                            when (item) {
                                is PdfObj.Str -> item.bytes
                                is PdfObj.IntNum -> item.value.toFloat()
                                is PdfObj.RealNum -> item.value.toFloat()
                                else -> 0f
                            }
                        }
                        result.add(ContentToken.Value(list))
                    }
                }
                '/'.code -> {
                    i++
                    val start = i
                    while (i < bytes.size) {
                        val c = bytes[i].toInt() and 0xFF
                        if (c <= 0x20 || c in intArrayOf('('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '/'.code, '%'.code)) break
                        i++
                    }
                    result.add(ContentToken.Value(String(bytes, start, i - start, LATIN1)))
                }
                '+'.code, '-'.code, '.'.code, in '0'.code..'9'.code -> {
                    val start = i
                    if (b == '+'.code || b == '-'.code) i++
                    while (i < bytes.size) {
                        val c = bytes[i].toInt() and 0xFF
                        if (c in '0'.code..'9'.code || c == '.'.code) i++ else break
                    }
                    val num = String(bytes, start, i - start, LATIN1).toFloatOrNull()
                    if (num != null) result.add(ContentToken.Value(num))
                }
                else -> {
                    val start = i
                    while (i < bytes.size) {
                        val c = bytes[i].toInt() and 0xFF
                        if (c <= 0x20 || c in intArrayOf('('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '/'.code, '%'.code)) break
                        i++
                    }
                    val op = String(bytes, start, i - start, LATIN1)
                    if (op.isNotEmpty()) result.add(ContentToken.Operator(op))
                }
            }
        }
        return result
    }

    private fun readFloatMatrix(ops: List<Any>, startIdx: Int): FloatArray? {
        if (startIdx < 0 || startIdx + 5 >= ops.size) return null
        return FloatArray(6) { k -> (ops[startIdx + k] as? Number)?.toFloat() ?: 0f }
    }

    private fun concatMatrix(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
        a[0] * b[0] + a[1] * b[2],
        a[0] * b[1] + a[1] * b[3],
        a[2] * b[0] + a[3] * b[2],
        a[2] * b[1] + a[3] * b[3],
        a[4] * b[0] + a[5] * b[2] + b[4],
        a[4] * b[1] + a[5] * b[3] + b[5],
    )

    private fun translateMatrix(m: FloatArray, tx: Float, ty: Float): FloatArray =
        concatMatrix(floatArrayOf(1f, 0f, 0f, 1f, tx, ty), m)

    private fun applyMatrix(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
        (m[0] * x + m[2] * y + m[4]) to (m[1] * x + m[3] * y + m[5])

    private fun winAnsiChar(code: Int): Char = when (code) {
        0x80 -> '\u20AC'
        0x82 -> '\u201A'
        0x83 -> '\u0192'
        0x84 -> '\u201E'
        0x85 -> '\u2026'
        0x86 -> '\u2020'
        0x87 -> '\u2021'
        0x88 -> '\u02C6'
        0x89 -> '\u2030'
        0x8A -> '\u0160'
        0x8B -> '\u2039'
        0x8C -> '\u0152'
        0x8E -> '\u017D'
        0x91 -> '\u2018'
        0x92 -> '\u2019'
        0x93 -> '\u201C'
        0x94 -> '\u201D'
        0x95 -> '\u2022'
        0x96 -> '\u2013'
        0x97 -> '\u2014'
        0x98 -> '\u02DC'
        0x99 -> '\u2122'
        0x9A -> '\u0161'
        0x9B -> '\u203A'
        0x9C -> '\u0153'
        0x9E -> '\u017E'
        0x9F -> '\u0178'
        else -> code.toChar()
    }

    private fun glyphNameToString(name: String): String? = when (name) {
        "space" -> " "
        "exclam" -> "!"
        "quotedbl" -> "\""
        "numbersign" -> "#"
        "dollar" -> "$"
        "percent" -> "%"
        "ampersand" -> "&"
        "quotesingle" -> "'"
        "parenleft" -> "("
        "parenright" -> ")"
        "asterisk" -> "*"
        "plus" -> "+"
        "comma" -> ","
        "hyphen", "minus" -> "-"
        "period" -> "."
        "slash" -> "/"
        "colon" -> ":"
        "semicolon" -> ";"
        "less" -> "<"
        "equal" -> "="
        "greater" -> ">"
        "question" -> "?"
        "at" -> "@"
        "bullet" -> "•"
        "endash" -> "–"
        "emdash" -> "—"
        "yen" -> "¥"
        else -> if (name.length == 1) name else null
    }

    // -------------------------------------------------------------------------
    // Zlib / PNG Predictor ユーティリティ
    // -------------------------------------------------------------------------

    private fun inflateFlate(input: ByteArray): ByteArray {
        return try {
            inflateWithFlag(input, nowrap = false)
        } catch (_: Throwable) {
            runCatching { inflateWithFlag(input, nowrap = true) }.getOrDefault(input)
        }
    }

    private fun inflateWithFlag(input: ByteArray, nowrap: Boolean): ByteArray {
        val inflater = Inflater(nowrap)
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(max(input.size * 2, 256))
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun deflateBest(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(max(input.size / 2, 128))
            val buf = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n) else break
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun decodePngPredictor(data: ByteArray, columns: Int, colors: Int, bpc: Int): ByteArray {
        val bpp = max(1, (colors * bpc + 7) / 8)
        val rowLen = (columns * colors * bpc + 7) / 8
        val stride = rowLen + 1
        if (stride <= 1 || data.size < stride) return data
        val rows = data.size / stride
        val out = ByteArray(rows * rowLen)
        var prevRow = ByteArray(rowLen)

        for (r in 0 until rows) {
            val inOff = r * stride
            val outOff = r * rowLen
            val filterType = data[inOff].toInt() and 0xFF
            for (c in 0 until rowLen) {
                val x = data[inOff + 1 + c].toInt() and 0xFF
                val a = if (c >= bpp) out[outOff + c - bpp].toInt() and 0xFF else 0
                val b = prevRow[c].toInt() and 0xFF
                val d = if (c >= bpp) prevRow[c - bpp].toInt() and 0xFF else 0
                val recon = when (filterType) {
                    0 -> x
                    1 -> (x + a) and 0xFF
                    2 -> (x + b) and 0xFF
                    3 -> (x + ((a + b) ushr 1)) and 0xFF
                    4 -> (x + paethPredictor(a, b, d)) and 0xFF
                    else -> x
                }
                out[outOff + c] = recon.toByte()
            }
            System.arraycopy(out, outOff, prevRow, 0, rowLen)
        }
        return out
    }

    private fun paethPredictor(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = abs(p - a)
        val pb = abs(p - b)
        val pc = abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }
}
