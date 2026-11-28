package jp.essential.app.feature.fastedit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.scaledSpringStiffness

/** 編集ツールの押下を同じ質量感で戻し、途中の操作も現在の状態から引き継ぐ。 */
internal const val EditorPressedScale=.97f

/** 同じ接地点入力から押下状態を読み、全編集操作を共通Springで縮小・復元する。 */
@Composable
internal fun Modifier.editorPressMotion(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = EditorPressedScale,
    label: String = "編集操作の押下",
): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val motionScale = LocalSystemMotionScale.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = if (motionScale <= 0f) snap() else spring(
            dampingRatio = .86f,
            stiffness = scaledSpringStiffness(650f, motionScale),
        ),
        label = label,
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
