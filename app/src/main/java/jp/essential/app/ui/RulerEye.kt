package jp.essential.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 描画資源を保持し、眼の開閉と赤い虹彩の視線移動を行う。 */
internal class RulerEye {
    private val aperture = Path()
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC9C1.toInt() }
    private val irisRect = RectF()
    private val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()
    // 毎フレームの RadialGradient.setLocalMatrix と 32 本 drawLine を避けるため、虹彩を 1 回だけ焼く。
    private val irisBitmap: Bitmap by lazy {
        val size = 256
        val half = size / 2f
        val r = half * 0.96f
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
            val c = Canvas(bmp)
            val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    half, half, r,
                    intArrayOf(0xFFFFF0DA.toInt(), 0xFFFF313B.toInt(), 0xFF9C001C.toInt(), 0xFF300714.toInt()),
                    floatArrayOf(0f, .14f, .62f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            c.drawCircle(half, half, r, gradPaint)
            val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF660D24.toInt()
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = (r * .014f).coerceAtLeast(1.2f)
            }
            val innerR = r * .26f
            val outerR = r * .94f
            for (rayIndex in 0 until 32) {
                val angle = rayIndex * (2 * PI / 32).toFloat()
                val ca = cos(angle)
                val sa = sin(angle)
                c.drawLine(half + ca * innerR, half + sa * innerR, half + ca * outerR, half + sa * outerR, rayPaint)
            }
            val glint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFDFCA.toInt() }
            c.drawCircle(half, half, r * .10f, glint)
            c.drawRect(half - r * .025f, half - r * .48f, half + r * .025f, half + r * .48f, glint)
            c.drawRect(half - r * .40f, half - r * .025f, half + r * .40f, half + r * .025f, glint)
        }
    }
    // GIFの視線パターン（左→中央→右→やや右→左寄り）を5秒周期で滑らかに往復する。
    private val gazeX = floatArrayOf(-.78f, .05f, .78f, .38f, -.42f)
    private val gazeY = floatArrayOf(-.08f, .10f, -.05f, .14f, -.12f)

    fun draw(
        canvas: Canvas,
        artwork: Bitmap,
        centerX: Float,
        centerY: Float,
        width: Float,
        blinkPhase: Float,
        gazePhase: Float,
        dark: Boolean,
    ) {
        val height = width * artwork.height / artwork.width
        val openness = rulerEyeOpenness(blinkPhase)
        val openHeight = (height * openness).coerceAtLeast(1f)
        val halfW = width * 0.5f
        val halfH = openHeight * 0.5f

        // 非等方スケール下での clipPath・Stroke 描画は HWUI/Skia のネスト描画層で
        // 他レイヤー（下部タブアイコン等）の線消失やアーティファクトを招くため、
        // すべてのジオメトリを等方ピクセル座標で直接構築する。
        val saveCount = canvas.save()
        try {
            canvas.translate(centerX, centerY)

            // 瞼内の開口パス（幅40%・高さ40%相当のアーモンド形状）を実寸ピクセルで生成。
            val eyeHalfW = width * 0.20f
            val eyeCtrlX = width * 0.10f
            val eyeCtrlY = openHeight * 0.20f
            aperture.reset()
            aperture.moveTo(-eyeHalfW, 0f)
            aperture.cubicTo(-eyeCtrlX, -eyeCtrlY, eyeCtrlX, -eyeCtrlY, eyeHalfW, 0f)
            aperture.cubicTo(eyeCtrlX, eyeCtrlY, -eyeCtrlX, eyeCtrlY, -eyeHalfW, 0f)
            aperture.close()

            white.alpha = if (dark) 195 else 165
            canvas.drawPath(aperture, white)

            // 閉じかけ〜閉眼時（openness <= 0.12f）は虹彩が極薄になり見えないためスキップする。
            if (openness > 0.12f) {
                val position = (gazePhase * 5f).coerceAtMost(4.99999f)
                val index = position.toInt()
                val previous = (index + 4) % 5
                val progress = ((position - index) / .55f).coerceIn(0f, 1f)
                val eased = progress * progress * (3f - 2f * progress)
                val driftAngle = gazePhase * (4 * PI).toFloat()
                val x = gazeX[previous] + (gazeX[index] - gazeX[previous]) * eased + sin(driftAngle) * .024f
                val y = gazeY[previous] + (gazeY[index] - gazeY[previous]) * eased + cos(driftAngle) * .018f
                val irisPulse = 1f + .024f * sin(gazePhase * (2 * PI).toFloat())

                val irisCx = x * width * .043f
                val irisCy = y * openHeight * .016f
                val irisRadius = (width * .066f * irisPulse).coerceAtLeast(1f)

                val clipSave = canvas.save()
                try {
                    canvas.clipPath(aperture)
                    irisRect.set(irisCx - irisRadius, irisCy - irisRadius, irisCx + irisRadius, irisCy + irisRadius)
                    canvas.drawBitmap(irisBitmap, null, irisRect, irisPaint)
                } finally {
                    canvas.restoreToCount(clipSave)
                }
            }

            destination.set(-halfW, -halfH, halfW, halfH)
            framePaint.alpha = if (dark) 225 else 190
            canvas.drawBitmap(artwork, null, destination, framePaint)
        } finally {
            canvas.restoreToCount(saveCount)
        }
    }
}

/** 5秒周期の末尾約320msだけ閉じて開く。閉じ切った瞬間も輪郭を残す。 */
internal fun rulerEyeOpenness(phase: Float): Float {
    if (phase < .936f) return 1f
    val progress = ((phase - .936f) / .064f).coerceIn(0f, 1f)
    return (1f - sin(progress * PI).toFloat()).coerceAtLeast(.035f)
}
