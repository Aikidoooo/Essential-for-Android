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
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Web版 `Dosukoi.html`（2026-12-25 新セキュリティルール・最大15人対応）と完全互換の
 * ネイティブ Firebase Realtime Database REST + SSE クライアント。
 * - 匿名認証（`localId`）を `peerId` / `auth.uid` として統一し、なりすまし・部外者閲覧を遮断
 * - ルーム全体上書き `PUT` を廃止し、ルール適合の最小差分マルチパス `PATCH` を使用
 * - `players/$uid` / `createdAt` / `answers/$id/timestamp` / `phrases/$uuid/at` にサーバー時刻を使用
 */
internal class DosukoiFirebaseClient {

    private companion object {
        // Web版 Dosukoi.html の公開クライアント設定（Firebase クライアント識別子）
        const val API_KEY = "AIzaSyDOd2nrk_SYnEbbkKcjy7CBtQj9OHTjaEM"
        const val DATABASE_URL = "https://dosukoi-d6bed-default-rtdb.firebaseio.com"
        const val AUTH_URL = "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$API_KEY"
        const val TOKEN_REFRESH_URL = "https://securetoken.googleapis.com/v1/token?key=$API_KEY"
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
        const val SSE_READ_TIMEOUT_MS = 45_000
        const val HTTP_PERMISSION_DENIED_MIN = 401
        const val HTTP_PERMISSION_DENIED_MAX = 403
    }

    @Volatile
    private var idToken: String? = null

    @Volatile
    private var refreshToken: String? = null

    @Volatile
    private var authUid: String = ""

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

    @Volatile
    private var latestRoom: DosukoiRoomState? = null

    @Volatile
    private var reconnecting: Boolean = false

    private var sseJob: Job? = null
    private var sseConnection: HttpURLConnection? = null
    private var expiryJob: Job? = null

    fun serverNowMs(): Long = System.currentTimeMillis() + clockOffsetMs

    /** 匿名認証トークンを取得する。既存トークン期限切れ時は同一 UID を維持するためリフレッシュする。 */
    suspend fun ensureAuthenticated(): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = idToken
        if (!cached.isNullOrBlank() && authUid.isNotBlank() && now < tokenExpiresAtMs - 60_000L) {
            return@withContext cached
        }
        // 在室中を含め同一 UID を保つため、refreshToken がある場合はまず更新を試みる。
        val existingRefresh = refreshToken
        if (!existingRefresh.isNullOrBlank() && authUid.isNotBlank()) {
            val refreshed = runCatching { refreshIdToken(existingRefresh) }.getOrNull()
            if (!refreshed.isNullOrBlank()) {
                return@withContext refreshed
            }
            if (currentRoomCode != null) {
                error("認証トークンの更新に失敗しました")
            }
        }
        signInAnonymously()
    }

    private fun signInAnonymously(): String {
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
                error("匿名認証に失敗しました ($code)")
            }
            val json = JSONObject(body)
            val token = json.getString("idToken")
            val uid = json.getString("localId")
            val refresh = json.optString("refreshToken", "")
            val expiresSec = json.optString("expiresIn", "3600").toLongOrNull() ?: 3600L
            idToken = token
            authUid = uid
            refreshToken = refresh.ifBlank { null }
            tokenExpiresAtMs = System.currentTimeMillis() + expiresSec * 1000L
            return token
        } finally {
            conn.disconnect()
        }
    }

    private fun refreshIdToken(currentRefreshToken: String): String {
        val conn = (URL(TOKEN_REFRESH_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        try {
            val encoded = URLEncoder.encode(currentRefreshToken, StandardCharsets.UTF_8.name())
            val payload = "grant_type=refresh_token&refresh_token=$encoded".toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(payload) }
            updateClockOffset(conn)
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(StandardCharsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()
            if (code !in 200..299) {
                error("トークン更新に失敗しました ($code)")
            }
            val json = JSONObject(body)
            val token = json.getString("id_token")
            val uid = json.optString("user_id", authUid)
            val newRefresh = json.optString("refresh_token", currentRefreshToken)
            val expiresSec = json.optString("expires_in", "3600").toLongOrNull() ?: 3600L
            idToken = token
            authUid = uid
            refreshToken = newRefresh
            tokenExpiresAtMs = System.currentTimeMillis() + expiresSec * 1000L
            return token
        } finally {
            conn.disconnect()
        }
    }

    /** 匿名認証を初期化する。 */
    suspend fun initialize(): Result<Unit> = runCatching {
        ensureAuthenticated()
        peerId = authUid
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
        if (code.length != 6) error("6桁の英数字コードを入力してください")
        leaveRoom()
        onNetwork(DosukoiConnectionStatus.Connecting)
        val token = ensureAuthenticated()
        val myId = authUid.ifBlank { error("認証に失敗しました。もう一度お試しください") }
        val playerPayload = JSONObject().apply {
            put("name", name.trim().take(50))
            put("icon", icon.ifBlank { "😊" }.take(20))
            put("peerId", myId)
            put("status", "online")
            put("joinedAt", serverTimestamp())
        }

        val initialState = withContext(Dispatchers.IO) {
            if (creating) {
                val createPatch = JSONObject().apply {
                    put("hostId", myId)
                    put("createdAt", serverTimestamp())
                    put("gameStatus", "waiting")
                    put("players/$myId", playerPayload)
                }
                val createCode = sendPatch(code, token, createPatch)
                if (createCode !in 200..299) {
                    if (isPermissionDenied(createCode)) {
                        error("もう一度作成してください")
                    }
                    error("ルームの作成に失敗しました ($createCode)")
                }
            } else {
                // 部外者は入室前に rooms/$code を読み取れないため、自己レコード登録の成否で存在を判定する。
                val putCode = sendPutPlayer(code, myId, token, playerPayload)
                if (putCode !in 200..299) {
                    if (isPermissionDenied(putCode)) {
                        error("ルームが見つかりません")
                    }
                    error("入室に失敗しました ($putCode)")
                }
            }

            val fetched = fetchRoom(code, token)
            if (fetched == null || myId !in fetched.players) {
                runCatching { deletePlayer(code, myId, token) }
                error("ルームが見つかりません")
            }

            if (!creating) {
                val index = DosukoiRules.joinedOrderIndex(fetched.players, myId)
                if (index >= DosukoiRules.MAX_PLAYERS) {
                    runCatching { deletePlayer(code, myId, token) }
                    error("満員です（最大${DosukoiRules.MAX_PLAYERS}人）")
                }
            }
            fetched
        }

        peerId = myId
        currentRoomCode = code
        latestRoom = initialState
        reconnecting = false
        onNetwork(DosukoiConnectionStatus.Online)
        val normalized = DosukoiRules.reconcile(initialState) ?: initialState
        onState(normalized)
        startSseSubscription(code, myId, scope, onState, onNetwork, onRemoved)
    }

    /**
     * 現在のルーム状態に対して最小差分マルチパス `PATCH` を送信する。
     * 却下確定に伴う `rejectedWords` の追加がある場合は、RTDB ルール評価仕様に合わせて 2 段目で送信する。
     */
    suspend fun change(edit: (DosukoiRoomState, DosukoiGameData?, String) -> DosukoiRoomState?): Boolean {
        val code = currentRoomCode ?: return false
        val myId = peerId
        val before = latestRoom ?: return false
        if (myId.isBlank() || reconnecting || myId !in before.players) return false
        val edited = edit(before, before.gameData, myId) ?: return false
        val after = DosukoiRules.reconcile(edited)
        val patchResult = DosukoiRules.buildReconcilePatch(before, after, myId)
        if (patchResult.patch.isEmpty() && patchResult.deferredRejectedWords.isEmpty()) return false

        return withContext(Dispatchers.IO) {
            runCatching {
                val token = ensureAuthenticated()
                if (patchResult.patch.isNotEmpty()) {
                    val statusCode = sendPatch(code, token, patchMapToJson(patchResult.patch))
                    if (statusCode !in 200..299) {
                        if (isPermissionDenied(statusCode)) return@runCatching false
                        return@runCatching false
                    }
                }
                if (patchResult.deferredRejectedWords.isNotEmpty()) {
                    val rejPatch = JSONObject()
                    patchResult.deferredRejectedWords.forEach { (key, word) ->
                        rejPatch.put("rejectedWords/$key", word)
                    }
                    sendPatch(code, token, rejPatch)
                }
                true
            }.getOrDefault(false)
        }
    }

    /** 定型文を UUID キー＋サーバータイムスタンプで送信する（`phraseSequence` は使用しない）。 */
    suspend fun sendPhrase(choice: Int): Boolean {
        val code = currentRoomCode ?: return false
        val myId = peerId
        val room = latestRoom ?: return false
        if (myId.isBlank() || reconnecting || myId !in room.players) return false
        if (room.gameStatus != "playing" || room.gameData == null) return false
        if (choice !in 0..DosukoiRules.PHRASES.lastIndex) return false
        val msgId = UUID.randomUUID().toString()
        val payload = JSONObject().apply {
            put("choice", choice)
            put("sender", myId)
            put("at", serverTimestamp())
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                val token = ensureAuthenticated()
                val url = URL("$DATABASE_URL/rooms/$code/phrases/$msgId.json?auth=${encodeQuery(token)}")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                try {
                    val bytes = payload.toString().toByteArray(StandardCharsets.UTF_8)
                    conn.outputStream.use { it.write(bytes) }
                    val resp = conn.responseCode
                    updateClockOffset(conn)
                    resp in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
        }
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

    /** 明示退出処理。最後の1人が退出する場合は部屋メタデータも同時に削除する。 */
    suspend fun leaveRoom() {
        val code = currentRoomCode
        val myId = peerId
        val lastRoom = latestRoom
        currentRoomCode = null
        latestRoom = null
        reconnecting = false
        sseJob?.cancel()
        sseJob = null
        expiryJob?.cancel()
        expiryJob = null
        runCatching { sseConnection?.disconnect() }
        sseConnection = null
        if (code.isNullOrBlank() || myId.isBlank()) return
        withContext(Dispatchers.IO) {
            performLeaveRequest(code, myId, lastRoom)
        }
    }

    /** 画面破棄時の即時切断（HTTP削除はベストエフォートで非同期実行）。 */
    fun closeAsync(scope: CoroutineScope) {
        val code = currentRoomCode
        val myId = peerId
        val lastRoom = latestRoom
        currentRoomCode = null
        latestRoom = null
        reconnecting = false
        sseJob?.cancel()
        sseJob = null
        expiryJob?.cancel()
        expiryJob = null
        runCatching { sseConnection?.disconnect() }
        sseConnection = null
        if (!code.isNullOrBlank() && myId.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                performLeaveRequest(code, myId, lastRoom)
            }
        }
    }

    private suspend fun performLeaveRequest(code: String, myId: String, lastRoom: DosukoiRoomState?) {
        runCatching {
            val token = ensureAuthenticated()
            val patch = JSONObject().apply {
                put("players/$myId", JSONObject.NULL)
                put("offline/$myId", JSONObject.NULL)
            }
            val remainingIds = lastRoom?.players?.keys?.filter { it != myId }.orEmpty()
            if (lastRoom != null && remainingIds.isEmpty()) {
                if (lastRoom.hostId.isNotEmpty()) patch.put("hostId", JSONObject.NULL)
                if (lastRoom.createdAt != null) patch.put("createdAt", JSONObject.NULL)
                if (lastRoom.gameStatus.isNotEmpty()) patch.put("gameStatus", JSONObject.NULL)
                if (lastRoom.gameData != null) patch.put("gameData", JSONObject.NULL)
                if (lastRoom.phrases.isNotEmpty()) patch.put("phrases", JSONObject.NULL)
                if (lastRoom.rejectedWords.isNotEmpty()) patch.put("rejectedWords", JSONObject.NULL)
            }
            val resp = sendPatch(code, token, patch)
            if (resp !in 200..299) {
                deletePlayer(code, myId, token)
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
                    if (isPermissionDenied(respCode)) {
                        // トークン期限切れの可能性に備えリフレッシュを試み、失敗または拒否が続けば退室扱いとする。
                        val existingRefresh = refreshToken
                        if (!existingRefresh.isNullOrBlank()) {
                            val refreshed = runCatching { refreshIdToken(existingRefresh) }.getOrNull()
                            if (!refreshed.isNullOrBlank()) {
                                delay(400L)
                                continue
                            }
                        }
                        withContext(Dispatchers.Main) { onRemoved() }
                        return@launch
                    }
                    if (respCode !in 200..299) {
                        reconnecting = true
                        onNetwork(DosukoiConnectionStatus.Reconnecting)
                        delay(retryMs)
                        retryMs = (retryMs * 2L).coerceAtMost(8_000L)
                        continue
                    }
                    retryMs = 1_000L
                    reconnecting = false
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
                                                if (!reconnecting) {
                                                    withContext(Dispatchers.Main) { onRemoved() }
                                                    return@launch
                                                }
                                                currentEvent = ""
                                                continue
                                            }
                                            latestRoom = parsed
                                            scheduleOfflineExpiry(parsed, code, myId, scope)
                                            val normalized = DosukoiRules.reconcile(parsed)
                                            if (normalized != null) {
                                                withContext(Dispatchers.Main) { onState(normalized) }
                                                val patchResult = DosukoiRules.buildReconcilePatch(parsed, normalized, myId)
                                                if (patchResult.patch.isNotEmpty() || patchResult.deferredRejectedWords.isNotEmpty()) {
                                                    scope.launch(Dispatchers.IO) {
                                                        runCatching {
                                                            val authTok = ensureAuthenticated()
                                                            if (patchResult.patch.isNotEmpty()) {
                                                                sendPatch(code, authTok, patchMapToJson(patchResult.patch))
                                                            }
                                                            if (patchResult.deferredRejectedWords.isNotEmpty()) {
                                                                val rejPatch = JSONObject()
                                                                patchResult.deferredRejectedWords.forEach { (k, w) ->
                                                                    rejPatch.put("rejectedWords/$k", w)
                                                                }
                                                                sendPatch(code, authTok, rejPatch)
                                                            }
                                                        }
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
                        reconnecting = true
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

    private fun fetchRoom(code: String, token: String): DosukoiRoomState? {
        val conn = (URL(buildRoomUrl(code, token)).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        return try {
            val respCode = conn.responseCode
            updateClockOffset(conn)
            if (respCode !in 200..299) {
                if (isPermissionDenied(respCode)) error("ルームが見つかりません")
                error("ルーム情報の取得に失敗しました ($respCode)")
            }
            val text = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }.trim()
            if (text.isEmpty() || text == "null") null else DosukoiRules.parseRoomJson(JSONObject(text))
        } finally {
            conn.disconnect()
        }
    }

    /** Android `HttpURLConnection` が標準で `PATCH` 非対応のため `POST` + `X-HTTP-Method-Override: PATCH` を使用する。 */
    private fun sendPatch(code: String, token: String, patchBody: JSONObject): Int {
        val conn = (URL(buildRoomUrl(code, token)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("X-HTTP-Method-Override", "PATCH")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        return try {
            val bytes = patchBody.toString().toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(bytes) }
            val resp = conn.responseCode
            updateClockOffset(conn)
            resp
        } finally {
            conn.disconnect()
        }
    }

    private fun sendPutPlayer(code: String, playerId: String, token: String, playerPayload: JSONObject): Int {
        val url = URL("$DATABASE_URL/rooms/$code/players/$playerId.json?auth=${encodeQuery(token)}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        return try {
            val bytes = playerPayload.toString().toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(bytes) }
            val resp = conn.responseCode
            updateClockOffset(conn)
            resp
        } finally {
            conn.disconnect()
        }
    }

    private fun deletePlayer(code: String, playerId: String, token: String): Int {
        val url = URL("$DATABASE_URL/rooms/$code/players/$playerId.json?auth=${encodeQuery(token)}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        return try {
            val resp = conn.responseCode
            updateClockOffset(conn)
            resp
        } finally {
            conn.disconnect()
        }
    }

    private fun patchMapToJson(patch: Map<String, Any?>): JSONObject {
        val obj = JSONObject()
        patch.forEach { (k, v) ->
            obj.put(k, toJsonValue(v))
        }
        return obj
    }

    private fun toJsonValue(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply {
            value.forEach { (k, v) ->
                val key = k?.toString() ?: return@forEach
                put(key, toJsonValue(v))
            }
        }
        else -> value
    }

    private fun serverTimestamp(): JSONObject = JSONObject().put(".sv", "timestamp")

    private fun isPermissionDenied(statusCode: Int): Boolean =
        statusCode in HTTP_PERMISSION_DENIED_MIN..HTTP_PERMISSION_DENIED_MAX

    private fun buildRoomUrl(code: String, token: String): String {
        return "$DATABASE_URL/rooms/$code.json?auth=${encodeQuery(token)}"
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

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
