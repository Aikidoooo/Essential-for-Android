package jp.essential.app.feature.minigame

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PocketTetrisGameTest {
    @Test fun timeoutAdvancesPieceAndDeductsWithoutChangingBoard() {
        val game = PocketTetrisGame(Random(7))
        val next = game.next
        val before = game.board.copyOf()
        game.rotate()
        game.expireGrab()
        assertEquals(next, game.current)
        assertEquals(0, game.rotation)
        assertEquals(-100, game.score)
        assertEquals(0, game.lines)
        assertArrayEquals(before, game.board)
        game.expireGrab()
        assertEquals(-200, game.score)
    }
    @Test fun shapesAndRotationsKeepFourDistinctCells() {
        PocketPiece.entries.forEach { piece ->
            repeat(4) { turn ->
                val cells = piece.rotated(turn)
                assertEquals(4, cells.toSet().size)
                assertTrue(cells.all { it.x in 0..3 && it.y in 0..3 })
            }
            assertEquals(piece.rotated(0), piece.rotated(4))
        }
    }
    @Test fun bagContainsAllSevenAndLandingNeverOverlaps() {
        val game = PocketTetrisGame(Random(17))
        val pieces = mutableSetOf<PocketPiece>()
        repeat(7) {
            pieces += game.current
            val y = game.landing(it % (11 - game.width))!!
            assertTrue(y in 0..39)
            game.place(it % (11 - game.width))
        }
        assertEquals(7, pieces.size)
        assertEquals(400, game.board.size)
    }
    @Test fun fullLineClearsAndBufferOverflowEndsGame() {
        val game = PocketTetrisGame(Random(3))
        while (game.current != PocketPiece.I) game.place(0)
        game.board.fill(0)
        repeat(6) { game.board[390 + it] = 2 }
        assertEquals(1, game.place(6))
        assertEquals(1, game.lines)
        assertTrue(game.score >= 100)
        game.board.fill(0)
        repeat(9) { game.board[200 + it] = 1 }
        game.place(3)
        assertTrue(game.over)
        val before = game.board.copyOf()
        game.place(0)
        assertArrayEquals(before, game.board)
    }
}

