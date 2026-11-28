package jp.essential.app.feature.minigame

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import jp.essential.app.feature.widgets.WidgetButton
import jp.essential.app.ui.FeatureHeader
import jp.essential.app.ui.liquidGlass
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** スワイプは遅延なしで狙いに反映し、リリースの速度を落下Springへ渡す。 */
@Composable
internal fun PocketTetrisScreen(onBack: () -> Unit) {
    var game by remember { mutableStateOf(PocketTetrisGame()) }
    var revision by remember { mutableIntStateOf(0) }
    var column by remember { mutableIntStateOf(3) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var flying by remember { mutableStateOf(false) }
    var grabStartedAt by remember { mutableStateOf<Long?>(null) }
    var message by remember { mutableStateOf("つかんで1.2秒以内に上へ投げる・時間切れ −100点") }
    val flight = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val foreground = MaterialTheme.colorScheme.onSurface
    val grid = foreground.copy(alpha = 0.09f)
    val cells = remember(game, revision) { game.cells }
    val target = game.landing(column)
    fun expireCurrentGrab() {
        if (grabStartedAt == null) return
        grabStartedAt = null
        drag = Offset.Zero
        game.expireGrab()
        column = column.coerceAtMost(10 - game.width)
        message = "時間切れ −${PocketTetrisGame.TIMEOUT_PENALTY}点"
        revision++
    }
    // タップ回転や投げずに指を離した場合も、最初につかんだ期限を維持する。
    LaunchedEffect(game, grabStartedAt) {
        val started = grabStartedAt ?: return@LaunchedEffect
        delay((PocketTetrisGame.GRAB_TIMEOUT_MILLIS - (android.os.SystemClock.uptimeMillis() - started)).coerceAtLeast(0L))
        expireCurrentGrab()
    }
    CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides foreground) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FeatureHeader("Pocket Tetris", onBack)
        Text("${game.score} 点   /   ${game.lines} ライン   /   Lv.${game.level}")
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val boardWidth = minOf(maxWidth, maxHeight / 2)
            Canvas(Modifier.width(boardWidth).aspectRatio(0.5f).liquidGlass(RoundedCornerShape(12.dp))
                .testTag("pocket-tetris-board").semantics { contentDescription = "10列20段の盤面、${game.lines}ライン消去" }) {
                val unit = size.width / 10
                fun block(x: Int, y: Float, color: Color) {
                    if (y < 0 || y > 19) return
                    drawRoundRect(color, Offset(x * unit + 1, y * unit + 1), Size(unit - 2, unit - 2), androidx.compose.ui.geometry.CornerRadius(unit * 0.16f))
                    drawLine(Color.White.copy(alpha = 0.45f), Offset(x * unit + 4, y * unit + 3), Offset((x + 1) * unit - 4, y * unit + 3), 2f)
                }
                repeat(11) { drawLine(grid, Offset(it * unit, 0f), Offset(it * unit, size.height)) }
                repeat(21) { drawLine(grid, Offset(0f, it * unit), Offset(size.width, it * unit)) }
                for (row in 20..39) for (x in 0..9) {
                    val value = game.board[row * 10 + x]
                    if (value > 0) block(x, (row - 20).toFloat(), Color(PocketPiece.entries[value - 1].argb))
                }
                if (!game.over && target != null) cells.forEach {
                    block(column.coerceIn(0, 10 - game.width) + it.x, (target - 20 + it.y).toFloat(), Color(game.current.argb).copy(alpha = 0.24f))
                    if (flying) block(column.coerceIn(0, 10 - game.width) + it.x, -4f + (target - 16f) * flight.value + it.y, Color(game.current.argb))
                }
            }
        }
        Text(if (game.over) "ゲームオーバー" else message, style = MaterialTheme.typography.bodySmall)
        Text("NEXT  ${game.next.name}   •   ${column.coerceIn(0, 10 - game.width) + 1} 列目", style = MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxWidth().height(100.dp).liquidGlass(RoundedCornerShape(24.dp)).testTag("pocket-tetris-launcher")
            .semantics { contentDescription = "待機ブロック。タップで回転、上にスワイプして投げる" }
            .pointerInput(game, revision, flying) {
                if (flying || game.over) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (grabStartedAt == null) grabStartedAt = android.os.SystemClock.uptimeMillis()
                    val remaining = (PocketTetrisGame.GRAB_TIMEOUT_MILLIS - (android.os.SystemClock.uptimeMillis() - grabStartedAt!!)).coerceAtLeast(1L)
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    val startColumn = column
                    var delta = Offset.Zero
                    var moved = false
                    var expired = false
                    // 指を動かさず保持していても期限を判定する。
                    val released = withTimeoutOrNull(remaining) {
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.uptimeMillis - down.uptimeMillis >= remaining) {
                                expired = true
                                break
                            }
                            tracker.addPosition(change.uptimeMillis, change.position)
                            delta = change.position - down.position
                            if (delta.getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved) {
                                change.consume()
                                drag = Offset(delta.x, delta.y.coerceIn(-size.height * 0.6f, size.height * 0.2f))
                                column = (startColumn + (delta.x / (size.width / 10f)).roundToInt()).coerceIn(0, 10 - game.width)
                            }
                        } while (event.changes.any { it.id == down.id && it.pressed })
                        true
                    }
                    drag = Offset.Zero
                    if (released == null || expired) {
                        expireCurrentGrab()
                        return@awaitEachGesture
                    }
                    val speed = tracker.calculateVelocity().y
                    if (!moved) {
                        game.rotate(); column = column.coerceAtMost(10 - game.width); revision++
                    } else if (delta.y < -viewConfiguration.touchSlop && (delta.y < -size.height * 0.22f || speed < -300f)) {
                        grabStartedAt = null
                        flying = true
                        scope.launch {
                            try {
                                flight.snapTo(0f)
                                flight.animateTo(1f, spring(dampingRatio = 1f, stiffness = 220f), initialVelocity = (-speed / 1500f).coerceIn(0f, 5f))
                                val cleared = game.place(column)
                                message = if (cleared > 0) "$cleared ライン消去！" else "つかんで1.2秒以内に上へ投げる・時間切れ −100点"
                                column = column.coerceAtMost(10 - game.width)
                                revision++
                            } finally { flying = false }
                        }
                    }
                }
            }) {
            val unit = minOf(size.height / 4.5f, size.width / 12f)
            val left = (size.width - game.width * unit) / 2 + drag.x * 0.35f
            val top = (size.height - (cells.maxOf { it.y } + 1) * unit) / 2 + drag.y
            if (!flying && !game.over) cells.forEach {
                drawRoundRect(Color(game.current.argb), Offset(left + it.x * unit + 1, top + it.y * unit + 1), Size(unit - 2, unit - 2), androidx.compose.ui.geometry.CornerRadius(4f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WidgetButton("回転", !flying && !game.over) { game.rotate(); column = column.coerceAtMost(10 - game.width); revision++ }
            WidgetButton("もう一度", !flying) { grabStartedAt = null; game = PocketTetrisGame(); column = 3; revision++; message = "つかんで1.2秒以内に上へ投げる・時間切れ −100点" }
        }
    }
}
}
