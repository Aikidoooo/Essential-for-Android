package jp.essential.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.LocalSystemMotionScale
import jp.essential.app.ui.rememberSystemMotionScale
import jp.essential.app.ui.scaledMotionDurationMillis

private val LightColors = lightColorScheme(
    // 濁った暗オリーブを廃し、ダークモードの青と連続する高コントラストなクリアサファイアを主色にする。
    primary = Color(0xFF0A66D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDEBFF),
    onPrimaryContainer = Color(0xFF072F66),
    secondary = Color(0xFF3E5573),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EEF7),
    onSecondaryContainer = Color(0xFF16263B),
    tertiary = Color(0xFFC0392B),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE1DD),
    onTertiaryContainer = Color(0xFF5A1109),
    // 黄ばみを除いたクールミストのキャンバスで、白い Liquid Glass の輪郭と文字をくっきり浮かせる。
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF0F141C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F141C),
    surfaceVariant = Color(0xFFE6ECF5),
    onSurfaceVariant = Color(0xFF434D5E),
    outline = Color(0xFF626D7F),
    outlineVariant = Color(0xFFD1DAE6),
)

val LocalEssentialDark = staticCompositionLocalOf { false }

private val DarkColors = darkColorScheme(
    // ライト配色から補間したときに紫へ寄らない、夜空の青と中性色を基準にする。
    primary = Color(0xFFC7E1FF),
    onPrimary = Color(0xFF0B2948),
    primaryContainer = Color(0xFF1E3A5A),
    onPrimaryContainer = Color(0xFFD3E7FF),
    secondary = Color(0xFFB7C9E8),
    onSecondary = Color(0xFF1B2B3F),
    secondaryContainer = Color(0xFF293D5B),
    onSecondaryContainer = Color(0xFFDCEBFF),
    tertiary = Color(0xFFFFB4A1),
    onTertiary = Color(0xFF611300),
    tertiaryContainer = Color(0xFF852000),
    onTertiaryContainer = Color(0xFFFFDAD1),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF4F8FF),
    surface = Color(0xFF111114),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2B384A),
    onSurfaceVariant = Color(0xFFE4ECF7),
    outline = Color(0xFF8D9AAD),
    outlineVariant = Color(0xFF445263),
)

private val EssentialTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 38.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.Black,
        letterSpacing = (-1.2).sp,
    ),
    headlineLarge = TextStyle(
        fontSize = 30.sp,
        lineHeight = 35.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.6).sp,
    ),
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        lineHeight = 29.sp,
        fontWeight = FontWeight.Bold,
    ),
    titleLarge = TextStyle(
        fontSize = 21.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Bold,
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Bold,
    ),
)

private val EssentialShapes = Shapes(
    extraSmall = RoundedCornerShape(10),
    small = RoundedCornerShape(16),
    medium = RoundedCornerShape(24),
    large = RoundedCornerShape(32),
    extraLarge = RoundedCornerShape(40),
)

@Composable
fun EssentialTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    val motionScale = rememberSystemMotionScale()
    val target = if (darkTheme) DarkColors else LightColors
    val density = LocalDensity.current
    // ダーク時は背面との分離を保つ影を残し、ライト時は滲みの原因になる白ハローを外して輪郭を鮮明にする。
    val typography = remember(darkTheme, density) {
        val shadow = if (darkTheme) {
            with(density) {
                Shadow(Color.Black.copy(alpha = .92f), offset = Offset(0f, 1.dp.toPx()), blurRadius = 3.5.dp.toPx())
            }
        } else {
            Shadow.None
        }
        EssentialTypography.copy(
            displayLarge = EssentialTypography.displayLarge.copy(shadow = shadow),
            displayMedium = EssentialTypography.displayMedium.copy(shadow = shadow),
            displaySmall = EssentialTypography.displaySmall.copy(shadow = shadow),
            headlineLarge = EssentialTypography.headlineLarge.copy(shadow = shadow),
            headlineMedium = EssentialTypography.headlineMedium.copy(shadow = shadow),
            headlineSmall = EssentialTypography.headlineSmall.copy(shadow = shadow),
            titleLarge = EssentialTypography.titleLarge.copy(shadow = shadow),
            titleMedium = EssentialTypography.titleMedium.copy(shadow = shadow),
            titleSmall = EssentialTypography.titleSmall.copy(shadow = shadow),
            bodyLarge = EssentialTypography.bodyLarge.copy(shadow = shadow),
            bodyMedium = EssentialTypography.bodyMedium.copy(shadow = shadow),
            bodySmall = EssentialTypography.bodySmall.copy(shadow = shadow),
            labelLarge = EssentialTypography.labelLarge.copy(shadow = shadow),
            labelMedium = EssentialTypography.labelMedium.copy(shadow = shadow),
            labelSmall = EssentialTypography.labelSmall.copy(shadow = shadow),
        )
    }
    // 文字と面も背景と同時に補間し、切り替え途中だけ白文字が白い面へ重なるのを避ける。
    val colors = target.copy(
        primary = animateThemeColor(target.primary, motionScale),
        onPrimary = animateThemeColor(target.onPrimary, motionScale),
        primaryContainer = animateThemeColor(target.primaryContainer, motionScale),
        onPrimaryContainer = animateThemeColor(target.onPrimaryContainer, motionScale),
        secondary = animateThemeColor(target.secondary, motionScale),
        onSecondary = animateThemeColor(target.onSecondary, motionScale),
        secondaryContainer = animateThemeColor(target.secondaryContainer, motionScale),
        onSecondaryContainer = animateThemeColor(target.onSecondaryContainer, motionScale),
        tertiary = animateThemeColor(target.tertiary, motionScale),
        onTertiary = animateThemeColor(target.onTertiary, motionScale),
        tertiaryContainer = animateThemeColor(target.tertiaryContainer, motionScale),
        onTertiaryContainer = animateThemeColor(target.onTertiaryContainer, motionScale),
        background = animateThemeColor(target.background, motionScale),
        onBackground = animateThemeColor(target.onBackground, motionScale),
        surface = animateThemeColor(target.surface, motionScale),
        onSurface = animateThemeColor(target.onSurface, motionScale),
        surfaceVariant = animateThemeColor(target.surfaceVariant, motionScale),
        onSurfaceVariant = animateThemeColor(target.onSurfaceVariant, motionScale),
        outline = animateThemeColor(target.outline, motionScale),
        outlineVariant = animateThemeColor(target.outlineVariant, motionScale),
    )
    CompositionLocalProvider(LocalEssentialDark provides darkTheme, LocalSystemMotionScale provides motionScale) {
    MaterialTheme(
        colorScheme = colors,
        typography = typography,
        shapes = EssentialShapes,
        content = content,
    )
    }
}

@Composable
private fun animateThemeColor(color: Color, motionScale: Float): Color =
    animateColorAsState(color, tween(scaledMotionDurationMillis(420, motionScale), easing = FastOutSlowInEasing), label = "テーマ配色の補間").value
