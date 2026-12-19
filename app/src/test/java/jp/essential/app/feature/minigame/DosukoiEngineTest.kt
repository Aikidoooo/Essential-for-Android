package jp.essential.app.feature.minigame

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * どすこい新システムの純粋ロジック単体テスト（Web版 Dosukoi.html 互換検証）。
 */
class DosukoiEngineTest {

    @Test
    fun wordKeyNormalizesKanaAndWidth() {
        assertEquals("りんご", DosukoiRules.wordKey("リンゴ"))
        assertEquals("abc", DosukoiRules.wordKey("ＡＢＣ"))
        assertEquals("あいう", DosukoiRules.wordKey("ｱｲｳ"))
    }

    @Test
    fun validateDosukoiCharRejectsProhibitedAndNonKana() {
        assertNull(DosukoiRules.validateDosukoiChar("あ"))
        assertNull(DosukoiRules.validateDosukoiChar("カ"))
        assertNotNull(DosukoiRules.validateDosukoiChar("ん"))
        assertNotNull(DosukoiRules.validateDosukoiChar("ン"))
        assertNotNull(DosukoiRules.validateDosukoiChar("A"))
        assertNotNull(DosukoiRules.validateDosukoiChar(""))
    }

    @Test
    fun numberRangesMatchNewSystemSpec() {
        assertEquals(1..6, DosukoiRules.numberRangeForPlayerCount(2))
        assertEquals(1..4, DosukoiRules.numberRangeForPlayerCount(3))
        assertEquals(1..3, DosukoiRules.numberRangeForPlayerCount(4))
        assertEquals(0..3, DosukoiRules.numberRangeForPlayerCount(5))
        assertEquals(0..2, DosukoiRules.numberRangeForPlayerCount(6))
        assertEquals(0..2, DosukoiRules.numberRangeForPlayerCount(10))
    }

    @Test
    fun reconcileAdvancesFromNumberToWordAndResetsOnZero() {
        val p1 = DosukoiPlayer("p1", "A", "😊", isHost = true)
        val p2 = DosukoiPlayer("p2", "B", "🔥")
        val room = DosukoiRoomState(
            hostId = "p1",
            gameStatus = "playing",
            players = mapOf("p1" to p1, "p2" to p2),
            gameData = DosukoiGameData(
                phase = DosukoiPhase.NUMBER,
                starter = "p1",
                round = "r1",
                char = "り",
                count = 2,
                numbers = mapOf("p1" to 1, "p2" to 2),
            ),
        )
        val reconciled = DosukoiRules.reconcile(room)!!
        assertEquals(DosukoiPhase.WORD, reconciled.gameData!!.phase)
        assertEquals(3, reconciled.gameData!!.total)

        // 合計0の場合は再選択に戻る
        val zeroRoom = room.copy(
            players = mapOf(
                "p1" to p1,
                "p2" to p2,
                "p3" to DosukoiPlayer("p3", "C", "🌸"),
                "p4" to DosukoiPlayer("p4", "D", "🐱"),
                "p5" to DosukoiPlayer("p5", "E", "🐼"),
            ),
            gameData = room.gameData!!.copy(
                count = 5,
                numbers = mapOf("p1" to 0, "p2" to 0, "p3" to 0, "p4" to 0, "p5" to 0),
            ),
        )
        val zeroReconciled = DosukoiRules.reconcile(zeroRoom)!!
        assertEquals(DosukoiPhase.NUMBER, zeroReconciled.gameData!!.phase)
        assertTrue(zeroReconciled.gameData!!.numbers.isEmpty())
    }

    @Test
    fun reconcileHandlesVotingApprovalRejectionAndLoser() {
        val p1 = DosukoiPlayer("p1", "太郎", "😊", isHost = true)
        val p2 = DosukoiPlayer("p2", "花子", "🌸")
        val p3 = DosukoiPlayer("p3", "次郎", "🔥")
        val room = DosukoiRoomState(
            hostId = "p1",
            gameStatus = "playing",
            players = mapOf("p1" to p1, "p2" to p2, "p3" to p3),
            gameData = DosukoiGameData(
                phase = DosukoiPhase.WORD,
                starter = "p1",
                round = "r1",
                char = "り",
                total = 3,
                answers = mapOf(
                    "a1" to DosukoiAnswer("a1", "p1", "りんご", "pending", 1L, mapOf("p2" to "approve", "p3" to "approve")),
                    "a2" to DosukoiAnswer("a2", "p2", "りりり", "pending", 2L, mapOf("p1" to "reject", "p3" to "reject")),
                ),
            ),
        )
        val r1 = DosukoiRules.reconcile(room)!!
        assertEquals("approved", r1.gameData!!.answers["a1"]!!.status)
        assertEquals("rejected", r1.gameData!!.answers["a2"]!!.status)
        assertEquals("りりり", r1.rejectedWords["a2"])
        assertEquals(DosukoiPhase.WORD, r1.gameData!!.phase)

        // 2人目が承認されると残り1名で result へ遷移する
        val room2 = r1.copy(
            gameData = r1.gameData!!.copy(
                answers = r1.gameData!!.answers + (
                    "a3" to DosukoiAnswer("a3", "p2", "りすく", "pending", 3L, mapOf("p1" to "approve", "p3" to "approve"))
                ),
            ),
        )
        val r2 = DosukoiRules.reconcile(room2)!!
        assertEquals(DosukoiPhase.RESULT, r2.gameData!!.phase)
        assertEquals("p3", r2.gameData!!.loserId)
        assertEquals("次郎", r2.gameData!!.loserName)
    }

    @Test
    fun reconcilePromotesHostAndKeepsDepartedWords() {
        val p1 = DosukoiPlayer("p1", "太郎", "😊", isHost = true)
        val p2 = DosukoiPlayer("p2", "花子", "🌸")
        val p3 = DosukoiPlayer("p3", "次郎", "🔥")
        val room = DosukoiRoomState(
            hostId = "missing",
            gameStatus = "playing",
            players = mapOf("p1" to p1, "p2" to p2, "p3" to p3),
            gameData = DosukoiGameData(
                phase = DosukoiPhase.WORD,
                starter = "missing",
                round = "r1",
                char = "り",
                total = 3,
                answers = mapOf(
                    "gone" to DosukoiAnswer("gone", "missing", "りぼん", "pending", 0L),
                ),
            ),
        )
        val r = DosukoiRules.reconcile(room)!!
        assertEquals("p1", r.hostId)
        assertEquals("p1", r.gameData!!.starter)
        assertNull(r.gameData!!.answers["gone"])
        assertEquals("りぼん", r.gameData!!.departedWords["gone"])
    }

    @Test
    fun expireOfflineRemovesOnlyExpiredMembers() {
        val p1 = DosukoiPlayer("p1", "A", "😊")
        val p2 = DosukoiPlayer("p2", "B", "🔥")
        val room = DosukoiRoomState(
            hostId = "p1",
            players = mapOf("p1" to p1, "p2" to p2),
            offline = mapOf("p2" to 10_000L),
        )
        val (notYet, changed1) = DosukoiRules.expireOffline(room, 35_000L)
        assertEquals(false, changed1)
        assertEquals(2, notYet.players.size)

        val (expired, changed2) = DosukoiRules.expireOffline(room, 41_000L)
        assertEquals(true, changed2)
        assertEquals(1, expired.players.size)
        assertNull(expired.players["p2"])
    }
}
