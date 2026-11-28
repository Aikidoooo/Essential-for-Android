package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.floor
import kotlin.math.roundToInt

/** 共通補正後の同じ画素から被写体／背景を作り、柔らかいマスク境界も一度だけ合成する。 */
internal suspend fun applyPhotoRegionalColor(bitmap: Bitmap, document: PhotoDocument, mask: Bitmap?,
    subjectMatrix: ColorMatrix, backgroundMatrix: ColorMatrix) {
    val globalTone = PhotoToneMapping(document.all)
    val subjectTone = PhotoToneMapping(document.subject)
    val backgroundTone = PhotoToneMapping(document.background)
    val hasSubject = document.subject != PhotoAdjustments()
    val hasBackground = document.background != PhotoAdjustments()
    require(!(hasSubject || hasBackground) || document.selection != null || mask != null) { "先に被写体または領域を選択してください" }
    val width = bitmap.width
    val pixels = IntArray(width)
    val upper = IntArray(mask?.width ?: 0)
    val lower = IntArray(upper.size)
    val sourceX = FloatArray(width) { ((it + .5f) * upper.size / width - .5f).coerceIn(0f, (upper.size - 1).coerceAtLeast(0).toFloat()) }
    fun transformed(pixel: Int, matrix: FloatArray, tone: PhotoToneMapping): Int {
        val r = pixel ushr 16 and 255; val g = pixel ushr 8 and 255; val b = pixel and 255
        fun channel(i: Int) = (matrix[i] * r + matrix[i + 1] * g + matrix[i + 2] * b + matrix[i + 4]).roundToInt().coerceIn(0, 255)
        return tone.apply((pixel and -0x1000000) or (channel(0) shl 16) or (channel(5) shl 8) or channel(10))
    }
    for (y in 0 until bitmap.height) {
        currentCoroutineContext().ensureActive()
        bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
        var blendY = 0f
        if (mask != null && document.selection == null && (hasSubject || hasBackground)) {
            val sourceY = ((y + .5f) * mask.height / bitmap.height - .5f).coerceIn(0f, (mask.height - 1).toFloat())
            val top = floor(sourceY).toInt(); blendY = sourceY - top
            mask.getPixels(upper, 0, mask.width, 0, top, mask.width, 1)
            mask.getPixels(lower, 0, mask.width, 0, (top + 1).coerceAtMost(mask.height - 1), mask.width, 1)
        }
        for (x in pixels.indices) {
            val global = globalTone.apply(pixels[x])
            if (!hasSubject && !hasBackground) { pixels[x] = photoGrainPixel(global,x,y,document.all.grain,size=document.all.effects.grainSize,roughness=document.all.effects.grainRoughness); continue }
            val selection = document.selection
            val weight = if (selection != null) {
                val u = (x + .5f) / width; val v = (y + .5f) / bitmap.height
                if (u >= selection.left && u < selection.right && v >= selection.top && v < selection.bottom) 1f else 0f
            } else {
                val left = sourceX[x].toInt(); val right = (left + 1).coerceAtMost(upper.lastIndex); val blendX = sourceX[x] - left
                val a = (upper[left] ushr 24) * (1f - blendX) + (upper[right] ushr 24) * blendX
                val b = (lower[left] ushr 24) * (1f - blendX) + (lower[right] ushr 24) * blendX
                (a * (1f - blendY) + b * blendY) / 255f
            }
            val subject = if (hasSubject && weight > 0f) photoGrainPixel(transformed(global, subjectMatrix.array, subjectTone),x,y,document.subject.grain,0x51ED,document.subject.effects.grainSize,document.subject.effects.grainRoughness) else global
            val background = if (hasBackground && weight < 1f) photoGrainPixel(transformed(global, backgroundMatrix.array, backgroundTone),x,y,document.background.grain,0xBACC,document.background.effects.grainSize,document.background.effects.grainRoughness) else global
            fun channel(shift: Int) = (((subject ushr shift and 255) * weight) + (background ushr shift and 255) * (1f - weight)).roundToInt()
            pixels[x] = photoGrainPixel((global and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0),x,y,document.all.grain,size=document.all.effects.grainSize,roughness=document.all.effects.grainRoughness)
        }
        bitmap.setPixels(pixels, 0, width, 0, y, width, 1)
    }
}
