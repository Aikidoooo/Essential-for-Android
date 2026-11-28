package jp.essential.app.feature.fastedit

/** 映像・画像クリップに適用する色調フィルターのプリセット。 */
internal enum class FilmFilterPreset(val label: String) {
    Original("オリジナル"),
    Colorful("カラフル"),
    Warm("ウォーム"),
    Cool("クール"),
    VcrRetro("VCRレトロ"),
    AgedFilm("オールドフィルム"),
    TealOrange("ティール＆オレンジ"),
    Noir("ノワール"),
    VividPop("ビビッドポップ"),
}

/** YUV色空間での補正係数および追加ルック係数。 */
internal data class FilmYuvLook(
    val saturationMultiplier: Float,
    val uOffset: Float,
    val vOffset: Float,
    val contrastMultiplier: Float = 1f,
    val brightnessOffset: Float = 0f,
    val vignetteAmount: Float = 0f,
    val grainAmount: Float = 0f,
)

/** プリセットと適用強度（0〜100）からYUV色調・質感パラメータを算出する。 */
internal fun filmYuvLook(preset: FilmFilterPreset, intensity: Float): FilmYuvLook {
    require(intensity.isFinite() && intensity in 0f..100f)
    val amount = intensity / 100f
    if (amount == 0f) return FilmYuvLook(1f, 0f, 0f)
    return when (preset) {
        FilmFilterPreset.Original -> FilmYuvLook(1f, 0f, 0f)
        FilmFilterPreset.Colorful -> FilmYuvLook(1f + .35f * amount, 0f, 0f)
        FilmFilterPreset.Warm -> FilmYuvLook(1f, -8f * amount, 3f * amount)
        FilmFilterPreset.Cool -> FilmYuvLook(1f, 8f * amount, -3f * amount)
        FilmFilterPreset.VcrRetro -> FilmYuvLook(
            saturationMultiplier = 1f - 0.12f * amount,
            uOffset = 5f * amount,
            vOffset = -2f * amount,
            contrastMultiplier = 1f - 0.10f * amount,
            brightnessOffset = 0.01f * amount,
            vignetteAmount = 0.20f * amount,
            grainAmount = 0.25f * amount,
        )
        FilmFilterPreset.AgedFilm -> FilmYuvLook(
            saturationMultiplier = 1f - 0.35f * amount,
            uOffset = -12f * amount,
            vOffset = 8f * amount,
            contrastMultiplier = 1f - 0.08f * amount,
            brightnessOffset = 0.03f * amount,
            vignetteAmount = 0.35f * amount,
            grainAmount = 0.30f * amount,
        )
        FilmFilterPreset.TealOrange -> FilmYuvLook(
            saturationMultiplier = 1f + 0.18f * amount,
            uOffset = -4f * amount,
            vOffset = 6f * amount,
            contrastMultiplier = 1f + 0.15f * amount,
        )
        FilmFilterPreset.Noir -> FilmYuvLook(
            saturationMultiplier = (1f - amount).coerceAtLeast(0f),
            uOffset = 0f,
            vOffset = 0f,
            contrastMultiplier = 1f + 0.32f * amount,
            vignetteAmount = 0.30f * amount,
            grainAmount = 0.15f * amount,
        )
        FilmFilterPreset.VividPop -> FilmYuvLook(
            saturationMultiplier = 1f + 0.55f * amount,
            uOffset = 0f,
            vOffset = 0f,
            contrastMultiplier = 1f + 0.12f * amount,
            brightnessOffset = 0.02f * amount,
        )
    }
}
