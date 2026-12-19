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
import androidx.compose.runtime.setValue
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
import jp.essential.app.ui.GlassBackButton
import jp.essential.app.profile.AppProgressStore
import jp.essential.app.profile.minesweeperXp
import jp.essential.app.ui.progressiveItem
import kotlinx.coroutines.delay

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
        GameSelection.Dosukoi -> DosukoiNativeScreen(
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
