package jp.essential.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.theme.LocalEssentialDark

/** 登録済みウィジェットの座標とアイコン描画元をまとめて保持する。 */
internal class WindowExpansionTarget(
    val bounds: Rect? = null,
    val icon: WindowExpansionIconSource? = null,
)

/** 起点はウィンドウ座標で保持し、入場時だけ固定して戻る操作に再利用する。 */
internal class WindowExpansionOrigin {
    var bounds: Rect? = null
    var icon: WindowExpansionIconSource? = null
    var skipOpenMotion: Boolean = false
    val registeredTargets = mutableMapOf<Any, () -> WindowExpansionTarget>()
}
internal class WindowExpansionIconSource {
    var bounds: Rect? = null
    var layer: androidx.compose.ui.graphics.layer.GraphicsLayer? = null
}
private val LocalMovingWindowIcon = compositionLocalOf<androidx.compose.ui.graphics.layer.GraphicsLayer?> { null }
internal val LocalWindowExpansionIconSource = compositionLocalOf<WindowExpansionIconSource?> { null }

/** 元のアイコンの位置と描画を保持し、遷移中の色や形の切り替わりをなくす。 */
@Composable
internal fun Modifier.windowExpansionIcon(): Modifier {
    val source = LocalWindowExpansionIconSource.current ?: return this
    val layer = rememberGraphicsLayer()
    val movingIcon = LocalMovingWindowIcon.current
    return onGloballyPositioned { source.bounds = it.boundsInWindow() }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        source.layer = layer
        // 待機中はオフスクリーン層を再描画せず直接描き、ネストされたGraphicsLayerでのStroke欠落を防ぐ。
        if (layer !== movingIcon) this@drawWithContent.drawContent()
    }
}
internal val LocalWindowExpansionOrigin = compositionLocalOf { WindowExpansionOrigin() }

/** 閉じる際の戻り先として利用できるよう、ウィジェットの最新座標とアイコンを登録する。 */
@Composable
private fun RegisterWindowExpansionTarget(
    key: Any?,
    boundsProvider: () -> Rect?,
    icon: WindowExpansionIconSource?,
) {
    if (key == null) return
    val origin = LocalWindowExpansionOrigin.current
    val latestBounds by rememberUpdatedState(boundsProvider)
    val latestIcon by rememberUpdatedState(icon)
    DisposableEffect(origin, key) {
        val provider = { WindowExpansionTarget(latestBounds(), latestIcon) }
        origin.registeredTargets[key] = provider
        onDispose {
            if (origin.registeredTargets[key] === provider) {
                origin.registeredTargets.remove(key)
            }
        }
    }
}

@Composable
internal fun rememberWindowExpansionClick(onClick: () -> Unit): Pair<Modifier, () -> Unit> =
    rememberWindowExpansionClick(onClick, null)

@Composable
internal fun rememberWindowExpansionClick(
    onClick: () -> Unit,
    sourceIcon: WindowExpansionIconSource?,
    expandOnOpen: Boolean = true,
    closeTargetKey: Any? = null,
    registerTargetKey: Any? = null,
): Pair<Modifier, () -> Unit> {
    val origin = LocalWindowExpansionOrigin.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val latestClick by rememberUpdatedState(onClick)
    val latestIcon by rememberUpdatedState(sourceIcon)
    val latestExpandOnOpen by rememberUpdatedState(expandOnOpen)
    val latestCloseTargetKey by rememberUpdatedState(closeTargetKey)
    RegisterWindowExpansionTarget(registerTargetKey, { bounds }, latestIcon)
    return Modifier.onGloballyPositioned { bounds = it.boundsInWindow() } to {
        val target = latestCloseTargetKey?.let { origin.registeredTargets[it]?.invoke() }
        origin.bounds = target?.bounds ?: bounds
        origin.icon = target?.icon ?: latestIcon
        origin.skipOpenMotion = !latestExpandOnOpen
        latestClick()
    }
}

/** 全画面のレイアウトを固定し、GPUレイヤーだけで起点から拡大する。 */
@Composable
internal fun <T : Any> IconWindowContent(
    targetState: T?,
    modifier: Modifier = Modifier,
    sharedOrigin: WindowExpansionOrigin? = null,
    progress: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) },
    icon: (@Composable (T) -> Unit)? = null,
    contentTopInset: Dp = 0.dp,
    content: @Composable (T?) -> Unit,
) {
    val origin = sharedOrigin ?: remember { WindowExpansionOrigin() }
    val windowSpring = remember { spring<Float>(dampingRatio = 1f, stiffness = 380f) }
    val density = LocalDensity.current
    var displayed by remember { mutableStateOf(targetState) }
    var source by remember { mutableStateOf<Rect?>(null) }
    var sourceIcon by remember { mutableStateOf<WindowExpansionIconSource?>(null) }
    var hostBounds by remember { mutableStateOf(Rect.Zero) }
    val resolvedSource = remember(source, hostBounds, density) {
        source ?: with(density) {
            Rect(hostBounds.center.x - 28.dp.toPx(), hostBounds.center.y - 28.dp.toPx(),
                hostBounds.center.x + 28.dp.toPx(), hostBounds.center.y + 28.dp.toPx())
        }
    }
    LaunchedEffect(targetState) {
        if (targetState != null) {
            val skipOpen = displayed == null && origin.skipOpenMotion
            if (displayed == null) {
                source = origin.bounds
                sourceIcon = origin.icon?.let { original ->
                    WindowExpansionIconSource().apply { bounds = original.bounds; layer = original.layer }
                }
                origin.skipOpenMotion = false
            }
            if (skipOpen) {
                // 広がるモーションを省略する場合は、表示前に進行度を完了状態へ確定する。
                progress.snapTo(1f)
                displayed = targetState
            } else {
                displayed = targetState
                progress.animateTo(1f, windowSpring)
            }
        } else {
            origin.skipOpenMotion = false
            progress.animateTo(0f, windowSpring)
            displayed = null
        }
    }
    CompositionLocalProvider(LocalWindowExpansionOrigin provides origin) {
        Box(modifier.onGloballyPositioned { hostBounds = it.boundsInWindow() }) {
            Box(Modifier.fillMaxSize().then(if (displayed != null) Modifier.clearAndSetSemantics { } else Modifier)
                .graphicsLayer {
                    // 背面と機能の文字が同時に表示されない位置で切り替える。
                    alpha = (1f - progress.value * 2f).coerceIn(0f, 1f)
                }) {
                CompositionLocalProvider(LocalMovingWindowIcon provides sourceIcon?.layer.takeIf { displayed != null && icon != null }) {
                    content(null)
                }
            }
            displayed?.let { current ->
                // 拡大中／縮小中も、変形された窓の外から背面を操作させない。
                Box(Modifier.fillMaxSize().modalInputBarrier())
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val fraction = progress.value.coerceIn(0f, 1f)
                    val width = size.width.coerceAtLeast(1f)
                    val height = size.height.coerceAtLeast(1f)
                    val start = resolvedSource
                    scaleX = start.width.coerceAtLeast(1f) / width + (1f - start.width.coerceAtLeast(1f) / width) * fraction
                    scaleY = start.height.coerceAtLeast(1f) / height + (1f - start.height.coerceAtLeast(1f) / height) * fraction
                    translationX = (start.left - hostBounds.left) * (1f - fraction)
                    translationY = (start.top - hostBounds.top) * (1f - fraction)
                    transformOrigin = TransformOrigin(0f, 0f)
                    // 縮小された画面上でも起点の角丸がつぶれないよう半径を補正する。
                    shape = RoundedCornerShape((24f * (1f - fraction) / minOf(scaleX, scaleY).coerceAtLeast(0.01f)).dp)
                    clip = true
                }.testTag("icon-window-surface")) {
                    val dark = LocalEssentialDark.current
                    val reflection = remember(dark) { Brush.verticalGradient(LiquidGlassStyle.frostTint(dark)) }
                    Box(Modifier.fillMaxSize().drawBehind {
                        // 縮小中の面は共通のガラス面（ダーク時は薄い灰色）に合わせ、起点で透明に収束させる。
                        val fraction = progress.value.coerceIn(0f, 1f)
                        val coverage = (fraction * 8f).coerceIn(0f, 1f)
                        drawRect(reflection, alpha = (1f - fraction) * coverage)
                    })
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        // アイコンと画面内容を同じ進行度で交差させ、逆操作でも表示を連続させる。
                        val value = ((progress.value - 0.5f) / 0.45f).coerceIn(0f, 1f)
                        alpha = value * value * (3f - 2f * value)
                    }.padding(top = contentTopInset)) { content(current) }
                    if (icon != null) {
                        Box(Modifier.align(Alignment.Center).size(64.dp).clearAndSetSemantics { }.graphicsLayer {
                            val fraction = progress.value.coerceIn(0f, 1f)
                            val value = ((fraction - 0.45f) / 0.5f).coerceIn(0f, 1f)
                            alpha = (1f - value * value * (3f - 2f * value)) * (fraction * 12f).coerceIn(0f, 1f)
                            val start = resolvedSource
                            val windowScaleX = start.width.coerceAtLeast(1f) / hostBounds.width.coerceAtLeast(1f) +
                                (1f - start.width.coerceAtLeast(1f) / hostBounds.width.coerceAtLeast(1f)) * fraction
                            val windowScaleY = start.height.coerceAtLeast(1f) / hostBounds.height.coerceAtLeast(1f) +
                                (1f - start.height.coerceAtLeast(1f) / hostBounds.height.coerceAtLeast(1f)) * fraction
                            val glyph = sourceIcon?.bounds
                            val initialSize = glyph?.width ?: with(density) { 32.dp.toPx() }
                            val desiredSize = initialSize + (size.width - initialSize) * fraction
                            scaleX = desiredSize / size.width / windowScaleX.coerceAtLeast(.01f)
                            scaleY = desiredSize / size.height / windowScaleY.coerceAtLeast(.01f)
                            val initialCenter = glyph?.center ?: start.center
                            val centerX = initialCenter.x - hostBounds.left +
                                (hostBounds.width / 2f - (initialCenter.x - hostBounds.left)) * fraction
                            val centerY = initialCenter.y - hostBounds.top +
                                (hostBounds.height / 2f - (initialCenter.y - hostBounds.top)) * fraction
                            // 親の拡大と移動を相殺し、元のアイコンの位置から画面中央へつなぐ。
                            translationX = (centerX - (start.left - hostBounds.left) * (1f - fraction)) / windowScaleX.coerceAtLeast(.01f) - hostBounds.width / 2f
                            translationY = (centerY - (start.top - hostBounds.top) * (1f - fraction)) / windowScaleY.coerceAtLeast(.01f) - hostBounds.height / 2f
                        }, contentAlignment = Alignment.Center) {
                            val captured = sourceIcon?.layer
                            if (captured != null && captured.size.width > 0 && captured.size.height > 0) {
                                Box(Modifier.fillMaxSize().drawWithContent {
                                    withTransform({
                                        scale(size.width / captured.size.width.coerceAtLeast(1),
                                            size.height / captured.size.height.coerceAtLeast(1), androidx.compose.ui.geometry.Offset.Zero)
                                    }) { drawLayer(captured) }
                                })
                            } else icon(current)
                        }
                    }
                }
            }
        }
    }
}
