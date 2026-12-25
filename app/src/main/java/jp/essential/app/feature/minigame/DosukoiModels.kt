package jp.essential.app.feature.minigame

import org.json.JSONObject
import java.text.Normalizer
import java.util.UUID

/** どすこい新システムの画面状態。 */
internal enum class DosukoiScreenStage {
    Menu,
    Waiting,
    Playing,
}

/** どすこい対戦のフェーズ種別（Web版 Firebase スキーマと完全互換）。 */
internal object DosukoiPhase {
    const val WAITING = "waiting"
    const val DOSUKOI = "dosukoi"
    const val NUMBER = "number"
    const val WORD = "word"
    const val RESULT = "result"
}

/** どすこいの参加者1名分の状態。 */
internal data class DosukoiPlayer(
    val peerId: String,
    val name: String,
    val icon: String,
    val isHost: Boolean = false,
    val selectedNumber: Int? = null,
    val hasSubmittedWord: Boolean = false,
    val status: String = "online",
    val joinedAt: Long = 0L,
)

/** 提出された回答1件分の状態（投票情報を含む）。 */
internal data class DosukoiAnswer(
    val id: String,
    val peerId: String,
    val word: String,
    val status: String, // "pending" | "approved" | "rejected"
    val timestamp: Long,
    val votes: Map<String, String> = emptyMap(),
) {
    val approvals: List<String> get() = votes.filterValues { it == "approve" }.keys.toList()
    val rejections: List<String> get() = votes.filterValues { it == "reject" }.keys.toList()
}

/** 定型文メッセージ1件分（Web版新ルール互換: UUIDキー + choice/sender/at）。 */
internal data class DosukoiPhraseMessage(
    val id: String = "",
    val choice: Int,
    val senderId: String,
    val atMillis: Long,
)

/** Firebase RTDB 上の `gameData` スナップショット。 */
internal data class DosukoiGameData(
    val phase: String = DosukoiPhase.WAITING,
    val starter: String = "",
    val round: String = "",
    val char: String = "",
    val count: Int? = null,
    val numbers: Map<String, Int> = emptyMap(),
    val total: Int = 0,
    val answers: Map<String, DosukoiAnswer> = emptyMap(),
    val departedWords: Map<String, String> = emptyMap(),
    val loserId: String = "",
    val loserName: String = "",
)

/** Firebase RTDB 上のルーム全体状態。 */
internal data class DosukoiRoomState(
    val hostId: String = "",
    val createdAt: Any? = null,
    val gameStatus: String = "waiting",
    val players: Map<String, DosukoiPlayer> = emptyMap(),
    val offline: Map<String, Long> = emptyMap(),
    val rejectedWords: Map<String, String> = emptyMap(),
    val phrases: Map<String, DosukoiPhraseMessage> = emptyMap(),
    val gameData: DosukoiGameData? = null,
)

/** 接続状態表示用の列挙型。 */
internal enum class DosukoiConnectionStatus {
    Connecting,
    Online,
    Reconnecting,
    Offline,
}

/** どすこい新システムの純粋ゲームルール・正規化・互換JSON変換。 */
internal object DosukoiRules {

    /** Firebase RTDB のサーバータイムスタンプ指定値（`org.json` 非依存の純粋表現）。 */
    val SERVER_TIMESTAMP: Map<String, String> = mapOf(".sv" to "timestamp")

    const val MAX_PLAYERS = 15
    const val OFFLINE_GRACE_MS = 30_000L
    const val PHRASE_TTL_MS = 10_000L

    /** ランダム1文字ボタンで使う44文字（Web版と同一）。 */
    val ALLOWED_CHARS: List<String> = listOf(
        "あ", "い", "う", "え", "お", "か", "き", "く", "け", "こ",
        "さ", "し", "す", "せ", "そ", "た", "ち", "つ", "て", "と",
        "な", "に", "ね", "の", "は", "ひ", "ふ", "へ", "ほ", "ま",
        "み", "む", "め", "も", "や", "ゆ", "よ", "ら", "り", "る",
        "れ", "ろ", "わ",
    )

    /** 頭文字に使用できない文字（Web版と同一）。 */
    val PROHIBITED_CHARS: Set<String> = setOf("ぬ", "を", "ん", "っ", "ぁ", "ぃ", "ぅ", "ぇ", "ぉ")

    /** 定型文8種（インデックスのみ送信する完全互換仕様）。 */
    val PHRASES: List<String> = listOf(
        "でなかった...",
        "ナイス！",
        "それはちゃうくね笑",
        "???",
        "なんで負けたのか明日までに考えといてください",
        "lol",
        "おっそwwwww",
        "わからないの？？",
    )

    /** アバター選択肢。 */
    val AVATAR_CHOICES: List<String> = listOf("😊", "😎", "🔥", "🌸", "🐱", "🦊", "🐼", "⚡️", "🌊", "🎯")

    /** 6桁英数字大文字のルームコードを生成する。 */
    fun generateRoomCode(): String {
        val chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val sb = StringBuilder(6)
        repeat(6) {
            sb.append(chars[(Math.random() * chars.length).toInt().coerceIn(0, chars.lastIndex)])
        }
        return sb.toString()
    }

    /** プレイヤー人数に応じた選択可能な数字範囲を返す。 */
    fun numberRangeForPlayerCount(playerCount: Int): IntRange {
        return when (playerCount) {
            2 -> 1..6
            3 -> 1..4
            4 -> 1..3
            5 -> 0..3
            else -> 0..2
        }
    }

    /** 全角・半角、英字大小、カタカナ・ひらがな差を吸収する照合キー。 */
    fun wordKey(word: String): String {
        val normalized = Normalizer.normalize(word, Normalizer.Form.NFKC).lowercase()
        val out = StringBuilder(normalized.length)
        for (ch in normalized) {
            if (ch in 'ァ'..'ヶ') {
                out.append((ch.code - 0x60).toChar())
            } else {
                out.append(ch)
            }
        }
        return out.toString()
    }

    /** 入力文字列をどすこい用のNFC正規化・空白除去文字列へ整える。 */
    fun normalizeWordInput(raw: String, maxLength: Int? = null): String {
        val cleaned = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .filterNot { it.isWhitespace() }
        return if (maxLength != null && maxLength > 0) cleaned.take(maxLength) else cleaned
    }

    /** ルームコード入力を6桁の英数字大文字へ正規化する。 */
    fun normalizeRoomCode(raw: String): String {
        return Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .uppercase()
            .filter { it in 'A'..'Z' || it in '0'..'9' }
            .take(6)
    }

    /** 頭文字1文字のバリデーション。問題なければ null、不正ならエラーメッセージを返す。 */
    fun validateDosukoiChar(raw: String): String? {
        val char = normalizeWordInput(raw).take(1)
        if (char.isEmpty()) return "ひらがなかカタカナを1文字入力してください"
        val ch = char[0]
        val isKana = ch in 'ぁ'..'ゖ' || ch in 'ァ'..'ヶ' || ch == 'ー'
        if (!isKana) return "ひらがなかカタカナを入力してください"
        if (wordKey(char) in PROHIBITED_CHARS) return "「$char」は使用できません"
        return null
    }

    /** 回答単語のバリデーション。問題なければ null、不正ならエラーメッセージを返す。 */
    fun validateAnswerWord(
        word: String,
        requiredChar: String,
        requiredLength: Int,
        answers: Collection<DosukoiAnswer>,
        departedWords: Map<String, String>,
        rejectedWords: Map<String, String>,
    ): String? {
        if (word.length != requiredLength) return "${requiredLength}文字ではありません"
        if (!wordKey(word).startsWith(wordKey(requiredChar))) return "「$requiredChar」から始まっていません"
        if (wasRejected(word, rejectedWords)) {
            return "この言葉はこの部屋ですでに却下されています。別の言葉を入力してください"
        }
        if (alreadyUsed(word, answers, departedWords)) {
            return "この言葉はこのラウンドですでに使われています"
        }
        return null
    }

    fun wasRejected(word: String, rejectedWords: Map<String, String>): Boolean {
        val key = wordKey(word)
        return rejectedWords.values.any { wordKey(it) == key }
    }

    fun alreadyUsed(
        word: String,
        answers: Collection<DosukoiAnswer>,
        departedWords: Map<String, String>,
    ): Boolean {
        val key = wordKey(word)
        return answers.any { wordKey(it.word) == key } ||
            departedWords.values.any { wordKey(it) == key }
    }

    /** 切断猶予を超過した参加者を削除する。 */
    fun expireOffline(room: DosukoiRoomState, nowMs: Long): Pair<DosukoiRoomState, Boolean> {
        if (room.offline.isEmpty()) return room to false
        val nextPlayers = room.players.toMutableMap()
        val nextOffline = room.offline.toMutableMap()
        var changed = false
        for ((id, at) in room.offline) {
            if (id !in nextPlayers || nowMs - at >= OFFLINE_GRACE_MS) {
                if (nextPlayers.remove(id) != null) changed = true
                nextOffline.remove(id)
                changed = true
            }
        }
        return if (changed) {
            room.copy(players = nextPlayers, offline = nextOffline) to true
        } else {
            room to false
        }
    }

    /**
     * Web版 `FirebaseClient.reconcile` と完全同一のルーム状態調停処理。
     * ホスト継承・人数不足リセット・数字範囲再調整・投票集計・敗者確定を一括実行する。
     */
    fun reconcile(room: DosukoiRoomState): DosukoiRoomState? {
        val players = room.players
        val ids = players.keys.sorted()
        if (ids.isEmpty()) return null

        val hostId = if (room.hostId in players) room.hostId else ids.first()
        if (ids.size < 2) {
            return room.copy(
                hostId = hostId,
                gameStatus = "waiting",
                phrases = emptyMap(),
                gameData = null,
            )
        }

        val game = room.gameData ?: return room.copy(hostId = hostId)
        if (game.phase.isEmpty() || game.phase == DosukoiPhase.RESULT || game.phase == DosukoiPhase.WAITING) {
            return room.copy(hostId = hostId)
        }

        val starter = if (game.starter in players) game.starter else hostId
        var nextGame = game.copy(starter = starter)

        if (nextGame.phase == DosukoiPhase.NUMBER) {
            val range = numberRangeForPlayerCount(ids.size)
            val nextNumbers = nextGame.numbers.filter { (id, value) ->
                id in players && (nextGame.count == ids.size || value in range)
            }
            nextGame = nextGame.copy(count = ids.size, numbers = nextNumbers)
            if (ids.all { it in nextNumbers }) {
                val total = ids.sumOf { nextNumbers[it] ?: 0 }
                nextGame = if (total > 0) {
                    nextGame.copy(total = total, phase = DosukoiPhase.WORD)
                } else {
                    nextGame.copy(total = 0, numbers = emptyMap())
                }
            }
        }

        if (nextGame.phase != DosukoiPhase.WORD) {
            return room.copy(hostId = hostId, gameData = nextGame)
        }

        val cleared = HashSet<String>()
        val nextAnswers = LinkedHashMap<String, DosukoiAnswer>()
        val nextDeparted = nextGame.departedWords.toMutableMap()
        val nextRejected = room.rejectedWords.toMutableMap()

        for ((key, answer) in nextGame.answers) {
            if (answer.peerId !in players) {
                nextDeparted[key] = answer.word
                continue
            }
            var updatedAnswer = answer
            if (updatedAnswer.status == "pending") {
                val validVotes = updatedAnswer.votes.filterKeys { it in players && it != updatedAnswer.peerId }
                val required = minOf(2, ids.size - 1)
                val yesCount = validVotes.values.count { it == "approve" }
                val nextStatus = when {
                    yesCount >= required -> "approved"
                    validVotes.size - yesCount >= required || validVotes.size == ids.size - 1 -> "rejected"
                    else -> "pending"
                }
                updatedAnswer = updatedAnswer.copy(votes = validVotes, status = nextStatus)
            }
            if (updatedAnswer.status == "rejected") {
                nextRejected[key] = updatedAnswer.word
            }
            if (updatedAnswer.status == "approved") {
                cleared.add(updatedAnswer.peerId)
            }
            nextAnswers[key] = updatedAnswer
        }

        val remaining = ids.filter { it !in cleared }
        if (remaining.size <= 1) {
            val loserId = remaining.firstOrNull().orEmpty()
            val loserName = players[loserId]?.name.orEmpty()
            nextGame = nextGame.copy(
                phase = DosukoiPhase.RESULT,
                answers = nextAnswers,
                departedWords = nextDeparted,
                loserId = loserId,
                loserName = loserName,
            )
        } else {
            nextGame = nextGame.copy(
                answers = nextAnswers,
                departedWords = nextDeparted,
            )
        }

        return room.copy(
            hostId = hostId,
            rejectedWords = nextRejected,
            gameData = nextGame,
        )
    }

    /**
     * Web版 `FirebaseClient.buildReconcilePatch` と完全互換の最小差分パッチ生成。
     * セキュリティルールの権限境界（`auth.uid`）に適合するパスのみを出力し、
     * 確定前の `rejectedWords` は2段階パッチに分離できるよう `deferredRejected` として返す。
     */
    data class ReconcilePatchResult(
        val patch: Map<String, Any?>,
        val deferredRejectedWords: Map<String, String> = emptyMap(),
    )

    fun buildReconcilePatch(
        before: DosukoiRoomState,
        after: DosukoiRoomState?,
        uid: String,
    ): ReconcilePatchResult {
        val patch = LinkedHashMap<String, Any?>()
        val deferredRejected = LinkedHashMap<String, String>()
        val afterPlayers = after?.players.orEmpty()
        val beforePlayers = before.players
        val isLastExit = after == null || afterPlayers.isEmpty()

        if (isLastExit) {
            if (uid in beforePlayers) {
                patch["players/$uid"] = null
                patch["offline/$uid"] = null
            }
            if (before.hostId.isNotEmpty()) patch["hostId"] = null
            if (before.createdAt != null) patch["createdAt"] = null
            if (before.gameStatus.isNotEmpty()) patch["gameStatus"] = null
            if (before.gameData != null) patch["gameData"] = null
            if (before.phrases.isNotEmpty()) patch["phrases"] = null
            if (before.rejectedWords.isNotEmpty()) patch["rejectedWords"] = null
            return ReconcilePatchResult(patch)
        }

        // 期限切れ・不在者の削除（offlineは本人の削除またはplayers不在時のみ許可）
        for (id in beforePlayers.keys) {
            if (id !in afterPlayers) {
                patch["players/$id"] = null
                if (id in before.offline) patch["offline/$id"] = null
            }
        }
        for (id in before.offline.keys) {
            if (id !in afterPlayers && id !in after.offline) {
                patch["offline/$id"] = null
            }
        }

        // ホスト引き継ぎ（旧ホストが退出済みの場合のみ）
        if (before.hostId != after.hostId && before.hostId !in afterPlayers) {
            patch["hostId"] = after.hostId
        }

        val effectiveHost = (patch["hostId"] as? String) ?: before.hostId
        val amHost = effectiveHost == uid

        // 2人未満の待機室復帰（ホスト権限）
        if (before.gameStatus != after.gameStatus && amHost) {
            patch["gameStatus"] = after.gameStatus
        }
        if (before.phrases.isNotEmpty() && after.phrases.isEmpty() && amHost) {
            patch["phrases"] = null
        }
        if (before.gameData != null && after.gameData == null) {
            if (amHost) patch["gameData"] = null
            return ReconcilePatchResult(patch)
        }

        val bGame = before.gameData
        val aGame = after.gameData ?: return ReconcilePatchResult(patch)

        if (bGame == null) {
            // 新規ラウンド開始（ホストのみ）
            if (amHost) {
                patch["gameData/phase"] = aGame.phase
                patch["gameData/starter"] = aGame.starter
                patch["gameData/round"] = aGame.round
            }
            return ReconcilePatchResult(patch)
        }

        // 次ラウンド開始（result → dosukoi）
        if (aGame.phase == DosukoiPhase.DOSUKOI && aGame.round != bGame.round) {
            if (amHost) {
                patch["gameData/phase"] = DosukoiPhase.DOSUKOI
                patch["gameData/starter"] = aGame.starter
                patch["gameData/round"] = aGame.round
                if (bGame.char.isNotEmpty()) patch["gameData/char"] = null
                if (bGame.count != null) patch["gameData/count"] = null
                if (bGame.total > 0) patch["gameData/total"] = null
                if (bGame.numbers.isNotEmpty()) patch["gameData/numbers"] = null
                if (bGame.answers.isNotEmpty()) patch["gameData/answers"] = null
                if (bGame.departedWords.isNotEmpty()) patch["gameData/departedWords"] = null
                if (bGame.loserId.isNotEmpty()) patch["gameData/loserId"] = null
                if (bGame.loserName.isNotEmpty()) patch["gameData/loserName"] = null
            }
            return ReconcilePatchResult(patch)
        }

        // 親の引き継ぎ（旧親不在時）
        if (bGame.starter != aGame.starter && bGame.starter !in afterPlayers) {
            patch["gameData/starter"] = aGame.starter
        }
        // 頭文字の決定（親本人）
        if (bGame.char != aGame.char && aGame.char.isNotEmpty() && bGame.starter == uid) {
            patch["gameData/char"] = aGame.char
        }
        // フェーズ遷移
        if (bGame.phase != aGame.phase) {
            patch["gameData/phase"] = aGame.phase
        }
        // 数字選択フェーズの count（dosukoi -> number 同時ではなく既に number のときに更新）
        if (bGame.phase == DosukoiPhase.NUMBER && bGame.count != aGame.count && aGame.count != null) {
            patch["gameData/count"] = aGame.count
        }
        if (bGame.total != aGame.total && aGame.total > 0 && aGame.phase == DosukoiPhase.WORD) {
            patch["gameData/total"] = aGame.total
        }
        if (bGame.numbers.isNotEmpty() && aGame.numbers.isEmpty()) {
            patch["gameData/numbers"] = null
        } else {
            for (id in bGame.numbers.keys) {
                if (id !in aGame.numbers) patch["gameData/numbers/$id"] = null
            }
            for ((id, value) in aGame.numbers) {
                if (bGame.numbers[id] != value && id == uid) {
                    patch["gameData/numbers/$id"] = value
                }
            }
        }

        // 回答・投票・退出者単語・却下語
        for ((key, ba) in bGame.answers) {
            val aa = aGame.answers[key]
            if (aa == null) {
                patch["gameData/answers/$key"] = null
                continue
            }
            for (vid in ba.votes.keys) {
                if (vid !in aa.votes && (vid !in afterPlayers || vid == uid)) {
                    patch["gameData/answers/$key/votes/$vid"] = null
                }
            }
            for ((vid, vVal) in aa.votes) {
                if (ba.votes[vid] != vVal && vid == uid) {
                    patch["gameData/answers/$key/votes/$vid"] = vVal
                }
            }
            if (ba.status != aa.status) {
                patch["gameData/answers/$key/status"] = aa.status
            }
        }
        // 新規回答は個別フィールドパスで書き込み、個別 .write ルールを厳格適用する
        for ((key, aa) in aGame.answers) {
            if (key !in bGame.answers && aa.peerId == uid) {
                patch["gameData/answers/$key/peerId"] = aa.peerId
                patch["gameData/answers/$key/word"] = aa.word
                patch["gameData/answers/$key/status"] = aa.status
                patch["gameData/answers/$key/timestamp"] = SERVER_TIMESTAMP
            }
        }
        for ((key, word) in aGame.departedWords) {
            if (key !in bGame.departedWords) {
                patch["gameData/departedWords/$key"] = word
            }
        }
        // RTDB ルールは rejectedWords/$id に対して更新前 data の status === 'rejected' を検査するため、
        // 既に確定済みのものだけ即時パッチへ含め、今回 rejected に遷移するものは次段パッチへ分離する。
        for ((key, word) in after.rejectedWords) {
            if (key !in before.rejectedWords) {
                if (bGame.answers[key]?.status == "rejected") {
                    patch["rejectedWords/$key"] = word
                } else {
                    deferredRejected[key] = word
                }
            }
        }
        if (bGame.loserId != aGame.loserId && aGame.loserId.isNotEmpty()) {
            patch["gameData/loserId"] = aGame.loserId
        }
        if (bGame.loserName != aGame.loserName && aGame.loserName.isNotEmpty()) {
            patch["gameData/loserName"] = aGame.loserName
        }

        return ReconcilePatchResult(patch, deferredRejected)
    }

    /** 参加順（`joinedAt` 昇順 → `peerId` 辞書順）でメンバーのインデックスを返す。 */
    fun joinedOrderIndex(players: Map<String, DosukoiPlayer>, targetId: String): Int {
        val sorted = players.entries.sortedWith(
            compareBy<Map.Entry<String, DosukoiPlayer>>({ it.value.joinedAt }, { it.key }),
        )
        return sorted.indexOfFirst { it.key == targetId }
    }

    /** 投票キューを返す（未勝ち抜け優先 → 送信順）。 */
    fun voteQueue(answers: Collection<DosukoiAnswer>, myPeerId: String): List<DosukoiAnswer> {
        val cleared = answers.filter { it.status == "approved" }.map { it.peerId }.toSet()
        return answers
            .filter { it.status == "pending" && it.peerId != myPeerId && myPeerId !in it.votes }
            .sortedWith(
                compareBy<DosukoiAnswer>(
                    { if (it.peerId in cleared) 1 else 0 },
                    { it.timestamp },
                    { it.id },
                ),
            )
    }

    /** 表示用の回答ログ順を返す（未勝ち抜け優先、保留中は送信順、承認済みは新着順）。 */
    fun sortAnswersForDisplay(answers: Collection<DosukoiAnswer>): List<DosukoiAnswer> {
        val cleared = answers.filter { it.status == "approved" }.map { it.peerId }.toSet()
        return answers
            .filter { it.status != "rejected" }
            .sortedWith { a, b ->
                val pDiff = (if (a.peerId in cleared) 1 else 0) - (if (b.peerId in cleared) 1 else 0)
                if (pDiff != 0) return@sortedWith pDiff
                val sDiff = (if (a.status == "approved") 1 else 0) - (if (b.status == "approved") 1 else 0)
                if (sDiff != 0) return@sortedWith sDiff
                if (a.status == "pending") {
                    val tDiff = a.timestamp.compareTo(b.timestamp)
                    if (tDiff != 0) tDiff else a.id.compareTo(b.id)
                } else {
                    val tDiff = b.timestamp.compareTo(a.timestamp)
                    if (tDiff != 0) tDiff else b.id.compareTo(a.id)
                }
            }
    }

    /** Firebase RTDB JSON オブジェクトを `DosukoiRoomState` へ変換する。 */
    fun parseRoomJson(obj: JSONObject?): DosukoiRoomState? {
        if (obj == null) return null
        val playersObj = obj.optJSONObject("players") ?: return null
        val hostId = obj.optString("hostId", "")
        val gameDataObj = obj.optJSONObject("gameData")
        val numbersMap = HashMap<String, Int>()
        gameDataObj?.optJSONObject("numbers")?.let { numObj ->
            val keys = numObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!numObj.isNull(k)) numbersMap[k] = numObj.optInt(k)
            }
        }

        val answersMap = LinkedHashMap<String, DosukoiAnswer>()
        gameDataObj?.optJSONObject("answers")?.let { ansObj ->
            val keys = ansObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val a = ansObj.optJSONObject(k) ?: continue
                val votes = HashMap<String, String>()
                a.optJSONObject("votes")?.let { vObj ->
                    val vKeys = vObj.keys()
                    while (vKeys.hasNext()) {
                        val vk = vKeys.next()
                        votes[vk] = vObj.optString(vk, "")
                    }
                }
                answersMap[k] = DosukoiAnswer(
                    id = k,
                    peerId = a.optString("peerId", ""),
                    word = a.optString("word", ""),
                    status = a.optString("status", "pending"),
                    timestamp = a.optLong("timestamp", 0L),
                    votes = votes,
                )
            }
        }
        val approvedPeers = answersMap.values.filter { it.status == "approved" }.map { it.peerId }.toSet()

        val playersMap = LinkedHashMap<String, DosukoiPlayer>()
        val pKeys = playersObj.keys()
        while (pKeys.hasNext()) {
            val id = pKeys.next()
            val p = playersObj.optJSONObject(id) ?: continue
            val displayName = p.optString("name", "").ifBlank { p.optString("nickname", "Player") }
            val avatar = p.optString("icon", "").ifBlank { p.optString("emoji", "😊") }
            playersMap[id] = DosukoiPlayer(
                peerId = id,
                name = displayName,
                icon = avatar,
                isHost = id == hostId,
                selectedNumber = numbersMap[id],
                hasSubmittedWord = id in approvedPeers,
                status = p.optString("status", "online"),
                joinedAt = p.optLong("joinedAt", 0L),
            )
        }
        if (playersMap.isEmpty()) return null

        val offlineMap = HashMap<String, Long>()
        obj.optJSONObject("offline")?.let { offObj ->
            val keys = offObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                offlineMap[k] = offObj.optLong(k, 0L)
            }
        }

        val rejectedMap = HashMap<String, String>()
        obj.optJSONObject("rejectedWords")?.let { rejObj ->
            val keys = rejObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                rejectedMap[k] = rejObj.optString(k, "")
            }
        }

        val departedMap = HashMap<String, String>()
        gameDataObj?.optJSONObject("departedWords")?.let { depObj ->
            val keys = depObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                departedMap[k] = depObj.optString(k, "")
            }
        }

        val phrasesMap = HashMap<String, DosukoiPhraseMessage>()
        obj.optJSONObject("phrases")?.let { phObj ->
            val keys = phObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val m = phObj.optJSONObject(k) ?: continue
                phrasesMap[k] = DosukoiPhraseMessage(
                    id = k,
                    choice = m.optInt("choice", -1),
                    senderId = m.optString("sender", ""),
                    atMillis = m.optLong("at", 0L),
                )
            }
        }

        val parsedGame = gameDataObj?.let { g ->
            DosukoiGameData(
                phase = g.optString("phase", DosukoiPhase.WAITING),
                starter = g.optString("starter", ""),
                round = g.optString("round", ""),
                char = g.optString("char", ""),
                count = if (g.has("count") && !g.isNull("count")) g.optInt("count") else null,
                numbers = numbersMap,
                total = g.optInt("total", 0),
                answers = answersMap,
                departedWords = departedMap,
                loserId = g.optString("loserId", ""),
                loserName = g.optString("loserName", ""),
            )
        }

        return DosukoiRoomState(
            hostId = hostId,
            createdAt = obj.opt("createdAt"),
            gameStatus = obj.optString("gameStatus", "waiting"),
            players = playersMap,
            offline = offlineMap,
            rejectedWords = rejectedMap,
            phrases = phrasesMap,
            gameData = parsedGame,
        )
    }

    /** `DosukoiRoomState` を新セキュリティルール互換の純粋 Map 構造へ変換する（JVM 単体テスト対応）。 */
    fun toRoomMap(room: DosukoiRoomState): Map<String, Any?> {
        val root = LinkedHashMap<String, Any?>()
        root["hostId"] = room.hostId
        room.createdAt?.let { root["createdAt"] = it }
        root["gameStatus"] = room.gameStatus

        val playersMap = LinkedHashMap<String, Any?>()
        room.players.forEach { (id, p) ->
            playersMap[id] = LinkedHashMap<String, Any?>().apply {
                put("name", p.name)
                put("icon", p.icon)
                put("peerId", id)
                put("status", p.status)
                if (p.joinedAt > 0L) put("joinedAt", p.joinedAt)
            }
        }
        root["players"] = playersMap

        if (room.offline.isNotEmpty()) {
            root["offline"] = LinkedHashMap<String, Any?>(room.offline)
        }
        if (room.rejectedWords.isNotEmpty()) {
            root["rejectedWords"] = LinkedHashMap<String, Any?>(room.rejectedWords)
        }
        if (room.phrases.isNotEmpty()) {
            val phMap = LinkedHashMap<String, Any?>()
            room.phrases.forEach { (k, m) ->
                phMap[k] = linkedMapOf(
                    "choice" to m.choice,
                    "sender" to m.senderId,
                    "at" to m.atMillis,
                )
            }
            root["phrases"] = phMap
        }
        room.gameData?.let { g ->
            val gMap = LinkedHashMap<String, Any?>().apply {
                put("phase", g.phase)
                if (g.starter.isNotEmpty()) put("starter", g.starter)
                if (g.round.isNotEmpty()) put("round", g.round)
                if (g.char.isNotEmpty()) put("char", g.char)
                g.count?.let { put("count", it) }
                if (g.total > 0) put("total", g.total)
                if (g.loserId.isNotEmpty()) put("loserId", g.loserId)
                if (g.loserName.isNotEmpty()) put("loserName", g.loserName)
                if (g.numbers.isNotEmpty()) put("numbers", LinkedHashMap<String, Any?>(g.numbers))
                if (g.departedWords.isNotEmpty()) put("departedWords", LinkedHashMap<String, Any?>(g.departedWords))
                if (g.answers.isNotEmpty()) {
                    val ansMap = LinkedHashMap<String, Any?>()
                    g.answers.forEach { (k, a) ->
                        ansMap[k] = LinkedHashMap<String, Any?>().apply {
                            put("peerId", a.peerId)
                            put("word", a.word)
                            put("status", a.status)
                            put("timestamp", a.timestamp)
                            if (a.votes.isNotEmpty()) put("votes", LinkedHashMap<String, Any?>(a.votes))
                        }
                    }
                    put("answers", ansMap)
                }
            }
            root["gameData"] = gMap
        }
        return root
    }

    /** `DosukoiRoomState` を Firebase RTDB 互換の JSON オブジェクトへシリアライズする。 */
    fun toRoomJson(room: DosukoiRoomState): JSONObject = mapToJsonObject(toRoomMap(room))

    private fun mapToJsonObject(map: Map<*, *>): JSONObject {
        val obj = JSONObject()
        map.forEach { (k, v) ->
            val key = k?.toString() ?: return@forEach
            obj.put(key, if (v is Map<*, *>) mapToJsonObject(v) else (v ?: JSONObject.NULL))
        }
        return obj
    }

    /** 新しいランダムIDを生成する。 */
    fun newId(): String = UUID.randomUUID().toString()
}
