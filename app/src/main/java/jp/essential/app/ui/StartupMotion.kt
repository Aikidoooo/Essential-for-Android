package jp.essential.app.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jp.essential.app.BuildConfig
import jp.essential.app.R
import jp.essential.app.ui.theme.LocalEssentialDark
import jp.essential.app.update.UpdatePolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val LocalProgressiveMotionCycle = compositionLocalOf { 0L }
internal val LocalProgressiveMotionDirection = compositionLocalOf { 0 }
internal val LocalProgressiveMotionCompleted = compositionLocalOf { false }
internal val LocalProgressiveMotionEager = compositionLocalOf { false }
internal val LocalProgressiveMotionStartedAt = compositionLocalOf { 0L }
internal val LocalProgressiveMotionPending = compositionLocalOf { false }
internal val ProgressiveMotionFraction = androidx.compose.ui.semantics.SemanticsPropertyKey<Float>("ProgressiveMotionFraction")

private const val STARTUP_PREFS_NAME = "startup_state"
private const val KEY_LAST_LAUNCHED_VERSION_CODE = "last_launched_version_code"

/**
 * 初回ダウンロード後の初起動、またはアップデート後の初回起動かを判定し、
 * 該当する場合は現在の `VERSION_CODE` を記録して 3 秒間の特別起動ロード画面を有効化する。
 */
internal fun consumeExtendedStartupIntroFlag(context: Context): Boolean {
    val prefs = context.applicationContext.getSharedPreferences(STARTUP_PREFS_NAME, Context.MODE_PRIVATE)
    val lastCode = prefs.getInt(KEY_LAST_LAUNCHED_VERSION_CODE, -1)
    val currentCode = BuildConfig.VERSION_CODE
    if (lastCode != currentCode) {
        prefs.edit().putInt(KEY_LAST_LAUNCHED_VERSION_CODE, currentCode).apply()
        return true
    }
    return false
}

/** 画面を開いた時刻を共有し、遅れて構成された項目も同じ入場時刻に合わせる。 */
@Composable
internal fun ProgressiveMotionEntry(content: @Composable () -> Unit) {
    val startedAt = remember { android.os.SystemClock.elapsedRealtime() }
    var completed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1_000); completed = true }
    CompositionLocalProvider(
        LocalProgressiveMotionStartedAt provides startedAt,
        LocalProgressiveMotionCompleted provides completed,
        content = content,
    )
}

/**
 * Liquid Glass × オーロラ光環による特別起動ロード画面。
 * - 初回ダウンロード後／アップデート後の初起動のみ: 約 3.0 秒間の起動ロード画面（極細ロードバー・バージョン表記・2回の光波＆シマー）を表示。
 * - 通常時の2回目以降の起動: 起動画面を表示せず、即座にホーム画面を表示する。
 */
@Composable
internal fun StartupGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val extendedIntro = rememberSaveable { consumeExtendedStartupIntroFlag(context) }
    var splashDismissed by rememberSaveable { mutableStateOf(!extendedIntro) }
    val displayVersion = remember {
        "v${UpdatePolicy.displayVersion(BuildConfig.VERSION_NAME)}"
    }

    val iconProgress = remember { Animatable(if (splashDismissed) 1f else 0f) }
    val ringProgress = remember { Animatable(if (splashDismissed) 1f else 0f) }
    val shimmerProgress = remember { Animatable(if (splashDismissed) 1f else -0.4f) }
    val titleProgress = remember { Animatable(if (splashDismissed) 1f else 0f) }
    val loadBarProgress = remember { Animatable(if (splashDismissed) 1f else 0f) }
    val exitProgress = remember { Animatable(if (splashDismissed) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (!splashDismissed && extendedIntro) {
            // 初回ダウンロード後・アプデ後の特別 3.0 秒起動ロード演出（2660ms ロード演出 + 340ms 合流 = 計 3.00s）
            launch {
                iconProgress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 240f))
            }
            launch {
                ringProgress.animateTo(1f, tween(durationMillis = 1250, easing = FastOutSlowInEasing))
                ringProgress.snapTo(0.08f)
                ringProgress.animateTo(1f, tween(durationMillis = 1350, easing = FastOutSlowInEasing))
            }
            launch {
                delay(260L)
                shimmerProgress.animateTo(1.45f, tween(durationMillis = 640, easing = LinearEasing))
                delay(620L)
                shimmerProgress.snapTo(-0.4f)
                shimmerProgress.animateTo(1.45f, tween(durationMillis = 640, easing = LinearEasing))
            }
            launch {
                delay(200L)
                titleProgress.animateTo(1f, tween(durationMillis = 480, easing = FastOutSlowInEasing))
            }
            launch {
                delay(140L)
                loadBarProgress.animateTo(1f, tween(durationMillis = 2460, easing = FastOutSlowInEasing))
            }
            delay(2660L)
            exitProgress.animateTo(1f, tween(durationMillis = 340, easing = FastOutSlowInEasing))
            splashDismissed = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // ホーム画面を裏で並列構成し、退場フェーズに合わせて軽やかにスケール収束して合流させる。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (!splashDismissed) {
                        val e = exitProgress.value
                        val scale = 0.965f + 0.035f * e
                        scaleX = scale
                        scaleY = scale
                    }
                },
        ) {
            content()
        }

        if (!splashDismissed) {
            val isDark = LocalEssentialDark.current
            val bgColors = if (isDark) {
                listOf(Color(0xFF060A14), Color(0xFF0E1730), Color(0xFF080C1A))
            } else {
                listOf(Color(0xFFF2F6FE), Color(0xFFE4ECF9), Color(0xFFF8FAFF))
            }
            val titleColor = if (isDark) Color.White else Color(0xFF0F172A)
            val mutedColor = if (isDark) Color.White.copy(alpha = 0.56f) else Color(0xFF475569)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val e = exitProgress.value
                        alpha = (1f - e).coerceIn(0f, 1f)
                        val scale = 1f + 0.085f * e
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(Brush.verticalGradient(bgColors))
                    .safeDrawingPadding(),
                contentAlignment = Alignment.Center,
            ) {
                // 背景オーロラ光環と広がり続けるプリズム波紋リング
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width * 0.5f, size.height * 0.45f)
                    val ring = ringProgress.value
                    val glowFactor = if (extendedIntro) (0.55f + 0.45f * ring) else ring
                    val baseR = size.minDimension * (0.28f + 0.34f * glowFactor)

                    // 柔らかなオーロラ・アンビエントグロー（ブランドカラーのコーラル＋アイスブルー）
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color(0xFFFF7A59).copy(alpha = (if (isDark) 0.22f else 0.15f) * glowFactor),
                            0.50f to Color(0xFF6366F1).copy(alpha = (if (isDark) 0.15f else 0.09f) * glowFactor),
                            1f to Color.Transparent,
                            center = Offset(center.x - size.width * 0.10f, center.y - size.height * 0.06f),
                            radius = baseR * 1.35f,
                        ),
                        radius = baseR * 1.35f,
                        center = Offset(center.x - size.width * 0.10f, center.y - size.height * 0.06f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color(0xFF38BDF8).copy(alpha = (if (isDark) 0.19f else 0.13f) * glowFactor),
                            0.55f to Color(0xFF3B82F6).copy(alpha = (if (isDark) 0.09f else 0.05f) * glowFactor),
                            1f to Color.Transparent,
                            center = Offset(center.x + size.width * 0.12f, center.y + size.height * 0.05f),
                            radius = baseR * 1.20f,
                        ),
                        radius = baseR * 1.20f,
                        center = Offset(center.x + size.width * 0.12f, center.y + size.height * 0.05f),
                    )

                    // リキッド・プリズム波紋リング（2重の繊細な光環が外へ広がりながら溶ける）
                    val pulse1Alpha = (1f - ring).coerceIn(0f, 1f) * (if (isDark) 0.44f else 0.34f)
                    if (pulse1Alpha > 0.01f) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                0f to Color(0xFFFF8E53).copy(alpha = pulse1Alpha),
                                0.33f to Color(0xFFA855F7).copy(alpha = pulse1Alpha),
                                0.66f to Color(0xFF38BDF8).copy(alpha = pulse1Alpha),
                                1f to Color(0xFFFF8E53).copy(alpha = pulse1Alpha),
                                center = center,
                            ),
                            radius = size.minDimension * (0.14f + 0.34f * ring),
                            center = center,
                            style = Stroke(width = 2.2.dp.toPx()),
                        )
                    }
                    val ring2 = ((ring - 0.18f) / 0.82f).coerceIn(0f, 1f)
                    val pulse2Alpha = (1f - ring2).coerceIn(0f, 1f) * (if (isDark) 0.24f else 0.20f)
                    if (ring2 > 0f && pulse2Alpha > 0.01f) {
                        drawCircle(
                            color = Color.White.copy(alpha = pulse2Alpha),
                            radius = size.minDimension * (0.16f + 0.28f * ring2),
                            center = center,
                            style = Stroke(width = 1.4.dp.toPx()),
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // Liquid Glass 額装＋Essential アイコン＋斜めガラスシマー
                    val iconShape = RoundedCornerShape(30.dp)
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .graphicsLayer {
                                val p = iconProgress.value
                                alpha = p.coerceIn(0f, 1f)
                                val sc = 0.72f + 0.28f * p
                                scaleX = sc
                                scaleY = sc
                                translationY = (1f - p) * 20.dp.toPx()
                            }
                            .clip(iconShape)
                            .background(
                                if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.72f),
                                iconShape,
                            )
                            .border(
                                1.1.dp,
                                Brush.verticalGradient(
                                    0f to Color.White.copy(alpha = if (isDark) 0.36f else 0.92f),
                                    1f to Color.White.copy(alpha = if (isDark) 0.08f else 0.24f),
                                ),
                                iconShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(
                                if (isDark) R.drawable.essential_icon_dark else R.drawable.essential_icon,
                            ),
                            contentDescription = "Essentialの起動アイコン",
                            modifier = Modifier
                                .size(86.dp)
                                .clip(RoundedCornerShape(22.dp)),
                        )
                        // アイコン表面を斜めに抜ける繊細なガラスシマー光条
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val s = shimmerProgress.value
                            if (s in -0.35f..1.35f) {
                                val startX = size.width * (s - 0.28f)
                                val endX = size.width * (s + 0.28f)
                                drawRect(
                                    brush = Brush.linearGradient(
                                        0f to Color.Transparent,
                                        0.5f to Color.White.copy(alpha = if (isDark) 0.38f else 0.55f),
                                        1f to Color.Transparent,
                                        start = Offset(startX, 0f),
                                        end = Offset(endX, size.height),
                                    ),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(26.dp))

                    // 端正なブランドワードマーク
                    Text(
                        text = "Essential",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.6.sp,
                            fontSize = 28.sp,
                        ),
                        color = titleColor,
                        modifier = Modifier.graphicsLayer {
                            val t = titleProgress.value
                            alpha = t.coerceIn(0f, 1f)
                            translationY = (1f - t) * 14.dp.toPx()
                        },
                    )

                    // 初回ダウンロード後・アップデート後の初回起動時のみ 3 秒間の極細 Liquid Glass ロードバー＋バージョン表記を表示
                    if (extendedIntro) {
                        Spacer(Modifier.height(26.dp))
                        Box(
                            modifier = Modifier
                                .width(156.dp)
                                .height(3.5.dp)
                                .graphicsLayer { alpha = titleProgress.value.coerceIn(0f, 1f) }
                                .clip(CircleShape)
                                .background(
                                    if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f),
                                ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(loadBarProgress.value.coerceIn(0f, 1f))
                                    .clip(CircleShape)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                Color(0xFFFF8E53),
                                                Color(0xFFA855F7),
                                                Color(0xFF38BDF8),
                                            ),
                                        ),
                                    ),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = displayVersion,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.8.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = mutedColor,
                            modifier = Modifier.graphicsLayer {
                                alpha = titleProgress.value.coerceIn(0f, 1f)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProgressiveWidget(index: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val motionCycle = LocalProgressiveMotionCycle.current
    val horizontalDirection = LocalProgressiveMotionDirection.current
    val motionCompleted = LocalProgressiveMotionCompleted.current
    val eagerMotion = LocalProgressiveMotionEager.current
    val startedAt = LocalProgressiveMotionStartedAt.current
    val motionPending = LocalProgressiveMotionPending.current
    // タブ入場時は保存済みの表示完了状態を復元せず、毎回最初から再生する。
    var revealed by if (motionCycle == 0L) {
        rememberSaveable { mutableStateOf(false) }
    } else {
        remember(motionCycle) { mutableStateOf(motionCompleted) }
    }
    var visibleInViewport by remember { mutableStateOf(false) }
    val progress = remember(motionCycle) { Animatable(if (revealed) 1f else 0f) }
    val rootView = LocalView.current
    // 入場時刻と完了通知を共有し、後から見えた項目の演出を遅らせない。
    LaunchedEffect(if (eagerMotion) true else visibleInViewport, revealed, motionCycle, motionCompleted, motionPending) {
        val elapsed = if (startedAt == 0L) 0L else android.os.SystemClock.elapsedRealtime() - startedAt
        if (motionPending) {
            // 画面の整列中に入場演出を消費せず、表示できる時点から再生する。
            progress.snapTo(0f)
            revealed = false
        } else if (motionCompleted || elapsed >= 1_000L) {
            progress.snapTo(1f)
            revealed = true
        } else if ((startedAt != 0L || eagerMotion || visibleInViewport) && !revealed) {
            // 画面外も入場時刻から上から順に進め、既に経過した待機時間を差し引く。
            progress.snapTo(0f)
            delay((index.coerceIn(0, 7) * 72L - elapsed).coerceAtLeast(0))
            progress.animateTo(1f, tween(440, easing = FastOutSlowInEasing))
            revealed = true
        }
    }
    // 各フレームの状態は描画レイヤーで読み、子の再コンポーズや再計測を避ける。
    Box(
        modifier
            .then(Modifier.semantics { this[ProgressiveMotionFraction] = progress.value })
            .onGloballyPositioned { coordinates ->
                if (eagerMotion || revealed || motionCompleted || motionPending) return@onGloballyPositioned
                val bounds = coordinates.boundsInWindow()
                val viewportWidth = rootView.width.toFloat()
                val viewportHeight = rootView.height.toFloat()
                val visible = viewportWidth > 0f && viewportHeight > 0f &&
                    bounds.right > 0f && bounds.left < viewportWidth &&
                    bounds.bottom > 0f && bounds.top < viewportHeight
                if (visibleInViewport != visible) visibleInViewport = visible
            }
            .graphicsLayer {
                val fraction = progress.value
                alpha = fraction
                // 再利用されるレイヤーに前の軸の移動量を残さず、タブ移動は水平だけにする。
                translationX = if (horizontalDirection == 0) 0f else
                    (1f - fraction) * horizontalDirection * 38.dp.toPx()
                translationY = if (horizontalDirection == 0) (fraction - 1f) * 34.dp.toPx() else 0f
            },
    ) { content() }
}

internal fun LazyListScope.progressiveItem(
    index: Int,
    keyPrefix: String = "progressive",
    content: @Composable LazyItemScope.() -> Unit,
) {
    item(key = "$keyPrefix-$index") {
        ProgressiveWidget(index) {
            // モーションのBox内でも、見出し・余白・説明を縦に配置する。
            Column(Modifier.fillMaxWidth()) { content() }
        }
    }
}
