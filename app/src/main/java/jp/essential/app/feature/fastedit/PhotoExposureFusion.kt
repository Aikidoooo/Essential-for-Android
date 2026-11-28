package jp.essential.app.feature.fastedit

import kotlin.math.pow
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.nio.ByteBuffer
import java.nio.ByteOrder
import jp.essential.app.core.EssentialCore

/** 基準露出に対するEV差と、同じ寸法のsRGB画素。 */
internal data class PhotoBracketFrame(val exposureEv: Float, val pixels: IntArray)

private val bracketLinearValues = FloatArray(256) { sample ->
    val normalized = sample / 255f
    if (normalized <= .04045f) normalized / 12.92f
    else ((normalized + .055f) / 1.055f).pow(2.4f)
}

private data class BracketShift(val x: Int = 0, val y: Int = 0, val angleDeg: Float = 0f)

/** 両露出で測れる色が一致しない場合は、基準画像と別の被写体が写っているとみなす。 */
private fun bracketPixelMatches(reference: Int, candidate: Int, gain: Float): Boolean {
    for (shift in 0..16 step 8) {
        val a = (reference ushr shift) and 255
        val b = (candidate ushr shift) and 255
        if (a !in 5..248 || b !in 5..248) continue
        val anchor = bracketLinearValues[a]
        val other = bracketLinearValues[b] * gain
        if (abs(anchor - other) > maxOf(.018f, .28f * maxOf(anchor, other))) return false
    }
    return true
}

private fun bracketLuminance(pixel: Int): Float {
    val red = (pixel ushr 16) and 255
    val green = (pixel ushr 8) and 255
    val blue = pixel and 255
    if (maxOf(red, green, blue) > 248 || maxOf(red, green, blue) < 5) return -1f
    return .2126f * bracketLinearValues[red] + .7152f * bracketLinearValues[green] + .0722f * bracketLinearValues[blue]
}

/** 飽和画素を除外し、中央の共通範囲で露出補正後の輝度差を比較する（平行移動＋小角度回転対応）。 */
private fun alignBracketFrame(
    reference: IntArray, candidate: IntArray, width: Int, height: Int, margin: Int, gain: Float,
    maximumRotationDeg: Float = 0f,
): BracketShift {
    if (margin == 0 && maximumRotationDeg <= 0f) return BracketShift()
    val step = maxOf(1, maxOf(width, height) / 64)
    val rotMargin = if (maximumRotationDeg > 0f) {
        val rad = Math.toRadians(maximumRotationDeg.toDouble())
        (maxOf(width, height) * 0.5 * sin(rad)).roundToInt() + 1
    } else 0
    val safeMargin = (margin + rotMargin).coerceAtMost((minOf(width, height) - 1) / 3)
    val anchors = buildList {
        for (y in safeMargin until height - safeMargin step step) {
            for (x in safeMargin until width - safeMargin step step) {
                val index = y * width + x
                val light = bracketLuminance(reference[index])
                if (light >= 0f) add(Triple(x, y, light))
            }
        }
    }
    if (anchors.size < 12) return BracketShift()
    val cx = (width - 1) * 0.5f
    val cy = (height - 1) * 0.5f
    val angles = if (maximumRotationDeg > 0f) {
        val steps = (maximumRotationDeg * 2f).roundToInt().coerceAtLeast(1)
        (-steps..steps).map { it * 0.5f }
    } else listOf(0f)

    var best = BracketShift()
    var bestError = Float.POSITIVE_INFINITY
    for (angle in angles) {
        val rad = Math.toRadians(angle.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        for (dy in -margin..margin) {
            for (dx in -margin..margin) {
                var error = 0f
                var count = 0
                for ((ax, ay, light) in anchors) {
                    val rx = ax - cx
                    val ry = ay - cy
                    val sx = (rx * cosA - ry * sinA + cx + dx).roundToInt()
                    val sy = (rx * sinA + ry * cosA + cy + dy).roundToInt()
                    if (sx !in 0 until width || sy !in 0 until height) continue
                    val other = bracketLuminance(candidate[sy * width + sx])
                    if (other < 0f) continue
                    val normalized = other * gain
                    error += abs(light - normalized) / (.01f + light + normalized)
                    count++
                }
                if (count < maxOf(12, anchors.size / 2)) continue
                val mean = error / count
                val dist = abs(dx) + abs(dy) + abs(angle)
                val bestDist = abs(best.x) + abs(best.y) + abs(best.angleDeg)
                if (mean < bestError || (mean == bestError && dist < bestDist)) {
                    best = BracketShift(dx, dy, angle)
                    bestError = mean
                }
            }
        }
    }
    return best
}

/** 露出を基準に戻してから合成する。出力は1.0を超えられる線形RGB。 */
internal fun fusePhotoExposureBracket(
    frames: List<PhotoBracketFrame>, width: Int = frames.firstOrNull()?.pixels?.size ?: 0, maximumShift: Int = 0,
    suppressGhosting: Boolean = true, maximumRotationDeg: Float = 0f,
): FloatArray {
    require(frames.size >= 2 && frames.map { it.exposureEv }.distinct().size == frames.size)
    val pixelCount = frames.first().pixels.size
    require(pixelCount in 1..Int.MAX_VALUE / 3)
    require(frames.all { it.pixels.size == pixelCount && it.exposureEv in -10f..10f })
    require(width > 0 && pixelCount % width == 0 && maximumShift in 0..32 && maximumRotationDeg in 0f..5f)
    val height = pixelCount / width
    val canPackFlatPixels = pixelCount.toLong() * frames.size <= Int.MAX_VALUE
    if (EssentialCore.isAvailable && canPackFlatPixels) {
        val flatPixels = IntArray(pixelCount * frames.size)
        val exposures = FloatArray(frames.size)
        for (i in frames.indices) {
            System.arraycopy(frames[i].pixels, 0, flatPixels, i * pixelCount, pixelCount)
            exposures[i] = frames[i].exposureEv
        }
        val rustOut = FloatArray(pixelCount * 3)
        if (EssentialCore.fuseExposureBracket(flatPixels, exposures, width, height, maximumShift, suppressGhosting, maximumRotationDeg, rustOut)) {
            return rustOut
        }
    }
    val exposureScales = frames.map { 2f.pow(-it.exposureEv) }
    val anchor = frames.indices.minBy { abs(frames[it].exposureEv) }
    val relativeGains = exposureScales.map { it / exposureScales[anchor] }
    val margin = minOf(maximumShift, (minOf(width, height) - 1) / 3)
    val shifts = frames.mapIndexed { index, frame ->
        if (index == anchor) BracketShift()
        else alignBracketFrame(
            frames[anchor].pixels, frame.pixels, width, height, margin,
            relativeGains[index], maximumRotationDeg,
        )
    }
    val cx = (width - 1) * 0.5f
    val cy = (height - 1) * 0.5f
    val cosAngles = FloatArray(frames.size) { cos(Math.toRadians(shifts[it].angleDeg.toDouble())).toFloat() }
    val sinAngles = FloatArray(frames.size) { sin(Math.toRadians(shifts[it].angleDeg.toDouble())).toFloat() }
    val indices = IntArray(frames.size)
    val result = FloatArray(pixelCount * 3)
    for (pixelIndex in 0 until pixelCount) {
        val baseX = pixelIndex % width
        val baseY = pixelIndex / width
        val rx = baseX - cx
        val ry = baseY - cy
        for (frameIndex in frames.indices) {
            val shift = shifts[frameIndex]
            val x = if (shift.angleDeg == 0f) baseX + shift.x
                else (rx * cosAngles[frameIndex] - ry * sinAngles[frameIndex] + cx + shift.x).roundToInt()
            val y = if (shift.angleDeg == 0f) baseY + shift.y
                else (rx * sinAngles[frameIndex] + ry * cosAngles[frameIndex] + cy + shift.y).roundToInt()
            val sourceIndex = if (x in 0 until width && y in 0 until height) y * width + x else -1
            indices[frameIndex] = if (!suppressGhosting || sourceIndex < 0 || frameIndex == anchor ||
                bracketPixelMatches(frames[anchor].pixels[pixelIndex], frames[frameIndex].pixels[sourceIndex], relativeGains[frameIndex])
            ) sourceIndex else -1
        }
        for (channel in 0..2) {
            val shift = (2 - channel) * 8
            var weighted = 0f
            var totalWeight = 0f
            var fallback = 0f
            for (frameIndex in frames.indices) {
                val framePixel = indices[frameIndex]
                if (framePixel < 0) continue
                val sample = (frames[frameIndex].pixels[framePixel] ushr shift) and 255
                val linear = bracketLinearValues[sample] * exposureScales[frameIndex]
                val weight = minOf(sample, 255 - sample) / 127f
                weighted += linear * weight
                totalWeight += weight
                // 有効画素がなければ、飽和の下限を最も強く示す露出を使う。全露出が黒なら0を返す。
                if (sample == 255) fallback = maxOf(fallback, linear)
            }
            result[pixelIndex * 3 + channel] = if (totalWeight > 0f) weighted / totalWeight else fallback
        }
    }
    return result
}

/** カメラの露出補正レンジから、HDRブラケット撮影に使う(index, EV差)の組を算出する。 */
internal fun photoHdrBracketExposureIndices(
    range: IntRange,
    stepEv: Float,
    baseIndex: Int,
    deltaEv: Float = 2f,
): List<Pair<Int, Float>> {
    if (stepEv <= 0f || range.first >= range.last) return emptyList()
    val clampedBase = baseIndex.coerceIn(range.first, range.last)
    val stepDelta = kotlin.math.round(deltaEv / stepEv).toInt().coerceAtLeast(1)
    val dark = (clampedBase - stepDelta).coerceIn(range.first, range.last)
    val bright = (clampedBase + stepDelta).coerceIn(range.first, range.last)
    val indices = listOf(dark, clampedBase, bright).distinct()
    if (indices.size < 2) return emptyList()
    return indices.map { idx -> idx to ((idx - clampedBase) * stepEv) }
}

private fun encodeLinearToSrgb8(linear: Float): Int {
    val signal = linear.coerceIn(0f, 1f)
    val encoded = if (signal <= .0031308f) 12.92f * signal else 1.055f * signal.pow(1f / 2.4f) - .055f
    return kotlin.math.round(encoded * 255f).toInt().coerceIn(0, 255)
}

/** 1.0を超える線形HDR画素を輝度ベースの拡張ReinhardトーンマップでsRGB ARGBへ変換する。 */
internal fun toneMapFusedHdrToPixels(linearRgb: FloatArray, pixelCount: Int): IntArray {
    require(pixelCount > 0 && linearRgb.size >= pixelCount * 3)
    if (EssentialCore.isAvailable) {
        val rustPixels = IntArray(pixelCount)
        if (EssentialCore.toneMapHdrPixels(linearRgb, rustPixels)) {
            return rustPixels
        }
    }
    var maxLuminance = 1f
    for (i in 0 until pixelCount) {
        val o = i * 3
        val lum = .2126f * linearRgb[o].coerceAtLeast(0f) +
            .7152f * linearRgb[o + 1].coerceAtLeast(0f) +
            .0722f * linearRgb[o + 2].coerceAtLeast(0f)
        if (lum > maxLuminance) maxLuminance = lum
    }
    val invWhiteSq = 1f / (maxLuminance * maxLuminance)
    val pixels = IntArray(pixelCount)
    for (i in 0 until pixelCount) {
        val o = i * 3
        val r = linearRgb[o].coerceAtLeast(0f)
        val g = linearRgb[o + 1].coerceAtLeast(0f)
        val b = linearRgb[o + 2].coerceAtLeast(0f)
        val lum = .2126f * r + .7152f * g + .0722f * b
        val scale = if (lum > 1e-6f) {
            val mappedLum = (lum * (1f + lum * invWhiteSq)) / (1f + lum)
            mappedLum / lum
        } else 1f
        val sr = encodeLinearToSrgb8(r * scale)
        val sg = encodeLinearToSrgb8(g * scale)
        val sb = encodeLinearToSrgb8(b * scale)
        pixels[i] = (0xFF shl 24) or (sr shl 16) or (sg shl 8) or sb
    }
    return pixels
}

/** 32-bit float線形RGBをIEEE 754浮動小数点Linear DNG（TIFF 6.0 / DNG 1.4）バイナリへ書き出す。 */
internal fun encodeLinearRgbTo32BitDng(linearRgb: FloatArray, width: Int, height: Int): ByteArray {
    require(width > 0 && height > 0 && linearRgb.size >= width * height * 3)
    val entryCount = 13
    val ifdOffset = 8
    val extraOffset = ifdOffset + 2 + entryCount * 12 + 4
    val bitsPerSampleOffset = extraOffset // 3 shorts = 6 bytes
    val sampleFormatOffset = bitsPerSampleOffset + 8 // 3 shorts = 6 bytes (4byte aligned)
    val pixelDataOffset = sampleFormatOffset + 8
    val pixelByteCount = width * height * 3 * 4
    val buffer = ByteBuffer.allocate(pixelDataOffset + pixelByteCount).order(ByteOrder.LITTLE_ENDIAN)

    // TIFF Little-Endian ヘッダー
    buffer.put('I'.code.toByte()).put('I'.code.toByte())
    buffer.putShort(42)
    buffer.putInt(ifdOffset)

    fun putIfdEntry(tag: Int, type: Int, count: Int, valueOrOffset: Int) {
        buffer.putShort(tag.toShort())
        buffer.putShort(type.toShort())
        buffer.putInt(count)
        buffer.putInt(valueOrOffset)
    }

    buffer.putShort(entryCount.toShort())
    // タグは昇順で記述（TIFF 6.0 規約）
    putIfdEntry(254, 4, 1, 0) // NewSubfileType: Full-resolution image
    putIfdEntry(256, 4, 1, width) // ImageWidth
    putIfdEntry(257, 4, 1, height) // ImageLength
    putIfdEntry(258, 3, 3, bitsPerSampleOffset) // BitsPerSample: 32, 32, 32
    putIfdEntry(259, 3, 1, 1) // Compression: None
    putIfdEntry(262, 3, 1, 2) // PhotometricInterpretation: RGB
    putIfdEntry(273, 4, 1, pixelDataOffset) // StripOffsets
    putIfdEntry(277, 3, 1, 3) // SamplesPerPixel: 3
    putIfdEntry(278, 4, 1, height) // RowsPerStrip
    putIfdEntry(279, 4, 1, pixelByteCount) // StripByteCounts
    putIfdEntry(284, 3, 1, 1) // PlanarConfiguration: Chunky
    putIfdEntry(339, 3, 3, sampleFormatOffset) // SampleFormat: IEEE Floating Point (3,3,3)
    putIfdEntry(50706, 1, 4, 0x00000401) // DNGVersion: 1, 4, 0, 0
    buffer.putInt(0) // Next IFD = 0

    // BitsPerSample (32, 32, 32)
    buffer.position(bitsPerSampleOffset)
    buffer.putShort(32).putShort(32).putShort(32)
    // SampleFormat (3=IEEEFP, 3, 3)
    buffer.position(sampleFormatOffset)
    buffer.putShort(3).putShort(3).putShort(3)

    // 32-bit float RGB 画素データ
    buffer.position(pixelDataOffset)
    for (i in 0 until width * height * 3) {
        buffer.putFloat(linearRgb[i])
    }
    return buffer.array()
}

/** encodeLinearRgbTo32BitDng で生成した32-bit float Linear DNGから寸法と線形RGBを復元する。 */
internal fun decodeLinearRgbFrom32BitDng(bytes: ByteArray): Triple<Int, Int, FloatArray>? {
    if (bytes.size < 16 || bytes[0] != 'I'.code.toByte() || bytes[1] != 'I'.code.toByte()) return null
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    if (buf.getShort(2).toInt() != 42) return null
    val ifdOffset = buf.getInt(4)
    if (ifdOffset < 8 || ifdOffset + 2 > bytes.size) return null
    val count = buf.getShort(ifdOffset).toInt() and 0xFFFF
    var width = 0
    var height = 0
    var stripOffset = 0
    var sampleFormatOk = false
    var dngVersion = 0
    for (i in 0 until count) {
        val pos = ifdOffset + 2 + i * 12
        if (pos + 12 > bytes.size) return null
        val tag = buf.getShort(pos).toInt() and 0xFFFF
        val valOrOff = buf.getInt(pos + 8)
        when (tag) {
            256 -> width = valOrOff
            257 -> height = valOrOff
            273 -> stripOffset = valOrOff
            339 -> if (valOrOff + 6 <= bytes.size &&
                buf.getShort(valOrOff).toInt() == 3 &&
                buf.getShort(valOrOff + 2).toInt() == 3 &&
                buf.getShort(valOrOff + 4).toInt() == 3
            ) sampleFormatOk = true
            50706 -> dngVersion = valOrOff
        }
    }
    if (width <= 0 || height <= 0 || !sampleFormatOk || dngVersion != 0x00000401) return null
    val floats = width * height * 3
    if (stripOffset < 0 || stripOffset + floats * 4 > bytes.size) return null
    val out = FloatArray(floats)
    buf.position(stripOffset)
    for (i in 0 until floats) out[i] = buf.float
    return Triple(width, height, out)
}
