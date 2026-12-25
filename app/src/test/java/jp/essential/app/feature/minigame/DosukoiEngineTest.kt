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
        assertEquals(0..2, DosukoiRules.numberRangeForPlayerCount(15))
        assertEquals(15, DosukoiRules.MAX_PLAYERS)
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

    @Test
    fun buildReconcilePatchEmitsRuleSafeMinimalPatches() {
        val p1 = DosukoiPlayer("uid1", "太郎", "😊", isHost = true, joinedAt = 100L)
        val p2 = DosukoiPlayer("uid2", "花子", "🌸", joinedAt = 200L)
        val p3 = DosukoiPlayer("uid3", "次郎", "🔥", joinedAt = 300L)
        val before = DosukoiRoomState(
            hostId = "uid1",
            createdAt = 100L,
            gameStatus = "playing",
            players = mapOf("uid1" to p1, "uid2" to p2, "uid3" to p3),
            gameData = DosukoiGameData(
                phase = DosukoiPhase.WORD,
                starter = "uid1",
                round = "r1",
                char = "り",
                total = 3,
                answers = mapOf(
                    "a1" to DosukoiAnswer("a1", "uid2", "りりり", "pending", 10L, mapOf("uid1" to "reject")),
                ),
            ),
        )

        // 1) 新規回答は個別フィールド4点のみ＋サーバータイムスタンプ（answerSequence非出力）
        val withNewAns = before.copy(
            gameData = before.gameData!!.copy(
                answers = before.gameData!!.answers + (
                    "a2" to DosukoiAnswer("a2", "uid1", "りんご", "pending", 20L)
                ),
            ),
        )
        val ansPatch = DosukoiRules.buildReconcilePatch(before, withNewAns, "uid1")
        assertEquals("uid1", ansPatch.patch["gameData/answers/a2/peerId"])
        assertEquals("りんご", ansPatch.patch["gameData/answers/a2/word"])
        assertEquals("pending", ansPatch.patch["gameData/answers/a2/status"])
        assertEquals(DosukoiRules.SERVER_TIMESTAMP, ansPatch.patch["gameData/answers/a2/timestamp"])
        assertTrue(ansPatch.patch.keys.none { it.contains("answerSequence") || it.contains("phraseSequence") })

        // 2) 却下確定時は即時パッチで status='rejected'、rejectedWords は2段目へ分離される
        val voted = before.copy(
            gameData = before.gameData!!.copy(
                answers = mapOf(
                    "a1" to DosukoiAnswer("a1", "uid2", "りりり", "pending", 10L, mapOf("uid1" to "reject", "uid3" to "reject")),
                ),
            ),
        )
        val reconciled = DosukoiRules.reconcile(voted)!!
        val votePatch = DosukoiRules.buildReconcilePatch(before, reconciled, "uid3")
        assertEquals("reject", votePatch.patch["gameData/answers/a1/votes/uid3"])
        assertEquals("rejected", votePatch.patch["gameData/answers/a1/status"])
        assertNull(votePatch.patch["rejectedWords/a1"])
        assertEquals("りりり", votePatch.deferredRejectedWords["a1"])

        // 3) 既に status='rejected' の状態からは即時で rejectedWords が生成される
        val alreadyRejectedBefore = before.copy(
            gameData = before.gameData!!.copy(
                answers = mapOf(
                    "a1" to DosukoiAnswer("a1", "uid2", "りりり", "rejected", 10L, mapOf("uid1" to "reject", "uid3" to "reject")),
                ),
            ),
        )
        val followUp = DosukoiRules.buildReconcilePatch(alreadyRejectedBefore, reconciled, "uid3")
        assertEquals("りりり", followUp.patch["rejectedWords/a1"])
        assertTrue(followUp.deferredRejectedWords.isEmpty())

        // 4) 最終退出時は部屋メタデータごと null パッチを生成する
        val solo = DosukoiRoomState(
            hostId = "uid1",
            createdAt = 100L,
            gameStatus = "waiting",
            players = mapOf("uid1" to p1),
            rejectedWords = mapOf("a1" to "りりり"),
        )
        val lastExit = DosukoiRules.buildReconcilePatch(solo, null, "uid1")
        assertTrue(lastExit.patch.containsKey("players/uid1"))
        assertTrue(lastExit.patch.containsKey("hostId"))
        assertTrue(lastExit.patch.containsKey("createdAt"))
        assertTrue(lastExit.patch.containsKey("gameStatus"))
        assertTrue(lastExit.patch.containsKey("rejectedWords"))
    }

    @Test
    fun joinedOrderIndexAndRoomJsonMatchStrictSchema() {
        val players = mapOf(
            "z" to DosukoiPlayer("z", "Z", "😊", joinedAt = 200L),
            "a" to DosukoiPlayer("a", "A", "🔥", joinedAt = 100L),
            "b" to DosukoiPlayer("b", "B", "🌸", joinedAt = 100L),
        )
        assertEquals(0, DosukoiRules.joinedOrderIndex(players, "a"))
        assertEquals(1, DosukoiRules.joinedOrderIndex(players, "b"))
        assertEquals(2, DosukoiRules.joinedOrderIndex(players, "z"))

        val room = DosukoiRoomState(
            hostId = "a",
            createdAt = 100L,
            gameStatus = "playing",
            players = players,
            phrases = mapOf("uuid-1" to DosukoiPhraseMessage(id = "uuid-1", choice = 2, senderId = "a", atMillis = 500L)),
            gameData = DosukoiGameData(phase = DosukoiPhase.DOSUKOI, starter = "a", round = "r1"),
        )
        val map = DosukoiRules.toRoomMap(room)
        assertEquals(false, map.containsKey("phraseSequence"))
        @Suppress("UNCHECKED_CAST")
        val gameData = map["gameData"] as Map<String, Any?>
        assertEquals(false, gameData.containsKey("answerSequence"))
        @Suppress("UNCHECKED_CAST")
        val phrases = map["phrases"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val ph = phrases["uuid-1"] as Map<String, Any?>
        assertEquals(false, ph.containsKey("seq"))
        assertEquals(2, ph["choice"])
        assertEquals("a", ph["sender"])
        assertEquals(500L, ph["at"])
        @Suppress("UNCHECKED_CAST")
        val playersMap = map["players"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val playerA = playersMap["a"] as Map<String, Any?>
        assertEquals(100L, playerA["joinedAt"])
    }

    @Test
    fun buildReconcilePatchDoesNotSendCountDuringDosukoiToNumberTransition() {
        val p1 = DosukoiPlayer("uid1", "A", "😊", isHost = true)
        val p2 = DosukoiPlayer("uid2", "B", "🔥")
        val before = DosukoiRoomState(
            hostId = "uid1",
            gameStatus = "playing",
            players = mapOf("uid1" to p1, "uid2" to p2),
            gameData = DosukoiGameData(phase = DosukoiPhase.DOSUKOI, starter = "uid1", round = "r1"),
        )
        val after = DosukoiRules.reconcile(
            before.copy(gameData = before.gameData!!.copy(phase = DosukoiPhase.NUMBER, char = "あ")),
        )!!
        val patch = DosukoiRules.buildReconcilePatch(before, after, "uid1")
        assertEquals("あ", patch.patch["gameData/char"])
        assertEquals(DosukoiPhase.NUMBER, patch.patch["gameData/phase"])
        assertNull(patch.patch["gameData/count"])
    }
}
