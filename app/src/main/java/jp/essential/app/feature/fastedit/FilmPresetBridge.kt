package jp.essential.app.feature.fastedit

import kotlin.math.pow

/**
 * Lightroomのプリセット／プロファイルをFilm動画編集設定（FastEditSettings）へ写像する（LR-HELP-VIDEO-101 / 102）。
 */
internal fun PhotoPreset.toFilmSettings(base: FastEditSettings): FastEditSettings {
    fun selected(field: PhotoPresetField) = includedFields?.contains(field) != false
    val exposureBrightness = (exposure * 0.18f).coerceIn(-0.5f, 0.5f)
    val filter = when {
        selected(PhotoPresetField.Saturation) && saturation >= 1.2f -> FilmFilterPreset.Colorful
        includedFields == null && temperature >= 0.15f -> FilmFilterPreset.Warm
        includedFields == null && temperature <= -0.15f -> FilmFilterPreset.Cool
        else -> base.filterPreset
    }
    val filterIntensity = if (filter == base.filterPreset) base.filterIntensity else 60f
    return base.copy(
        brightness = if (selected(PhotoPresetField.Exposure)) exposureBrightness else base.brightness,
        contrast = if (selected(PhotoPresetField.Contrast)) contrast.coerceIn(0f, 2f) else base.contrast,
        saturation = if (selected(PhotoPresetField.Saturation)) saturation.coerceIn(0f, 2f) else base.saturation,
        shadows = if (selected(PhotoPresetField.Shadows)) shadows.coerceIn(-1f, 1f) else base.shadows,
        highlights = if (selected(PhotoPresetField.Highlights)) highlights.coerceIn(-1f, 1f) else base.highlights,
        vignette = if (selected(PhotoPresetField.Vignette)) vignette.coerceIn(0f, 1f) else base.vignette,
        grain = if (selected(PhotoPresetField.Grain)) grain.coerceIn(0f, 1f) else base.grain,
        filterPreset = filter,
        filterIntensity = filterIntensity,
    )
}

/**
 * PhotoProfileをFilm動画編集設定（FastEditSettings）へ適用する（LR-HELP-VIDEO-102）。
 */
internal fun PhotoProfile.toFilmSettings(base: FastEditSettings, intensity: Float = 1f): FastEditSettings {
    val amount = intensity.coerceIn(0f, 1f)
    if (amount == 0f) return base
    val targetContrast = (1f + (contrastGain - 1f) * amount).coerceIn(0f, 2f)
    val targetSaturation = if (monochrome) (1f - amount).coerceIn(0f, 2f) else (1f + (saturationGain - 1f) * amount).coerceIn(0f, 2f)
    val filter = when {
        saturationGain >= 1.2f && !monochrome -> FilmFilterPreset.Colorful
        warmthShift > 0.01f -> FilmFilterPreset.Warm
        warmthShift < -0.01f -> FilmFilterPreset.Cool
        else -> base.filterPreset
    }
    return base.copy(
        contrast = targetContrast,
        saturation = targetSaturation,
        filterPreset = filter,
        filterIntensity = if (filter == base.filterPreset) base.filterIntensity else (amount * 100f).coerceIn(0f, 100f),
    )
}

/** 露出値をリニアゲインへ変換する補助。 */
internal fun exposureGain(exposure: Float): Float = 2f.pow(exposure.coerceIn(-3f, 3f))
