package jp.essential.app.ui

import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

/**
 * 装飾アニメーション用の超低電力フェーズタイマー。
 * - `rememberInfiniteTransition`（120Hz 常時 vsync 起動）を使わず、最大 20fps（50ms 間隔）に制限して GPU/CPU 消費を大幅削減する
 * - 画面非表示・省電力モード・モーション軽減・`enabled = false` 時は完全に停止（0Hz）し、現在値を保持する
 */
@Composable
internal fun rememberDecorativePhase(
    durationMillis: Int,
    initialValue: Float = 0f,
    targetValue: Float = 1f,
    repeatMode: RepeatMode = RepeatMode.Restart,
    enabled: Boolean = true,
    frameIntervalMillis: Long = 50L,
): State<Float> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val motionScale = LocalSystemMotionScale.current
    val powerManager = remember(context) { context.getSystemService(PowerManager::class.java) }

    var active by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val phaseState = remember { mutableFloatStateOf(initialValue) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            active = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val effectiveDuration = scaledMotionDurationMillis(durationMillis, motionScale).coerceAtLeast(16)
    val shouldRun = active && enabled && motionScale > 0f && powerManager?.isPowerSaveMode != true

    LaunchedEffect(shouldRun, effectiveDuration, initialValue, targetValue, repeatMode, frameIntervalMillis) {
        if (!shouldRun) return@LaunchedEffect
        val span = targetValue - initialValue
        if (span == 0f) return@LaunchedEffect
        // 現在値から滑らかに継続できるよう経過時間を復元する。
        val currentFraction = ((phaseState.floatValue - initialValue) / span).coerceIn(0f, 1f)
        var elapsedMs = (currentFraction * effectiveDuration).toLong()
        var lastTick = SystemClock.uptimeMillis()
        while (true) {
            // 装飾描画の更新間隔を制限し、常時 GPU/CPU 消費を抑える。
            delay(frameIntervalMillis.coerceAtLeast(16L))
            if (powerManager?.isPowerSaveMode == true) break
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTick).coerceIn(0L, 250L)
            lastTick = now
            elapsedMs += dt
            val cycle = if (repeatMode == RepeatMode.Reverse) {
                val period = effectiveDuration.toLong() * 2L
                val pos = elapsedMs % period
                if (pos <= effectiveDuration) pos.toFloat() / effectiveDuration else (period - pos).toFloat() / effectiveDuration
            } else {
                (elapsedMs % effectiveDuration.toLong()).toFloat() / effectiveDuration
            }
            phaseState.floatValue = initialValue + span * cycle
        }
    }

    return phaseState
}
