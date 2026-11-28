package jp.essential.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

internal val LocalSystemMotionScale = staticCompositionLocalOf { 1f }

/** Androidのアニメーション倍率を監視し、画面全体で同じ値を使う。 */
@Composable
internal fun rememberSystemMotionScale(): Float {
    val context = LocalContext.current.applicationContext
    var scale by remember(context) { mutableFloatStateOf(readSystemMotionScale(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scale = readSystemMotionScale(context)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(uri, false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return scale
}

/** OSの倍率を使いつつ、異常値でアニメーション時間が無制限にならないようにする。 */
internal fun normalizeSystemMotionScale(animatorsEnabled: Boolean, durationScale: Float): Float {
    if (!animatorsEnabled || !durationScale.isFinite() || durationScale <= 0f) return 0f
    return durationScale.coerceIn(.05f, 10f)
}

internal fun scaledMotionDurationMillis(durationMillis: Int, motionScale: Float): Int {
    require(durationMillis >= 0)
    if (durationMillis == 0 || motionScale <= 0f || !motionScale.isFinite()) return 0
    return (durationMillis.toDouble() * motionScale.coerceIn(.05f, 10f))
        .roundToInt().coerceAtLeast(1)
}

/** Springの周期もOS倍率に合わせ、途中の反転時は現在の速度から収束させる。 */
internal fun scaledSpringStiffness(stiffness: Float, motionScale: Float): Float {
    require(stiffness.isFinite() && stiffness > 0f)
    if (motionScale <= 0f || !motionScale.isFinite()) return stiffness
    val scale = motionScale.coerceIn(.05f, 10f)
    return stiffness / (scale * scale)
}

private fun readSystemMotionScale(context: Context): Float {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
    return normalizeSystemMotionScale(ValueAnimator.areAnimatorsEnabled(), scale)
}
