package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tan

private const val PHOTO_STRAIGHTEN_SAMPLE_SIZE = 512
private const val PHOTO_STRAIGHTEN_ANGLE_LIMIT = 15.0
private const val PHOTO_STRAIGHTEN_ANGLE_STEP = 0.5

/** 画像を縮小してから現在の切り抜きと反転を反映し、水平線の角度を調べる。 */
internal fun photoAutoStraightenCorrection(source: Bitmap, document: PhotoDocument): Float? {
    val scale = minOf(1f, PHOTO_STRAIGHTEN_SAMPLE_SIZE.toFloat() / max(source.width, source.height))
    val width = (source.width * scale).roundToInt().coerceAtLeast(1)
    val height = (source.height * scale).roundToInt().coerceAtLeast(1)
    var sample: Bitmap? = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        Canvas(sample!!).drawBitmap(source, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        val oriented = transformPhotoBitmap(sample!!, document.copy(straighten = 0f, rotation = 0))
        sample = null
        try {
            val pixels = IntArray(oriented.width * oriented.height)
            oriented.getPixels(pixels, 0, oriented.width, 0, 0, oriented.width, oriented.height)
            return photoAutoStraightenCorrection(oriented.width, oriented.height, pixels, document.mirror, document.flip)
        } finally {
            oriented.recycle()
        }
    } finally {
        sample?.takeUnless { it.isRecycled }?.recycle()
    }
}

/** Sobel境界のうち水平に近い線をHough投票し、強い線がある場合だけ補正角を返す。 */
internal fun photoAutoStraightenCorrection(width: Int, height: Int, pixels: IntArray, mirror: Boolean = false, flip: Boolean = false): Float? {
    if (width < 32 || height < 32 || pixels.size != width * height) return null
    val gray = IntArray(pixels.size) { index ->
        val color = pixels[index]
        val red = color ushr 16 and 255
        val green = color ushr 8 and 255
        val blue = color and 255
        (red * 77 + green * 150 + blue * 29) shr 8
    }
    val angleCount = (PHOTO_STRAIGHTEN_ANGLE_LIMIT * 2 / PHOTO_STRAIGHTEN_ANGLE_STEP).roundToInt() + 1
    val centerX = (width - 1) / 2.0
    val margin = ceil(centerX * tan(Math.toRadians(PHOTO_STRAIGHTEN_ANGLE_LIMIT))).toInt() + 2
    val interceptCount = height + margin * 2 + 1
    val accumulator = IntArray(angleCount * interceptCount)
    val slopes = DoubleArray(angleCount) { index ->
        tan(Math.toRadians(-PHOTO_STRAIGHTEN_ANGLE_LIMIT + index * PHOTO_STRAIGHTEN_ANGLE_STEP))
    }
    var edgeCount = 0
    for (y in 1 until height - 1) {
        val row = y * width
        for (x in 1 until width - 1) {
            val top = row - width + x
            val middle = row + x
            val bottom = row + width + x
            val gx = -gray[top - 1] + gray[top + 1] - 2 * gray[middle - 1] + 2 * gray[middle + 1] -
                gray[bottom - 1] + gray[bottom + 1]
            val gy = -gray[top - 1] - 2 * gray[top] - gray[top + 1] +
                gray[bottom - 1] + 2 * gray[bottom] + gray[bottom + 1]
            if (gx * gx + gy * gy < 160 * 160 || abs(gx) * 100 > abs(gy) * 27) continue
            edgeCount++
            val centeredX = x - centerX
            for (angleIndex in slopes.indices) {
                val intercept = (y - slopes[angleIndex] * centeredX).roundToInt() + margin
                if (intercept in 0 until interceptCount) accumulator[angleIndex * interceptCount + intercept]++
            }
        }
    }
    if (edgeCount == 0) return null

    val anglePeaks = IntArray(angleCount)
    var bestAngleIndex = 0
    var strongestLine = 0
    for (angleIndex in 0 until angleCount) {
        val start = angleIndex * interceptCount
        var strongestAtAngle = 0
        for (intercept in 0 until interceptCount) strongestAtAngle = max(strongestAtAngle, accumulator[start + intercept])
        anglePeaks[angleIndex] = strongestAtAngle
        if (strongestAtAngle > strongestLine) {
            strongestLine = strongestAtAngle
            bestAngleIndex = angleIndex
        }
    }
    val minimumSupport = max(24, max(minOf(width, height) * 8 / 100, edgeCount * 15 / 1000))
    if (strongestLine < minimumSupport) return null

    val left = anglePeaks.getOrElse(bestAngleIndex - 1) { strongestLine }
    val right = anglePeaks.getOrElse(bestAngleIndex + 1) { strongestLine }
    val curvature = left - 2f * strongestLine + right
    val subStep = if (curvature == 0f) 0f else (.5f * (left - right) / curvature).coerceIn(-.5f, .5f)
    val lineAngle = -PHOTO_STRAIGHTEN_ANGLE_LIMIT + (bestAngleIndex + subStep) * PHOTO_STRAIGHTEN_ANGLE_STEP
    val correction = if (mirror xor flip) lineAngle else -lineAngle
    return correction.toFloat().coerceIn(-15f, 15f)
}
