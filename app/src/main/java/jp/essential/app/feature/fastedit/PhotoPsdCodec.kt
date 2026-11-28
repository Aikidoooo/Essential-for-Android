package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import jp.essential.app.core.EssentialCore
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * PSD 画像データおよびチャンネルデータの圧縮方式。
 */
internal enum class PhotoPsdCompression(val code: Int) {
    /** 非圧縮 Raw (compression = 0)。 */
    Raw(0),

    /** PackBits RLE 圧縮 (compression = 1)。 */
    RlePackBits(1),
}

/**
 * PSD エンコード用の単一レイヤー定義。
 */
internal data class PhotoPsdLayer(
    val name: String,
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val opacity: Int = 255,
    val blendMode: PhotoBlendMode = PhotoBlendMode.Normal,
    val visible: Boolean = true,
    val pixels: IntArray,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    init {
        require(right >= left && bottom >= top) { "レイヤー境界が不正です" }
        require(opacity in 0..255) { "不透明度は0〜255で指定してください" }
        require(pixels.size == width * height) { "レイヤーの画素数が境界サイズと一致しません" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PhotoPsdLayer) return false
        return name == other.name &&
            top == other.top &&
            left == other.left &&
            bottom == other.bottom &&
            right == other.right &&
            opacity == other.opacity &&
            blendMode == other.blendMode &&
            visible == other.visible &&
            pixels.contentEquals(other.pixels)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + top
        result = 31 * result + left
        result = 31 * result + bottom
        result = 31 * result + right
        result = 31 * result + opacity
        result = 31 * result + blendMode.hashCode()
        result = 31 * result + visible.hashCode()
        result = 31 * result + pixels.contentHashCode()
        return result
    }
}

/**
 * PSD ファイルヘッダ（26バイト）の読み取り結果。
 */
internal data class PhotoPsdHeader(
    val signature: String,
    val version: Int,
    val channels: Int,
    val height: Int,
    val width: Int,
    val depth: Int,
    val colorMode: Int,
)

/**
 * 検証デコーダで読み取ったレイヤー情報。
 */
internal data class PhotoPsdInspectedLayer(
    val name: String,
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val channelCount: Int,
    val opacity: Int,
    val blendKey: String,
    val visible: Boolean,
    val pixels: IntArray,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PhotoPsdInspectedLayer) return false
        return name == other.name &&
            top == other.top &&
            left == other.left &&
            bottom == other.bottom &&
            right == other.right &&
            channelCount == other.channelCount &&
            opacity == other.opacity &&
            blendKey == other.blendKey &&
            visible == other.visible &&
            pixels.contentEquals(other.pixels)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + top
        result = 31 * result + left
        result = 31 * result + bottom
        result = 31 * result + right
        result = 31 * result + channelCount
        result = 31 * result + opacity
        result = 31 * result + blendKey.hashCode()
        result = 31 * result + visible.hashCode()
        result = 31 * result + pixels.contentHashCode()
        return result
    }
}

/**
 * PSD バイナリの構造検証およびピクセル読み取り結果。
 */
internal data class PhotoPsdInspection(
    val header: PhotoPsdHeader,
    val colorModeDataLength: Int,
    val imageResourcesLength: Int,
    val layerCount: Int,
    val layers: List<PhotoPsdInspectedLayer>,
    val mergedCompression: Int,
    val mergedPixels: IntArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PhotoPsdInspection) return false
        return header == other.header &&
            colorModeDataLength == other.colorModeDataLength &&
            imageResourcesLength == other.imageResourcesLength &&
            layerCount == other.layerCount &&
            layers == other.layers &&
            mergedCompression == other.mergedCompression &&
            mergedPixels.contentEquals(other.mergedPixels)
    }

    override fun hashCode(): Int {
        var result = header.hashCode()
        result = 31 * result + colorModeDataLength
        result = 31 * result + imageResourcesLength
        result = 31 * result + layerCount
        result = 31 * result + layers.hashCode()
        result = 31 * result + mergedCompression
        result = 31 * result + mergedPixels.contentHashCode()
        return result
    }
}

private const val PSD_SIGNATURE = "8BPS"
private const val PSD_BLEND_SIGNATURE = "8BIM"
private const val PSD_COLOR_MODE_RGB = 3

/**
 * [PhotoBlendMode] を Adobe PSD 仕様の4文字ブレンドキーへ変換する。
 */
internal fun photoBlendModeToPsdKey(mode: PhotoBlendMode): String = when (mode) {
    PhotoBlendMode.Normal -> "norm"
    PhotoBlendMode.Dissolve -> "diss"
    PhotoBlendMode.Darken -> "dark"
    PhotoBlendMode.Multiply -> "mul "
    PhotoBlendMode.ColorBurn -> "idiv"
    PhotoBlendMode.LinearBurn -> "lbrn"
    PhotoBlendMode.DarkerColor -> "dkCl"
    PhotoBlendMode.Lighten -> "lite"
    PhotoBlendMode.Screen -> "scrn"
    PhotoBlendMode.ColorDodge -> "div "
    PhotoBlendMode.LinearDodge -> "lddg"
    PhotoBlendMode.LighterColor -> "lgCl"
    PhotoBlendMode.Overlay -> "over"
    PhotoBlendMode.SoftLight -> "sLit"
    PhotoBlendMode.HardLight -> "hLit"
    PhotoBlendMode.VividLight -> "vLit"
    PhotoBlendMode.LinearLight -> "lLit"
    PhotoBlendMode.PinLight -> "pLit"
    PhotoBlendMode.HardMix -> "hMix"
    PhotoBlendMode.Difference -> "diff"
    PhotoBlendMode.Exclusion -> "smud"
    PhotoBlendMode.Subtract -> "fsub"
    PhotoBlendMode.Divide -> "fdiv"
    PhotoBlendMode.Hue -> "hue "
    PhotoBlendMode.Saturation -> "sat "
    PhotoBlendMode.Color -> "colr"
    PhotoBlendMode.Luminosity -> "lum "
}

/**
 * 4文字 PSD ブレンドキーを [PhotoBlendMode] へ逆変換する。未知のキーは [PhotoBlendMode.Normal]。
 */
internal fun psdKeyToPhotoBlendMode(key: String): PhotoBlendMode = when (key) {
    "norm" -> PhotoBlendMode.Normal
    "diss" -> PhotoBlendMode.Dissolve
    "dark" -> PhotoBlendMode.Darken
    "mul " -> PhotoBlendMode.Multiply
    "idiv" -> PhotoBlendMode.ColorBurn
    "lbrn" -> PhotoBlendMode.LinearBurn
    "dkCl" -> PhotoBlendMode.DarkerColor
    "lite" -> PhotoBlendMode.Lighten
    "scrn" -> PhotoBlendMode.Screen
    "div " -> PhotoBlendMode.ColorDodge
    "lddg" -> PhotoBlendMode.LinearDodge
    "lgCl" -> PhotoBlendMode.LighterColor
    "over" -> PhotoBlendMode.Overlay
    "sLit" -> PhotoBlendMode.SoftLight
    "hLit" -> PhotoBlendMode.HardLight
    "vLit" -> PhotoBlendMode.VividLight
    "lLit" -> PhotoBlendMode.LinearLight
    "pLit" -> PhotoBlendMode.PinLight
    "hMix" -> PhotoBlendMode.HardMix
    "diff" -> PhotoBlendMode.Difference
    "smud" -> PhotoBlendMode.Exclusion
    "fsub" -> PhotoBlendMode.Subtract
    "fdiv" -> PhotoBlendMode.Divide
    "hue " -> PhotoBlendMode.Hue
    "sat " -> PhotoBlendMode.Saturation
    "colr" -> PhotoBlendMode.Color
    "lum " -> PhotoBlendMode.Luminosity
    else -> PhotoBlendMode.Normal
}

/**
 * レイヤー列を上から順ではなく下から順に合成し、PSD 合成画像用の ARGB 配列を生成する。
 */
internal fun compositePhotoPsdMergedPixels(
    width: Int,
    height: Int,
    layers: List<PhotoPsdLayer>,
    backgroundArgb: Int = 0x00000000,
): IntArray {
    require(width in 1..30_000 && height in 1..30_000) { "画像サイズがPSD仕様の範囲外です" }
    val out = IntArray(width * height) { backgroundArgb }
    layers.forEachIndexed { layerIndex, layer ->
        if (!layer.visible || layer.opacity <= 0 || layer.width <= 0 || layer.height <= 0) return@forEachIndexed
        val opacityScale = layer.opacity / 255f
        val startX = layer.left.coerceAtLeast(0)
        val endX = layer.right.coerceAtMost(width)
        val startY = layer.top.coerceAtLeast(0)
        val endY = layer.bottom.coerceAtMost(height)
        for (y in startY until endY) {
            val ly = y - layer.top
            for (x in startX until endX) {
                val lx = x - layer.left
                val src = layer.pixels[ly * layer.width + lx]
                val srcA = ((src ushr 24) and 0xFF)
                val scaledA = (srcA * opacityScale).roundToInt().coerceIn(0, 255)
                if (scaledA == 0) continue
                val adjustedSrc = (scaledA shl 24) or (src and 0x00FFFFFF)
                val dstIdx = y * width + x
                out[dstIdx] = compositePhotoBlend(out[dstIdx], adjustedSrc, layer.blendMode, x, y, layerIndex + 1)
            }
        }
    }
    return out
}

/**
 * 標準 Adobe Photoshop PSD (8BPS, version 1, 8bit RGB/RGBA) バイナリを生成する純粋 Kotlin エンコーダ。
 */
internal fun encodePhotoPsd(
    width: Int,
    height: Int,
    mergedPixels: IntArray,
    layers: List<PhotoPsdLayer> = emptyList(),
    compression: PhotoPsdCompression = PhotoPsdCompression.RlePackBits,
    includeAlpha: Boolean = true,
): ByteArray {
    require(width in 1..30_000 && height in 1..30_000) { "PSDサイズは1〜30000pxで指定してください" }
    require(mergedPixels.size == width * height) { "合成画像の画素数がサイズと一致しません" }

    val channelCount = if (includeAlpha) 4 else 3
    val out = ByteArrayOutputStream(width * height * channelCount + 1024)

    // 1. File Header (26 bytes, Big-Endian)
    out.writeAscii(PSD_SIGNATURE, 4)
    out.writeShortBE(1) // Version 1 (PSD)
    out.writeZeros(6)   // Reserved 6 bytes
    out.writeShortBE(channelCount)
    out.writeIntBE(height)
    out.writeIntBE(width)
    out.writeShortBE(8) // 8 bits per channel
    out.writeShortBE(PSD_COLOR_MODE_RGB)

    // 2. Color Mode Data Section (RGB では長さ 0)
    out.writeIntBE(0)

    // 3. Image Resources Section (長さ 0)
    out.writeIntBE(0)

    // 4. Layer and Mask Information Section
    val layerMaskSection = buildLayerAndMaskSection(layers, compression, includeAlpha)
    out.writeIntBE(layerMaskSection.size)
    out.write(layerMaskSection)

    // 5. Image Data Section (合成フラット画像: R -> G -> B (-> A) 平面順)
    val mergedChannelIds = if (includeAlpha) intArrayOf(0, 1, 2, -1) else intArrayOf(0, 1, 2)
    writePlanarImageSection(out, mergedPixels, width, height, mergedChannelIds, compression)

    return out.toByteArray()
}

/**
 * Bitmap を単一レイヤー＋合成画像の PSD バイト列へエンコードする便利関数。
 */
internal fun encodePhotoPsd(
    bitmap: Bitmap,
    layerName: String = "レイヤー 1",
    compression: PhotoPsdCompression = PhotoPsdCompression.RlePackBits,
    includeAlpha: Boolean = true,
): ByteArray {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val layer = PhotoPsdLayer(
        name = layerName,
        top = 0,
        left = 0,
        bottom = h,
        right = w,
        pixels = pixels,
    )
    return encodePhotoPsd(
        width = w,
        height = h,
        mergedPixels = pixels,
        layers = listOf(layer),
        compression = compression,
        includeAlpha = includeAlpha,
    )
}

/**
 * PSD バイナリを検証・パースし、ヘッダ・セクション長・各レイヤー・合成画像を返す。
 */
internal fun inspectPhotoPsd(bytes: ByteArray): PhotoPsdInspection {
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
    require(bytes.size >= 26) { "PSDヘッダが短すぎます" }

    val sig = buf.readAscii(4)
    require(sig == PSD_SIGNATURE) { "PSDシグネチャが不正です: $sig" }
    val version = buf.readUShort()
    require(version == 1) { "未対応のPSDバージョンです: $version" }
    buf.position(buf.position() + 6) // reserved
    val channels = buf.readUShort()
    require(channels in 1..56) { "チャンネル数が不正です: $channels" }
    val height = buf.readInt()
    val width = buf.readInt()
    require(width > 0 && height > 0) { "画像サイズが不正です: ${width}x${height}" }
    val depth = buf.readUShort()
    require(depth == 8) { "8bit以外のチャンネル深度は検証対象外です: $depth" }
    val colorMode = buf.readUShort()
    require(colorMode == PSD_COLOR_MODE_RGB) { "RGB以外のカラーモードは検証対象外です: $colorMode" }

    val header = PhotoPsdHeader(
        signature = sig,
        version = version,
        channels = channels,
        height = height,
        width = width,
        depth = depth,
        colorMode = colorMode,
    )

    // Color Mode Data
    val colorModeLen = buf.readInt()
    require(colorModeLen >= 0 && buf.remaining() >= colorModeLen) { "カラーモードセクションが破損しています" }
    buf.position(buf.position() + colorModeLen)

    // Image Resources
    val imageResourcesLen = buf.readInt()
    require(imageResourcesLen >= 0 && buf.remaining() >= imageResourcesLen) { "イメージリソースセクションが破損しています" }
    buf.position(buf.position() + imageResourcesLen)

    // Layer and Mask Information
    val layerAndMaskLen = buf.readInt()
    require(layerAndMaskLen >= 0 && buf.remaining() >= layerAndMaskLen) { "レイヤーセクションが破損しています" }
    val layerSectionEnd = buf.position() + layerAndMaskLen

    val parsedLayers = mutableListOf<PhotoPsdInspectedLayer>()
    var reportedLayerCount = 0
    if (layerAndMaskLen >= 4) {
        val layerInfoLen = buf.readInt()
        require(layerInfoLen >= 0 && buf.position() + layerInfoLen <= layerSectionEnd) { "Layer Info長が不正です" }
        val layerInfoEnd = buf.position() + layerInfoLen
        if (layerInfoLen >= 2) {
            val rawCount = buf.readShort().toInt()
            reportedLayerCount = abs(rawCount)
            val recordMeta = ArrayList<ParsedLayerRecordMeta>(reportedLayerCount)
            repeat(reportedLayerCount) {
                val top = buf.readInt()
                val left = buf.readInt()
                val bottom = buf.readInt()
                val right = buf.readInt()
                val chCount = buf.readUShort()
                val chMeta = ArrayList<Pair<Int, Int>>(chCount)
                repeat(chCount) {
                    val chId = buf.readShort().toInt()
                    val chLen = buf.readInt()
                    require(chLen >= 2) { "チャンネルデータ長が不正です: $chLen" }
                    chMeta.add(chId to chLen)
                }
                val blendSig = buf.readAscii(4)
                require(blendSig == PSD_BLEND_SIGNATURE) { "ブレンドモード署名が不正です: $blendSig" }
                val blendKey = buf.readAscii(4)
                val opacity = buf.readUByte()
                buf.readUByte() // clipping
                val flags = buf.readUByte()
                buf.readUByte() // filler
                val visible = (flags and 0x02) == 0

                val extraLen = buf.readInt()
                val extraEnd = buf.position() + extraLen
                val maskDataLen = buf.readInt()
                buf.position(buf.position() + maskDataLen)
                val blendRangeLen = buf.readInt()
                buf.position(buf.position() + blendRangeLen)
                val nameLen = buf.readUByte()
                val nameBytes = ByteArray(nameLen)
                buf.get(nameBytes)
                val name = String(nameBytes, StandardCharsets.UTF_8)
                buf.position(extraEnd)

                recordMeta.add(
                    ParsedLayerRecordMeta(
                        name = name,
                        top = top,
                        left = left,
                        bottom = bottom,
                        right = right,
                        channelMeta = chMeta,
                        opacity = opacity,
                        blendKey = blendKey,
                        visible = visible,
                    ),
                )
            }

            // Channel Image Data
            for (meta in recordMeta) {
                val lw = (meta.right - meta.left).coerceAtLeast(0)
                val lh = (meta.bottom - meta.top).coerceAtLeast(0)
                val pixelCount = lw * lh
                val rPlane = ByteArray(pixelCount)
                val gPlane = ByteArray(pixelCount)
                val bPlane = ByteArray(pixelCount)
                val aPlane = ByteArray(pixelCount) { 0xFF.toByte() }
                for ((chId, chLen) in meta.channelMeta) {
                    val startPos = buf.position()
                    val comp = buf.readUShort()
                    val payloadLen = chLen - 2
                    val decoded = decodeSingleChannel(buf, comp, lw, lh, payloadLen)
                    when (chId) {
                        0 -> decoded.copyInto(rPlane)
                        1 -> decoded.copyInto(gPlane)
                        2 -> decoded.copyInto(bPlane)
                        -1 -> decoded.copyInto(aPlane)
                    }
                    buf.position(startPos + chLen)
                }
                val argb = IntArray(pixelCount) { i ->
                    val a = aPlane[i].toInt() and 0xFF
                    val r = rPlane[i].toInt() and 0xFF
                    val g = gPlane[i].toInt() and 0xFF
                    val b = bPlane[i].toInt() and 0xFF
                    (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                parsedLayers.add(
                    PhotoPsdInspectedLayer(
                        name = meta.name,
                        top = meta.top,
                        left = meta.left,
                        bottom = meta.bottom,
                        right = meta.right,
                        channelCount = meta.channelMeta.size,
                        opacity = meta.opacity,
                        blendKey = meta.blendKey,
                        visible = meta.visible,
                        pixels = argb,
                    ),
                )
            }
        }
        buf.position(layerInfoEnd)
    }
    buf.position(layerSectionEnd)

    // Image Data Section (合成フラット画像)
    val mergedCompression = buf.readUShort()
    val mergedPixels = decodePlanarImageSection(buf, mergedCompression, width, height, channels)

    return PhotoPsdInspection(
        header = header,
        colorModeDataLength = colorModeLen,
        imageResourcesLength = imageResourcesLen,
        layerCount = reportedLayerCount,
        layers = parsedLayers,
        mergedCompression = mergedCompression,
        mergedPixels = mergedPixels,
    )
}

private data class ParsedLayerRecordMeta(
    val name: String,
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val channelMeta: List<Pair<Int, Int>>,
    val opacity: Int,
    val blendKey: String,
    val visible: Boolean,
)

private fun buildLayerAndMaskSection(
    layers: List<PhotoPsdLayer>,
    compression: PhotoPsdCompression,
    includeAlpha: Boolean,
): ByteArray {
    val section = ByteArrayOutputStream()
    if (layers.isEmpty()) {
        section.writeIntBE(0) // Layer info length = 0
        section.writeIntBE(0) // Global layer mask info length = 0
        return section.toByteArray()
    }

    val channelIds = if (includeAlpha) intArrayOf(-1, 0, 1, 2) else intArrayOf(0, 1, 2)
    val encodedChannelsPerLayer = layers.map { layer ->
        channelIds.map { chId ->
            chId to encodeLayerChannelData(layer, chId, compression)
        }
    }

    val layerInfo = ByteArrayOutputStream()
    // 合成画像がアルファチャンネルを含む場合、Photoshop 仕様に従い負のレイヤー数とする
    val signedCount = if (includeAlpha) -layers.size else layers.size
    layerInfo.writeShortBE(signedCount)

    layers.forEachIndexed { idx, layer ->
        val encodedChannels = encodedChannelsPerLayer[idx]
        layerInfo.writeIntBE(layer.top)
        layerInfo.writeIntBE(layer.left)
        layerInfo.writeIntBE(layer.bottom)
        layerInfo.writeIntBE(layer.right)
        layerInfo.writeShortBE(encodedChannels.size)
        for ((chId, chBytes) in encodedChannels) {
            layerInfo.writeShortBE(chId)
            layerInfo.writeIntBE(chBytes.size)
        }
        layerInfo.writeAscii(PSD_BLEND_SIGNATURE, 4)
        layerInfo.writeAscii(photoBlendModeToPsdKey(layer.blendMode), 4)
        layerInfo.write(layer.opacity.coerceIn(0, 255))
        layerInfo.write(0) // Clipping: base
        layerInfo.write(if (layer.visible) 0x00 else 0x02) // bit 1 = 1 で非表示
        layerInfo.write(0) // Filler

        val extra = ByteArrayOutputStream()
        extra.writeIntBE(0) // Layer mask data length
        extra.writeIntBE(0) // Blending ranges data length
        val rawName = layer.name.toByteArray(StandardCharsets.UTF_8)
        val clippedLen = rawName.size.coerceAtMost(255)
        extra.write(clippedLen)
        extra.write(rawName, 0, clippedLen)
        val totalNameBytes = 1 + clippedLen
        val pad = (4 - (totalNameBytes % 4)) % 4
        extra.writeZeros(pad)

        val extraBytes = extra.toByteArray()
        layerInfo.writeIntBE(extraBytes.size)
        layerInfo.write(extraBytes)
    }

    for (encodedChannels in encodedChannelsPerLayer) {
        for ((_, chBytes) in encodedChannels) {
            layerInfo.write(chBytes)
        }
    }

    // Layer Info Length は2バイト境界に揃える
    if (layerInfo.size() % 2 != 0) {
        layerInfo.write(0)
    }

    val layerInfoBytes = layerInfo.toByteArray()
    section.writeIntBE(layerInfoBytes.size)
    section.write(layerInfoBytes)
    section.writeIntBE(0) // Global layer mask info length = 0
    return section.toByteArray()
}

private fun encodeLayerChannelData(
    layer: PhotoPsdLayer,
    channelId: Int,
    compression: PhotoPsdCompression,
): ByteArray {
    val w = layer.width
    val h = layer.height
    val out = ByteArrayOutputStream(2 + w * h)
    out.writeShortBE(compression.code)
    if (w == 0 || h == 0) return out.toByteArray()

    if (compression == PhotoPsdCompression.RlePackBits) {
        EssentialCore.psdEncodePackBitsPlanes(layer.pixels, w, h, intArrayOf(channelId))?.let { nativeRle ->
            out.write(nativeRle)
            return out.toByteArray()
        }
    }

    val plane = extractChannelPlane(layer.pixels, channelId)
    if (compression == PhotoPsdCompression.Raw) {
        out.write(plane)
    } else {
        val compressedRows = ArrayList<ByteArray>(h)
        for (y in 0 until h) {
            compressedRows.add(packBitsEncodeRow(plane, y * w, w))
        }
        for (row in compressedRows) {
            out.writeShortBE(row.size)
        }
        for (row in compressedRows) {
            out.write(row)
        }
    }
    return out.toByteArray()
}

private fun writePlanarImageSection(
    out: ByteArrayOutputStream,
    pixels: IntArray,
    width: Int,
    height: Int,
    channelIds: IntArray,
    compression: PhotoPsdCompression,
) {
    out.writeShortBE(compression.code)
    if (compression == PhotoPsdCompression.RlePackBits) {
        EssentialCore.psdEncodePackBitsPlanes(pixels, width, height, channelIds)?.let { nativeRle ->
            out.write(nativeRle)
            return
        }
    }
    val planes = channelIds.map { extractChannelPlane(pixels, it) }
    if (compression == PhotoPsdCompression.Raw) {
        for (plane in planes) {
            out.write(plane)
        }
        return
    }

    val allRows = ArrayList<ByteArray>(planes.size * height)
    for (plane in planes) {
        for (y in 0 until height) {
            allRows.add(packBitsEncodeRow(plane, y * width, width))
        }
    }
    for (row in allRows) {
        out.writeShortBE(row.size)
    }
    for (row in allRows) {
        out.write(row)
    }
}

private fun extractChannelPlane(pixels: IntArray, channelId: Int): ByteArray {
    val shift = when (channelId) {
        -1 -> 24
        0 -> 16
        1 -> 8
        2 -> 0
        else -> error("未対応のチャンネルIDです: $channelId")
    }
    return ByteArray(pixels.size) { i -> ((pixels[i] ushr shift) and 0xFF).toByte() }
}

private fun decodeSingleChannel(
    buf: ByteBuffer,
    compression: Int,
    width: Int,
    height: Int,
    payloadLen: Int,
): ByteArray {
    val count = width * height
    if (count == 0) {
        buf.position(buf.position() + payloadLen)
        return ByteArray(0)
    }
    return when (compression) {
        0 -> {
            require(payloadLen >= count) { "Rawチャンネルデータが不足しています" }
            ByteArray(count).also { buf.get(it) }
        }
        1 -> {
            val rowLengths = IntArray(height) { buf.readUShort() }
            val out = ByteArray(count)
            for (y in 0 until height) {
                val compressed = ByteArray(rowLengths[y])
                buf.get(compressed)
                packBitsDecodeRow(compressed, out, y * width, width)
            }
            out
        }
        else -> error("未対応のPSD圧縮形式です: $compression")
    }
}

private fun decodePlanarImageSection(
    buf: ByteBuffer,
    compression: Int,
    width: Int,
    height: Int,
    channels: Int,
): IntArray {
    val count = width * height
    val planes = Array(channels) { ByteArray(count) }
    when (compression) {
        0 -> {
            for (c in 0 until channels) {
                buf.get(planes[c])
            }
        }
        1 -> {
            val rowLengths = IntArray(channels * height) { buf.readUShort() }
            var rowIdx = 0
            for (c in 0 until channels) {
                for (y in 0 until height) {
                    val compressed = ByteArray(rowLengths[rowIdx++])
                    buf.get(compressed)
                    packBitsDecodeRow(compressed, planes[c], y * width, width)
                }
            }
        }
        else -> error("未対応のPSD合成画像圧縮形式です: $compression")
    }
    return IntArray(count) { i ->
        val r = planes[0][i].toInt() and 0xFF
        val g = if (channels >= 2) planes[1][i].toInt() and 0xFF else r
        val b = if (channels >= 3) planes[2][i].toInt() and 0xFF else r
        val a = if (channels >= 4) planes[3][i].toInt() and 0xFF else 0xFF
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * Apple / Adobe PackBits RLE 1行エンコード。
 */
internal fun packBitsEncodeRow(src: ByteArray, offset: Int, length: Int): ByteArray {
    if (length == 0) return ByteArray(0)
    val out = ByteArrayOutputStream(length + (length / 128) + 2)
    var i = 0
    while (i < length) {
        val current = src[offset + i]
        var run = 1
        while (i + run < length && run < 128 && src[offset + i + run] == current) {
            run++
        }
        if (run >= 3) {
            out.write((1 - run) and 0xFF)
            out.write(current.toInt() and 0xFF)
            i += run
        } else {
            val litStart = i
            var litLen = 0
            while (i + litLen < length && litLen < 128) {
                val b = src[offset + i + litLen]
                var repeat = 1
                while (i + litLen + repeat < length && repeat < 3 && src[offset + i + litLen + repeat] == b) {
                    repeat++
                }
                if (repeat >= 3 && litLen > 0) break
                if (repeat >= 3 && litLen == 0) break
                litLen++
            }
            if (litLen == 0) litLen = 1
            out.write((litLen - 1) and 0xFF)
            out.write(src, offset + litStart, litLen)
            i += litLen
        }
    }
    return out.toByteArray()
}

/**
 * Apple / Adobe PackBits RLE 1行デコード。
 */
internal fun packBitsDecodeRow(compressed: ByteArray, dst: ByteArray, dstOffset: Int, rowWidth: Int) {
    var srcIdx = 0
    var outIdx = 0
    while (srcIdx < compressed.size && outIdx < rowWidth) {
        val header = compressed[srcIdx++].toInt().toByte().toInt()
        when {
            header >= 0 -> {
                val count = header + 1
                val copyCount = minOf(count, rowWidth - outIdx, compressed.size - srcIdx)
                System.arraycopy(compressed, srcIdx, dst, dstOffset + outIdx, copyCount)
                srcIdx += count
                outIdx += copyCount
            }
            header >= -127 -> {
                val count = 1 - header
                if (srcIdx >= compressed.size) break
                val value = compressed[srcIdx++]
                val fillCount = minOf(count, rowWidth - outIdx)
                for (k in 0 until fillCount) {
                    dst[dstOffset + outIdx + k] = value
                }
                outIdx += fillCount
            }
            else -> {
                // -128 は no-op
            }
        }
    }
    require(outIdx == rowWidth) { "PackBits展開サイズが一致しません: expected=$rowWidth, actual=$outIdx" }
}

private fun ByteArrayOutputStream.writeAscii(text: String, fixedLength: Int) {
    val bytes = text.toByteArray(StandardCharsets.US_ASCII)
    require(bytes.size == fixedLength) { "ASCII固定長が一致しません: '$text' != $fixedLength" }
    write(bytes)
}

private fun ByteArrayOutputStream.writeShortBE(value: Int) {
    write((value ushr 8) and 0xFF)
    write(value and 0xFF)
}

private fun ByteArrayOutputStream.writeIntBE(value: Int) {
    write((value ushr 24) and 0xFF)
    write((value ushr 16) and 0xFF)
    write((value ushr 8) and 0xFF)
    write(value and 0xFF)
}

private fun ByteArrayOutputStream.writeZeros(count: Int) {
    repeat(count) { write(0) }
}

private fun ByteBuffer.readAscii(length: Int): String {
    val bytes = ByteArray(length)
    get(bytes)
    return String(bytes, StandardCharsets.US_ASCII)
}

private fun ByteBuffer.readShort(): Short = short

private fun ByteBuffer.readInt(): Int = int

private fun ByteBuffer.readUShort(): Int = short.toInt() and 0xFFFF

private fun ByteBuffer.readUByte(): Int = get().toInt() and 0xFF
