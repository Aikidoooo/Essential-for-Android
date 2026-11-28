package jp.essential.app.feature.fastedit

import java.util.Locale
import kotlin.math.roundToInt

/** 最大ぼかし半径は、回転・クロップ後の短辺に対する比率で定義する。 */
internal const val FILM_BLUR_RADIUS_RATIO = 0.025
internal const val FILM_PIXEL_BLOCK_RATIO = 0.075
internal const val FILM_PIXEL_BLOCK_MAX = 1024.0
internal const val FILM_BLUR_PREVIEW_SAMPLE_RATIO = FILM_BLUR_RADIUS_RATIO * 0.7745966692414834

internal val FilmClipEffect.usesSpatialSampling: Boolean
    get() = filmClipEffectDescriptor(this).shader.usesSpatialSampling

/** プレビューと同様に、素材への効果の後で画面に固定する周辺減光と粒子を重ねる。 */
internal fun filmClipFinishingFilters(settings: FastEditSettings, shortSidePixels: Int = 720): List<String> {
    val look = filmYuvLook(settings.filterPreset, settings.filterIntensity)
    val effectiveVignette = (settings.vignette + look.vignetteAmount).coerceIn(0f, 1f)
    val effectiveGrain = (settings.grain + look.grainAmount).coerceIn(0f, 1f)
    return listOf(
        filmClipEffectFilter(settings.clipEffect, settings.clipEffectIntensity, shortSidePixels),
        filmVignetteFilter(effectiveVignette),
        filmGrainFilter(effectiveGrain),
    ).filter(String::isNotBlank)
}

/** クリップエフェクト種別と強度（0〜100）からFFmpegの映像フィルタ式を生成する。 */
internal fun filmClipEffectFilter(effect: FilmClipEffect, intensity: Float, shortSidePixels: Int = 720): String {
    if (effect == FilmClipEffect.None || intensity <= 0f) return ""
    val normalized = (intensity / 100f).coerceIn(0f, 1f)
    val amount = String.format(Locale.ROOT, "%.6f", normalized)
    val shortSide = shortSidePixels.coerceAtLeast(1)
    fun blurSigma(multiplier: Double = 1.0): String = String.format(
        Locale.ROOT,
        "%.6f",
        shortSide * FILM_BLUR_RADIUS_RATIO * normalized * multiplier / 1.7320508075688772,
    )
    // 出力時刻を使い、逆再生や速度変更の後も効果の周期を保つ。
    return when (effect) {
        FilmClipEffect.None -> ""
        FilmClipEffect.Blur -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO * normalized).roundToInt().coerceAtLeast(1)
            "avgblur=sizeX=$radius:sizeY=$radius"
        }
        FilmClipEffect.HorizontalBlur, FilmClipEffect.VerticalBlur, FilmClipEffect.GaussianBlur -> {
            val sigma = blurSigma()
            if (effect == FilmClipEffect.HorizontalBlur) "gblur=sigma=$sigma:sigmaV=0"
            else if (effect == FilmClipEffect.VerticalBlur) "gblur=sigma=0:sigmaV=$sigma"
            else "gblur=sigma=$sigma:sigmaV=$sigma"
        }
        FilmClipEffect.Pixelate -> {
            val block = (shortSide * FILM_PIXEL_BLOCK_RATIO * normalized).roundToInt().coerceIn(1, FILM_PIXEL_BLOCK_MAX.toInt())
            "pixelize=w=$block:h=$block"
        }
        FilmClipEffect.Glow -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO).roundToInt().coerceAtLeast(1)
            "format=yuva444p,split[glowBase][glowSpread];[glowSpread]avgblur=sizeX=$radius:sizeY=$radius[glowSoft];" +
                "[glowBase][glowSoft]blend=c0_expr='min(255,A+max(0,B-150)*0.55*$amount)':c1_expr=A:c2_expr=A:c3_expr=A"
        }
        FilmClipEffect.EasyShake -> {
            val x = "X+W*0.025*$amount*sin(43*T)"
            val y = "Y+H*0.018*$amount*sin(31*T)"
            "geq=lum='lum($x,$y)':cb='cb($x,$y)':cr='cr($x,$y)'"
        }
        FilmClipEffect.Glitch -> {
            val shift = "W*0.05*$amount*sin(23*T+floor(Y/(H/12)))*lt(mod(T,0.37),0.12)"
            "geq=lum='lum(X+$shift,Y)':cb='cb(X+$shift*1.5,Y)':cr='cr(X-$shift,Y)'"
        }
        FilmClipEffect.BlurChroma -> {
            val sigma = blurSigma()
            val shift = "W*0.022*$amount"
            "gblur=sigma=$sigma:sigmaV=$sigma,geq=lum='lum(X,Y)':cb='cb(X+$shift,Y)':cr='cr(X-$shift,Y)'"
        }
        FilmClipEffect.BokehBlur -> {
            val sigma = blurSigma(1.25)
            "gblur=sigma=$sigma:sigmaV=$sigma"
        }
        FilmClipEffect.BokehColorful -> {
            val sigma = blurSigma(1.2)
            val sat = String.format(Locale.ROOT, "%.4f", 1.0 + 0.55 * normalized)
            "gblur=sigma=$sigma:sigmaV=$sigma,eq=saturation=$sat"
        }
        FilmClipEffect.BokehGolden -> {
            val sigma = blurSigma(1.2)
            val warm = String.format(Locale.ROOT, "%.4f", 0.35 * normalized)
            val cool = String.format(Locale.ROOT, "%.4f", -0.35 * normalized)
            "gblur=sigma=$sigma:sigmaV=$sigma,colorbalance=rs=$warm:gs=$warm:bs=$cool"
        }
        FilmClipEffect.BokehSparkle -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO * 1.15).roundToInt().coerceAtLeast(1)
            "format=yuva444p,split[spBase][spBlur];[spBlur]avgblur=sizeX=$radius:sizeY=$radius[spSoft];" +
                "[spBase][spSoft]blend=c0_expr='min(255,B+max(0,B-145)*0.60*$amount)':c1_expr=B:c2_expr=B:c3_expr=A"
        }
        FilmClipEffect.EyeFocus, FilmClipEffect.FocusBlur -> {
            val radius = if (effect == FilmClipEffect.EyeFocus) "0.24" else "0.16"
            val sigma = blurSigma(if (effect == FilmClipEffect.EyeFocus) 1.0 else 1.2)
            val dist = "hypot(X-W/2,Y-H/2)"
            val limit = "min(W,H)*$radius"
            val weight = "min(1,max(0,($dist-$limit)/max(1,$limit)))"
            "format=yuva444p,split[fcBase][fcBlur];[fcBlur]gblur=sigma=$sigma:sigmaV=$sigma[fcSoft];" +
                "[fcBase][fcSoft]blend=c0_expr='A+(B-A)*$weight':c1_expr='A+(B-A)*$weight':c2_expr='A+(B-A)*$weight':c3_expr=A"
        }
        FilmClipEffect.ChromaGlow -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO * 1.1).roundToInt().coerceAtLeast(1)
            val shift = "W*0.018*$amount"
            "format=yuva444p,split[cgBase][cgSpread];[cgSpread]avgblur=sizeX=$radius:sizeY=$radius[cgSoft];" +
                "[cgBase][cgSoft]blend=c0_expr='min(255,A+max(0,B-145)*0.65*$amount)':c1_expr=A:c2_expr=A:c3_expr=A," +
                "geq=lum='lum(X,Y)':cb='cb(X+$shift,Y)':cr='cr(X-$shift,Y)'"
        }
        FilmClipEffect.EdgeGlow -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO * 0.8).roundToInt().coerceAtLeast(1)
            "format=yuva444p,split[egBase][egSpread];[egSpread]avgblur=sizeX=$radius:sizeY=$radius[egSoft];" +
                "[egBase][egSoft]blend=c0_expr='min(255,A+abs(A-B)*1.8*$amount)':c1_expr=A:c2_expr=A:c3_expr=A"
        }
        FilmClipEffect.Shine -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO * 1.35).roundToInt().coerceAtLeast(1)
            "format=yuva444p,split[shBase][shSpread];[shSpread]avgblur=sizeX=$radius:sizeY=$radius[shSoft];" +
                "[shBase][shSoft]blend=c0_expr='min(255,A+max(0,B-130)*0.85*$amount)':c1_expr=A:c2_expr=A:c3_expr=A"
        }
        FilmClipEffect.LightLeakDreamy ->
            lightLeakFilter(amount, freq = "2.1", uDelta = "+22", vDelta = "+26", lumaGain = "58")
        FilmClipEffect.LightLeakSoft ->
            lightLeakFilter(amount, freq = "1.5", uDelta = "-14", vDelta = "+18", lumaGain = "46")
        FilmClipEffect.LightLeakVintage ->
            lightLeakFilter(amount, freq = "1.8", uDelta = "-28", vDelta = "+24", lumaGain = "50")
        FilmClipEffect.LightLeakWarm ->
            lightLeakFilter(amount, freq = "2.4", uDelta = "-34", vDelta = "+36", lumaGain = "68")
        FilmClipEffect.CrtGlow -> {
            val radius = (shortSide * FILM_BLUR_RADIUS_RATIO * 0.7).roundToInt().coerceAtLeast(1)
            "format=yuva444p,split[crtBase][crtSpread];[crtSpread]avgblur=sizeX=$radius:sizeY=$radius[crtSoft];" +
                "[crtBase][crtSoft]blend=c0_expr='min(255,A+max(0,B-145)*0.45*$amount)':c1_expr=A:c2_expr=A:c3_expr=A," +
                "geq=lum='lum(X,Y)*(1-0.25*$amount*(0.5+0.5*sin(Y*3.14159)))':cb='cb(X+W*0.008*$amount,Y)':cr='cr(X-W*0.008*$amount,Y)'"
        }
        FilmClipEffect.CrtRetro ->
            "geq=lum='lum(X,Y)*(1-0.35*$amount*(0.5+0.5*sin(Y*3.14159)))':cb='cb(X+W*0.014*$amount,Y)':cr='cr(X-W*0.014*$amount,Y)'"
        FilmClipEffect.CrtSecurity ->
            "geq=lum='lum(X,Y)*(1-0.42*$amount*(0.5+0.5*sin(Y*3.14159)))':cb='128+(cb(X,Y)-128)*(1-0.55*$amount)+10*$amount':cr='128+(cr(X,Y)-128)*(1-0.75*$amount)-28*$amount'"
        FilmClipEffect.Glass -> {
            val amp = "min(W,H)*0.014*$amount"
            val dx = "$amp*sin(X*0.25+Y*0.18)"
            val dy = "$amp*cos(Y*0.25-X*0.18)"
            "geq=lum='lum(X+$dx,Y+$dy)':cb='cb(X+$dx,Y+$dy)':cr='cr(X+$dx,Y+$dy)'"
        }
        FilmClipEffect.StainedGlass -> {
            val block = (shortSide * FILM_PIXEL_BLOCK_RATIO * 0.85 * normalized).roundToInt().coerceIn(2, FILM_PIXEL_BLOCK_MAX.toInt())
            "pixelize=w=$block:h=$block,geq=lum='if(or(lt(mod(X,$block),2),lt(mod(Y,$block),2)),lum(X,Y)*(1-0.55*$amount),lum(X,Y))':cb='128+(cb(X,Y)-128)*(1+0.35*$amount)':cr='128+(cr(X,Y)-128)*(1+0.35*$amount)'"
        }
        FilmClipEffect.Blocks -> {
            val block = (shortSide * FILM_PIXEL_BLOCK_RATIO * 1.35 * normalized).roundToInt().coerceIn(2, FILM_PIXEL_BLOCK_MAX.toInt())
            "pixelize=w=$block:h=$block"
        }
        FilmClipEffect.Superhive -> {
            val cell = (shortSide * FILM_PIXEL_BLOCK_RATIO * 0.90 * normalized).roundToInt().coerceIn(4, FILM_PIXEL_BLOCK_MAX.toInt())
            val sx = "floor((X+floor(Y/$cell)*($cell*0.5))/$cell)*$cell+$cell*0.5"
            val sy = "floor(Y/$cell)*$cell+$cell*0.5"
            "geq=lum='lum($sx,$sy)':cb='cb($sx,$sy)':cr='cr($sx,$sy)'"
        }
        FilmClipEffect.GlitchDigital -> {
            val band = "floor(Y/max(1,H/16))"
            val shift = "W*0.07*$amount*sin(37*T+$band)*lt(mod(T,0.29),0.14)"
            "geq=lum='lum(X+$shift,Y)':cb='cb(X+$shift*1.6,Y)':cr='cr(X-$shift*1.4,Y)'"
        }
        FilmClipEffect.RgbDrift -> {
            val shift = "W*0.032*$amount*sin(5*T)"
            "geq=lum='lum(X,Y)':cb='cb(X+$shift,Y)':cr='cr(X-$shift,Y)'"
        }
        FilmClipEffect.RgbFlicker -> {
            val shift = "W*0.045*$amount*lt(mod(T,0.24),0.10)*sin(29*T)"
            "geq=lum='lum(X,Y)':cb='cb(X+$shift,Y)':cr='cr(X-$shift,Y)'"
        }
        FilmClipEffect.RgbPulse -> {
            val shift = "W*0.04*$amount*(0.5+0.5*sin(8*T))"
            "geq=lum='lum(X,Y)':cb='cb(X+$shift,Y)':cr='cr(X-$shift,Y)'"
        }
        FilmClipEffect.ShakeImpact -> {
            val decay = "exp(-mod(T,0.8)*5.0)"
            val x = "X+W*0.048*$amount*$decay*sin(58*T)"
            val y = "Y+H*0.036*$amount*$decay*cos(47*T)"
            "geq=lum='lum($x,$y)':cb='cb($x,$y)':cr='cr($x,$y)'"
        }
        FilmClipEffect.ShakePulse -> {
            val pulse = "(0.5+0.5*sin(6.283*T))"
            val x = "X+W*0.032*$amount*$pulse*sin(16*T)"
            val y = "Y+H*0.024*$amount*$pulse*cos(13*T)"
            "geq=lum='lum($x,$y)':cb='cb($x,$y)':cr='cr($x,$y)'"
        }
        FilmClipEffect.ZoomGrow -> {
            val zoom = "(1+0.35*$amount*min(1,T/2.0))"
            val sx = "W/2+(X-W/2)/$zoom"
            val sy = "H/2+(Y-H/2)/$zoom"
            "geq=lum='lum($sx,$sy)':cb='cb($sx,$sy)':cr='cr($sx,$sy)'"
        }
        FilmClipEffect.ZoomPulse -> {
            val zoom = "(1+0.22*$amount*(0.5+0.5*sin(6.28*T)))"
            val sx = "W/2+(X-W/2)/$zoom"
            val sy = "H/2+(Y-H/2)/$zoom"
            "geq=lum='lum($sx,$sy)':cb='cb($sx,$sy)':cr='cr($sx,$sy)'"
        }
        FilmClipEffect.ZoomShrink -> {
            val zoom = "(1+0.35*$amount*max(0,1-T/2.0))"
            val sx = "W/2+(X-W/2)/$zoom"
            val sy = "H/2+(Y-H/2)/$zoom"
            "geq=lum='lum($sx,$sy)':cb='cb($sx,$sy)':cr='cr($sx,$sy)'"
        }
    }
}

private fun lightLeakFilter(
    amount: String,
    freq: String,
    uDelta: String,
    vDelta: String,
    lumaGain: String,
): String {
    val wave = "(0.35+0.65*max(0,sin($freq*T+X/max(1,W)*2.2-Y/max(1,H)*1.4)))*(1-0.4*X/max(1,W))"
    return "geq=lum='min(255,lum(X,Y)+$lumaGain*$amount*$wave)':" +
        "cb='clip(cb(X,Y)$uDelta*$amount*$wave,0,255)':" +
        "cr='clip(cr(X,Y)$vDelta*$amount*$wave,0,255)'"
}

internal data class FilmClipEffectFrame(
    val effect: FilmClipEffect = FilmClipEffect.None,
    val intensity: Float = 0f,
    val seconds: Float = 0f,
    val spatialScale: Float = 1f,
    val sampleBounds: FilmClipSampleBounds = FilmClipSampleBounds(),
)

internal data class FilmClipSampleBounds(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
)

/** 回転と反転を戻し、切り抜き枠をシェーダー入力の上原点座標へ変換する。 */
internal fun FilmClipSampleBounds.toSource(rotation: Int, mirror: Boolean, flip: Boolean): FilmClipSampleBounds {
    val bounds = when (rotation.mod(4)) {
        1 -> FilmClipSampleBounds(top, 1f - right, bottom, 1f - left)
        2 -> FilmClipSampleBounds(1f - right, 1f - bottom, 1f - left, 1f - top)
        3 -> FilmClipSampleBounds(1f - bottom, left, 1f - top, right)
        else -> this
    }
    return FilmClipSampleBounds(
        if (mirror) 1f - bounds.right else bounds.left,
        if (flip) 1f - bounds.bottom else bounds.top,
        if (mirror) 1f - bounds.left else bounds.right,
        if (flip) 1f - bounds.top else bounds.bottom,
    )
}

/** プレビューの映像面はクロップ前の寸法なので、短辺の比率を補正する。 */
internal fun FilmClipEffectFrame.forCrop(
    sourceWidth: Float,
    sourceHeight: Float,
    bounds: FilmClipSampleBounds,
    rotation: Int,
    mirror: Boolean,
    flip: Boolean,
): FilmClipEffectFrame {
    if (!effect.usesSpatialSampling) return this
    val sourceShortSide = minOf(sourceWidth, sourceHeight)
    if (sourceShortSide <= 0f) return this
    val croppedWidth = sourceWidth * (bounds.right - bounds.left)
    val croppedHeight = sourceHeight * (bounds.bottom - bounds.top)
    val sourceEffect = when {
        rotation.mod(2) == 0 -> effect
        effect == FilmClipEffect.HorizontalBlur -> FilmClipEffect.VerticalBlur
        effect == FilmClipEffect.VerticalBlur -> FilmClipEffect.HorizontalBlur
        else -> effect
    }
    return copy(
        effect = sourceEffect,
        spatialScale = minOf(croppedWidth, croppedHeight) / sourceShortSide,
        sampleBounds = bounds.toSource(rotation, mirror, flip),
    )
}

internal fun filmClipEffectFrame(
    settings: FastEditSettings, position: Long, start: Long, end: Long, reverse: Boolean,
    speedSegments: List<FilmSpeedSegment>? = null,
): FilmClipEffectFrame {
    if (settings.clipEffect == FilmClipEffect.None || settings.clipEffectIntensity == 0f) return FilmClipEffectFrame()
    val elapsed = (if (reverse) end - position else position - start).coerceAtLeast(0L)
    val seconds = if (!reverse && settings.speedKeyframes.isNotEmpty() && end > start) {
        val segments = speedSegments ?: filmSpeedSegments(start, end, settings.speedKeyframes, settings.speed)
        filmSpeedLocalAtSource(segments, position) / 1000f
    } else {
        elapsed / (1000f * settings.speed)
    }
    return filmClipEffectAtOutput(settings, seconds)
}

internal fun filmClipEffectAtOutput(settings: FastEditSettings, seconds: Float): FilmClipEffectFrame {
    if (settings.clipEffect == FilmClipEffect.None || settings.clipEffectIntensity == 0f) return FilmClipEffectFrame()
    return FilmClipEffectFrame(settings.clipEffect, settings.clipEffectIntensity / 100f, seconds)
}

/** タイムライン上のレイヤー経過時間は既に出力時刻なので、速度で割り直さない。 */
internal fun filmClipEffectAtTimelineMillis(settings: FastEditSettings, timelineMillis: Long): FilmClipEffectFrame =
    filmClipEffectAtOutput(settings, timelineMillis.coerceAtLeast(0L) / 1000f)
