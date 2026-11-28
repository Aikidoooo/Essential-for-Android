package jp.essential.app.feature.fastedit

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import jp.essential.app.feature.files.mediaInferenceOptions
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.roundToInt

private const val filmLocalCutoutDirectory = "film-cutout-model"
private const val filmLocalCutoutAsset = "u2netp.onnx.bin"

internal fun hasFilmLocalCutoutModel(context: Context): Boolean =
    File(context.filesDir, "$filmLocalCutoutDirectory/u2netp.onnx").isFile ||
        filmLocalCutoutAsset in context.assets.list(filmLocalCutoutDirectory).orEmpty()

/** 検証用の内部ファイルまたは明示的に収録されたモデルを使う。 */
internal suspend fun <T> withFilmLocalCutout(context: Context, block: suspend (suspend (Bitmap) -> Bitmap) -> T): T {
    val model = File(context.filesDir, "$filmLocalCutoutDirectory/u2netp.onnx")
    val data = if (model.isFile) {
        check(model.length() == 4_574_861L) { "背景除去モデルのサイズが一致しません" }
        model.readBytes()
    } else {
        context.assets.open("$filmLocalCutoutDirectory/$filmLocalCutoutAsset").use { it.readBytes() }
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    check(digest == "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8") {
        "背景除去モデルを確認できませんでした"
    }
    val environment = OrtEnvironment.getEnvironment()
    val edge = 320
    val plane = edge * edge
    val pixels = IntArray(plane)
    val values = FloatArray(plane * 3)
    val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    return mediaInferenceOptions().use { options ->
        environment.createSession(data, options).use { session ->
            val inputName = session.inputNames.single()
            val outputName = "1959"
            // 固定版ONNXの融合マスクだけを取得する。
            block { source ->
                val resized = Bitmap.createScaledBitmap(source, edge, edge, true)
                try {
                    resized.getPixels(pixels, 0, edge, 0, 0, edge, edge)
                } finally {
                    if (resized !== source) resized.recycle()
                }
                for (i in pixels.indices) {
                    val color = pixels[i]
                    values[i] = (Color.red(color) / 255f - .485f) / .229f
                    values[plane + i] = (Color.green(color) / 255f - .456f) / .224f
                    values[2 * plane + i] = (Color.blue(color) / 255f - .406f) / .225f
                }
                OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), longArrayOf(1, 3, 320, 320)).use { input ->
                    session.run(mapOf(inputName to input), setOf(outputName)).use { result ->
                        val output = result[0] as OnnxTensor
                        check(output.info.shape.contentEquals(longArrayOf(1, 1, 320, 320)))
                        val alpha = output.floatBuffer
                        for (i in pixels.indices) {
                            pixels[i] = (alpha.get().coerceIn(0f, 1f) * 255).roundToInt() shl 24
                        }
                    }
                }
                val mask = Bitmap.createBitmap(pixels, edge, edge, Bitmap.Config.ARGB_8888)
                try {
                    val result = source.copy(Bitmap.Config.ARGB_8888, true).apply { setHasAlpha(true) }
                    try {
                        Canvas(result).drawBitmap(mask, null, Rect(0, 0, source.width, source.height), maskPaint)
                        result
                    } catch (error: Throwable) {
                        result.recycle()
                        throw error
                    }
                } finally {
                    mask.recycle()
                }
            }
        }
    }
}
