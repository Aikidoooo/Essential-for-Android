package jp.essential.app.feature.fastedit

import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt

/** 周辺光量は四隅を暗くする0〜1の量。プレビューと書き出しで同じ上限角を使う。 */
internal const val FILM_VIGNETTE_MAX_ANGLE = (PI / 4.0).toFloat()
/** 粒子は0〜1の量。書き出しのnoise強度とプレビューの振幅をここで対応付ける。 */
internal const val FILM_GRAIN_MAX_STRENGTH = 40

internal fun filmVignetteFilter(amount: Float): String {
    require(amount.isFinite() && amount in 0f..1f)
    if (amount == 0f) return ""
    return "vignette=angle=${String.format(Locale.ROOT, "%.6f", amount * FILM_VIGNETTE_MAX_ANGLE)}"
}

internal fun filmGrainFilter(amount: Float): String {
    require(amount.isFinite() && amount in 0f..1f)
    if (amount == 0f) return ""
    val strength = (amount * FILM_GRAIN_MAX_STRENGTH).roundToInt().coerceIn(1, FILM_GRAIN_MAX_STRENGTH)
    return "noise=alls=$strength:allf=t+u"
}

/** プレビューシェーダーと同じ距離減衰。中心0、四隅でamount。 */
internal fun filmVignetteFactor(distance: Float, amount: Float): Float {
    require(amount.isFinite() && amount in 0f..1f)
    val t = ((distance - .35f) / .5f).coerceIn(0f, 1f)
    val smooth = t * t * (3f - 2f * t)
    return 1f - amount * smooth
}
