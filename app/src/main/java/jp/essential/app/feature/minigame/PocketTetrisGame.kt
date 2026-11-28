package jp.essential.app.feature.minigame

import kotlin.random.Random

internal data class TetrisCell(val x: Int, val y: Int)
internal enum class PocketPiece(val cells: List<TetrisCell>, val argb: Long) {
    I(listOf(TetrisCell(0,1), TetrisCell(1,1), TetrisCell(2,1), TetrisCell(3,1)), 0xFF21CDE0),
    O(listOf(TetrisCell(1,0), TetrisCell(2,0), TetrisCell(1,1), TetrisCell(2,1)), 0xFFFFD34D),
    T(listOf(TetrisCell(1,0), TetrisCell(0,1), TetrisCell(1,1), TetrisCell(2,1)), 0xFFAF79F5),
    S(listOf(TetrisCell(1,0), TetrisCell(2,0), TetrisCell(0,1), TetrisCell(1,1)), 0xFF51CF82),
    Z(listOf(TetrisCell(0,0), TetrisCell(1,0), TetrisCell(1,1), TetrisCell(2,1)), 0xFFF26980),
    J(listOf(TetrisCell(0,0), TetrisCell(0,1), TetrisCell(1,1), TetrisCell(2,1)), 0xFF598DF5),
    L(listOf(TetrisCell(2,0), TetrisCell(0,1), TetrisCell(1,1), TetrisCell(2,1)), 0xFFFFA04D);

    fun rotated(turns: Int): List<TetrisCell> {
        var result = cells
        if (this != O) repeat(Math.floorMod(turns, 4)) {
            val edge = if (this == I) 3 else 2
            result = result.map { TetrisCell(edge - it.y, it.x) }
        }
        val left = result.minOf { it.x }
        val top = result.minOf { it.y }
        return result.map { TetrisCell(it.x - left, it.y - top) }
    }
}

/** 表示20段と上部バッファー20段。投げたミノを上端から衝突直前まで落とす。 */
internal class PocketTetrisGame(private val random: Random = Random.Default) {
    var board = IntArray(400); private set
    private val bag = ArrayDeque<PocketPiece>()
    private fun drawPiece(): PocketPiece {
        if (bag.isEmpty()) bag.addAll(PocketPiece.entries.shuffled(random))
        return bag.removeFirst()
    }
    var current = drawPiece(); private set
    var next = drawPiece(); private set
    var rotation = 0; private set
    var score = 0; private set
    var lines = 0; private set
    var over = false; private set
    val level get() = lines / 10 + 1
    val cells get() = current.rotated(rotation)
    val width get() = cells.maxOf { it.x } + 1
    companion object {
        const val GRAB_TIMEOUT_MILLIS = 1_200L
        const val TIMEOUT_PENALTY = 100
    }
    fun expireGrab() {
        if (over) return
        score -= TIMEOUT_PENALTY
        current = next
        next = drawPiece()
        rotation = 0
    }
    fun rotate() { if (!over) rotation = (rotation + 1) % 4 }
    private fun fits(x: Int, y: Int) = cells.all {
        val column = x + it.x
        val row = y + it.y
        column in 0..9 && row in 0..39 && board[row * 10 + column] == 0
    }
    fun landing(column: Int): Int? {
        val x = column.coerceIn(0, 10 - width)
        if (!fits(x, 0)) return null
        var y = 0
        while (fits(x, y + 1)) y++
        return y
    }
    fun place(column: Int): Int {
        if (over) return 0
        val x = column.coerceIn(0, 10 - width)
        val y = landing(x) ?: run { over = true; return 0 }
        val updated = board.copyOf()
        cells.forEach { updated[(y + it.y) * 10 + x + it.x] = current.ordinal + 1 }
        val remaining = (0..39).filter { row -> (0..9).any { updated[row * 10 + it] == 0 } }
        val cleared = 40 - remaining.size
        board = IntArray(400).also { result ->
            remaining.forEachIndexed { index, row -> updated.copyInto(result, (index + cleared) * 10, row * 10, row * 10 + 10) }
        }
        score += listOf(0, 100, 300, 500, 800)[cleared.coerceAtMost(4)] * level + (y - 20).coerceAtLeast(0) * 2
        lines += cleared
        over = (0 until 200).any { board[it] != 0 }
        current = next
        next = drawPiece()
        rotation = 0
        return cleared
    }
}
