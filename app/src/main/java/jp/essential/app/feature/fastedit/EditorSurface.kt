package jp.essential.app.feature.fastedit

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import jp.essential.app.ui.modalInputBarrier
import jp.essential.app.ui.theme.EssentialTheme

internal val EditorBackground = Color(0xFF000000)
internal val EditorPanelSurface = Color(0xFF1A1B1F)
internal val EditorSurfaceElevated = Color(0xFF23252C)
internal val EditorDivider = Color(0xFF292C35)
internal val EditorTextSecondary = Color(0xFF8E95A2)
internal val EditorAccent = Color(0xFF3E7BFF)
private val LocalEditorSurface = staticCompositionLocalOf { false }

/** 映像と写真で共通のプロ向けフラットダークスタジオ背景を提供する（Liquid Glass非依存）。 */
@Composable
internal fun EditorSurface(content: @Composable BoxScope.() -> Unit) {
    if (LocalEditorSurface.current) { Box(Modifier.fillMaxSize(), content = content); return }
    EssentialTheme(darkTheme = true) {
        val view = LocalView.current
        if (!view.isInEditMode) {
            SideEffect {
                var ctx = view.context
                while (ctx is ContextWrapper && ctx !is Activity) {
                    ctx = ctx.baseContext
                }
                val window = (ctx as? Activity)?.window
                if (window != null) {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = false
                    controller.isAppearanceLightNavigationBars = false
                }
            }
        }
        CompositionLocalProvider(LocalContentColor provides Color.White, LocalEditorSurface provides true) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(EditorBackground)
                    .modalInputBarrier(),
                content = content,
            )
        }
    }
}

/** 編集画面の操作バー・シート用 Xiaomi ソフトガラスダークサーフェス（クッション光沢＋柔らかな縁取り・低負荷）。 */
internal fun Modifier.editorGlass(radius: Int = 20): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    val rimBrush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.28f),
        0.28f to Color.White.copy(alpha = 0.08f),
        0.68f to EditorDivider,
        1f to Color.White.copy(alpha = 0.14f),
    )
    val specularBrush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.085f),
        0.34f to Color.Transparent,
        0.78f to Color.Transparent,
        1f to Color.White.copy(alpha = 0.04f),
    )
    return this
        .clip(shape)
        .background(EditorPanelSurface.copy(alpha = 0.92f))
        .background(specularBrush)
        .border(0.95.dp, rimBrush, shape)
}

/** ガラスカード上端に光学的なスペキュラーハイライト縁取りを添える。 */
internal fun Modifier.editorSpecularRim(shape: Shape, accent: Color = Color.White): Modifier {
    val rim = Brush.verticalGradient(
        0f to accent.copy(alpha = 0.42f),
        0.32f to Color.White.copy(alpha = 0.14f),
        1f to Color.White.copy(alpha = 0.10f),
    )
    return this.border(0.9.dp, rim, shape)
}

/** スタジオ編集バー／フローティングコントロール用の Xiaomi ソフトガラスカプセル背景。 */
internal fun Modifier.editorStudioPill(
    radius: Int = 20,
    accented: Boolean = false,
): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    val baseColor = if (accented) {
        Color(0xFF1A2840).copy(alpha = 0.90f)
    } else {
        Color(0xFF181B23).copy(alpha = 0.88f)
    }
    val tintBrush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (accented) 0.15f else 0.10f),
        0.38f to Color.White.copy(alpha = 0.02f),
        0.76f to Color.Transparent,
        1f to Color.White.copy(alpha = 0.055f),
    )
    val rimBrush = Brush.verticalGradient(
        0f to (if (accented) EditorAccent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.34f)),
        0.34f to Color.White.copy(alpha = 0.10f),
        0.72f to Color.White.copy(alpha = 0.05f),
        1f to Color.White.copy(alpha = 0.16f),
    )
    return this
        .clip(shape)
        .background(baseColor)
        .background(tintBrush)
        .border(0.95.dp, rimBrush, shape)
}

/** Lightroom 準拠のプレビュー上部フローティング調整値 HUD ピル（操作中のみ表示）。 */
@Composable
internal fun BoxScope.LightdeskLiveValueHud(
    label: String?,
    valueText: String?,
    visible: Boolean,
) {
    AnimatedVisibility(
        visible = visible && label != null && valueText != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = 10.dp),
    ) {
        if (label != null && valueText != null) {
            Row(
                modifier = Modifier
                    .editorStudioPill(20)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("lightdesk-active-value-hud"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(label, color = Color(0xFFD6DCE8), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    valueText,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

/** 下部ナビゲーションバーおよびIME（ソフトウェアキーボード）との重なりを安全に回避するパディング。 */
@OptIn(ExperimentalLayoutApi::class)
internal fun Modifier.editorBottomSafeInsets(): Modifier = composed {
    val bottomInsets = WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
    this
        .windowInsetsPadding(bottomInsets)
        .consumeWindowInsets(bottomInsets)
}

/** エッジツーエッジ表示時にシステムバーおよびディスプレイカットアウト領域を安全に保護するパディング。 */
internal fun Modifier.editorEdgeToEdgeInsets(
    includeTop: Boolean = true,
    includeBottom: Boolean = true,
): Modifier = composed {
    val sides = when {
        includeTop && includeBottom -> WindowInsetsSides.Horizontal + WindowInsetsSides.Top + WindowInsetsSides.Bottom
        includeTop -> WindowInsetsSides.Horizontal + WindowInsetsSides.Top
        includeBottom -> WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
        else -> WindowInsetsSides.Horizontal
    }
    this.windowInsetsPadding(
        WindowInsets.safeDrawing.only(sides),
    )
}
