package jp.essential.app.feature.minigame

import kotlin.random.Random

/** マインスイーパー 12×24 の各マスを表す状態。 */
internal data class MineCell(
    val isMine: Boolean = false,
    val neighborMines: Int = 0,
    val revealed: Boolean = false,
    val flagged: Boolean = false,
)

/** マインスイーパー 12×24 のゲーム全体状態。 */
internal data class MinesweeperState(
    val board: List<MineCell> = List(MinesweeperEngine.CELL_COUNT) { MineCell() },
    val gameOver: Boolean = false,
    val gameWin: Boolean = false,
    val minesPlaced: Boolean = false,
    val flagsPlaced: Int = 0,
    val flagMode: Boolean = false,
) {
    /** 残り地雷数表示（設置済み旗数を差し引いた値）。 */
    val remainingMines: Int
        get() = MinesweeperEngine.TOTAL_MINES - flagsPlaced

    /** 3桁ゼロ埋め表示用の残り地雷数文字列。 */
    val formattedCounter: String
        get() = remainingMines.coerceAtLeast(0).toString().padStart(3, '0')

    /** プレイ進行中かどうか。 */
    val isPlaying: Boolean
        get() = !gameOver && !gameWin && board.any { it.revealed || it.flagged }
}

/**
 * 12×24（地雷40個）固定のマインスイーパーロジック。
 *
 * 初回タップ位置とその周囲3×3を除外して地雷を配置し、旗数上限40・再帰的開示・勝利/敗北判定を一貫して管理する。
 */
internal object MinesweeperEngine {
    const val COLS: Int = 12
    const val ROWS: Int = 24
    const val CELL_COUNT: Int = COLS * ROWS
    const val TOTAL_MINES: Int = 40

    const val DEFAULT_MESSAGE: String = "12 × 24 マインスイーパー"
    const val FLAG_MODE_HINT: String = "旗モード：タップで旗を設置"
    const val OPEN_MODE_HINT: String = "開くモード：タップでマスを開く"
    const val GAME_OVER_MESSAGE: String = "ゲームオーバー"
    const val WIN_MESSAGE: String = "🎉 勝利！ 🎉"

    /** 初期状態の盤面を生成する。必要に応じて旗モードを引き継ぐ。 */
    fun createInitialState(flagMode: Boolean = false): MinesweeperState =
        MinesweeperState(
            board = List(CELL_COUNT) { MineCell() },
            flagMode = flagMode,
        )

    /** 現在の旗モードを保持したまま盤面をリセットする。 */
    fun reset(state: MinesweeperState): MinesweeperState =
        createInitialState(flagMode = state.flagMode)

    /** 開くモード／旗モードを切り替える。 */
    fun toggleMode(state: MinesweeperState): MinesweeperState =
        state.copy(flagMode = !state.flagMode)

    /** 指定マスの旗をトグルする（長押し、または旗モード中のタップで呼ばれる）。 */
    fun toggleFlag(state: MinesweeperState, index: Int): MinesweeperState {
        if (index !in state.board.indices || state.gameOver || state.gameWin) return state
        val cell = state.board[index]
        if (cell.revealed) return state

        val nextBoard = state.board.toMutableList()
        val nextFlagsPlaced = if (cell.flagged) {
            nextBoard[index] = cell.copy(flagged = false)
            state.flagsPlaced - 1
        } else {
            if (state.flagsPlaced >= TOTAL_MINES) return state
            nextBoard[index] = cell.copy(flagged = true)
            state.flagsPlaced + 1
        }

        return checkWin(
            state.copy(
                board = nextBoard,
                flagsPlaced = nextFlagsPlaced,
            ),
        )
    }

    /** 通常タップ処理。旗モード時は旗トグル、開くモード時は開示を行う。 */
    fun tapCell(
        state: MinesweeperState,
        index: Int,
        random: Random = Random.Default,
    ): MinesweeperState {
        if (index !in state.board.indices || state.gameOver || state.gameWin) return state
        if (state.flagMode) return toggleFlag(state, index)

        val currentCell = state.board[index]
        if (currentCell.flagged || currentCell.revealed) return state

        val readyState = if (!state.minesPlaced) {
            placeMinesExcludingFirstTap(state, index, random)
        } else {
            state
        }

        val targetCell = readyState.board[index]
        if (targetCell.isMine) {
            val revealedMines = readyState.board.map { cell ->
                if (cell.isMine) cell.copy(revealed = true) else cell
            }
            return readyState.copy(
                board = revealedMines,
                gameOver = true,
            )
        }

        val revealedBoard = revealSafeCells(readyState.board, index)
        return checkWin(readyState.copy(board = revealedBoard))
    }

    /** 初回タップ位置とその周囲8マス（最大3×3）を除いて地雷を40個配置する。 */
    internal fun placeMinesExcludingFirstTap(
        state: MinesweeperState,
        firstIndex: Int,
        random: Random = Random.Default,
    ): MinesweeperState {
        val safeSet = buildSafeZone(firstIndex)
        val candidates = (0 until CELL_COUNT).filterNot { it in safeSet }.toMutableList()
        for (i in candidates.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = candidates[i]
            candidates[i] = candidates[j]
            candidates[j] = tmp
        }

        val mineCount = minOf(TOTAL_MINES, candidates.size)
        val mineIndices = candidates.take(mineCount).toSet()

        val placedBoard = List(CELL_COUNT) { idx ->
            val current = state.board[idx]
            if (idx in mineIndices) {
                current.copy(isMine = true, neighborMines = 0)
            } else {
                val count = neighbors(idx).count { it in mineIndices }
                current.copy(isMine = false, neighborMines = count)
            }
        }
        return state.copy(board = placedBoard, minesPlaced = true)
    }

    /** 地雷以外の未開封マスがなくなったら勝利状態へ遷移し、全地雷を開示する。 */
    private fun checkWin(state: MinesweeperState): MinesweeperState {
        if (state.gameOver || state.gameWin) return state
        val hasUnrevealedSafeCell = state.board.any { !it.revealed && !it.isMine }
        if (hasUnrevealedSafeCell) return state

        val revealedBoard = state.board.map { cell ->
            if (cell.isMine) cell.copy(revealed = true, flagged = false) else cell
        }
        return state.copy(
            board = revealedBoard,
            gameWin = true,
            flagsPlaced = 0,
        )
    }

    private fun revealSafeCells(source: List<MineCell>, startIndex: Int): List<MineCell> {
        val result = source.toMutableList()
        val queue = ArrayDeque<Int>()
        queue.add(startIndex)
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            val cell = result[idx]
            if (cell.revealed || cell.flagged || cell.isMine) continue
            result[idx] = cell.copy(revealed = true)
            if (cell.neighborMines == 0) {
                for (neighborIdx in neighbors(idx)) {
                    val neighbor = result[neighborIdx]
                    if (!neighbor.revealed && !neighbor.flagged && !neighbor.isMine) {
                        queue.add(neighborIdx)
                    }
                }
            }
        }
        return result
    }

    private fun buildSafeZone(centerIndex: Int): Set<Int> {
        val centerRow = centerIndex / COLS
        val centerCol = centerIndex % COLS
        return buildSet {
            for (dr in -1..1) {
                for (dc in -1..1) {
                    val nr = centerRow + dr
                    val nc = centerCol + dc
                    if (nr in 0 until ROWS && nc in 0 until COLS) {
                        add(nr * COLS + nc)
                    }
                }
            }
        }
    }

    internal fun neighbors(index: Int): List<Int> {
        val row = index / COLS
        val col = index % COLS
        return buildList(8) {
            for (dr in -1..1) {
                for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val nr = row + dr
                    val nc = col + dc
                    if (nr in 0 until ROWS && nc in 0 until COLS) {
                        add(nr * COLS + nc)
                    }
                }
            }
        }
    }
}
