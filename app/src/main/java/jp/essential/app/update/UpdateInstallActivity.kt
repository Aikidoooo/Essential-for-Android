package jp.essential.app.update

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import jp.essential.app.R
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** アップデート処理の現在フェーズ。 */
private enum class UpdateInstallPhase {
    Preparing,
    WaitingOs,
    Completed,
    ActionNeeded,
}

/** 非公開のインストール画面。設定復帰・OSのウイルスチェック／確認要求・完了後をLiquid Glass UIで美しく案内する。 */
class UpdateInstallActivity : ComponentActivity() {
    private var message by mutableStateOf("アップデートを準備しています")
    private var phase by mutableStateOf(UpdateInstallPhase.Preparing)
    private var waitingPermission = false
    private var preparing = false
    private val preferences get() = getSharedPreferences("app_update", 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val dark = getSharedPreferences("appearance", 0).getBoolean(
            "dark_theme",
            (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES,
        )
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        setContent {
            val isDark = getSharedPreferences("appearance", 0).getBoolean("dark_theme", isSystemInDarkTheme())
            EssentialTheme(darkTheme = isDark) {
                UpdateInstallScreen(
                    darkTheme = isDark,
                    phase = phase,
                    message = message,
                    preparing = preparing,
                    onClose = { finish() },
                    onRetry = { begin() },
                )
            }
        }
        if (intent.action == RESULT_ACTION) {
            result(intent)
        } else if (intent.getBooleanExtra(EXTRA_PREVIEW_COMPLETED, false)) {
            phase = UpdateInstallPhase.Completed
            message = "最新バージョンの適用が完了しました"
        } else if (savedInstanceState == null) {
            begin()
        } else {
            phase = UpdateInstallPhase.ActionNeeded
            message = "必要であれば下のボタンから再試行できます"
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == RESULT_ACTION) result(intent)
    }

    override fun onResume() {
        super.onResume()
        if (waitingPermission) {
            waitingPermission = false
            if (packageManager.canRequestPackageInstalls()) {
                begin()
            } else {
                phase = UpdateInstallPhase.ActionNeeded
                message = "インストール権限が許可されていません"
            }
        }
    }

    private fun begin() {
        if (preparing) return
        if (!packageManager.canRequestPackageInstalls()) {
            waitingPermission = true
            phase = UpdateInstallPhase.ActionNeeded
            message = "設定で「この提供元のアプリを許可」を有効にしてください"
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                waitingPermission = false
                message = "設定アプリから不明なアプリのインストールを許可してください"
            }
            return
        }
        preparing = true
        phase = UpdateInstallPhase.Preparing
        message = "アップデートパッケージを検証しています"
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val repository = GitHubUpdateRepository(this@UpdateInstallActivity)
                    repository.validateApk(repository.apk)
                    val installer = packageManager.packageInstaller
                    // 前回の中断セッションのみ回収する。完了した更新はOSが処理する。
                    installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(packageName)
                        setSize(repository.apk.length())
                        // 自己更新でも、権限・OS・更新所有者によって無確認更新の条件が変わるため確認を必須にする。
                        if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                    }
                    val id = installer.createSession(params)
                    preferences.edit().putInt("install_session", id).commit()
                    try {
                        installer.openSession(id).use { session ->
                            session.openWrite("base.apk", 0, repository.apk.length()).use { output ->
                                repository.apk.inputStream().use { it.copyTo(output) }
                                session.fsync(output)
                            }
                            val callback = Intent(this@UpdateInstallActivity, UpdateInstallActivity::class.java)
                                .setAction(RESULT_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                            val options = android.app.ActivityOptions.makeBasic()
                            if (Build.VERSION.SDK_INT >= 35) {
                                // 明示した非公開ActivityへのOS結果通知に限って起動を許可する。
                                options.setPendingIntentCreatorBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                            }
                            session.commit(PendingIntent.getActivity(this@UpdateInstallActivity, id, callback, flags, options.toBundle()).intentSender)
                            // Session側へ同期済みなので、確認画面の結果を待たず元APKを回収する。
                            repository.discardDownloadedApk()
                        }
                    } catch (error: Exception) {
                        installer.abandonSession(id)
                        throw error
                    }
                }
                phase = UpdateInstallPhase.WaitingOs
                message = "OSの確認・チェックが完了したら閉じられます"
            } catch (error: Exception) {
                phase = UpdateInstallPhase.ActionNeeded
                message = error.message ?: "インストールを開始できませんでした"
            } finally {
                preparing = false
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun result(intent: Intent) {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id < 0 || id != preferences.getInt("install_session", -2)) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmation != null) {
                    try {
                        startActivity(confirmation)
                        phase = UpdateInstallPhase.WaitingOs
                        message = "OSの確認画面で操作してください"
                    } catch (_: Exception) {
                        phase = UpdateInstallPhase.ActionNeeded
                        message = "確認画面を開けませんでした"
                    }
                } else {
                    phase = UpdateInstallPhase.ActionNeeded
                    message = "確認要求が不正です"
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                GitHubUpdateRepository(this).discardDownloadedApk()
                preferences.edit().remove("install_session").apply()
                phase = UpdateInstallPhase.Completed
                message = "最新バージョンの適用が完了しました"
            }
            else -> {
                GitHubUpdateRepository(this).discardDownloadedApk()
                preferences.edit().remove("install_session").apply()
                phase = UpdateInstallPhase.ActionNeeded
                message = "更新が中止または完了できませんでした（${intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)}）"
            }
        }
    }

    companion object {
        private const val RESULT_ACTION = "jp.essential.app.UPDATE_INSTALL_RESULT"
        internal const val EXTRA_PREVIEW_COMPLETED = "preview_completed"
    }
}

@Composable
private fun UpdateInstallScreen(
    darkTheme: Boolean,
    phase: UpdateInstallPhase,
    message: String,
    preparing: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val bgColors = if (darkTheme) {
        listOf(Color(0xFF070C18), Color(0xFF0F1930), Color(0xFF090E1C))
    } else {
        listOf(Color(0xFFF1F6FD), Color(0xFFE3ECF9), Color(0xFFF6F9FE))
    }
    val cardSurface = if (darkTheme) Color(0xFF1A2540).copy(alpha = 0.62f) else Color.White.copy(alpha = 0.78f)
    val cardBorder = if (darkTheme) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.90f)
    val titleColor = if (darkTheme) Color.White else Color(0xFF0F172A)
    val bodyColor = if (darkTheme) Color.White.copy(alpha = 0.76f) else Color(0xFF475569)
    val accent = when (phase) {
        UpdateInstallPhase.Completed -> Color(0xFF34D399)
        UpdateInstallPhase.ActionNeeded -> Color(0xFFF59E0B)
        else -> Color(0xFF60A5FA)
    }

    val entryAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entryAnim.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 360f))
    }

    val closeInteraction = remember { MutableInteractionSource() }
    val closePressed by closeInteraction.collectIsPressedAsState()
    val closeScale by animateFloatAsState(
        targetValue = if (closePressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
        label = "閉じるボタン押下",
    )

    val titleText = when (phase) {
        UpdateInstallPhase.Completed -> "アップデート完了"
        UpdateInstallPhase.WaitingOs -> "アップデートの確認"
        UpdateInstallPhase.ActionNeeded -> "アップデートを確認"
        UpdateInstallPhase.Preparing -> "Essential の更新"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(bgColors))
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        // 背面オーロラ・アンビエントグロー
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c1 = Offset(size.width * 0.50f, size.height * 0.34f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to accent.copy(alpha = if (darkTheme) 0.22f else 0.16f),
                    0.55f to accent.copy(alpha = if (darkTheme) 0.06f else 0.04f),
                    1f to Color.Transparent,
                    center = c1,
                    radius = size.minDimension * 0.72f,
                ),
                radius = size.minDimension * 0.72f,
                center = c1,
            )
            val c2 = Offset(size.width * 0.24f, size.height * 0.70f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFF7C9DD9).copy(alpha = if (darkTheme) 0.14f else 0.12f),
                    1f to Color.Transparent,
                    center = c2,
                    radius = size.minDimension * 0.55f,
                ),
                radius = size.minDimension * 0.55f,
                center = c2,
            )
        }

        // 中央の Liquid Glass カード
        val cardShape = RoundedCornerShape(32.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = entryAnim.value
                    alpha = p.coerceIn(0f, 1f)
                    scaleX = 0.94f + 0.06f * p
                    scaleY = 0.94f + 0.06f * p
                    translationY = (1f - p) * 24.dp.toPx()
                }
                .clip(cardShape)
                .background(cardSurface, cardShape)
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (darkTheme) 0.12f else 0.50f),
                        0.45f to Color.Transparent,
                    ),
                    cardShape,
                )
                .border(1.dp, cardBorder, cardShape)
                .padding(horizontal = 28.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            UpdateStatusOrb(phase = phase, darkTheme = darkTheme, accent = accent)

            Spacer(Modifier.height(24.dp))

            AnimatedContent(
                targetState = titleText,
                transitionSpec = {
                    fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(160, easing = FastOutSlowInEasing))
                },
                label = "アップデート見出し切替",
            ) { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.3).sp,
                    ),
                    color = titleColor,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = bodyColor,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(30.dp))

            // 真ん中に配置する主役の「閉じる」ピルボタン
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.80f)
                    .height(52.dp)
                    .graphicsLayer {
                        scaleX = closeScale
                        scaleY = closeScale
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            if (darkTheme) {
                                listOf(Color(0xFF3B82F6), Color(0xFF6366F1))
                            } else {
                                listOf(Color(0xFF2563EB), Color(0xFF4F46E5))
                            },
                        ),
                    )
                    .border(0.8.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                    .clickable(
                        interactionSource = closeInteraction,
                        indication = null,
                        onClick = onClose,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "閉じる",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                    ),
                    color = Color.White,
                )
            }

            // 完了時以外で再試行が必要な場合のみ、中央下に控えめな再試行ボタンを添える
            if (phase == UpdateInstallPhase.ActionNeeded) {
                Spacer(Modifier.height(10.dp))
                TextButton(
                    onClick = onRetry,
                    enabled = !preparing,
                ) {
                    Text(
                        text = "再試行",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = if (darkTheme) Color.White.copy(alpha = 0.72f) else Color(0xFF334155),
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateStatusOrb(
    phase: UpdateInstallPhase,
    darkTheme: Boolean,
    accent: Color,
) {
    val infinite = rememberInfiniteTransition(label = "アップデートオーブ回転")
    val sweepAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "リング角度",
    )

    Box(modifier = Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 3.2.dp.toPx()
            val inset = stroke / 2f + 2.dp.toPx()
            drawCircle(
                color = accent.copy(alpha = if (darkTheme) 0.16f else 0.14f),
                radius = size.minDimension * 0.48f,
            )
            if (phase == UpdateInstallPhase.Preparing || phase == UpdateInstallPhase.WaitingOs) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.65f to accent.copy(alpha = 0.35f),
                        1f to accent,
                    ),
                    startAngle = sweepAngle,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(size.width - inset * 2f, size.height - inset * 2f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            } else {
                drawCircle(
                    color = accent.copy(alpha = 0.55f),
                    radius = size.minDimension * 0.46f,
                    style = Stroke(width = stroke),
                )
            }
        }

        AnimatedContent(
            targetState = phase,
            transitionSpec = {
                (fadeIn(tween(260)) + scaleIn(tween(260), initialScale = 0.82f)) togetherWith
                    fadeOut(tween(160))
            },
            label = "ステータスアイコン切替",
        ) { activePhase ->
            if (activePhase == UpdateInstallPhase.Completed) {
                Canvas(modifier = Modifier.size(40.dp)) {
                    val w = size.width
                    val h = size.height
                    val checkPath = Path().apply {
                        moveTo(w * 0.18f, h * 0.54f)
                        lineTo(w * 0.42f, h * 0.76f)
                        lineTo(w * 0.84f, h * 0.26f)
                    }
                    drawPath(
                        path = checkPath,
                        color = accent,
                        style = Stroke(
                            width = 4.2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            } else {
                Image(
                    painter = painterResource(if (darkTheme) R.drawable.essential_icon_dark else R.drawable.essential_icon),
                    contentDescription = "Essential",
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )
            }
        }
    }
}
