package jp.essential.app.feature.fastedit

import android.graphics.Bitmap
import kotlin.math.*

/**
 * ドロップシャドウのレイヤースタイル定義。
 */
internal data class PhotoDropShadowEffect(
    val enabled: Boolean = false,
    val angleDegrees: Float = 120f,
    val distancePx: Float = 12f,
    val blurPx: Float = 16f,
    val opacity: Float = 0.45f,
    val color: Int = 0xFF000000.toInt(),
) {
    init {
        require(angleDegrees.isFinite()) { "角度は有限値で指定してください" }
        require(distancePx.isFinite() && distancePx in 0f..500f) { "距離は0〜500pxで指定してください" }
        require(blurPx.isFinite() && blurPx in 0f..300f) { "ぼかしは0〜300pxで指定してください" }
        require(opacity.isFinite() && opacity in 0f..1f) { "不透明度は0〜1で指定してください" }
    }
}

/**
 * 外側光彩（アウターグロー）のレイヤースタイル定義。
 */
internal data class PhotoOuterGlowEffect(
    val enabled: Boolean = false,
    val blurPx: Float = 18f,
    val spread: Float = 0.2f,
    val opacity: Float = 0.6f,
    val color: Int = 0xFFFFFFFF.toInt(),
) {
    init {
        require(blurPx.isFinite() && blurPx in 0f..300f) { "ぼかしは0〜300pxで指定してください" }
        require(spread.isFinite() && spread in 0f..1f) { "スプレッドは0〜1で指定してください" }
        require(opacity.isFinite() && opacity in 0f..1f) { "不透明度は0〜1で指定してください" }
    }
}

/**
 * 境界線の描画位置。
 */
internal enum class PhotoStrokePosition(val label: String) {
    Outside("外側"),
    Inside("内側"),
    Center("中央"),
}

/**
 * 境界線（ストローク）のレイヤースタイル定義。
 */
internal data class PhotoStrokeEffect(
    val enabled: Boolean = false,
    val widthPx: Float = 4f,
    val position: PhotoStrokePosition = PhotoStrokePosition.Outside,
    val opacity: Float = 1f,
    val color: Int = 0xFFFFFFFF.toInt(),
) {
    init {
        require(widthPx.isFinite() && widthPx in 0f..200f) { "境界線の太さは0〜200pxで指定してください" }
        require(opacity.isFinite() && opacity in 0f..1f) { "不透明度は0〜1で指定してください" }
    }
}

/**
 * カラーオーバーレイのレイヤースタイル定義。
 */
internal data class PhotoColorOverlayEffect(
    val enabled: Boolean = false,
    val color: Int = 0xFF3B82F6.toInt(),
    val opacity: Float = 0.5f,
    val blendMode: PhotoBlendMode = PhotoBlendMode.Normal,
) {
    init {
        require(opacity.isFinite() && opacity in 0f..1f) { "不透明度は0〜1で指定してください" }
    }
}

/**
 * 非破壊レイヤースタイルの統合モデル。
 */
internal data class PhotoLayerEffectStyle(
    val dropShadow: PhotoDropShadowEffect = PhotoDropShadowEffect(),
    val outerGlow: PhotoOuterGlowEffect = PhotoOuterGlowEffect(),
    val stroke: PhotoStrokeEffect = PhotoStrokeEffect(),
    val colorOverlay: PhotoColorOverlayEffect = PhotoColorOverlayEffect(),
) {
    val isIdentity: Boolean
        get() = (!dropShadow.enabled || dropShadow.opacity <= 0f) &&
            (!outerGlow.enabled || outerGlow.opacity <= 0f) &&
            (!stroke.enabled || stroke.widthPx <= 0f || stroke.opacity <= 0f) &&
            (!colorOverlay.enabled || colorOverlay.opacity <= 0f)
}

/**
 * 非破壊レイヤースタイル（ドロップシャドウ、光彩、境界線、カラーオーバーレイ）を ARGB 画素配列へ適用する。
 */
internal fun applyPhotoLayerEffectsToPixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    style: PhotoLayerEffectStyle,
): IntArray {
    require(width > 0 && height > 0 && pixels.size == width * height) { "画像サイズと画素数が一致しません" }
    if (style.isIdentity) return pixels.copyOf()

    val count = width * height
    val baseAlpha = FloatArray(count) { i -> ((pixels[i] ushr 24) and 0xFF) / 255f }
    val out = IntArray(count)

    // 1. ドロップシャドウ（最背面）
    if (style.dropShadow.enabled && style.dropShadow.opacity > 0f) {
        val ds = style.dropShadow
        val rad = Math.toRadians(ds.angleDegrees.toDouble())
        val dx = (cos(rad) * ds.distancePx).toFloat()
        val dy = (sin(rad) * ds.distancePx).toFloat()
        val shifted = shiftAlphaField(baseAlpha, width, height, dx, dy)
        val blurred = gaussianApproxBlurAlpha(shifted, width, height, ds.blurPx)
        val shadowBaseA = ((ds.color ushr 24) and 0xFF) / 255f
        val shadowRgb = ds.color and 0x00FFFFFF
        for (i in 0 until count) {
            val a = (blurred[i] * ds.opacity * shadowBaseA).coerceIn(0f, 1f)
            if (a > 0f) {
                val src = ((a * 255f).roundToInt().coerceIn(0, 255) shl 24) or shadowRgb
                out[i] = compositeSourceOverArgb(out[i], src)
            }
        }
    }

    // 2. 外側光彩（アウターグロー）
    if (style.outerGlow.enabled && style.outerGlow.opacity > 0f) {
        val og = style.outerGlow
        val blurred = gaussianApproxBlurAlpha(baseAlpha, width, height, og.blurPx)
        val glowBaseA = ((og.color ushr 24) and 0xFF) / 255f
        val glowRgb = og.color and 0x00FFFFFF
        val spreadDenom = (1f - og.spread * 0.85f).coerceAtLeast(0.05f)
        for (i in 0 until count) {
            val exteriorMask = (1f - baseAlpha[i]).coerceIn(0f, 1f)
            val expanded = (blurred[i] / spreadDenom).coerceIn(0f, 1f)
            val a = (expanded * exteriorMask * og.opacity * glowBaseA).coerceIn(0f, 1f)
            if (a > 0f) {
                val src = ((a * 255f).roundToInt().coerceIn(0, 255) shl 24) or glowRgb
                out[i] = compositeSourceOverArgb(out[i], src)
            }
        }
    }

    // 境界線の距離フィールド（必要な場合のみ計算）
    val maxAlpha = baseAlpha.maxOrNull() ?: 0f
    val fgThreshold = if (maxAlpha > 0f) (maxAlpha * 0.5f).coerceIn(0.01f, 0.5f) else 0.5f
    val strokeEnabled = style.stroke.enabled && style.stroke.widthPx > 0f && style.stroke.opacity > 0f
    val outsideDist = if (strokeEnabled && style.stroke.position != PhotoStrokePosition.Inside) {
        euclideanDistanceToForeground(baseAlpha, width, height, targetForeground = true, fgThreshold = fgThreshold)
    } else null
    val insideDist = if (strokeEnabled && style.stroke.position != PhotoStrokePosition.Outside) {
        euclideanDistanceToForeground(baseAlpha, width, height, targetForeground = false, fgThreshold = fgThreshold)
    } else null

    // 3. 外側境界線のうち外周部（本体より下に描く分）
    if (strokeEnabled && style.stroke.position == PhotoStrokePosition.Outside && outsideDist != null) {
        val st = style.stroke
        val stBaseA = ((st.color ushr 24) and 0xFF) / 255f
        val stRgb = st.color and 0x00FFFFFF
        for (i in 0 until count) {
            if (baseAlpha[i] >= 1f) continue
            val d = outsideDist[i]
            val outerFactor = if (baseAlpha[i] >= fgThreshold) 0f else (1f - baseAlpha[i])
            val cov = (st.widthPx + 0.5f - d).coerceIn(0f, 1f) * outerFactor
            val a = (cov * st.opacity * stBaseA).coerceIn(0f, 1f)
            if (a > 0f) {
                val src = ((a * 255f).roundToInt().coerceIn(0, 255) shl 24) or stRgb
                out[i] = compositeSourceOverArgb(out[i], src)
            }
        }
    }

    // 4. 本体 + カラーオーバーレイ
    val overlay = style.colorOverlay
    val overlayActive = overlay.enabled && overlay.opacity > 0f
    val overlayAlphaScale = overlay.opacity * (((overlay.color ushr 24) and 0xFF) / 255f)
    for (i in 0 until count) {
        val px = pixels[i]
        val srcA = (px ushr 24) and 0xFF
        if (srcA == 0) continue
        val body = if (overlayActive) {
            val ovSrc = ((255 * overlayAlphaScale).roundToInt().coerceIn(0, 255) shl 24) or (overlay.color and 0x00FFFFFF)
            val opaqueBase = (0xFF shl 24) or (px and 0x00FFFFFF)
            val blended = compositePhotoBlend(opaqueBase, ovSrc, overlay.blendMode, i % width, i / width, 1)
            (srcA shl 24) or (blended and 0x00FFFFFF)
        } else {
            px
        }
        out[i] = compositeSourceOverArgb(out[i], body)
    }

    // 5. 内側・中央境界線（本体の上に重ねる）
    if (strokeEnabled && style.stroke.position != PhotoStrokePosition.Outside) {
        val st = style.stroke
        val stBaseA = ((st.color ushr 24) and 0xFF) / 255f
        val stRgb = st.color and 0x00FFFFFF
        for (i in 0 until count) {
            val cov = when (st.position) {
                PhotoStrokePosition.Inside -> {
                    val d = insideDist?.get(i) ?: Float.MAX_VALUE
                    if (baseAlpha[i] <= 0f) 0f else (st.widthPx + 0.5f - d).coerceIn(0f, 1f) * baseAlpha[i]
                }
                PhotoStrokePosition.Center -> {
                    val half = st.widthPx * 0.5f
                    val dOut = outsideDist?.get(i) ?: Float.MAX_VALUE
                    val dIn = insideDist?.get(i) ?: Float.MAX_VALUE
                    val dist = if (baseAlpha[i] > fgThreshold) dIn else dOut
                    (half + 0.5f - dist).coerceIn(0f, 1f)
                }
                PhotoStrokePosition.Outside -> 0f
            }
            val a = (cov * st.opacity * stBaseA).coerceIn(0f, 1f)
            if (a > 0f) {
                val src = ((a * 255f).roundToInt().coerceIn(0, 255) shl 24) or stRgb
                out[i] = compositeSourceOverArgb(out[i], src)
            }
        }
    }

    return out
}

/**
 * [Bitmap] へレイヤースタイルを適用した新しい [Bitmap] を返す。
 */
internal fun applyPhotoLayerEffects(source: Bitmap, style: PhotoLayerEffectStyle): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)
    val result = applyPhotoLayerEffectsToPixels(pixels, w, h, style)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(result, 0, w, 0, 0, w, h)
    }
}

/**
 * シェイプレイヤーのプリセット形状。
 */
internal enum class PhotoShapePreset(val label: String) {
    Rectangle("長方形"),
    RoundedRectangle("角丸"),
    Ellipse("楕円"),
    Triangle("三角形"),
    Star("星形"),
    Arrow("矢印"),
}

/**
 * グラデーション塗りつぶしの種別。
 */
internal enum class PhotoGradientType(val label: String) {
    Linear("線形"),
    Radial("放射"),
    Angle("角度"),
}

/**
 * グラデーションのカラーストップ（位置 0..1 と ARGB 色）。
 */
internal data class PhotoGradientStop(
    val position: Float,
    val color: Int,
) {
    init {
        require(position.isFinite() && position in 0f..1f) { "ストップ位置は0〜1で指定してください" }
    }
}

/**
 * グラデーション塗りつぶし仕様。
 */
internal data class PhotoGradientFillSpec(
    val type: PhotoGradientType = PhotoGradientType.Linear,
    val stops: List<PhotoGradientStop> = listOf(
        PhotoGradientStop(0f, 0xFF0A84FF.toInt()),
        PhotoGradientStop(1f, 0xFF5E5CE6.toInt()),
    ),
    val angleDegrees: Float = 0f,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val radius: Float = 0.5f,
) {
    private val sortedStops: List<PhotoGradientStop> = stops.sortedBy { it.position }

    init {
        require(stops.size >= 2) { "グラデーションには2つ以上のカラーストップが必要です" }
        require(angleDegrees.isFinite()) { "角度は有限値で指定してください" }
        require(centerX.isFinite() && centerY.isFinite()) { "中心座標は有限値で指定してください" }
        require(radius.isFinite() && radius > 0f) { "半径は正の値で指定してください" }
    }

    /** 正規化位置 t (0..1) に対する補間済み ARGB 色を返す。 */
    fun sampleColor(t: Float): Int {
        val clamped = t.coerceIn(0f, 1f)
        val first = sortedStops.first()
        val last = sortedStops.last()
        if (clamped <= first.position) return first.color
        if (clamped >= last.position) return last.color
        for (i in 0 until sortedStops.size - 1) {
            val left = sortedStops[i]
            val right = sortedStops[i + 1]
            if (clamped <= right.position) {
                val span = (right.position - left.position).coerceAtLeast(1e-6f)
                val ratio = ((clamped - left.position) / span).coerceIn(0f, 1f)
                return lerpArgb(left.color, right.color, ratio)
            }
        }
        return last.color
    }
}

/**
 * 指定サイズへグラデーション塗りつぶしを描画した ARGB 配列を返す。
 */
internal fun renderPhotoGradientToPixels(
    width: Int,
    height: Int,
    spec: PhotoGradientFillSpec,
): IntArray {
    require(width > 0 && height > 0) { "グラデーションサイズは1px以上で指定してください" }
    val out = IntArray(width * height)
    val rad = Math.toRadians(spec.angleDegrees.toDouble())
    val dirX = cos(rad).toFloat()
    val dirY = sin(rad).toFloat()
    val wf = width.toFloat()
    val hf = height.toFloat()
    val cx = spec.centerX * wf
    val cy = spec.centerY * hf
    val maxDist = (minOf(wf, hf) * spec.radius).coerceAtLeast(1f)
    // 線形グラデーションがコーナーまで 0..1 になるよう射影スパンを計算
    val span = (abs(dirX) * wf + abs(dirY) * hf).coerceAtLeast(1f)

    for (y in 0 until height) {
        val py = y + 0.5f - cy
        for (x in 0 until width) {
            val px = x + 0.5f - cx
            val t = when (spec.type) {
                PhotoGradientType.Linear -> 0.5f + (px * dirX + py * dirY) / span
                PhotoGradientType.Radial -> hypot(px, py) / maxDist
                PhotoGradientType.Angle -> {
                    val theta = atan2(py, px) - rad.toFloat()
                    val norm = ((theta / (2f * PI.toFloat())) % 1f + 1f) % 1f
                    norm
                }
            }
            out[y * width + x] = spec.sampleColor(t)
        }
    }
    return out
}

/**
 * グラデーション [Bitmap] を生成する。
 */
internal fun renderPhotoGradientBitmap(
    width: Int,
    height: Int,
    spec: PhotoGradientFillSpec,
): Bitmap {
    val pixels = renderPhotoGradientToPixels(width, height, spec)
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, width, 0, 0, width, height)
    }
}

/**
 * シェイププリセットを単色またはグラデーションでアンチエイリアス描画し、ARGB 画素配列を返す。
 */
internal fun renderPhotoShapeToPixels(
    width: Int,
    height: Int,
    preset: PhotoShapePreset,
    fillColor: Int? = 0xFFFFFFFF.toInt(),
    gradient: PhotoGradientFillSpec? = null,
    paddingRatio: Float = 0.08f,
    cornerRadiusRatio: Float = 0.18f,
    strokeColor: Int? = null,
    strokeWidthPx: Float = 0f,
    starPoints: Int = 5,
): IntArray {
    require(width > 0 && height > 0) { "シェイプサイズは1px以上で指定してください" }
    require(paddingRatio.isFinite() && paddingRatio in 0f..0.45f) { "余白比率は0〜0.45で指定してください" }
    require(cornerRadiusRatio.isFinite() && cornerRadiusRatio in 0f..0.5f) { "角丸比率は0〜0.5で指定してください" }
    require(strokeWidthPx.isFinite() && strokeWidthPx >= 0f) { "境界線幅は0以上で指定してください" }
    require(starPoints >= 3) { "星の頂点数は3以上で指定してください" }

    val gradientPixels = gradient?.let { renderPhotoGradientToPixels(width, height, it) }
    val out = IntArray(width * height)
    val padX = width * paddingRatio
    val padY = height * paddingRatio
    val left = padX
    val top = padY
    val right = width - padX
    val bottom = height - padY
    val cx = (left + right) * 0.5f
    val cy = (top + bottom) * 0.5f
    val halfW = ((right - left) * 0.5f).coerceAtLeast(1f)
    val halfH = ((bottom - top) * 0.5f).coerceAtLeast(1f)
    val cornerR = minOf(halfW, halfH) * cornerRadiusRatio * 2f

    val polygon: List<Pair<Float, Float>>? = when (preset) {
        PhotoShapePreset.Triangle -> listOf(
            cx to top,
            right to bottom,
            left to bottom,
        )
        PhotoShapePreset.Star -> buildStarPolygon(cx, cy, minOf(halfW, halfH), minOf(halfW, halfH) * 0.44f, starPoints)
        PhotoShapePreset.Arrow -> buildArrowPolygon(left, top, right, bottom)
        else -> null
    }

    for (y in 0 until height) {
        val py = y + 0.5f
        for (x in 0 until width) {
            val px = x + 0.5f
            val sd = when (preset) {
                PhotoShapePreset.Rectangle -> sdRoundedBox(px - cx, py - cy, halfW, halfH, 0f)
                PhotoShapePreset.RoundedRectangle -> sdRoundedBox(px - cx, py - cy, halfW, halfH, cornerR)
                PhotoShapePreset.Ellipse -> sdEllipseApprox(px - cx, py - cy, halfW, halfH)
                PhotoShapePreset.Triangle, PhotoShapePreset.Star, PhotoShapePreset.Arrow ->
                    sdPolygon(px, py, polygon!!)
            }

            // 内部塗り（sd <= 0 が内側、1px AA バンド）
            val fillCov = (0.5f - sd).coerceIn(0f, 1f)
            var resultColor = 0
            if (fillCov > 0f) {
                val baseFill = gradientPixels?.get(y * width + x) ?: fillColor
                if (baseFill != null) {
                    val baseA = ((baseFill ushr 24) and 0xFF) / 255f
                    val a = (baseA * fillCov * 255f).roundToInt().coerceIn(0, 255)
                    resultColor = (a shl 24) or (baseFill and 0x00FFFFFF)
                }
            }

            // ストローク（中央揃え）
            if (strokeColor != null && strokeWidthPx > 0f) {
                val halfStroke = strokeWidthPx * 0.5f
                val strokeCov = (halfStroke + 0.5f - abs(sd)).coerceIn(0f, 1f)
                if (strokeCov > 0f) {
                    val baseA = ((strokeColor ushr 24) and 0xFF) / 255f
                    val a = (baseA * strokeCov * 255f).roundToInt().coerceIn(0, 255)
                    val sArgb = (a shl 24) or (strokeColor and 0x00FFFFFF)
                    resultColor = compositeSourceOverArgb(resultColor, sArgb)
                }
            }
            out[y * width + x] = resultColor
        }
    }
    return out
}

/**
 * シェイププリセットを描画した [Bitmap] を返す。
 */
internal fun renderPhotoShapeBitmap(
    width: Int,
    height: Int,
    preset: PhotoShapePreset,
    fillColor: Int? = 0xFFFFFFFF.toInt(),
    gradient: PhotoGradientFillSpec? = null,
    paddingRatio: Float = 0.08f,
    cornerRadiusRatio: Float = 0.18f,
    strokeColor: Int? = null,
    strokeWidthPx: Float = 0f,
    starPoints: Int = 5,
): Bitmap {
    val pixels = renderPhotoShapeToPixels(
        width = width,
        height = height,
        preset = preset,
        fillColor = fillColor,
        gradient = gradient,
        paddingRatio = paddingRatio,
        cornerRadiusRatio = cornerRadiusRatio,
        strokeColor = strokeColor,
        strokeWidthPx = strokeWidthPx,
        starPoints = starPoints,
    )
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, width, 0, 0, width, height)
    }
}

/**
 * 自由変形リキッドのブラシモード。
 */
internal enum class PhotoLiquifyMode(val label: String) {
    Push("前方ワープ"),
    Bloat("膨張"),
    Pucker("縮小"),
    Twirl("渦巻き"),
}

/**
 * 自由変形リキッドの単一ストローク。座標および半径はピクセル単位。
 */
internal data class PhotoLiquifyStroke(
    val mode: PhotoLiquifyMode,
    val cx: Float,
    val cy: Float,
    val radius: Float,
    val strength: Float = 0.5f,
    val toX: Float = cx,
    val toY: Float = cy,
) {
    init {
        require(cx.isFinite() && cy.isFinite() && toX.isFinite() && toY.isFinite()) { "座標は有限値で指定してください" }
        require(radius.isFinite() && radius > 0f) { "半径は正の値で指定してください" }
        require(strength.isFinite() && strength in -1f..1f) { "強さは-1〜1で指定してください" }
    }

    companion object {
        /** 正規化座標（0..1）からピクセル座標系の [PhotoLiquifyStroke] を生成する。 */
        fun fromNormalized(
            mode: PhotoLiquifyMode,
            nx: Float,
            ny: Float,
            radiusRatio: Float,
            strength: Float = 0.5f,
            toNx: Float = nx,
            toNy: Float = ny,
            width: Int,
            height: Int,
        ): PhotoLiquifyStroke {
            require(width > 0 && height > 0)
            val minDim = minOf(width, height).toFloat()
            return PhotoLiquifyStroke(
                mode = mode,
                cx = nx * width,
                cy = ny * height,
                radius = (radiusRatio * minDim).coerceAtLeast(1f),
                strength = strength,
                toX = toNx * width,
                toY = toNy * height,
            )
        }
    }
}

/**
 * 自由変形リキッドストローク列を逆写像＋バイリニア補間で ARGB 画素配列へ適用する。
 */
internal fun applyPhotoLiquifyStrokesToPixels(
    pixels: IntArray,
    width: Int,
    height: Int,
    strokes: List<PhotoLiquifyStroke>,
): IntArray {
    if (width <= 0 || height <= 0 || pixels.size != width * height || strokes.isEmpty()) return pixels.copyOf()
    val active = strokes.filter { it.strength != 0f }
    if (active.isEmpty()) return pixels.copyOf()

    val out = IntArray(pixels.size)
    for (y in 0 until height) {
        val yf = y.toFloat()
        for (x in 0 until width) {
            var sx = x.toFloat()
            var sy = yf
            // 後段ストロークから逆順に逆写像を辿る
            for (idx in active.indices.reversed()) {
                val s = active[idx]
                val rSq = s.radius * s.radius
                when (s.mode) {
                    PhotoLiquifyMode.Push -> {
                        val moveX = s.toX - s.cx
                        val moveY = s.toY - s.cy
                        val refX = (s.cx + s.toX) * 0.5f
                        val refY = (s.cy + s.toY) * 0.5f
                        val dx = sx - refX
                        val dy = sy - refY
                        val distSq = dx * dx + dy * dy
                        if (distSq < rSq) {
                            val u = 1f - distSq / rSq
                            val w = u * u * abs(s.strength)
                            sx -= moveX * w
                            sy -= moveY * w
                        }
                    }
                    PhotoLiquifyMode.Bloat -> {
                        val dx = sx - s.cx
                        val dy = sy - s.cy
                        val distSq = dx * dx + dy * dy
                        if (distSq < rSq) {
                            val u = 1f - distSq / rSq
                            val w = u * u
                            val scale = (1f - s.strength * 0.55f * w).coerceAtLeast(0.05f)
                            sx = s.cx + dx * scale
                            sy = s.cy + dy * scale
                        }
                    }
                    PhotoLiquifyMode.Pucker -> {
                        val dx = sx - s.cx
                        val dy = sy - s.cy
                        val distSq = dx * dx + dy * dy
                        if (distSq < rSq) {
                            val u = 1f - distSq / rSq
                            val w = u * u
                            val scale = (1f + s.strength * 0.55f * w).coerceAtLeast(0.05f)
                            sx = s.cx + dx * scale
                            sy = s.cy + dy * scale
                        }
                    }
                    PhotoLiquifyMode.Twirl -> {
                        val dx = sx - s.cx
                        val dy = sy - s.cy
                        val distSq = dx * dx + dy * dy
                        if (distSq < rSq) {
                            val u = 1f - distSq / rSq
                            val angle = -s.strength * PI.toFloat() * u * u
                            val cosA = cos(angle)
                            val sinA = sin(angle)
                            sx = s.cx + dx * cosA - dy * sinA
                            sy = s.cy + dx * sinA + dy * cosA
                        }
                    }
                }
            }
            out[y * width + x] = sampleBilinearClampArgb(pixels, width, height, sx, sy)
        }
    }
    return out
}

/**
 * 自由変形リキッドを [Bitmap] へ適用する（インプレース書き換え）。
 */
internal fun applyPhotoLiquifyStrokes(bitmap: Bitmap, strokes: List<PhotoLiquifyStroke>) {
    if (strokes.isEmpty()) return
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val warped = applyPhotoLiquifyStrokesToPixels(pixels, w, h, strokes)
    bitmap.setPixels(warped, 0, w, 0, 0, w, h)
}

// --- 内部ヘルパー関数群 ---

private fun compositeSourceOverArgb(dst: Int, src: Int): Int {
    val sa = ((src ushr 24) and 0xFF) / 255f
    if (sa <= 0f) return dst
    if (sa >= 1f) return src
    val da = ((dst ushr 24) and 0xFF) / 255f
    if (da <= 0f) return src
    val outA = sa + da * (1f - sa)
    if (outA <= 0f) return 0
    fun blend(shift: Int): Int {
        val sc = (src ushr shift) and 0xFF
        val dc = (dst ushr shift) and 0xFF
        val c = (sc * sa + dc * da * (1f - sa)) / outA
        return c.roundToInt().coerceIn(0, 255)
    }
    val aByte = (outA * 255f).roundToInt().coerceIn(0, 255)
    return (aByte shl 24) or (blend(16) shl 16) or (blend(8) shl 8) or blend(0)
}

private fun lerpArgb(c0: Int, c1: Int, t: Float): Int {
    val inv = 1f - t
    fun mix(shift: Int): Int {
        val v0 = (c0 ushr shift) and 0xFF
        val v1 = (c1 ushr shift) and 0xFF
        return (v0 * inv + v1 * t).roundToInt().coerceIn(0, 255)
    }
    return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}

private fun shiftAlphaField(src: FloatArray, width: Int, height: Int, dx: Float, dy: Float): FloatArray {
    val out = FloatArray(src.size)
    for (y in 0 until height) {
        val sy = y - dy
        if (sy < -1f || sy > height.toFloat()) continue
        for (x in 0 until width) {
            val sx = x - dx
            if (sx < -1f || sx > width.toFloat()) continue
            val x0 = floor(sx).toInt()
            val y0 = floor(sy).toInt()
            val tx = sx - x0
            val ty = sy - y0
            fun sample(ix: Int, iy: Int): Float =
                if (ix in 0 until width && iy in 0 until height) src[iy * width + ix] else 0f
            val a00 = sample(x0, y0)
            val a10 = sample(x0 + 1, y0)
            val a01 = sample(x0, y0 + 1)
            val a11 = sample(x0 + 1, y0 + 1)
            val top = a00 + (a10 - a00) * tx
            val bottom = a01 + (a11 - a01) * tx
            out[y * width + x] = (top + (bottom - top) * ty).coerceIn(0f, 1f)
        }
    }
    return out
}

/** 3パス分離ボックスブラーによる高速ガウス近似。 */
private fun gaussianApproxBlurAlpha(src: FloatArray, width: Int, height: Int, blurPx: Float): FloatArray {
    if (blurPx <= 0.25f) return src.copyOf()
    val sigma = blurPx * 0.5f
    val idealW = sqrt((12.0 * sigma * sigma / 3.0) + 1.0)
    var wl = floor(idealW).toInt()
    if (wl % 2 == 0) wl--
    wl = wl.coerceAtLeast(1)
    val radius = (wl - 1) / 2
    if (radius <= 0) return src.copyOf()

    var current = src.copyOf()
    val temp = FloatArray(src.size)
    repeat(3) {
        boxBlurHorizontal(current, temp, width, height, radius)
        boxBlurVertical(temp, current, width, height, radius)
    }
    return current
}

private fun boxBlurHorizontal(src: FloatArray, dst: FloatArray, width: Int, height: Int, radius: Int) {
    val window = (radius * 2 + 1).toFloat()
    for (y in 0 until height) {
        val rowOffset = y * width
        var sum = 0f
        for (k in -radius..radius) {
            val sx = k.coerceIn(0, width - 1)
            sum += src[rowOffset + sx]
        }
        for (x in 0 until width) {
            dst[rowOffset + x] = (sum / window).coerceIn(0f, 1f)
            val removeX = (x - radius).coerceIn(0, width - 1)
            val addX = (x + radius + 1).coerceIn(0, width - 1)
            sum += src[rowOffset + addX] - src[rowOffset + removeX]
        }
    }
}

private fun boxBlurVertical(src: FloatArray, dst: FloatArray, width: Int, height: Int, radius: Int) {
    val window = (radius * 2 + 1).toFloat()
    for (x in 0 until width) {
        var sum = 0f
        for (k in -radius..radius) {
            val sy = k.coerceIn(0, height - 1)
            sum += src[sy * width + x]
        }
        for (y in 0 until height) {
            dst[y * width + x] = (sum / window).coerceIn(0f, 1f)
            val removeY = (y - radius).coerceIn(0, height - 1)
            val addY = (y + radius + 1).coerceIn(0, height - 1)
            sum += src[addY * width + x] - src[removeY * width + x]
        }
    }
}

/**
 * Felzenszwalb-Huttenlocher 1D 距離変換による O(W*H) ユークリッド距離フィールド。
 */
private fun euclideanDistanceToForeground(
    alpha: FloatArray,
    width: Int,
    height: Int,
    targetForeground: Boolean,
    fgThreshold: Float = 0.5f,
): FloatArray {
    val inf = 1e12f
    val grid = FloatArray(width * height) { i ->
        val isFg = alpha[i] >= fgThreshold
        if (isFg == targetForeground) 0f else inf
    }
    val maxDim = maxOf(width, height)
    val f = FloatArray(maxDim)
    val d = FloatArray(maxDim)
    val v = IntArray(maxDim)
    val z = FloatArray(maxDim + 1)

    // 列方向（Y軸）
    for (x in 0 until width) {
        for (y in 0 until height) f[y] = grid[y * width + x]
        dt1d(f, d, v, z, height)
        for (y in 0 until height) grid[y * width + x] = d[y]
    }
    // 行方向（X軸）
    for (y in 0 until height) {
        val offset = y * width
        for (x in 0 until width) f[x] = grid[offset + x]
        dt1d(f, d, v, z, width)
        for (x in 0 until width) grid[offset + x] = sqrt(d[x].coerceAtLeast(0f))
    }
    return grid
}

private fun dt1d(f: FloatArray, d: FloatArray, v: IntArray, z: FloatArray, n: Int) {
    var k = 0
    v[0] = 0
    z[0] = Float.NEGATIVE_INFINITY
    z[1] = Float.POSITIVE_INFINITY
    for (q in 1 until n) {
        var s: Float
        while (true) {
            val r = v[k]
            s = ((f[q] + q * q) - (f[r] + r * r)) / (2f * (q - r))
            if (s > z[k]) break
            k--
            if (k < 0) {
                k = 0
                break
            }
        }
        k++
        v[k] = q
        z[k] = s
        z[k + 1] = Float.POSITIVE_INFINITY
    }
    k = 0
    for (q in 0 until n) {
        while (z[k + 1] < q) k++
        val r = v[k]
        val diff = (q - r).toFloat()
        d[q] = diff * diff + f[r]
    }
}

private fun sdRoundedBox(px: Float, py: Float, bx: Float, by: Float, r: Float): Float {
    val qx = abs(px) - (bx - r)
    val qy = abs(py) - (by - r)
    val outDist = hypot(maxOf(qx, 0f), maxOf(qy, 0f))
    val inDist = minOf(maxOf(qx, qy), 0f)
    return outDist + inDist - r
}

private fun sdEllipseApprox(px: Float, py: Float, rx: Float, ry: Float): Float {
    val k0 = hypot(px / rx, py / ry)
    if (k0 <= 1e-6f) return -minOf(rx, ry)
    val k1 = hypot(px / (rx * rx), py / (ry * ry))
    return k0 * (k0 - 1f) / k1.coerceAtLeast(1e-6f)
}

private fun buildStarPolygon(
    cx: Float,
    cy: Float,
    outerR: Float,
    innerR: Float,
    points: Int,
): List<Pair<Float, Float>> {
    val total = points * 2
    return List(total) { i ->
        val r = if (i % 2 == 0) outerR else innerR
        val angle = -PI / 2.0 + (2.0 * PI * i) / total
        (cx + (cos(angle) * r).toFloat()) to (cy + (sin(angle) * r).toFloat())
    }
}

private fun buildArrowPolygon(left: Float, top: Float, right: Float, bottom: Float): List<Pair<Float, Float>> {
    val w = right - left
    val h = bottom - top
    val midY = (top + bottom) * 0.5f
    val shaftHalfH = h * 0.2f
    val headStartX = left + w * 0.54f
    return listOf(
        left to (midY - shaftHalfH),
        headStartX to (midY - shaftHalfH),
        headStartX to top,
        right to midY,
        headStartX to bottom,
        headStartX to (midY + shaftHalfH),
        left to (midY + shaftHalfH),
    )
}

private fun sdPolygon(px: Float, py: Float, vertices: List<Pair<Float, Float>>): Float {
    var minDistSq = Float.MAX_VALUE
    var inside = false
    val n = vertices.size
    var j = n - 1
    for (i in 0 until n) {
        val (xi, yi) = vertices[i]
        val (xj, yj) = vertices[j]
        val ex = xj - xi
        val ey = yj - yi
        val lenSq = (ex * ex + ey * ey).coerceAtLeast(1e-8f)
        val t = (((px - xi) * ex + (py - yi) * ey) / lenSq).coerceIn(0f, 1f)
        val projX = xi + ex * t
        val projY = yi + ey * t
        val dx = px - projX
        val dy = py - projY
        minDistSq = minOf(minDistSq, dx * dx + dy * dy)

        val cond = (yi > py) != (yj > py)
        if (cond) {
            val intersectX = xi + (py - yi) * (xj - xi) / (yj - yi)
            if (px < intersectX) inside = !inside
        }
        j = i
    }
    val dist = sqrt(minDistSq)
    return if (inside) -dist else dist
}

private fun sampleBilinearClampArgb(pixels: IntArray, width: Int, height: Int, x: Float, y: Float): Int {
    val cx = x.coerceIn(0f, (width - 1).toFloat())
    val cy = y.coerceIn(0f, (height - 1).toFloat())
    val x0 = cx.toInt()
    val y0 = cy.toInt()
    val x1 = (x0 + 1).coerceAtMost(width - 1)
    val y1 = (y0 + 1).coerceAtMost(height - 1)
    val tx = cx - x0
    val ty = cy - y0
    val p00 = pixels[y0 * width + x0]
    val p10 = pixels[y0 * width + x1]
    val p01 = pixels[y1 * width + x0]
    val p11 = pixels[y1 * width + x1]
    fun mix(shift: Int): Int {
        val c00 = (p00 ushr shift) and 0xFF
        val c10 = (p10 ushr shift) and 0xFF
        val c01 = (p01 ushr shift) and 0xFF
        val c11 = (p11 ushr shift) and 0xFF
        val top = c00 + (c10 - c00) * tx
        val bottom = c01 + (c11 - c01) * tx
        return (top + (bottom - top) * ty).roundToInt().coerceIn(0, 255)
    }
    return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}
