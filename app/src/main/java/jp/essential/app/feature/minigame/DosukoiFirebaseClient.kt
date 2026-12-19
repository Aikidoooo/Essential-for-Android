package jp.essential.app.feature.minigame

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Web版 `Dosukoi.html` と 100% 互換のネイティブ Firebase Realtime Database REST クライアント。
 * ブラウザ / WebView を一切使用せず、匿名認証・ETag 楽観ロックトランザクション・SSE リアルタイム購読を行う。
 */
internal class DosukoiFirebaseClient {

    private companion object {
        // Web版 Dosukoi.html の公開クライアント設定（Firebase クライアント識別子）
        const val API_KEY = "AIzaSyDOd2nrk_SYnEbbkKcjy7CBtQj9OHTjaEM"
        const val DATABASE_URL = "https://dosukoi-d6bed-default-rtdb.firebaseio.com"
        const val AUTH_URL = "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$API_KEY"
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
        const val SSE_READ_TIMEOUT_MS = 45_000
        const val MAX_TX_RETRIES = 6
    }

    @Volatile
    private var idToken: String? = null

    @Volatile
    private var tokenExpiresAtMs: Long = 0L

    @Volatile
    var clockOffsetMs: Long = 0L
        private set

    @Volatile
    var peerId: String = ""
        private set

    @Volatile
    var currentRoomCode: String? = null
        private set

    private var sseJob: Job? = null
    private var sseConnection: HttpURLConnection? = null
    private var expiryJob: Job? = null

    fun serverNowMs(): Long = System.currentTimeMillis() + clockOffsetMs

    /** 匿名認証トークンを取得（有効期限内なら再利用）する。 */
    suspend fun ensureAuthenticated(): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = idToken
        if (!cached.isNullOrBlank() && now < tokenExpiresAtMs - 60_000L) {
            return@withContext cached
        }
        val conn = (URL(AUTH_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            val payload = """{"returnSecureToken":true}""".toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(payload) }
            updateClockOffset(conn)
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(StandardCharsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()
            if (code !in 200..299) {
                // 匿名認証が制限されている場合でもDBルールが公開なら継続試行するため空ではなく例外通知
                error("匿名認証に失敗しました ($code)")
            }
            val json = JSONObject(body)
            val token = json.getString("idToken")
            val expiresSec = json.optString("expiresIn", "3600").toLongOrNull() ?: 3600L
            idToken = token
            tokenExpiresAtMs = System.currentTimeMillis() + expiresSec * 1000L
            token
        } finally {
            conn.disconnect()
        }
    }

    /** 認証なしで初期化確認または匿名認証を行う。 */
    suspend fun initialize(): Result<Unit> = runCatching {
        ensureAuthenticated()
        Unit
    }

    /** ルームを新規作成して入室する。 */
    suspend fun createRoom(
        name: String,
        icon: String,
        scope: CoroutineScope,
        onState: (DosukoiRoomState) -> Unit,
        onNetwork: (DosukoiConnectionStatus) -> Unit,
        onRemoved: () -> Unit,
    ): String {
        val code = DosukoiRules.generateRoomCode()
        enterRoom(
            code = code,
            name = name,
            icon = icon,
            creating = true,
            scope = scope,
            onState = onState,
            onNetwork = onNetwork,
            onRemoved = onRemoved,
        )
        return code
    }

    /** 既存ルームへ参加する。 */
    suspend fun joinRoom(
        code: String,
        name: String,
        icon: String,
        scope: CoroutineScope,
        onState: (DosukoiRoomState) -> Unit,
        onNetwork: (DosukoiConnectionStatus) -> Unit,
        onRemoved: () -> Unit,
    ) {
        enterRoom(
            code = DosukoiRules.normalizeRoomCode(code),
            name = name,
            icon = icon,
            creating = false,
            scope = scope,
            onState = onState,
            onNetwork = onNetwork,
            onRemoved = onRemoved,
        )
    }

    private suspend fun enterRoom(
        code: String,
        name: String,
        icon: String,
        creating: Boolean,
        scope: CoroutineScope,
        onState: (DosukoiRoomState) -> Unit,
        onNetwork: (DosukoiConnectionStatus) -> Unit,
        onRemoved: () -> Unit,
    ) {
        if (code.length != 6) error("6桁のルームコードを入力してください")
        leaveRoom()
        onNetwork(DosukoiConnectionStatus.Connecting)
        val token = ensureAuthenticated()
        val myId = "user_${UUID.randomUUID()}"
        val now = serverNowMs()

        val initialState = runTransactionWithCode(code, token) { current ->
            val cleaned = current?.let { DosukoiRules.expireOffline(it, now).first }
            if (creating) {
                if (cleaned != null && cleaned.players.isNotEmpty()) return@runTransactionWithCode null
                val created = DosukoiRoomState(
                    hostId = myId,
                    createdAt = now,
                    gameStatus = "waiting",
                    players = mapOf(
                        myId to DosukoiPlayer(peerId = myId, name = name, icon = icon, isHost = true),
                    ),
                )
                DosukoiRules.reconcile(created)
            } else {
                if (cleaned == null || cleaned.players.isEmpty()) {
                    error("ルームが見つかりません")
                }
                if (cleaned.players.size >= DosukoiRules.MAX_PLAYERS) {
                    error("ルームが満員です")
                }
                val nextPlayers = cleaned.players.toMutableMap()
                nextPlayers[myId] = DosukoiPlayer(peerId = myId, name = name, icon = icon)
                val nextOffline = cleaned.offline.toMutableMap().apply { remove(myId) }
                DosukoiRules.reconcile(cleaned.copy(players = nextPlayers, offline = nextOffline))
            }
        } ?: error(if (creating) "ルームを作成できませんでした。もう一度お試しください" else "ルームが見つからないか満員です")

        peerId = myId
        currentRoomCode = code
        onNetwork(DosukoiConnectionStatus.Online)
        onState(initialState)
        startSseSubscription(code, myId, scope, onState, onNetwork, onRemoved)
    }

    /** 現在のルームに対して ETag 楽観ロックでトランザクション更新を適用する。 */
    suspend fun change(edit: (DosukoiRoomState, DosukoiGameData?, String) -> DosukoiRoomState?): Boolean {
        val code = currentRoomCode ?: return false
        val myId = peerId
        if (myId.isBlank()) return false
        val token = runCatching { ensureAuthenticated() }.getOrNull()
        val result = runCatching {
            runTransactionWithCode(code, token) { current ->
                if (current == null || myId !in current.players) return@runTransactionWithCode null
                val edited = edit(current, current.gameData, myId) ?: return@runTransactionWithCode null
                DosukoiRules.reconcile(edited)
            }
        }.getOrNull()
        return result != null
    }

    /** ホストによるゲーム開始／次ラウンド開始。 */
    suspend fun startGame(previousRound: String? = null): Boolean {
        val roundId = DosukoiRules.newId()
        val randomPick = Math.random()
        return change { room, game, id ->
            val ids = room.players.keys.sorted()
            if (room.hostId != id || ids.size < 2) return@change null
            if (previousRound != null) {
                if (game?.phase != DosukoiPhase.RESULT || game.round != previousRound) return@change null
            } else {
                if (room.gameStatus != "waiting") return@change null
            }
            val starterIdx = if (previousRound != null && game != null) {
                val prevIdx = ids.indexOf(game.starter)
                if (prevIdx >= 0) (prevIdx + 1) % ids.size else 0
            } else {
                (randomPick * ids.size).toInt().coerceIn(0, ids.lastIndex)
            }
            room.copy(
                gameStatus = "playing",
                gameData = DosukoiGameData(
                    phase = DosukoiPhase.DOSUKOI,
                    starter = ids[starterIdx],
                    round = roundId,
                ),
            )
        }
    }

    /** 明示退出処理。購読を止めて自分の参加レコードを削除し、残りの状態を調停する。 */
    suspend fun leaveRoom() {
        val code = currentRoomCode
        val myId = peerId
        currentRoomCode = null
        peerId = ""
        sseJob?.cancel()
        sseJob = null
        expiryJob?.cancel()
        expiryJob = null
        runCatching { sseConnection?.disconnect() }
        sseConnection = null
        if (code.isNullOrBlank() || myId.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching {
                val token = ensureAuthenticated()
                runTransactionWithCode(code, token) { current ->
                    if (current == null || myId !in current.players) return@runTransactionWithCode null
                    val nextPlayers = current.players.toMutableMap().apply { remove(myId) }
                    val nextOffline = current.offline.toMutableMap().apply { remove(myId) }
                    DosukoiRules.reconcile(current.copy(players = nextPlayers, offline = nextOffline))
                }
            }
        }
    }

    /** 画面破棄時の即時切断（HTTP削除はベストエフォートで非同期実行）。 */
    fun closeAsync(scope: CoroutineScope) {
        val code = currentRoomCode
        val myId = peerId
        currentRoomCode = null
        peerId = ""
        sseJob?.cancel()
        sseJob = null
        expiryJob?.cancel()
        expiryJob = null
        runCatching { sseConnection?.disconnect() }
        sseConnection = null
        if (!code.isNullOrBlank() && myId.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val token = ensureAuthenticated()
                    runTransactionWithCode(code, token) { current ->
                        if (current == null || myId !in current.players) return@runTransactionWithCode null
                        val nextPlayers = current.players.toMutableMap().apply { remove(myId) }
                        val nextOffline = current.offline.toMutableMap().apply { remove(myId) }
                        DosukoiRules.reconcile(current.copy(players = nextPlayers, offline = nextOffline))
                    }
                }
            }
        }
    }

    private fun startSseSubscription(
        code: String,
        myId: String,
        scope: CoroutineScope,
        onState: (DosukoiRoomState) -> Unit,
        onNetwork: (DosukoiConnectionStatus) -> Unit,
        onRemoved: () -> Unit,
    ) {
        sseJob?.cancel()
        sseJob = scope.launch(Dispatchers.IO) {
            var retryMs = 1_000L
            while (isActive && currentRoomCode == code) {
                var conn: HttpURLConnection? = null
                try {
                    val token = ensureAuthenticated()
                    val url = URL(buildRoomUrl(code, token))
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = SSE_READ_TIMEOUT_MS
                        setRequestProperty("Accept", "text/event-stream")
                        setRequestProperty("Cache-Control", "no-cache")
                    }
                    sseConnection = conn
                    val respCode = conn.responseCode
                    updateClockOffset(conn)
                    if (respCode == 401 || respCode == 403) {
                        idToken = null
                        tokenExpiresAtMs = 0L
                        delay(800L)
                        continue
                    }
                    if (respCode !in 200..299) {
                        onNetwork(DosukoiConnectionStatus.Reconnecting)
                        delay(retryMs)
                        retryMs = (retryMs * 2L).coerceAtMost(8_000L)
                        continue
                    }
                    retryMs = 1_000L
                    onNetwork(DosukoiConnectionStatus.Online)

                    var currentEvent = ""
                    var cachedRoomJson: JSONObject? = null
                    val dataBuilder = StringBuilder()

                    BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                        while (isActive && currentRoomCode == code) {
                            val line = reader.readLine() ?: break
                            when {
                                line.startsWith("event:") -> {
                                    currentEvent = line.removePrefix("event:").trim()
                                }
                                line.startsWith("data:") -> {
                                    if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                                    dataBuilder.append(line.removePrefix("data:").trim())
                                }
                                line.isEmpty() -> {
                                    val rawData = dataBuilder.toString()
                                    dataBuilder.setLength(0)
                                    if (currentEvent == "keep-alive" || rawData.isEmpty()) {
                                        currentEvent = ""
                                        continue
                                    }
                                    if (currentEvent == "cancel" || currentEvent == "auth_revoked") {
                                        if (currentEvent == "auth_revoked") {
                                            idToken = null
                                            tokenExpiresAtMs = 0L
                                        }
                                        break
                                    }
                                    if (currentEvent == "put" || currentEvent == "patch") {
                                        val envelope = runCatching { JSONObject(rawData) }.getOrNull()
                                        if (envelope != null) {
                                            val path = envelope.optString("path", "/")
                                            val data = envelope.opt("data")
                                            cachedRoomJson = applySseEvent(cachedRoomJson, path, data, currentEvent == "patch")
                                            val parsed = DosukoiRules.parseRoomJson(cachedRoomJson)
                                            if (parsed == null || myId !in parsed.players) {
                                                withContext(Dispatchers.Main) { onRemoved() }
                                                return@launch
                                            }
                                            scheduleOfflineExpiry(parsed, code, myId, scope)
                                            val normalized = DosukoiRules.reconcile(parsed)
                                            if (normalized != null) {
                                                withContext(Dispatchers.Main) { onState(normalized) }
                                                // 他人の切断等で調停結果が変わった場合のみバックグラウンドで書き戻す。
                                                if (normalized != parsed) {
                                                    scope.launch(Dispatchers.IO) {
                                                        change { r, _, _ -> DosukoiRules.reconcile(r) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    currentEvent = ""
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    if (isActive && currentRoomCode == code) {
                        onNetwork(DosukoiConnectionStatus.Reconnecting)
                        delay(retryMs)
                        retryMs = (retryMs * 2L).coerceAtMost(8_000L)
                    }
                } finally {
                    runCatching { conn?.disconnect() }
                    if (sseConnection === conn) sseConnection = null
                }
            }
        }
    }

    /** Firebase SSE の `put` / `patch` イベントをローカル JSON ツリーへ反映する。 */
    private fun applySseEvent(
        current: JSONObject?,
        path: String,
        data: Any?,
        isPatch: Boolean,
    ): JSONObject? {
        if (path == "/" || path.isEmpty()) {
            return when {
                data == null || data == JSONObject.NULL -> null
                isPatch && data is JSONObject -> {
                    val base = if (current != null) JSONObject(current.toString()) else JSONObject()
                    val keys = data.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = data.opt(k)
                        if (v == null || v == JSONObject.NULL) base.remove(k) else base.put(k, v)
                    }
                    base
                }
                data is JSONObject -> JSONObject(data.toString())
                else -> current
            }
        }
        val base = if (current != null) JSONObject(current.toString()) else JSONObject()
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return base
        var node = base
        for (i in 0 until segments.lastIndex) {
            val seg = segments[i]
            val child = node.optJSONObject(seg) ?: JSONObject().also { node.put(seg, it) }
            node = child
        }
        val leaf = segments.last()
        if (data == null || data == JSONObject.NULL) {
            node.remove(leaf)
        } else if (isPatch && data is JSONObject) {
            val target = node.optJSONObject(leaf) ?: JSONObject().also { node.put(leaf, it) }
            val keys = data.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = data.opt(k)
                if (v == null || v == JSONObject.NULL) target.remove(k) else target.put(k, v)
            }
        } else {
            node.put(leaf, data)
        }
        return base
    }

    /** 切断予約時刻がある場合に30秒経過後の自動クリーンアップをスケジュールする。 */
    private fun scheduleOfflineExpiry(
        room: DosukoiRoomState,
        code: String,
        myId: String,
        scope: CoroutineScope,
    ) {
        expiryJob?.cancel()
        val otherOfflines = room.offline.filterKeys { it != myId }
        if (otherOfflines.isEmpty()) return
        val earliestAt = otherOfflines.values.minOrNull() ?: return
        val waitMs = (earliestAt + DosukoiRules.OFFLINE_GRACE_MS - serverNowMs()).coerceAtLeast(100L)
        expiryJob = scope.launch(Dispatchers.IO) {
            delay(waitMs + 100L)
            if (currentRoomCode == code) {
                change { current, _, _ ->
                    val (cleaned, changed) = DosukoiRules.expireOffline(current, serverNowMs())
                    if (changed) cleaned else null
                }
            }
        }
    }

    /** ETag を用いた楽観ロック PUT によるトランザクション実装。 */
    private suspend fun runTransactionWithCode(
        code: String,
        token: String?,
        transform: (DosukoiRoomState?) -> DosukoiRoomState?,
    ): DosukoiRoomState? = withContext(Dispatchers.IO) {
        val urlStr = buildRoomUrl(code, token)
        repeat(MAX_TX_RETRIES) { attempt ->
            val getConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("X-Firebase-ETag", "true")
            }
            val (currentJson, etag) = try {
                val respCode = getConn.responseCode
                updateClockOffset(getConn)
                if (respCode !in 200..299) {
                    if (respCode == 401 || respCode == 403) error("アクセスが拒否されました ($respCode)")
                    error("ルーム情報の取得に失敗しました ($respCode)")
                }
                val tag = getConn.getHeaderField("ETag") ?: ""
                val text = getConn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }.trim()
                val parsed = if (text.isEmpty() || text == "null") null else JSONObject(text)
                parsed to tag
            } finally {
                getConn.disconnect()
            }

            val currentState = DosukoiRules.parseRoomJson(currentJson)
            val nextState = transform(currentState) ?: return@withContext null

            val bodyBytes = DosukoiRules.toRoomJson(nextState).toString().toByteArray(StandardCharsets.UTF_8)
            val putConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                if (etag.isNotBlank()) {
                    setRequestProperty("If-Match", etag)
                }
            }
            val putCode = try {
                putConn.outputStream.use { it.write(bodyBytes) }
                val c = putConn.responseCode
                updateClockOffset(putConn)
                c
            } finally {
                putConn.disconnect()
            }

            if (putCode in 200..299) {
                return@withContext nextState
            }
            if (putCode == 412) {
                // 他端末の同時更新と競合したためリトライする。
                delay((40L * (attempt + 1)).coerceAtMost(240L))
                return@repeat
            }
            if (putCode == 401 || putCode == 403) {
                error("書き込み権限がありません ($putCode)")
            }
            error("同期に失敗しました ($putCode)")
        }
        null
    }

    private fun buildRoomUrl(code: String, token: String?): String {
        return if (!token.isNullOrBlank()) {
            "$DATABASE_URL/rooms/$code.json?auth=$token"
        } else {
            "$DATABASE_URL/rooms/$code.json"
        }
    }

    private fun updateClockOffset(conn: HttpURLConnection) {
        val dateHeader = conn.getHeaderField("Date") ?: return
        runCatching {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val serverMs = fmt.parse(dateHeader)?.time ?: return
            clockOffsetMs = serverMs - System.currentTimeMillis()
        }
    }
}
