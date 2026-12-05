package jp.essential.app.feature.minigame

import jp.essential.app.ui.GlassButton
import jp.essential.app.ui.elasticListEdges
import jp.essential.app.ui.liquidGlass
import jp.essential.app.ui.theme.LocalEssentialDark
import androidx.compose.ui.platform.testTag

import jp.essential.app.ui.fixedHeader
import jp.essential.app.ui.fixedHeaderMask
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.readableGlassCard
import jp.essential.app.ui.GlassFeatureTitle

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import jp.essential.app.ui.GlassBackButton
import androidx.core.view.WindowCompat
import jp.essential.app.profile.AppProgressStore
import jp.essential.app.profile.ProfileStore
import jp.essential.app.profile.minesweeperXp
import jp.essential.app.ui.progressiveItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** ミニゲームの入口。ゲーム選択と各ゲーム画面を一つの戻る階層で管理する。 */
@Composable
internal fun MiniGameScreen(
    onBack: () -> Unit,
    onDosukoiVisibilityChange: (Boolean) -> Unit,
    motionFps: Int = 60,
) {
    var selectedGame by rememberSaveable { mutableStateOf(GameSelection.Menu) }
    DisposableEffect(selectedGame) {
        onDosukoiVisibilityChange(selectedGame == GameSelection.Dosukoi)
        onDispose {
            if (selectedGame == GameSelection.Dosukoi) onDosukoiVisibilityChange(false)
        }
    }
    BackHandler {
        if (selectedGame == GameSelection.Menu) onBack() else selectedGame = GameSelection.Menu
    }
    when (selectedGame) {
        GameSelection.Menu -> MiniGameMenu(
            onBack = onBack,
            onDosukoi = { selectedGame = GameSelection.Dosukoi },
            onMinesweeper = { selectedGame = GameSelection.Minesweeper },
            onBlockBlast = { selectedGame = GameSelection.BlockBlast },
            onWordDistance = { selectedGame = GameSelection.WordDistance },
            onSnake = { selectedGame = GameSelection.Snake },
            onPocketTetris = { selectedGame = GameSelection.PocketTetris },
        )
        GameSelection.Dosukoi -> DosukoiWebViewScreen(
            onBack = { selectedGame = GameSelection.Menu },
            motionFps = motionFps,
        )
        GameSelection.Minesweeper -> MinesweeperFlow(onBack = { selectedGame = GameSelection.Menu })
        GameSelection.BlockBlast -> BlockBlastScreen(onBack = { selectedGame = GameSelection.Menu })
        GameSelection.WordDistance -> WordDistanceScreen(onBack = { selectedGame = GameSelection.Menu })
        GameSelection.Snake -> SnakeGameScreen(onBack = { selectedGame = GameSelection.Menu })
        GameSelection.PocketTetris -> PocketTetrisScreen(onBack = { selectedGame = GameSelection.Menu })
    }
}

private enum class GameSelection { Menu, Dosukoi, Minesweeper, BlockBlast, WordDistance, Snake, PocketTetris }

@Composable
private fun MiniGameMenu(
    onBack: () -> Unit,
    onDosukoi: () -> Unit,
    onMinesweeper: () -> Unit,
    onBlockBlast: () -> Unit,
    onWordDistance: () -> Unit,
    onSnake: () -> Unit,
    onPocketTetris: () -> Unit,
) {
    LazyColumn(
        overscrollEffect = null, modifier = Modifier.fixedHeaderMask().elasticListEdges().fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 22.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        fixedHeader {
    FeatureHeader("ミニゲーム", onBack)
        }
        progressiveItem(0) {
            GameMenuCard("Pocket Tetris", "回して、狙って、投げるテトリス", "🟦", Color(0xFF21CDE0), onPocketTetris)
        }
        progressiveItem(1) {
            GameMenuCard(
                title = "どすこい",
                description = "言葉遊び",
                icon = "🌀",
                accent = Color(0xFFFF8A3D),
                onClick = onDosukoi,
            )
        }
        progressiveItem(2) {
            GameMenuCard(
                title = "Block Blast",
                description = "ブロックを置いて縦横の列を消そう",
                icon = "🧩",
                accent = Color(0xFF22BFA0),
                onClick = onBlockBlast,
            )
        }
        progressiveItem(3) {
            GameMenuCard(
                title = "マインスイーパー",
                description = "12×24盤面で地雷を避けてすべてのマスを開こう",
                icon = "💣",
                accent = Color(0xFF5A8DEE),
                onClick = onMinesweeper,
            )
        }
        progressiveItem(4) {
            GameMenuCard(
                title = "一番遠い言葉",
                description = "お題から遠い言葉を見つけよう",
                icon = "🌌",
                accent = Color(0xFF8D79E8),
                onClick = onWordDistance,
            )
        }
        progressiveItem(5) {
            GameMenuCard(
                title = "ヘビゲーム",
                description = "エサを食べてどこまで伸びる？",
                icon = "🐍",
                accent = Color(0xFF37B98C),
                onClick = onSnake,
            )
        }
    }
}

@Composable
internal fun GameBackButton(onClick: () -> Unit, darkSurface: Boolean = false) {
    GlassBackButton(onClick = onClick, size = 44.dp)
}

@Composable
private fun GameMenuCard(
    title: String,
    description: String,
    icon: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(30.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
            .readableGlassCard(shape)
            .testTag("game-menu-card-$title")
            .combinedClickable(onClick = onClick)
            .padding(18.dp),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(accent.copy(alpha = 0.20f)),
                contentAlignment = Alignment.Center,
            ) { Text(icon, style = MaterialTheme.typography.headlineSmall) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MinesweeperFlow(onBack: () -> Unit) {
    MinesweeperScreen(onBack = onBack)
}

@Composable
private fun MinesweeperScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var state by remember { mutableStateOf(MinesweeperEngine.createInitialState()) }
    var xpAwarded by remember { mutableStateOf(false) }
    var transientHint by remember { mutableStateOf<String?>(null) }
    var modeHintNonce by remember { mutableStateOf(0) }

    GamePlayXp("minesweeper", state.isPlaying, 18)

    LaunchedEffect(state.gameWin) {
        if (state.gameWin && !xpAwarded) {
            AppProgressStore(context).addXp(
                minesweeperXp(MinesweeperEngine.COLS, MinesweeperEngine.ROWS),
            )
            xpAwarded = true
        }
    }

    LaunchedEffect(modeHintNonce) {
        if (modeHintNonce == 0) return@LaunchedEffect
        delay(1500)
        if (!state.gameOver && !state.gameWin) {
            transientHint = null
        }
    }

    fun restart() {
        state = MinesweeperEngine.reset(state)
        xpAwarded = false
        transientHint = null
    }

    fun switchMode() {
        val next = MinesweeperEngine.toggleMode(state)
        state = next
        if (!next.gameOver && !next.gameWin) {
            transientHint = if (next.flagMode) {
                MinesweeperEngine.FLAG_MODE_HINT
            } else {
                MinesweeperEngine.OPEN_MODE_HINT
            }
            modeHintNonce += 1
        }
    }

    fun handleTap(index: Int) {
        state = MinesweeperEngine.tapCell(state, index)
        if (state.gameOver || state.gameWin) {
            transientHint = null
        }
    }

    fun handleLongPress(index: Int) {
        val cell = state.board.getOrNull(index) ?: return
        if (!cell.revealed && !state.gameOver && !state.gameWin) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        state = MinesweeperEngine.toggleFlag(state, index)
        if (state.gameWin) {
            transientHint = null
        }
    }

    val messageText = when {
        state.gameWin -> MinesweeperEngine.WIN_MESSAGE
        state.gameOver -> MinesweeperEngine.GAME_OVER_MESSAGE
        transientHint != null -> transientHint!!
        else -> MinesweeperEngine.DEFAULT_MESSAGE
    }
    val messageColor = when {
        state.gameWin -> Color(0xFFAAFFAA)
        state.gameOver -> Color(0xFFFF8888)
        else -> Color.White
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 4.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FeatureHeader(
            title = "マインスイーパー",
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .shadow(12.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFFB0B0B0))
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ヘッダー（残地雷カウンター・モード切替・リセット）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1A1A1A))
                        .bevelRect(
                            strokePx = 4f,
                            topLeft = Color(0xFF4A4A4A),
                            bottomRight = Color(0xFFDDDDDD),
                        )
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("minesweeper-counter"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = state.formattedCounter,
                        color = Color(0xFFFF3B3B),
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }

                MinesweeperBevelButton(
                    text = if (state.flagMode) "🚩 旗モード" else "⛏️ 開く",
                    containerColor = if (state.flagMode) Color(0xFFFFD966) else Color(0xFFE0E0E0),
                    contentColor = if (state.flagMode) Color(0xFFB00020) else Color(0xFF333333),
                    topLeftBevel = if (state.flagMode) Color(0xFFFFF3C4) else Color.White,
                    bottomRightBevel = if (state.flagMode) Color(0xFFB8860B) else Color(0xFF666666),
                    fontSizeSp = 15f,
                    onClick = ::switchMode,
                    modifier = Modifier.testTag("minesweeper-mode-button"),
                )

                MinesweeperBevelButton(
                    text = "😊",
                    containerColor = Color(0xFFE0E0E0),
                    contentColor = Color(0xFF333333),
                    topLeftBevel = Color.White,
                    bottomRightBevel = Color(0xFF666666),
                    fontSizeSp = 18f,
                    onClick = ::restart,
                    modifier = Modifier.testTag("minesweeper-reset-button"),
                )
            }

            // 12×24 盤面（画面いっぱいに合わせて伸縮し、横向き等の極小画面時のみスクロール）
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF7D7D7D))
                    .bevelRect(
                        strokePx = 6f,
                        topLeft = Color(0xFF555555),
                        bottomRight = Color(0xFFBBBBBB),
                    )
                    .padding(4.dp),
            ) {
                val fitsVertically = maxHeight >= 450.dp
                Column(
                    modifier = if (fitsVertically) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for (row in 0 until MinesweeperEngine.ROWS) {
                        Row(
                            modifier = if (fitsVertically) {
                                Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            } else {
                                Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                            },
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            for (column in 0 until MinesweeperEngine.COLS) {
                                val index = row * MinesweeperEngine.COLS + column
                                MineCellView(
                                    cell = state.board[index],
                                    index = index,
                                    onTap = ::handleTap,
                                    onLongPress = ::handleLongPress,
                                    modifier = if (fitsVertically) {
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    } else {
                                        Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 下部ステータスバー
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(Color(0xFF3A3A3A))
                    .border(1.dp, Color(0xFF1F1F1F), RoundedCornerShape(30.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag("minesweeper-message"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = messageText,
                    color = messageColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MinesweeperBevelButton(
    text: String,
    containerColor: Color,
    contentColor: Color,
    topLeftBevel: Color,
    bottomRightBevel: Color,
    fontSizeSp: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 900f),
        label = "minesweeper_button_scale",
    )
    val pressOffset by animateDpAsState(
        targetValue = if (pressed) 2.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 900f),
        label = "minesweeper_button_offset",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = pressOffset.toPx()
            }
            .shadow(if (pressed) 0.dp else 2.dp, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .bevelRect(
                strokePx = 6f,
                topLeft = if (pressed) bottomRightBevel else topLeftBevel,
                bottomRight = if (pressed) topLeftBevel else bottomRightBevel,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun MineCellView(
    cell: MineCell,
    index: Int,
    onTap: (Int) -> Unit,
    onLongPress: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = when {
        cell.revealed && cell.isMine -> "地雷"
        cell.revealed -> if (cell.neighborMines == 0) "空白" else "隣接地雷${cell.neighborMines}"
        cell.flagged -> "旗"
        else -> "未開封"
    }
    val cellShape = RoundedCornerShape(3.dp)
    val backgroundColor = when {
        cell.revealed && cell.isMine -> Color(0xFFE04040)
        cell.revealed -> Color(0xFFD4D4D4)
        cell.flagged -> Color(0xFFFFD966)
        else -> Color(0xFFC0C0C0)
    }

    Box(
        modifier = modifier
            .clip(cellShape)
            .background(backgroundColor)
            .then(
                if (cell.revealed) {
                    Modifier.border(1.dp, Color(0xFF7D7D7D), cellShape)
                } else {
                    Modifier.bevelRect(
                        strokePx = 4f,
                        topLeft = if (cell.flagged) Color(0xFFFFF3C4) else Color(0xFFE8E8E8),
                        bottomRight = if (cell.flagged) Color(0xFFB89B35) else Color(0xFF707070),
                    )
                },
            )
            .testTag("minesweeper-cell-$index")
            .semantics { contentDescription = label }
            .combinedClickable(
                onClick = { onTap(index) },
                onLongClick = { onLongPress(index) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val textValue = when {
            cell.revealed && cell.isMine -> "💣"
            cell.revealed && cell.neighborMines > 0 -> cell.neighborMines.toString()
            cell.flagged -> "🚩"
            else -> ""
        }
        if (textValue.isNotEmpty()) {
            Text(
                text = textValue,
                color = when {
                    cell.revealed && cell.isMine -> Color.White
                    cell.flagged -> Color(0xFFB00020)
                    cell.neighborMines == 1 -> Color(0xFF0000FF)
                    cell.neighborMines == 2 -> Color(0xFF008000)
                    cell.neighborMines == 3 -> Color(0xFFFF0000)
                    cell.neighborMines == 4 -> Color(0xFF000080)
                    cell.neighborMines == 5 -> Color(0xFF800000)
                    cell.neighborMines == 6 -> Color(0xFF008080)
                    cell.neighborMines == 7 -> Color(0xFF000000)
                    cell.neighborMines == 8 -> Color(0xFF808080)
                    else -> Color(0xFF222222)
                },
                fontFamily = if (cell.revealed && !cell.isMine) FontFamily.Monospace else FontFamily.Default,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/** CSSの outset / inset 風ベベル枠を単一描画パスで描く。 */
private fun Modifier.bevelRect(
    strokePx: Float,
    topLeft: Color,
    bottomRight: Color,
): Modifier = drawBehind {
    val w = size.width
    val h = size.height
    val s = strokePx.coerceAtMost(minOf(w, h) / 2f)

    // 上辺・左辺のハイライト
    val topLeftPath = Path().apply {
        moveTo(0f, h)
        lineTo(0f, 0f)
        lineTo(w, 0f)
        lineTo(w - s, s)
        lineTo(s, s)
        lineTo(s, h - s)
        close()
    }
    drawPath(topLeftPath, color = topLeft)

    // 下辺・右辺のシャドウ
    val bottomRightPath = Path().apply {
        moveTo(w, 0f)
        lineTo(w, h)
        lineTo(0f, h)
        lineTo(s, h - s)
        lineTo(w - s, h - s)
        lineTo(w - s, s)
        close()
    }
    drawPath(bottomRightPath, color = bottomRight)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DosukoiWebViewScreen(onBack: () -> Unit, motionFps: Int) {
    val darkGlass = LocalEssentialDark.current
    val context = LocalContext.current
    val activity = context as? Activity
    val assetScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var connectionState by remember { mutableStateOf("Firebase連携を初期化中…") }
    var pageVisible by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var appliedDarkGlass by remember { mutableStateOf<Boolean?>(null) }
    var appliedMotionFps by remember { mutableStateOf<Int?>(null) }
    GamePlayXp("dosukoi", pageVisible && playing, 90)
    LaunchedEffect(pageVisible, webViewRef, lifecycleOwner) {
        if (!pageVisible) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                webViewRef?.evaluateJavascript("typeof gameState !== 'undefined' && ['dosukoi','number','word'].includes(gameState.phase)") {
                    playing = it == "true"
                }
                delay(500)
            }
        }
    }
    BackHandler {
        val webView = webViewRef
        if (webView?.canGoBack() == true) webView.goBack() else onBack()
    }
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previousStatusBarColor = window?.statusBarColor
        val previousNavigationBarColor = window?.navigationBarColor
        val previousLightStatusBars = controller?.isAppearanceLightStatusBars
        val previousLightNavigationBars = controller?.isAppearanceLightNavigationBars
        val darkBackground = AndroidColor.rgb(15, 15, 26)
        window?.statusBarColor = darkBackground
        window?.navigationBarColor = darkBackground
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            if (window != null) {
                window.statusBarColor = previousStatusBarColor ?: window.statusBarColor
                window.navigationBarColor = previousNavigationBarColor ?: window.navigationBarColor
            }
            if (controller != null) {
                previousLightStatusBars?.let { controller.isAppearanceLightStatusBars = it }
                previousLightNavigationBars?.let { controller.isAppearanceLightNavigationBars = it }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { webViewRef?.destroy() }
    }
    Column(Modifier.fillMaxSize().background(Color(0xFF0F0F1A)).statusBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameBackButton(onClick = onBack, darkSurface = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                GlassFeatureTitle("どすこい")
            }
            Text(connectionState, style = MaterialTheme.typography.labelSmall, color = Color(0xFFBFC7D9))
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = {
                val assetLoader = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                    .build()
                var fallbackLoaded = false
                var pageFinished = false
                var loadBundledPage: ((WebView) -> Unit)? = null
                WebView(context).apply {
                    webViewRef = this
                    // DOSUKOIのtransform/opacityモーションをWebViewのGPU合成レイヤーへ固定する。
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    setBackgroundColor(AndroidColor.rgb(15, 15, 26))
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    if (Build.VERSION.SDK_INT >= 26) {
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                    }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.setSupportZoom(false)
                    settings.builtInZoomControls = false
                    settings.displayZoomControls = false
                    settings.setSupportMultipleWindows(false)
                    // 同梱アセットはHTTPSのWebViewAssetLoaderだけで提供し、不要なファイル経路と混在コンテンツを閉じる。
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = motionFps.toFloat()
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                        // 外部フレームからプロフィールを書き換えられないよう、送信元と本文を検証する。
                        WebViewCompat.addWebMessageListener(
                            this, "EssentialProfileBridge", setOf("https://appassets.androidplatform.net"),
                        ) { _, message, sourceOrigin, isMainFrame, _ ->
                            if (isMainFrame && sourceOrigin.toString() == "https://appassets.androidplatform.net") {
                                val payload = message.data.orEmpty()
                                if (payload.length <= 256) {
                                    runCatching { JSONObject(payload).getString("name") }
                                        .getOrNull()?.takeIf { it.isNotBlank() && it.length <= 15 }
                                        ?.let { ProfileStore(context).saveName(it) }
                                }
                            }
                        }
                        // アプリ内HTTPSオリジンのメインフレームだけに、ルームコード相当の短い英数字貼り付けを許可する。
                        WebViewCompat.addWebMessageListener(
                            this,
                            "essentialClipboard",
                            setOf("https://appassets.androidplatform.net"),
                        ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                            if (
                                isMainFrame &&
                                sourceOrigin.toString() == "https://appassets.androidplatform.net" &&
                                message.data == "paste-room-code"
                            ) {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val rawText = clipboard.primaryClip
                                    ?.takeIf { it.itemCount > 0 }
                                    ?.getItemAt(0)
                                    ?.coerceToText(context)
                                    ?.toString()
                                    .orEmpty()
                                val roomCode = rawText.trim().filter { it.isLetterOrDigit() }.take(12)
                                replyProxy.postMessage(roomCode)
                            }
                        }
                    }
                    loadBundledPage = { view: WebView ->
                        if (!fallbackLoaded) {
                            fallbackLoaded = true
                            assetScope.launch {
                                val html = withContext(Dispatchers.IO) {
                                    runCatching {
                                        context.assets.open("dosukoi.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                                    }.getOrNull()
                                } ?: return@launch
                                view.loadDataWithBaseURL(
                                    "https://appassets.androidplatform.net/assets/",
                                    html,
                                    "text/html",
                                    "UTF-8",
                                    null,
                                )
                            }
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            request.isForMainFrame &&
                                (request.url.scheme != "https" || request.url.host != "appassets.androidplatform.net")

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                            assetLoader.shouldInterceptRequest(request.url)

                        override fun onReceivedError(
                            view: WebView,
                            request: WebResourceRequest,
                            error: android.webkit.WebResourceError,
                        ) {
                            if (request.isForMainFrame) loadBundledPage?.invoke(view)
                        }

                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: android.webkit.WebResourceResponse,
                        ) {
                            if (request.isForMainFrame && errorResponse.statusCode >= 400) loadBundledPage?.invoke(view)
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            view.evaluateJavascript(homeGlassWebScript(darkGlass), null)
                            // DOMが描画可能になったことを確認してからローディングを外す。
                            pageFinished = true
                            connectionState = "Firebase連携対応"
                            val profileName = ProfileStore(context).loadName()
                            if (profileName.isNotBlank()) {
                                val escapedName = JSONObject.quote(profileName)
                                view.evaluateJavascript(
                                    "(function(){var n=$escapedName;localStorage.setItem('essential_profile_name',n);localStorage.setItem('dosukoi_nickname',n);if(window.profileManager){var p=window.profileManager.getProfile()||{};p.nickname=n;window.profileManager.saveProfile(p);}if(typeof window.loadPlayerProfile==='function')window.loadPlayerProfile();var input=document.getElementById('nicknameInput');if(input){input.value=n;input.dispatchEvent(new Event('input'));}})();",
                                    null,
                                )
                            }
                            view.evaluateJavascript(
                                """(function(){
                                    var s=document.getElementById('essential-android-fix');
                                    if(!s){
                                        s=document.createElement('style');
                                        s.id='essential-android-fix';
                                        s.textContent='html,body{width:100%!important;height:100vh!important;min-height:100vh!important;opacity:1!important;transform:none!important;background:#0f0f1a!important;color:#fff!important}.background{background:#0f0f1a!important;background-image:none!important}.background::after{background:transparent!important}.dosukoi-container{display:flex!important;width:100%!important;height:100vh!important;min-height:100vh!important;padding-bottom:0!important;position:relative!important;overflow:hidden!important;background:#0f0f1a!important}.screen-section.active{display:flex!important;visibility:visible!important;opacity:1!important;pointer-events:auto!important;z-index:20!important}';
                                        document.head.appendChild(s);
                                    }
                                    var applyAndroidViewport=function(){
                                        var height=Math.max(window.innerHeight,document.documentElement.clientHeight,1)+'px';
                                        [document.documentElement,document.body,document.querySelector('.dosukoi-container')].forEach(function(element){
                                            if(!element)return;
                                            element.style.setProperty('height',height,'important');
                                            element.style.setProperty('min-height',height,'important');
                                        });
                                        var container=document.querySelector('.dosukoi-container');
                                        if(container)container.style.setProperty('padding-bottom','0px','important');
                                        document.querySelectorAll('.screen-section').forEach(function(section){
                                            section.style.setProperty('height',height,'important');
                                        });
                                    };
                                    applyAndroidViewport();
                                    if(!window.__essentialViewportListener){
                                        window.__essentialViewportListener=true;
                                        window.addEventListener('resize',applyAndroidViewport,{passive:true});
                                    }
                                    document.documentElement.style.backgroundColor='#0f0f1a';
                                    document.body.style.backgroundColor='#0f0f1a';
                                    document.body.style.overflowX='hidden';
                                    document.documentElement.dataset.motionFps='${motionFps.coerceIn(30, 120)}';
                                    document.documentElement.style.setProperty('--essential-motion-fps','${motionFps.coerceIn(30, 120)}');
                                    var menu=document.getElementById('dosukoiMenuScreen');
                                    if(menu){menu.classList.remove('hidden');menu.classList.add('active');}
                                    var create=document.getElementById('createRoomBtn');
                                    var join=document.getElementById('joinRoomPanel');
                                    if(!menu||!create||!join){return false;}
                                    var rect=menu.getBoundingClientRect();
                                    return rect.width>0&&rect.height>=window.innerHeight*0.8&&getComputedStyle(menu).opacity!=='0';
                                })();""",
                            ) { rendered ->
                                if (rendered == "true") {
                                    pageVisible = true
                                } else if (!fallbackLoaded) {
                                    loadBundledPage?.invoke(view)
                                }
                            }
                            // Firebase SDKの読み込みと匿名認証は通信状況で遅れるため、短時間だけ再確認する。
                            fun checkFirebaseConnection(attempt: Int) {
                                view.evaluateJavascript("Boolean(window.irohClient && window.irohClient.isConnected)") { result ->
                                    if (result == "true") connectionState = "Firebase接続済み"
                                    else if (attempt < 8) view.postDelayed({ checkFirebaseConnection(attempt + 1) }, 600L)
                                }
                            }
                            checkFirebaseConnection(0)
                        }
                    }
                    // 添付された実ゲームHTMLをアプリ内オリジンから直接読み込む。
                    loadUrl("https://appassets.androidplatform.net/assets/dosukoi.html")
                    // WebViewが完了通知を返さない場合は、同じHTMLを直接渡して再試行する。
                    postDelayed({
                        if (!pageFinished && !fallbackLoaded) {
                            loadBundledPage?.invoke(this)
                        }
                    }, 8_000L)
                }
                },
                update = { view ->
                    if (appliedDarkGlass != darkGlass) {
                        appliedDarkGlass = darkGlass
                        view.evaluateJavascript(homeGlassWebScript(darkGlass), null)
                    }
                    val targetFps = motionFps.coerceIn(30, 120)
                    if (appliedMotionFps != targetFps) {
                        appliedMotionFps = targetFps
                        // Android 15以降はWebView自身へ希望fpsを伝え、DOSUKOIのCSSモーションを同じ描画レートへ揃える。
                        if (Build.VERSION.SDK_INT >= 35) view.requestedFrameRate = targetFps.toFloat()
                        view.evaluateJavascript(
                            "(function(){document.documentElement.dataset.motionFps='$targetFps';document.documentElement.style.setProperty('--essential-motion-fps','$targetFps');})();",
                            null,
                        )
                    }
                },
            )
            if (!pageVisible) {
                Column(
                    modifier = Modifier.fillMaxSize().liquidGlass(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(14.dp))
                    Text("どすこいを読み込み中…", color = MaterialTheme.colorScheme.onSurface)
                    Text("Firebaseへ接続しています", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
