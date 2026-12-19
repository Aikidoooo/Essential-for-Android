package jp.essential.app.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import jp.essential.app.ui.theme.LocalEssentialDark

/** Xiaomi HyperOS 4.0 のソフトガラス質感（広域拡散ブラー・色彩散乱フロスト・異方性コーナー光沢）を全ガラスの基準にする。 */
internal object LiquidGlassStyle {
    const val blurStrength = 0.92f
    val blurRadius = 24.dp
    val frostRadius = 30.dp
    // ダーク時は無彩色の柔らかな霜色を掛け、純黒背景でも色味を帯びず文字の可読性を保つ。
    val darkFrostColor = Color(0xFFB9B9B9)
    // アクティブなソフトガラス面のパール白セラミック表現（HyperOS 4 コントロールセンター準拠）。
    val activeCeramicContainer = Color(0xFFF3F6FC).copy(alpha = 0.94f)
    val activeCeramicContent = Color(0xFF121620)
    val frostTint = listOf(
        Color.White.copy(alpha = .46f),
        Color.White.copy(alpha = .32f),
        Color.White.copy(alpha = .40f),
    )
    val darkFrostTint = listOf(
        darkFrostColor.copy(alpha = .22f),
        darkFrostColor.copy(alpha = .14f),
        darkFrostColor.copy(alpha = .18f),
    )

    fun frostTint(dark: Boolean): List<Color> = if (dark) darkFrostTint else frostTint

    /** ガラス面上の文字コントラストを保つため、モードに応じた可読性ベールを返す。 */
    fun frostScrim(dark: Boolean): Color =
        if (dark) Color(0xFF141414).copy(alpha = .28f) else Color.White.copy(alpha = .58f)

    /** 複雑な背景イラスト上でも背後色を通しながら文字を浮かせる HyperOS 4 薄霧ベール。 */
    fun contentGlassScrim(dark: Boolean): Color =
        if (dark) Color(0xFF121212).copy(alpha = .22f) else Color(0xFFF6F8FC).copy(alpha = .48f)

    fun frostRim(dark: Boolean) = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) .46f else .92f),
        .28f to Color.White.copy(alpha = if (dark) .13f else .42f),
        .68f to (if (dark) Color.White.copy(alpha = .05f) else Color(0xFF0F172A).copy(alpha = .11f)),
        1f to (if (dark) Color.White.copy(alpha = .28f) else Color(0xFF0F172A).copy(alpha = .14f)),
    )

    /** 左上角から右下角へ抜ける HyperOS 4 特有の異方性コーナーキャッチライト境界。 */
    fun diagonalRim(dark: Boolean, width: Float = 900f, height: Float = 900f) = Brush.linearGradient(
        0f to Color.White.copy(alpha = if (dark) .52f else .95f),
        .28f to Color.White.copy(alpha = if (dark) .14f else .44f),
        .56f to (if (dark) Color.White.copy(alpha = .04f) else Color(0xFF0F172A).copy(alpha = .11f)),
        .82f to (if (dark) Color.White.copy(alpha = .11f) else Color(0xFF0F172A).copy(alpha = .09f)),
        1f to (if (dark) Color.White.copy(alpha = .30f) else Color(0xFF0F172A).copy(alpha = .14f)),
        start = Offset.Zero,
        end = Offset(width.coerceAtLeast(1f), height.coerceAtLeast(1f)),
    )

    val specularSheen = listOf(
        Color.White.copy(alpha = 0.20f),
        Color.White.copy(alpha = 0.03f),
        Color.White.copy(alpha = 0.10f),
    )
    private val darkSpecularSheen = listOf(
        darkFrostColor.copy(alpha = 0.18f),
        darkFrostColor.copy(alpha = 0.02f),
        darkFrostColor.copy(alpha = 0.10f),
    )

    fun specularSheen(dark: Boolean): List<Color> = if (dark) darkSpecularSheen else specularSheen

    val edge = listOf(
        Color.White.copy(alpha = 0.48f),
        Color(0xFFE0ECFF).copy(alpha = 0.16f),
        Color.White.copy(alpha = 0.08f),
        Color.White.copy(alpha = 0.26f),
    )
}

// ブラー後の背面色相を穏やかに増幅し、HyperOS 4 の色彩を帯びた柔らかなフロスト光沢を作る AGSL シェーダー。
private const val SOFT_GLASS_DISPERSION_SHADER = """
uniform shader contents;
uniform float chromaBoost;
uniform float mistLift;
half4 main(float2 p) {
    half4 c = contents.eval(p);
    float luma = dot(c.rgb, half3(0.299, 0.587, 0.114));
    half3 chroma = (c.rgb - half3(luma)) * chromaBoost;
    half3 toned = clamp(half3(luma) + chroma, 0.0, 1.0);
    // 純黒付近は無彩色を保ち、背景色が乗る領域だけ柔らかな曇り光を足す。
    float colorMask = smoothstep(0.02, 0.18, luma);
    toned = mix(toned, half3(1.0), mistLift * colorMask * (1.0 - luma * 0.45));
    return half4(toned, c.a);
}
"""

/** API 31+ で広域ブラーを張り、API 33+ では HyperOS 4 色彩散乱シェーダーを直列合成する。 */
internal fun createSoftGlassBlurEffect(radiusPx: Float, dark: Boolean): RenderEffect? {
    if (Build.VERSION.SDK_INT < 31) return null
    val blur = android.graphics.RenderEffect.createBlurEffect(
        radiusPx.coerceAtLeast(1f),
        radiusPx.coerceAtLeast(1f),
        android.graphics.Shader.TileMode.CLAMP,
    )
    if (Build.VERSION.SDK_INT >= 33) {
        val shader = runCatching {
            RuntimeShader(SOFT_GLASS_DISPERSION_SHADER).apply {
                setFloatUniform("chromaBoost", if (dark) 1.24f else 1.16f)
                setFloatUniform("mistLift", if (dark) 0.032f else 0.045f)
            }
        }.getOrNull()
        if (shader != null) {
            return android.graphics.RenderEffect.createChainEffect(
                android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "contents"),
                blur,
            ).asComposeRenderEffect()
        }
    }
    return blur.asComposeRenderEffect()
}

internal class GlassBackdrop(
    val layer: GraphicsLayer,
    val origin: () -> Offset,
    val blurredLayer: GraphicsLayer = layer,
)
internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/** 仮想GPUでは全画面のブラー合成を省き、色と境界のガラス描画を使う。 */
internal fun usesLightweightGlass(hardware: String, product: String): Boolean =
    hardware == "ranchu" || hardware == "goldfish" || product.startsWith("sdk_gphone")

internal val lightweightGlass: Boolean
    get() = usesLightweightGlass(Build.HARDWARE, Build.PRODUCT)

/** 背景だけを一度記録・ぼかし共有し、各ガラスカードから再ブラーなしで同じ座標を参照する。 */
@Composable
internal fun GlassBackdropScope(modifier: Modifier = Modifier, enabled: Boolean = true,
    background: @Composable BoxScope.() -> Unit, content: @Composable BoxScope.() -> Unit) {
    val layer = rememberGraphicsLayer()
    val blurredLayer = rememberGraphicsLayer()
    val density = LocalDensity.current
    val dark = LocalEssentialDark.current
    val sampleBackdrop = enabled && !lightweightGlass
    val blurEffect = remember(density, sampleBackdrop, dark) {
        if (sampleBackdrop) {
            val radius = with(density) { LiquidGlassStyle.frostRadius.toPx() }
            createSoftGlassBlurEffect(radius, dark)
        } else null
    }
    remember(blurredLayer, blurEffect) { blurredLayer.renderEffect = blurEffect; true }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var layoutOrigin by remember { mutableStateOf(Offset.Zero) }
    val inherited = LocalGlassBackdrop.current
    val backdrop = remember(layer, blurredLayer, blurEffect) { GlassBackdrop(layer, {
        val lastOrigin = layoutOrigin
        coordinates?.takeIf { it.isAttached }?.positionInWindow() ?: lastOrigin
    }, if (blurEffect == null) layer else blurredLayer) }
    CompositionLocalProvider(LocalGlassBackdrop provides if (sampleBackdrop) backdrop else inherited) {
        Box(modifier) {
            val backdropModifier = if (sampleBackdrop) {
                Modifier.onGloballyPositioned { coordinates = it; layoutOrigin = it.positionInWindow() }.drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    if (blurEffect != null) blurredLayer.record { drawLayer(layer) }
                    drawLayer(layer)
                }
            } else Modifier
            Box(Modifier.fillMaxSize().then(backdropModifier), content = background)
            content()
        }
    }
}

/** 子の文字をぼかさず、HyperOS 4 の柔らかなフロスト光沢＋異方性縁取りで背景を切り出す。 */
internal fun Modifier.liquidGlass(shape: Shape, drawBorder: Boolean = true, sampleBackdrop: Boolean = true,
    drawRimOnTop: Boolean = false): Modifier = composed {
    val dark = LocalEssentialDark.current
    val scrim = remember(dark) { LiquidGlassStyle.frostScrim(dark) }
    val tint = remember(dark) { Brush.verticalGradient(LiquidGlassStyle.frostTint(dark)) }
    val sheen = remember(dark) { Brush.verticalGradient(LiquidGlassStyle.specularSheen(dark)) }
    val edgeBrush = remember(dark) { LiquidGlassStyle.diagonalRim(dark) }
    val glowColor = if (dark) LiquidGlassStyle.darkFrostColor else Color.White
    val backdrop = LocalGlassBackdrop.current.takeIf { sampleBackdrop }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var layoutOrigin by remember { mutableStateOf(Offset.Zero) }
    val rim = if (drawBorder) Modifier.border(.95.dp, edgeBrush, shape) else Modifier
    this.clip(shape)
        .then(if (drawRimOnTop) rim else Modifier)
        .then(if (backdrop != null) Modifier.onGloballyPositioned {
            coordinates = it
            layoutOrigin = it.positionInWindow()
        } else Modifier)
        .drawWithCache {
            val cushionBrush = if (size.minDimension > 4f) {
                Brush.radialGradient(
                    listOf(
                        glowColor.copy(alpha = if (dark) 0.08f else 0.14f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.16f, size.height * 0.08f),
                    radius = size.maxDimension * 0.85f,
                )
            } else null
            val cachedOutline = if (drawBorder) shape.createOutline(size, layoutDirection, this) else null
            val cachedStroke = if (drawBorder) Stroke(width = 2.4.dp.toPx()) else null
            val cachedStrokeColor = glowColor.copy(alpha = if (dark) 0.06f else 0.12f)
            onDrawWithContent {
                if (backdrop != null) {
                    val lastOrigin = layoutOrigin
                    val liveCoordinates = coordinates?.takeIf { it.isAttached }
                    val origin = liveCoordinates?.positionInWindow() ?: lastOrigin
                    val backdropOrigin = backdrop.origin()
                    val scaleX = liveCoordinates?.let { (it.localToWindow(Offset(1f, 0f)).x - origin.x).coerceAtLeast(.01f) } ?: 1f
                    val scaleY = liveCoordinates?.let { (it.localToWindow(Offset(0f, 1f)).y - origin.y).coerceAtLeast(.01f) } ?: 1f
                    withTransform({
                        translate((backdropOrigin.x - origin.x) / scaleX, (backdropOrigin.y - origin.y) / scaleY)
                        scale(1f / scaleX, 1f / scaleY, pivot = Offset.Zero)
                    }) { drawLayer(backdrop.blurredLayer) }
                }
                drawRect(scrim)
                drawRect(tint)
                drawRect(sheen)
                // 左上コーナーからの柔らかいクッション光散乱と内縁のフェザー光彩を重ねる。
                if (cushionBrush != null) {
                    drawRect(cushionBrush)
                }
                if (cachedOutline != null && cachedStroke != null) {
                    drawOutline(
                        outline = cachedOutline,
                        color = cachedStrokeColor,
                        style = cachedStroke,
                    )
                }
                drawContent()
            }
        }
        .then(if (drawRimOnTop) Modifier else rim)
}

internal fun Modifier.liquidGlass(radius: Dp): Modifier = liquidGlass(RoundedCornerShape(radius))

/** ウィジェットや情報カードの背景イラスト干渉を抑え、両モードで文字を読みやすくするガラス修飾。 */
internal fun Modifier.readableGlassCard(shape: Shape): Modifier = composed {
    val dark = LocalEssentialDark.current
    this.liquidGlass(shape).background(LiquidGlassStyle.contentGlassScrim(dark), shape)
}

internal fun Modifier.readableGlassCard(radius: Dp): Modifier =
    readableGlassCard(RoundedCornerShape(radius))
