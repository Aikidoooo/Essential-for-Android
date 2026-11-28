package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.TextureView
import android.view.View

/** SDRのBT.601輝度を使う近似。YUV各成分の中間クリップやHDR変換は再現しない。 */
internal fun filmPreviewColorMatrix(
    brightness: Float,
    saturation: Float,
    contrast: Float = 1f,
    filterPreset: FilmFilterPreset = FilmFilterPreset.Original,
    filterIntensity: Float = 0f,
): FloatArray {
    require(brightness.isFinite() && saturation.isFinite())
    val look = filmYuvLook(filterPreset, filterIntensity)
    val adjustedSaturation = saturation * look.saturationMultiplier
    val adjustedContrast = (contrast * look.contrastMultiplier).coerceIn(0f, 2f)
    val adjustedBrightness = (brightness + look.brightnessOffset).coerceIn(-1f, 1f)
    val weights = floatArrayOf(.299f, .587f, .114f)
    val result = FloatArray(20)
    for (row in 0..2) {
        for (column in 0..2) result[row * 5 + column] =
            (adjustedContrast - adjustedSaturation) * weights[column] + if (row == column) adjustedSaturation else 0f
        // 書き出しのlimited-range Y増分をRGBのフルレンジへ換算する。
        val uShift = when (row) { 0 -> 0f; 1 -> -.344136f * look.uOffset; else -> 1.772f * look.uOffset }
        val vShift = when (row) { 0 -> 1.402f * look.vOffset; 1 -> -.714136f * look.vOffset; else -> 0f }
        result[row * 5 + 4] = adjustedBrightness * 255f * 255f / 219f + (1f - adjustedContrast) * 127.5f + (uShift + vShift) * 255f / 224f
    }
    result[18] = 1f
    return result
}

/** フレームのCPU読戻しをせず、停止画面にも同じ動画面のフィルターを適用する。 */
internal fun applyFilmPreviewColor(
    view: TextureView,
    brightness: Float,
    saturation: Float,
    contrast: Float = 1f,
    filterPreset: FilmFilterPreset = FilmFilterPreset.Original,
    filterIntensity: Float = 0f,
    vignette: Float = 0f,
    grain: Float = 0f,
    shadows: Float = 0f,
    midtones: Float = 0f,
    highlights: Float = 0f,
    opacity: Float = 1f,
    manualCrop: FilmManualCrop = FilmManualCrop(),
    grading: PhotoColorGrading = PhotoColorGrading(),
    mixer: PhotoColorMixer = PhotoColorMixer(),
) {
    require(brightness.isFinite() && saturation.isFinite())
    val clampedOpacity = opacity.coerceIn(0f, 1f)
    val look = filmYuvLook(filterPreset, filterIntensity)
    val previous = view.tag
    val key = FilmPreviewColorKey(
        brightness = brightness,
        saturation = saturation,
        contrast = contrast,
        filterPreset = filterPreset,
        filterIntensity = filterIntensity,
        vignette = vignette,
        grain = grain,
        shadows = shadows,
        midtones = midtones,
        highlights = highlights,
        opacity = clampedOpacity,
        manualCrop = manualCrop,
        grading = grading,
        mixer = mixer,
    )
    if (previous == key) return
    view.tag = key
    if (view is FilmColorTextureView && view.applyYuvColor(
            brightness = brightness,
            saturation = saturation,
            contrast = contrast,
            filterPreset = filterPreset,
            filterIntensity = filterIntensity,
            vignette = vignette,
            grain = grain,
            shadows = shadows,
            midtones = midtones,
            highlights = highlights,
            opacity = clampedOpacity,
            manualCrop = manualCrop,
            grading = grading,
            mixer = mixer,
        )
    ) {
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.setLayerPaint(null)
        view.invalidate()
        return
    }
    val neutral = brightness == 0f && saturation == 1f && contrast == 1f &&
        look.saturationMultiplier == 1f && look.uOffset == 0f && look.vOffset == 0f &&
        look.contrastMultiplier == 1f && look.brightnessOffset == 0f
    val paint = if (neutral) null else Paint().apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix(filmPreviewColorMatrix(brightness, saturation, contrast, filterPreset, filterIntensity)))
    }
    if (view is FilmColorTextureView) {
        view.setFallbackOpacity(clampedOpacity)
    } else {
        view.alpha = clampedOpacity
    }
    view.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
    view.setLayerPaint(paint)
    view.invalidate()
}

internal data class FilmPreviewColorKey(
    val brightness: Float,
    val saturation: Float,
    val contrast: Float,
    val filterPreset: FilmFilterPreset,
    val filterIntensity: Float,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val shadows: Float = 0f,
    val midtones: Float = 0f,
    val highlights: Float = 0f,
    val opacity: Float = 1f,
    val manualCrop: FilmManualCrop = FilmManualCrop(),
    val grading: PhotoColorGrading = PhotoColorGrading(),
    val mixer: PhotoColorMixer = PhotoColorMixer(),
)

/** 動画面ごとにシェーダーを一度作り、値の更新時だけuniformと描画効果を更新する。 */
internal class FilmColorTextureView(context: Context) : TextureView(context) {
    @Volatile internal var onPreviewDiagnostic: ((String) -> Unit)? = null
    init { isOpaque = false }
    private var shader: RuntimeShader? = null
    private var shaderUnavailable = false
    private var renderer: FilmPreviewGlRenderer? = null
    private var clipEffect = FilmClipEffectFrame()
    fun applyClipEffect(frame: FilmClipEffectFrame) {
        if (clipEffect == frame) return
        clipEffect = frame
        val direct = renderer
        if (direct != null) direct.setClipEffect(frame)
        else if (Build.VERSION.SDK_INT >= 33 && !shaderUnavailable) tag = null
    }
    private var surfaceGeneration = 0
    private var brightness = 0f
    private var saturation = 1f
    private var contrast = 1f
    private var filterPreset = FilmFilterPreset.Original
    private var filterIntensity = 0f
    private var vignette = 0f
    private var grain = 0f
    private var shadows = 0f
    private var midtones = 0f
    private var highlights = 0f
    private var opacity = 1f
    private var manualCrop = FilmManualCrop()
    private var grading = PhotoColorGrading()
    private var mixer = PhotoColorMixer()
    private var outputVisible = true
    internal val usesDirectRendering get() = renderer != null

    internal fun setFallbackOpacity(value: Float) {
        opacity = value.coerceIn(0f, 1f)
        if (renderer == null) {
            alpha = if (outputVisible) opacity else 0f
        }
    }

    fun openVideoSurface(
        texture: android.graphics.SurfaceTexture,
        width: Int,
        height: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        directRendering: Boolean,
        onReady: (android.view.Surface) -> Unit,
    ) {
        closeVideoSurface()
        if (!directRendering) {
            alpha = if (outputVisible) opacity else 0f
            onReady(android.view.Surface(texture))
            return
        }
        alpha = 1f
        val generation = surfaceGeneration
        val next = FilmPreviewGlRenderer(
            texture, width, height, sourceWidth, sourceHeight,
            onReady = { surface ->
                post {
                    if (surfaceGeneration == generation && isAvailable && surfaceTexture === texture) onReady(surface)
                }
            },
            onFailure = { error ->
                post {
                    if (surfaceGeneration == generation && isAvailable && surfaceTexture === texture) {
                        renderer = null
                        alpha = if (outputVisible) opacity else 0f
                        android.util.Log.w("FilmPreviewColor", "直接描画を利用できないため表示後の補正へ戻します", error)
                        tag = null
                        applyFilmPreviewColor(
                            this, brightness, saturation, contrast, filterPreset, filterIntensity,
                            vignette, grain, shadows, midtones, highlights, opacity, manualCrop, grading, mixer,
                        )
                        onReady(android.view.Surface(texture))
                    }
                }
            },
            onTrace = { action -> onPreviewDiagnostic?.invoke(action) },
        )
        renderer = next
        next.setClipEffect(clipEffect)
        next.setOutputVisible(outputVisible)
        next.setColor(
            brightness, saturation, contrast, filterPreset, filterIntensity,
            vignette, grain, shadows, midtones, highlights, opacity, manualCrop, grading, mixer,
        )
        // Surface生成前に設定したfallback効果を残すと、初期補正だけ二重に掛かる。
        tag = null
        applyFilmPreviewColor(
            this, brightness, saturation, contrast, filterPreset, filterIntensity,
            vignette, grain, shadows, midtones, highlights, opacity, manualCrop, grading, mixer,
        )
    }

    fun resizeVideoSurface(width: Int, height: Int) { renderer?.resize(width, height) }

    fun setOutputVisible(visible: Boolean) {
        outputVisible = visible
        renderer?.setOutputVisible(visible)
        if (isAvailable && renderer == null) alpha = if (visible) opacity else 0f
    }

    fun closeVideoSurface() {
        surfaceGeneration++
        renderer?.close()
        renderer = null
    }

    fun applyYuvColor(
        brightness: Float,
        saturation: Float,
        contrast: Float = 1f,
        filterPreset: FilmFilterPreset = FilmFilterPreset.Original,
        filterIntensity: Float = 0f,
        vignette: Float = 0f,
        grain: Float = 0f,
        shadows: Float = 0f,
        midtones: Float = 0f,
        highlights: Float = 0f,
        opacity: Float = 1f,
        manualCrop: FilmManualCrop = FilmManualCrop(),
        grading: PhotoColorGrading = PhotoColorGrading(),
        mixer: PhotoColorMixer = PhotoColorMixer(),
    ): Boolean {
        this.brightness = brightness
        this.saturation = saturation
        this.contrast = contrast
        this.filterPreset = filterPreset
        this.filterIntensity = filterIntensity
        this.vignette = vignette
        this.grain = grain
        this.shadows = shadows
        this.midtones = midtones
        this.highlights = highlights
        this.opacity = opacity.coerceIn(0f, 1f)
        this.manualCrop = manualCrop
        this.grading = grading
        this.mixer = mixer
        val look = filmYuvLook(filterPreset, filterIntensity)
        renderer?.let {
            it.setColor(
                brightness, saturation, contrast, filterPreset, filterIntensity,
                vignette, grain, shadows, midtones, highlights, this.opacity, manualCrop, grading, mixer,
            )
            if (Build.VERSION.SDK_INT >= 31) setRenderEffect(null)
            return true
        }
        if (Build.VERSION.SDK_INT < 33 || shaderUnavailable) return false
        val cropTransform = manualCrop.normalized()
        val effectiveContrast = (contrast * look.contrastMultiplier).coerceIn(0f, 2f)
        val effectiveBrightness = (brightness + look.brightnessOffset).coerceIn(-1f, 1f)
        val effectiveVignette = (vignette + look.vignetteAmount).coerceIn(0f, 1f)
        val effectiveGrain = (grain + look.grainAmount).coerceIn(0f, 1f)
        return try {
            if (effectiveBrightness == 0f && saturation == 1f && effectiveContrast == 1f &&
                shadows == 0f && midtones == 0f && highlights == 0f &&
                look.saturationMultiplier == 1f && look.uOffset == 0f && look.vOffset == 0f &&
                effectiveVignette == 0f && effectiveGrain == 0f &&
                grading.isIdentity && mixer.isIdentity && clipEffect.intensity == 0f && this.opacity == 1f && cropTransform.isIdentityGeometry
            ) {
                setRenderEffect(null)
            } else {
                val effectShader = shader ?: RuntimeShader(FILM_YUV_PREVIEW_SHADER).also { shader = it }
                val spec = filmClipEffectDescriptor(clipEffect.effect).shader
                listOf("gradeShadows", "gradeMidtones", "gradeHighlights", "gradeGlobal").forEachIndexed { index, uniform ->
                    effectShader.setFloatUniform(uniform, filmGradeVector(grading.band(index)))
                }
                effectShader.setFloatUniform("gradeSettings", grading.blending, grading.balance, 0f, if (grading.isIdentity) 0f else 1f)
                effectShader.setFloatUniform("mixerEnabled", if (mixer.isIdentity) 0f else 1f)
                for (bandIndex in 0 until 8) {
                    val b = mixer.bands[bandIndex]
                    effectShader.setFloatUniform("mixerBand$bandIndex", b.hue, b.saturation, b.luminance, 0f)
                }
                effectShader.setFloatUniform("brightness", effectiveBrightness)
                effectShader.setFloatUniform("saturation", saturation)
                effectShader.setFloatUniform("contrast", effectiveContrast)
                effectShader.setFloatUniform("shadows", shadows)
                effectShader.setFloatUniform("midtones", midtones)
                effectShader.setFloatUniform("highlights", highlights)
                effectShader.setFloatUniform("lookSaturation", look.saturationMultiplier)
                effectShader.setFloatUniform("lookUOffset", look.uOffset)
                effectShader.setFloatUniform("lookVOffset", look.vOffset)
                effectShader.setFloatUniform("vignette", effectiveVignette)
                effectShader.setFloatUniform("grain", effectiveGrain)
                effectShader.setFloatUniform("opacity", this.opacity)
                effectShader.setFloatUniform(
                    "cropTransform",
                    cropTransform.panX,
                    cropTransform.panY,
                    cropTransform.zoom,
                    cropTransform.straightenRadians,
                )
                effectShader.setFloatUniform(
                    "clipEffect",
                    clipEffect.effect.ordinal.toFloat(),
                    clipEffect.intensity,
                    clipEffect.seconds,
                    clipEffect.spatialScale,
                )
                val bounds = clipEffect.sampleBounds
                effectShader.setFloatUniform("clipSampleBounds", bounds.left, bounds.top, bounds.right, bounds.bottom)
                effectShader.setFloatUniform(
                    "clipEffectParams0",
                    spec.family.id.toFloat(),
                    spec.blurAxisX,
                    spec.blurAxisY,
                    spec.prismShift,
                )
                effectShader.setFloatUniform(
                    "clipEffectParams1",
                    spec.glowBoost,
                    spec.focusRadius,
                    spec.scanlineStrength,
                    spec.vignetteBias,
                )
                effectShader.setFloatUniform(
                    "clipEffectParams2",
                    spec.tintR,
                    spec.tintG,
                    spec.tintB,
                    if (spec.family == FilmClipEffectFamily.Glow) spec.edgeEmphasis else spec.cellPattern.toFloat(),
                )
                effectShader.setFloatUniform(
                    "clipEffectParams3",
                    spec.motionFreq,
                    spec.motionAmp,
                    spec.motionMode.toFloat(),
                    spec.blockScale,
                )
                effectShader.setFloatUniform("resolution", width.coerceAtLeast(1).toFloat(), height.coerceAtLeast(1).toFloat())
                setRenderEffect(RenderEffect.createRuntimeShaderEffect(effectShader, "contents"))
            }
            true
        } catch (error: RuntimeException) {
            shaderUnavailable = true
            setRenderEffect(null)
            android.util.Log.w("FilmPreviewColor", "YUVプレビューを利用できないためRGB近似へ戻します", error)
            false
        }
    }
}

// RGBへ復号済みのSDRからBT.601のlimited-range YUVを復元する近似。
// 元YUVからRGBへ復号した時点の色域外クリップやデコーダーの差は取り戻せない。
internal val FILM_YUV_PREVIEW_SHADER = """
${filmGradingShader("float3", "float4")}
${filmColorMixerShader("float3", "float4")}
uniform shader contents;
uniform float brightness;
uniform float saturation;
uniform float contrast;
uniform float shadows;
uniform float midtones;
uniform float highlights;
uniform float lookSaturation;
uniform float lookUOffset;
uniform float lookVOffset;
uniform float vignette;
uniform float grain;
uniform float opacity;
uniform float4 cropTransform;
uniform float2 resolution;
uniform float4 clipEffect;
uniform float4 clipSampleBounds;
uniform float4 clipEffectParams0;
uniform float4 clipEffectParams1;
uniform float4 clipEffectParams2;
uniform float4 clipEffectParams3;
float3 unpremultiply(half4 color) {
    return float3(color.rgb) / max(float(color.a), 0.00001);
}
float2 videoPoint(float2 point) {
    if (resolution.x <= 0.0 || resolution.y <= 0.0) return point;
    return clamp(point, float2(0.5), max(float2(0.5), resolution - 0.5));
}
float2 applyCrop2d(float2 uv) {
    float panX = cropTransform.x;
    float panY = cropTransform.y;
    float zoom = max(1.0, cropTransform.z);
    float angle = cropTransform.w;
    if (zoom == 1.0 && panX == 0.0 && panY == 0.0 && angle == 0.0) return uv;
    float2 safeRes = max(resolution, float2(1.0));
    float aspect = safeRes.x / safeRes.y;
    float2 d = uv - 0.5;
    if (angle != 0.0) {
        float c = cos(-angle);
        float s = sin(-angle);
        d.x *= aspect;
        d = float2(d.x * c - d.y * s, d.x * s + d.y * c);
        d.x /= aspect;
    }
    return 0.5 + d / zoom + float2(panX, panY) * 0.5 * (1.0 - 1.0 / zoom);
}
half4 main(float2 point) {
    float family = clipEffectParams0.x;
    float intensity = clipEffect.y;
    float t = clipEffect.z;
    float spatialScale = clipEffect.w;
    float prismShift = clipEffectParams0.w;
    float glowBoost = clipEffectParams1.x;
    float focusRadius = clipEffectParams1.y;
    float scanlineStrength = clipEffectParams1.z;
    float vignetteBias = clipEffectParams1.w;
    float3 effectTint = clipEffectParams2.xyz;
    float cellOrEdge = clipEffectParams2.w;
    float motionFreq = clipEffectParams3.x;
    float motionAmp = clipEffectParams3.y;
    float motionMode = clipEffectParams3.z;
    float blockScale = clipEffectParams3.w;

    float2 safeRes = max(resolution, float2(1.0));
    float2 baseUv = applyCrop2d(point / safeRes);
    float2 basePoint = (resolution.x <= 0.0 || resolution.y <= 0.0) ? point : baseUv * safeRes;
    float2 offset = float2(0.0);
    float shift = 0.0;
    float prism = prismShift * intensity * resolution.x;

    if (intensity > 0.0) {
        if (family == 10.0) {
            float z = 1.0;
            if (motionMode == 1.0) z = 1.0 + motionAmp * intensity * min(1.0, t / 2.0);
            else if (motionMode == 2.0) z = 1.0 + motionAmp * intensity * (0.5 + 0.5 * sin(motionFreq * t));
            else z = 1.0 + motionAmp * intensity * max(0.0, 1.0 - t / 2.0);
            baseUv = 0.5 + (baseUv - 0.5) / max(0.01, z);
            basePoint = baseUv * resolution;
        } else if (family == 9.0) {
            if (motionMode == 1.0) {
                offset = intensity * resolution * float2(0.025 * sin(43.0 * t), 0.018 * sin(31.0 * t));
            } else if (motionMode == 2.0) {
                float decay = exp(-mod(t, 0.8) * 5.0);
                offset = intensity * decay * resolution * float2(motionAmp * sin(motionFreq * t), motionAmp * 0.75 * cos(47.0 * t));
            } else {
                float pulse = 0.5 + 0.5 * sin(6.283 * t);
                offset = intensity * pulse * resolution * float2(motionAmp * sin(motionFreq * t), motionAmp * 0.75 * cos(13.0 * t));
            }
        } else if (family == 8.0) {
            if (motionMode == 1.0) {
                if (mod(t, 0.37) < 0.12) {
                    shift = motionAmp * intensity * resolution.x * sin(motionFreq * t + floor(12.0 * baseUv.y));
                    offset.x = shift;
                } else {
                    prism = 0.0;
                }
            } else if (motionMode == 2.0) {
                if (mod(t, 0.29) < 0.14) {
                    shift = motionAmp * intensity * resolution.x * sin(motionFreq * t + floor(16.0 * baseUv.y));
                    offset.x = shift;
                    prism = shift;
                } else {
                    prism = 0.0;
                }
            } else if (motionMode == 3.0) {
                prism = prismShift * intensity * resolution.x * sin(motionFreq * t);
            } else if (motionMode == 4.0) {
                prism = (mod(t, 0.24) < 0.10) ? prismShift * intensity * resolution.x * sin(motionFreq * t) : 0.0;
            } else {
                prism = prismShift * intensity * resolution.x * (0.5 + 0.5 * sin(motionFreq * t));
            }
        }
    } else {
        prism = 0.0;
    }

    float2 activePoint = basePoint + offset;
    half4 source = contents.eval(videoPoint(activePoint));
    float cellEdgeDarken = 1.0;

    if (intensity > 0.0 && family == 6.0) {
        if (cellOrEdge == 2.0) {
            float2 refractDelta = min(resolution.x, resolution.y) * 0.014 * intensity * float2(
                sin(activePoint.x * 0.25 + activePoint.y * 0.18),
                cos(activePoint.y * 0.25 - activePoint.x * 0.18)
            );
            source = contents.eval(videoPoint(activePoint + refractDelta));
        } else {
            float block = clamp(floor($FILM_PIXEL_BLOCK_RATIO * blockScale * min(resolution.x, resolution.y) * spatialScale * intensity + 0.5), 1.0, $FILM_PIXEL_BLOCK_MAX);
            float2 lower = clipSampleBounds.xy * resolution;
            float2 upper = clipSampleBounds.zw * resolution;
            float2 inset = min(float2(0.5), (upper - lower) * 0.5);
            float2 clampedPt = clamp(activePoint, lower + inset, upper - inset);
            if (cellOrEdge == 4.0) {
                float rowIndex = floor((clampedPt.y - lower.y) / block);
                float rowOffset = mod(rowIndex, 2.0) * (block * 0.5);
                float2 start = lower + float2(floor((clampedPt.x - lower.x + rowOffset) / block) * block - rowOffset, rowIndex * block);
                float2 center = (start + min(start + block, upper)) * 0.5;
                source = contents.eval(videoPoint(center));
            } else {
                float2 start = lower + floor((clampedPt - lower) / block) * block;
                float2 center = (start + min(start + block, upper)) * 0.5;
                source = contents.eval(videoPoint(center));
                if (cellOrEdge == 3.0) {
                    float2 inCell = mod(clampedPt - lower, block);
                    if (inCell.x < 2.0 || inCell.y < 2.0) cellEdgeDarken = 1.0 - 0.55 * intensity;
                }
            }
        }
    } else if (intensity > 0.0 && (family == 1.0 || family == 2.0 || family == 3.0 || family == 4.0)) {
        // 3点ガウス求積でボックス・ガウスぼかしを近似し、枠外の座標は反射する。
        bool gaussian = family == 2.0 || family == 3.0;
        float strength = (family == 4.0 && cellOrEdge == 0.0) ? 1.0 : intensity;
        float baseRatio = gaussian ? $FILM_BLUR_RADIUS_RATIO : $FILM_BLUR_PREVIEW_SAMPLE_RATIO;
        float stepSize = baseRatio * strength * spatialScale * min(resolution.x, resolution.y);
        float2 lower = clipSampleBounds.xy * resolution;
        float2 upper = clipSampleBounds.zw * resolution;
        float2 span = upper - lower;
        float2 inset = min(float2(0.5), 0.5 * span);
        float4 samples = float4(0.0);
        for (int y = -1; y <= 1; ++y) {
            for (int x = -1; x <= 1; ++x) {
                float2 samplePoint = activePoint + float2(float(x) * clipEffectParams0.y, float(y) * clipEffectParams0.z) * stepSize;
                samplePoint = lower + span - abs(span - mod(samplePoint - lower, 2.0 * span));
                samplePoint = clamp(samplePoint, lower + inset, upper - inset);
                float weightX = gaussian ? (x == 0 ? 2.0 / 3.0 : 1.0 / 6.0) : (x == 0 ? 4.0 / 9.0 : 5.0 / 18.0);
                float weightY = gaussian ? (y == 0 ? 2.0 / 3.0 : 1.0 / 6.0) : (y == 0 ? 4.0 / 9.0 : 5.0 / 18.0);
                samples += float4(contents.eval(videoPoint(samplePoint))) * weightX * weightY;
            }
        }
        if (family == 4.0) {
            if (cellOrEdge > 0.0) {
                float3 edge = abs(float3(source.rgb) - samples.rgb) * 1.8 * intensity;
                source.rgb = min(half3(source.a), source.rgb + half3(edge + effectTint * length(edge) * 0.4) * source.a);
            } else {
                float halo = max(0.0, dot(samples.rgb, float3(0.299, 0.587, 0.114)) - 134.0 / 219.0) * glowBoost * intensity;
                source.rgb = min(half3(source.a), source.rgb + half3(halo + effectTint * halo * 0.65) * source.a);
            }
        } else if (family == 3.0) {
            float lumaSample = dot(samples.rgb, float3(0.299, 0.587, 0.114));
            float sparkle = max(0.0, lumaSample - 0.55) * glowBoost * intensity;
            source = half4(min(float3(samples.a), samples.rgb + (sparkle + effectTint * intensity * 0.25) * samples.a), samples.a);
        } else if (focusRadius > 0.0) {
            float dist = length(baseUv - 0.5);
            float weight = clamp((dist - focusRadius) / max(0.05, focusRadius), 0.0, 1.0);
            source = mix(source, half4(samples), half(weight));
        } else {
            source = half4(samples);
        }
    }

    float alpha = float(source.a);
    if (alpha <= 0.0) return half4(0.0);
    float3 rgb = unpremultiply(source) * cellEdgeDarken;
    float3 cbSource = rgb;
    float3 crSource = rgb;
    if (prism != 0.0) {
        cbSource = unpremultiply(contents.eval(videoPoint(activePoint + float2(1.5 * prism, 0.0))));
        crSource = unpremultiply(contents.eval(videoPoint(activePoint - float2(prism, 0.0))));
    }
    float y = 16.0 + 219.0 * dot(rgb, float3(0.299, 0.587, 0.114));
    float u = 128.0 + 224.0 * dot(cbSource, float3(-0.168736, -0.331264, 0.5));
    float v = 128.0 + 224.0 * dot(crSource, float3(0.5, -0.418688, -0.081312));
    y = floor(clamp((y - 125.5) * contrast + 125.5 + brightness * 255.0, 0.0, 255.0));
    float tone = y / 255.0;
    y = clamp(y + shadows * 64.0 * (1.0 - tone) * (1.0 - tone) + highlights * 64.0 * tone * tone + midtones * 32.0 * 4.0 * tone * (1.0 - tone), 0.0, 255.0);
    u = floor(clamp((u - 128.0) * saturation * lookSaturation + 128.0 + lookUOffset, 0.0, 255.0));
    v = floor(clamp((v - 128.0) * saturation * lookSaturation + 128.0 + lookVOffset, 0.0, 255.0));
    float luma = (y - 16.0) / 219.0;
    float cb = (u - 128.0) / 224.0;
    float cr = (v - 128.0) / 224.0;
    float3 result = clamp(float3(luma + 1.402 * cr, luma - 0.344136 * cb - 0.714136 * cr, luma + 1.772 * cb), 0.0, 1.0);

    result = applyFilmColorMixer(result);
    result = applyFilmGrading(result);
    if (intensity > 0.0) {
        if (family == 5.0) {
            float wave = (0.35 + 0.65 * max(0.0, sin(motionFreq * t + baseUv.x * 2.2 - baseUv.y * 1.4))) * (1.0 - 0.4 * baseUv.x);
            result = clamp(result + effectTint * intensity * wave * (0.6 + glowBoost), 0.0, 1.0);
        } else if (family == 7.0) {
            float scan = 0.5 + 0.5 * sin(point.y * 1.5);
            result *= 1.0 - scanlineStrength * intensity * 0.45 * scan;
            if (motionMode == 3.0) {
                float mono = dot(result, float3(0.299, 0.587, 0.114));
                result = mix(result, float3(mono * 0.45, mono * 1.05, mono * 0.70), intensity * 0.75);
            }
            result = clamp(result + effectTint * intensity * 0.35, 0.0, 1.0);
        }
    }

    float2 uv = point / resolution;
    float distanceFromCenter = length(uv - 0.5);
    float edge = clamp((distanceFromCenter - 0.35) / 0.5, 0.0, 1.0);
    float totalVignette = clamp(vignette + vignetteBias * intensity, 0.0, 1.0);
    result *= 1.0 - totalVignette * edge * edge * (3.0 - 2.0 * edge);
    float noise = fract(sin(dot(point, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
    result = clamp(result + noise * grain * 0.28, 0.0, 1.0);
    float finalAlpha = alpha * opacity;
    return half4(half3(result * finalAlpha), half(finalAlpha));
}
"""
