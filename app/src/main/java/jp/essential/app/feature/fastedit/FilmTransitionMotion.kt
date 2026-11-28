package jp.essential.app.feature.fastedit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** トランジションの大分類。 */
internal enum class FilmTransitionCategory {
    Cut,
    Fade,
    Slide,
    Wipe,
    Zoom,
    Rotate,
    Stylized,
}

/** プレビュー合成面へ適用するフレーム単位のトランジション変換パラメータ。 */
internal data class FilmTransitionTransform(
    val shiftX: Float = 0f,
    val shiftY: Float = 0f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val alpha: Float = 1f,
    val clipLeft: Float = 0f,
    val clipTop: Float = 0f,
    val clipRight: Float = 1f,
    val clipBottom: Float = 1f,
    val flashWhite: Float = 0f,
    val blurAmount: Float = 0f,
    val glitchAmount: Float = 0f,
    val lightLeakAmount: Float = 0f,
    val clockSweepFraction: Float = -1f,
    val blindsCount: Int = 0,
    val blindsReveal: Float = 1f,
    val circleOpenRadius: Float = -1f,
    val circleCloseRadius: Float = -1f,
    val glitchProgress: Float = -1f,
)

/**
 * 接続（Cut以外）を書き出し用のxfade遷移名へ変換する。
 * 表示側の重ね合わせは[filmTransitionShift]と[filmTransitionTransform]で同じ進行度を使う。
 */
internal fun filmXfadeTransition(type: FilmTransition): String = when (type) {
    FilmTransition.Dissolve -> "fade"
    FilmTransition.FadeBlack -> "custom:expr='if(lte(P,0.5),B*(1-2*P),A*(2*P-1))'"
    FilmTransition.SlideLeft -> "slideleft"
    FilmTransition.SlideRight -> "slideright"
    FilmTransition.SlideUp -> "slideup"
    FilmTransition.SlideDown -> "slidedown"
    FilmTransition.WipeLeft -> "wipeleft"
    FilmTransition.WipeRight -> "wiperight"
    FilmTransition.WipeUp -> "wipeup"
    FilmTransition.WipeDown -> "wipedown"
    FilmTransition.CrossZoom -> "zoomin"
    FilmTransition.ZoomIn -> "circleopen"
    FilmTransition.ZoomOut -> "circleclose"
    FilmTransition.Spin -> "radial"
    FilmTransition.ClockWipe -> "radial"
    FilmTransition.Blinds -> "custom:expr='if(lt(mod(X+max(1,W/16),max(1,W/8)),max(1,W/8)*(3*P*P-2*P*P*P)),A,B)'"
    FilmTransition.FlashWhite -> "custom:expr='if(lte(P,0.5),B*(1-2*P)+255*(2*P),A*(2*P-1)+255*(2-2*P))'"
    FilmTransition.BlurDissolve -> "hblur"
    FilmTransition.Glitch -> "custom:expr='if(lt(mod(floor(Y/max(1,H/12))*0.37+P*3.1,1.0),P),A,B)'"
    FilmTransition.LightLeak -> "custom:expr='clip(B*(1-P)+A*P+sin(P*PI)*140*(1-0.5*X/max(1,W)),0,255)'"
    FilmTransition.Cut -> error("接続設定が不正です")
}

/** トランジション種別の日本語表示ラベルを返す。 */
internal fun filmTransitionLabel(type: FilmTransition): String = when (type) {
    FilmTransition.Cut -> "なし"
    FilmTransition.Dissolve -> "ディゾルブ"
    FilmTransition.FadeBlack -> "暗転"
    FilmTransition.SlideLeft -> "左へ"
    FilmTransition.SlideRight -> "右へ"
    FilmTransition.SlideUp -> "上へ"
    FilmTransition.SlideDown -> "下へ"
    FilmTransition.WipeLeft -> "左ワイプ"
    FilmTransition.WipeRight -> "右ワイプ"
    FilmTransition.WipeUp -> "上ワイプ"
    FilmTransition.WipeDown -> "下ワイプ"
    FilmTransition.CrossZoom -> "クロスズーム"
    FilmTransition.ZoomIn -> "ズームイン"
    FilmTransition.ZoomOut -> "ズームアウト"
    FilmTransition.Spin -> "スピン"
    FilmTransition.ClockWipe -> "クロックワイプ"
    FilmTransition.Blinds -> "ブラインド"
    FilmTransition.FlashWhite -> "フラッシュ"
    FilmTransition.BlurDissolve -> "ブラーディゾルブ"
    FilmTransition.Glitch -> "グリッチ"
    FilmTransition.LightLeak -> "ライトリーク"
}

/** トランジションの分類カテゴリを返す。 */
internal fun filmTransitionCategory(type: FilmTransition): FilmTransitionCategory = when (type) {
    FilmTransition.Cut -> FilmTransitionCategory.Cut
    FilmTransition.Dissolve, FilmTransition.FadeBlack, FilmTransition.FlashWhite, FilmTransition.BlurDissolve -> FilmTransitionCategory.Fade
    FilmTransition.SlideLeft, FilmTransition.SlideRight, FilmTransition.SlideUp, FilmTransition.SlideDown -> FilmTransitionCategory.Slide
    FilmTransition.WipeLeft, FilmTransition.WipeRight, FilmTransition.WipeUp, FilmTransition.WipeDown, FilmTransition.ClockWipe, FilmTransition.Blinds -> FilmTransitionCategory.Wipe
    FilmTransition.CrossZoom, FilmTransition.ZoomIn, FilmTransition.ZoomOut -> FilmTransitionCategory.Zoom
    FilmTransition.Spin -> FilmTransitionCategory.Rotate
    FilmTransition.Glitch, FilmTransition.LightLeak -> FilmTransitionCategory.Stylized
}

/** 進行度（0..1）に対する滑らかなイージングカーブ（3次スムーズステップ）。 */
internal fun filmTransitionEase(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return p * p * (3f - 2f * p)
}

/**
 * 画面幅・高さに対する平行移動量（横, 縦）を返す。
 * incomingがtrueのときは入ってくる側の面、falseのときは出ていく側の面として扱う。
 */
internal fun filmTransitionShift(type: FilmTransition, incoming: Boolean, progress: Float): Pair<Float, Float> {
    val p = progress.coerceIn(0f, 1f)
    // -0.0fは描画では同じだが、期待値比較と診断表示を単純にするため0.0fへ揃える。
    fun zero(v: Float) = if (v == 0f) 0f else v
    return when (type) {
        FilmTransition.SlideLeft -> zero(if (incoming) 1f - p else -p) to 0f
        FilmTransition.SlideRight -> zero(if (incoming) p - 1f else p) to 0f
        FilmTransition.SlideUp -> 0f to zero(if (incoming) 1f - p else -p)
        FilmTransition.SlideDown -> 0f to zero(if (incoming) p - 1f else p)
        else -> 0f to 0f
    }
}

/** 上下左右のスライドは面の移動だけで重ねるため、基底の不透明度は変えない。 */
internal fun filmTransitionSlides(type: FilmTransition): Boolean = when (type) {
    FilmTransition.SlideLeft, FilmTransition.SlideRight, FilmTransition.SlideUp, FilmTransition.SlideDown -> true
    else -> false
}

/**
 * 全21種トランジションのプレビュー合成用トランスフォームを計算する。
 */
internal fun filmTransitionTransform(type: FilmTransition, incoming: Boolean, progress: Float): FilmTransitionTransform {
    val p = progress.coerceIn(0f, 1f)
    val peak = sin(p * PI).toFloat().coerceIn(0f, 1f)
    return when (type) {
        FilmTransition.Cut -> FilmTransitionTransform(
            alpha = if (incoming) (if (p >= 1f) 1f else 0f) else (if (p < 1f) 1f else 0f),
        )
        FilmTransition.Dissolve -> FilmTransitionTransform(
            alpha = if (incoming) p else 1f - p,
        )
        FilmTransition.FadeBlack -> FilmTransitionTransform(
            alpha = if (incoming) (p * 2f - 1f).coerceAtLeast(0f) else (1f - p * 2f).coerceAtLeast(0f),
        )
        FilmTransition.SlideLeft, FilmTransition.SlideRight, FilmTransition.SlideUp, FilmTransition.SlideDown -> {
            val (dx, dy) = filmTransitionShift(type, incoming, p)
            FilmTransitionTransform(shiftX = dx, shiftY = dy, alpha = 1f)
        }
        FilmTransition.WipeLeft -> if (incoming) {
            FilmTransitionTransform(clipLeft = 1f - p, clipRight = 1f, alpha = 1f)
        } else {
            FilmTransitionTransform(clipLeft = 0f, clipRight = 1f - p, alpha = 1f)
        }
        FilmTransition.WipeRight -> if (incoming) {
            FilmTransitionTransform(clipLeft = 0f, clipRight = p, alpha = 1f)
        } else {
            FilmTransitionTransform(clipLeft = p, clipRight = 1f, alpha = 1f)
        }
        FilmTransition.WipeUp -> if (incoming) {
            FilmTransitionTransform(clipTop = 1f - p, clipBottom = 1f, alpha = 1f)
        } else {
            FilmTransitionTransform(clipTop = 0f, clipBottom = 1f - p, alpha = 1f)
        }
        FilmTransition.WipeDown -> if (incoming) {
            FilmTransitionTransform(clipTop = 0f, clipBottom = p, alpha = 1f)
        } else {
            FilmTransitionTransform(clipTop = p, clipBottom = 1f, alpha = 1f)
        }
        FilmTransition.CrossZoom -> {
            val mix = ((p - 0.5f) * 2f).coerceIn(0f, 1f)
            val eased = filmTransitionEase(p)
            FilmTransitionTransform(
                scale = if (incoming) 1.25f - 0.25f * eased else 1f + 0.35f * eased,
                alpha = if (incoming) mix else 1f - mix,
            )
        }
        FilmTransition.ZoomIn -> FilmTransitionTransform(
            circleOpenRadius = filmTransitionEase(p),
            alpha = 1f,
        )
        FilmTransition.ZoomOut -> FilmTransitionTransform(
            circleCloseRadius = filmTransitionEase(1f - p),
            alpha = 1f,
        )
        FilmTransition.Spin, FilmTransition.ClockWipe -> FilmTransitionTransform(
            clockSweepFraction = p.pow(1.4f),
            alpha = 1f,
        )
        FilmTransition.Blinds -> FilmTransitionTransform(
            blindsCount = 8,
            blindsReveal = filmTransitionEase(p),
            alpha = 1f,
        )
        FilmTransition.FlashWhite -> FilmTransitionTransform(
            alpha = if (incoming) (if (p >= 0.5f) 1f else 0f) else (if (p < 0.5f) 1f else 0f),
            flashWhite = (1f - abs(p * 2f - 1f)).coerceIn(0f, 1f),
        )
        FilmTransition.BlurDissolve -> FilmTransitionTransform(
            alpha = if (incoming) p else 1f - p,
            blurAmount = peak,
        )
        FilmTransition.Glitch -> FilmTransitionTransform(
            alpha = 1f,
            glitchAmount = peak,
            glitchProgress = p,
        )
        FilmTransition.LightLeak -> FilmTransitionTransform(
            alpha = if (incoming) p else 1f - p,
            lightLeakAmount = peak,
        )
    }
}

/** プロジェクト先頭（イントロ）および末尾（アウトロ）の単独トランジション変換を算出する。 */
internal fun filmBoundaryTransitionTransform(
    type: FilmTransition,
    isIntro: Boolean,
    progress: Float,
): FilmTransitionTransform {
    if (type == FilmTransition.Cut) return FilmTransitionTransform(alpha = 1f)
    return filmTransitionTransform(type, incoming = isIntro, progress = progress)
}
