package jp.essential.app.feature.fastedit

/** クリップエフェクトのUI分類カテゴリ。 */
internal enum class FilmClipEffectCategory(val label: String) {
    Blur("ブラー"),
    Bokeh("ボケ"),
    Glow("グロー"),
    LightLeak("ライトリーク"),
    MosaicCrt("モザイク・CRT"),
    Glitch("グリッチ"),
    Shake("シェイク"),
    Zoom("ズーム"),
}

/** プレビューシェーダー（AGSL/GLSL）が使用するエフェクト処理ファミリー。 */
internal enum class FilmClipEffectFamily(val id: Int) {
    None(0),
    BoxBlur(1),
    GaussianBlur(2),
    Bokeh(3),
    Glow(4),
    LightLeak(5),
    PixelMosaic(6),
    Crt(7),
    Glitch(8),
    Shake(9),
    Zoom(10),
}

/**
 * プレビューシェーダー用の統一パラメータ群。
 * 各エフェクトは基本効果ファミリーと色味・ビネット・プリズム・走査線係数の組み合わせで表現する。
 */
internal data class FilmClipEffectShaderSpec(
    val family: FilmClipEffectFamily = FilmClipEffectFamily.None,
    val blurAxisX: Float = 0f,
    val blurAxisY: Float = 0f,
    val focusRadius: Float = 0f,
    val prismShift: Float = 0f,
    val glowBoost: Float = 0f,
    val glowThreshold: Float = 134f / 219f,
    val edgeEmphasis: Float = 0f,
    val tintR: Float = 0f,
    val tintG: Float = 0f,
    val tintB: Float = 0f,
    val vignetteBias: Float = 0f,
    val scanlineStrength: Float = 0f,
    val blockScale: Float = 1f,
    val cellPattern: Int = 0,
    val motionFreq: Float = 0f,
    val motionAmp: Float = 0f,
    val motionMode: Int = 0,
    val usesSpatialSampling: Boolean = false,
)

/** クリップエフェクトのメタデータと描画仕様。 */
internal data class FilmClipEffectDescriptor(
    val effect: FilmClipEffect,
    val label: String,
    val category: FilmClipEffectCategory?,
    val shader: FilmClipEffectShaderSpec,
)

private val filmClipEffectDescriptors: List<FilmClipEffectDescriptor> = listOf(
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.None,
        label = "なし",
        category = null,
        shader = FilmClipEffectShaderSpec(),
    ),
    // --- グリッチ・シェイク・ブラー・グロー（既存0..8互換） ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Glitch,
        label = "グリッチ",
        category = FilmClipEffectCategory.Glitch,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glitch,
            prismShift = 0.05f,
            motionFreq = 23f,
            motionAmp = 0.05f,
            motionMode = 1,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.EasyShake,
        label = "シェイク",
        category = FilmClipEffectCategory.Shake,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Shake,
            motionFreq = 43f,
            motionAmp = 0.025f,
            motionMode = 1,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Blur,
        label = "ぼかし",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.BoxBlur,
            blurAxisX = 1f,
            blurAxisY = 1f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Glow,
        label = "グロー",
        category = FilmClipEffectCategory.Glow,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glow,
            blurAxisX = 1f,
            blurAxisY = 1f,
            glowBoost = 0.55f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.HorizontalBlur,
        label = "横ぼかし",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.GaussianBlur,
            blurAxisX = 1f,
            blurAxisY = 0f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.VerticalBlur,
        label = "縦ぼかし",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.GaussianBlur,
            blurAxisX = 0f,
            blurAxisY = 1f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Pixelate,
        label = "ピクセル化",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.PixelMosaic,
            blockScale = 1f,
            cellPattern = 0,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.GaussianBlur,
        label = "ガウスぼかし",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.GaussianBlur,
            blurAxisX = 1f,
            blurAxisY = 1f,
            usesSpatialSampling = true,
        ),
    ),
    // --- ブラー拡張 ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.BlurChroma,
        label = "色収差ブラー",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.GaussianBlur,
            blurAxisX = 1f,
            blurAxisY = 1f,
            prismShift = 0.022f,
            usesSpatialSampling = true,
        ),
    ),
    // --- ボケ ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.BokehBlur,
        label = "ボケブラー",
        category = FilmClipEffectCategory.Bokeh,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Bokeh,
            blurAxisX = 1.25f,
            blurAxisY = 1.25f,
            glowBoost = 0.25f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.BokehColorful,
        label = "カラフルボケ",
        category = FilmClipEffectCategory.Bokeh,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Bokeh,
            blurAxisX = 1.2f,
            blurAxisY = 1.2f,
            prismShift = 0.015f,
            glowBoost = 0.35f,
            tintR = 0.18f,
            tintG = 0.10f,
            tintB = 0.24f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.BokehGolden,
        label = "ゴールドボケ",
        category = FilmClipEffectCategory.Bokeh,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Bokeh,
            blurAxisX = 1.2f,
            blurAxisY = 1.2f,
            glowBoost = 0.42f,
            tintR = 0.32f,
            tintG = 0.22f,
            tintB = 0.04f,
            vignetteBias = 0.12f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.BokehSparkle,
        label = "スパークルボケ",
        category = FilmClipEffectCategory.Bokeh,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Bokeh,
            blurAxisX = 1.15f,
            blurAxisY = 1.15f,
            glowBoost = 0.60f,
            tintR = 0.20f,
            tintG = 0.20f,
            tintB = 0.24f,
            motionFreq = 6f,
            usesSpatialSampling = true,
        ),
    ),
    // --- フォーカス系ブラー ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.EyeFocus,
        label = "アイフォーカス",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.GaussianBlur,
            blurAxisX = 1f,
            blurAxisY = 1f,
            focusRadius = 0.24f,
            vignetteBias = 0.18f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.FocusBlur,
        label = "フォーカスブラー",
        category = FilmClipEffectCategory.Blur,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.GaussianBlur,
            blurAxisX = 1.2f,
            blurAxisY = 1.2f,
            focusRadius = 0.16f,
            vignetteBias = 0.28f,
            usesSpatialSampling = true,
        ),
    ),
    // --- グロー拡張 ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.ChromaGlow,
        label = "クロマグロー",
        category = FilmClipEffectCategory.Glow,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glow,
            blurAxisX = 1.1f,
            blurAxisY = 1.1f,
            prismShift = 0.018f,
            glowBoost = 0.65f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.EdgeGlow,
        label = "エッジグロー",
        category = FilmClipEffectCategory.Glow,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glow,
            blurAxisX = 0.8f,
            blurAxisY = 0.8f,
            glowBoost = 0.45f,
            edgeEmphasis = 1f,
            tintR = 0.18f,
            tintG = 0.28f,
            tintB = 0.40f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Shine,
        label = "シャイン",
        category = FilmClipEffectCategory.Glow,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glow,
            blurAxisX = 1.35f,
            blurAxisY = 1.35f,
            glowBoost = 0.85f,
            tintR = 0.22f,
            tintG = 0.18f,
            tintB = 0.10f,
            usesSpatialSampling = true,
        ),
    ),
    // --- ライトリーク ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.LightLeakDreamy,
        label = "ドリーミーリーク",
        category = FilmClipEffectCategory.LightLeak,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.LightLeak,
            glowBoost = 0.45f,
            tintR = 0.42f,
            tintG = 0.18f,
            tintB = 0.48f,
            motionFreq = 2.1f,
            motionMode = 1,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.LightLeakSoft,
        label = "ソフトリーク",
        category = FilmClipEffectCategory.LightLeak,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.LightLeak,
            glowBoost = 0.35f,
            tintR = 0.45f,
            tintG = 0.32f,
            tintB = 0.22f,
            motionFreq = 1.5f,
            motionMode = 2,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.LightLeakVintage,
        label = "ビンテージリーク",
        category = FilmClipEffectCategory.LightLeak,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.LightLeak,
            glowBoost = 0.40f,
            tintR = 0.46f,
            tintG = 0.26f,
            tintB = 0.08f,
            vignetteBias = 0.28f,
            motionFreq = 1.8f,
            motionMode = 3,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.LightLeakWarm,
        label = "ウォームリーク",
        category = FilmClipEffectCategory.LightLeak,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.LightLeak,
            glowBoost = 0.55f,
            tintR = 0.55f,
            tintG = 0.22f,
            tintB = 0.06f,
            motionFreq = 2.4f,
            motionMode = 4,
        ),
    ),
    // --- モザイク・CRT ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.CrtGlow,
        label = "CRTグロー",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Crt,
            prismShift = 0.008f,
            glowBoost = 0.45f,
            tintR = 0.08f,
            tintG = 0.12f,
            tintB = 0.18f,
            vignetteBias = 0.26f,
            scanlineStrength = 0.45f,
            motionMode = 1,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.CrtRetro,
        label = "CRTレトロ",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Crt,
            prismShift = 0.014f,
            tintR = 0.12f,
            tintG = 0.08f,
            tintB = 0.04f,
            vignetteBias = 0.35f,
            scanlineStrength = 0.60f,
            motionMode = 2,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.CrtSecurity,
        label = "監視カメラCRT",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Crt,
            prismShift = 0.005f,
            tintR = 0.02f,
            tintG = 0.28f,
            tintB = 0.16f,
            vignetteBias = 0.40f,
            scanlineStrength = 0.72f,
            motionMode = 3,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Glass,
        label = "すりガラス",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.PixelMosaic,
            blurAxisX = 0.45f,
            blurAxisY = 0.45f,
            prismShift = 0.010f,
            blockScale = 0.55f,
            cellPattern = 2,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.StainedGlass,
        label = "ステンドグラス",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.PixelMosaic,
            blockScale = 0.85f,
            cellPattern = 3,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Blocks,
        label = "ブロック",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.PixelMosaic,
            blockScale = 1.35f,
            cellPattern = 1,
            motionFreq = 8f,
            usesSpatialSampling = true,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.Superhive,
        label = "ハニカム",
        category = FilmClipEffectCategory.MosaicCrt,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.PixelMosaic,
            blockScale = 0.90f,
            cellPattern = 4,
            usesSpatialSampling = true,
        ),
    ),
    // --- グリッチ拡張 ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.GlitchDigital,
        label = "デジタルグリッチ",
        category = FilmClipEffectCategory.Glitch,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glitch,
            prismShift = 0.065f,
            scanlineStrength = 0.25f,
            motionFreq = 37f,
            motionAmp = 0.07f,
            motionMode = 2,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.RgbDrift,
        label = "RGBドリフト",
        category = FilmClipEffectCategory.Glitch,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glitch,
            prismShift = 0.032f,
            motionFreq = 5f,
            motionAmp = 0.032f,
            motionMode = 3,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.RgbFlicker,
        label = "RGBフリッカー",
        category = FilmClipEffectCategory.Glitch,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glitch,
            prismShift = 0.045f,
            motionFreq = 29f,
            motionAmp = 0.045f,
            motionMode = 4,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.RgbPulse,
        label = "RGBパルス",
        category = FilmClipEffectCategory.Glitch,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Glitch,
            prismShift = 0.038f,
            motionFreq = 8f,
            motionAmp = 0.04f,
            motionMode = 5,
        ),
    ),
    // --- シェイク拡張 ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.ShakeImpact,
        label = "インパクトシェイク",
        category = FilmClipEffectCategory.Shake,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Shake,
            motionFreq = 58f,
            motionAmp = 0.048f,
            motionMode = 2,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.ShakePulse,
        label = "パルスシェイク",
        category = FilmClipEffectCategory.Shake,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Shake,
            motionFreq = 16f,
            motionAmp = 0.032f,
            motionMode = 3,
        ),
    ),
    // --- ズーム ---
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.ZoomGrow,
        label = "ズームグロウ",
        category = FilmClipEffectCategory.Zoom,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Zoom,
            motionFreq = 1.2f,
            motionAmp = 0.35f,
            motionMode = 1,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.ZoomPulse,
        label = "ズームパルス",
        category = FilmClipEffectCategory.Zoom,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Zoom,
            motionFreq = 6.28f,
            motionAmp = 0.22f,
            motionMode = 2,
        ),
    ),
    FilmClipEffectDescriptor(
        effect = FilmClipEffect.ZoomShrink,
        label = "ズームシュリンク",
        category = FilmClipEffectCategory.Zoom,
        shader = FilmClipEffectShaderSpec(
            family = FilmClipEffectFamily.Zoom,
            motionFreq = 1.2f,
            motionAmp = 0.35f,
            motionMode = 3,
        ),
    ),
)

private val descriptorByEffect: Map<FilmClipEffect, FilmClipEffectDescriptor> =
    filmClipEffectDescriptors.associateBy { it.effect }.also { map ->
        check(map.size == FilmClipEffect.entries.size) {
            "FilmClipEffectCatalog に未登録または重複するエフェクトがあります"
        }
    }

/** 指定エフェクトのカタログ定義を返す。 */
internal fun filmClipEffectDescriptor(effect: FilmClipEffect): FilmClipEffectDescriptor =
    descriptorByEffect.getValue(effect)

/** 指定エフェクトの日本語表示ラベルを返す。 */
internal fun filmClipEffectLabel(effect: FilmClipEffect): String =
    descriptorByEffect.getValue(effect).label

/** カテゴリに属するエフェクト一覧を登録順で返す。 */
internal fun filmClipEffectsByCategory(category: FilmClipEffectCategory): List<FilmClipEffectDescriptor> =
    filmClipEffectDescriptors.filter { it.category == category }

/** 全エフェクトのカタログ一覧を返す（`includeNone=false` で実質エフェクトのみ）。 */
internal fun allFilmClipEffectDescriptors(includeNone: Boolean = false): List<FilmClipEffectDescriptor> =
    if (includeNone) filmClipEffectDescriptors else filmClipEffectDescriptors.filter { it.effect != FilmClipEffect.None }
