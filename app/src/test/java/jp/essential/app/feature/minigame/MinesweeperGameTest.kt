package jp.essential.app.feature.minigame

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** [MinesweeperEngine] の 12×24・40地雷仕様を検証する単体テスト。 */
class MinesweeperGameTest {

    @Test
    fun `初期盤面は12列24行で残地雷表示040になる`() {
        val state = MinesweeperEngine.createInitialState()
        assertEquals(12, MinesweeperEngine.COLS)
        assertEquals(24, MinesweeperEngine.ROWS)
        assertEquals(288, state.board.size)
        assertEquals(40, state.remainingMines)
        assertEquals("040", state.formattedCounter)
        assertFalse(state.minesPlaced)
        assertFalse(state.flagMode)
        assertTrue(state.board.none { it.isMine || it.revealed || it.flagged })
    }

    @Test
    fun `初回タップとその周囲3x3には地雷を配置せず合計40個配置する`() {
        val firstRow = 10
        val firstCol = 5
        val firstIndex = firstRow * MinesweeperEngine.COLS + firstCol
        val initial = MinesweeperEngine.createInitialState()

        val afterTap = MinesweeperEngine.tapCell(initial, firstIndex, Random(42))

        assertTrue(afterTap.minesPlaced)
        assertFalse(afterTap.gameOver)
        assertEquals(40, afterTap.board.count { it.isMine })
        assertTrue(afterTap.board[firstIndex].revealed)
        assertEquals(0, afterTap.board[firstIndex].neighborMines)

        for (dr in -1..1) {
            for (dc in -1..1) {
                val nr = firstRow + dr
                val nc = firstCol + dc
                val idx = nr * MinesweeperEngine.COLS + nc
                assertFalse("初回3x3範囲 ($nr,$nc) に地雷があってはならない", afterTap.board[idx].isMine)
            }
        }
    }

    @Test
    fun `長押し相当の旗トグルは40個を上限とし開封済みマスには効かない`() {
        var state = MinesweeperEngine.tapCell(MinesweeperEngine.createInitialState(), 0, Random(7))
        val revealedIndex = state.board.indexOfFirst { it.revealed }
        assertTrue(revealedIndex >= 0)

        // 開封済みマスへは旗を立てられない
        val afterRevealedFlag = MinesweeperEngine.toggleFlag(state, revealedIndex)
        assertFalse(afterRevealedFlag.board[revealedIndex].flagged)

        // 未開封マスへ最大40個まで旗を立てられる
        val unrevealedIndices = state.board.indices.filter { !state.board[it].revealed }
        for (i in 0 until 45) {
            if (i < unrevealedIndices.size) {
                state = MinesweeperEngine.toggleFlag(state, unrevealedIndices[i])
            }
        }
        assertEquals(40, state.flagsPlaced)
        assertEquals("000", state.formattedCounter)

        // 1つ外せば39個に戻る
        val flaggedIndex = state.board.indexOfFirst { it.flagged }
        state = MinesweeperEngine.toggleFlag(state, flaggedIndex)
        assertEquals(39, state.flagsPlaced)
        assertEquals("001", state.formattedCounter)
    }

    @Test
    fun `旗モード中のタップは旗トグルとなりリセット後もモードが引き継がれる`() {
        var state = MinesweeperEngine.toggleMode(MinesweeperEngine.createInitialState())
        assertTrue(state.flagMode)

        state = MinesweeperEngine.tapCell(state, 15, Random(1))
        assertTrue(state.board[15].flagged)
        assertFalse(state.minesPlaced)

        val resetState = MinesweeperEngine.reset(state)
        assertTrue(resetState.flagMode)
        assertEquals(0, resetState.flagsPlaced)
        assertFalse(resetState.board[15].flagged)
    }

    @Test
    fun `地雷を踏むとゲームオーバーになり全地雷が開示される`() {
        val afterFirst = MinesweeperEngine.tapCell(MinesweeperEngine.createInitialState(), 0, Random(99))
        val mineIndex = afterFirst.board.indexOfFirst { it.isMine }
        assertTrue(mineIndex >= 0)

        val lost = MinesweeperEngine.tapCell(afterFirst, mineIndex, Random(99))
        assertTrue(lost.gameOver)
        assertFalse(lost.gameWin)
        assertTrue(lost.board.filter { it.isMine }.all { it.revealed })
    }

    @Test
    fun `安全マスをすべて開くと勝利し全地雷開示と旗リセットが行われる`() {
        var state = MinesweeperEngine.tapCell(MinesweeperEngine.createInitialState(), 0, Random(123))
        val unrevealedMineIndex = state.board.indexOfFirst { it.isMine }
        state = MinesweeperEngine.toggleFlag(state, unrevealedMineIndex)
        assertEquals(1, state.flagsPlaced)

        val safeIndices = state.board.indices.filter { !state.board[it].isMine }
        for (idx in safeIndices) {
            if (!state.board[idx].revealed && !state.gameWin) {
                state = MinesweeperEngine.tapCell(state, idx, Random(123))
            }
        }

        assertTrue(state.gameWin)
        assertFalse(state.gameOver)
        assertEquals(0, state.flagsPlaced)
        assertEquals("040", state.formattedCounter)
        assertTrue(state.board.filter { it.isMine }.all { it.revealed && !it.flagged })
    }
}
