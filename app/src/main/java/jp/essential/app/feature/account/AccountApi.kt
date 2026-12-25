package jp.essential.app.feature.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * `openapi.yaml` 1.0.0 に完全準拠した Essential Account / Chat API インターフェース。
 * Web 管理（`/v1/manage`）および従来の `/api` は Android から呼ばないため定義しない。
 */
interface AccountApi {
    suspend fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ): AccountCallResult<AccountTokenBundle>

    suspend fun refreshToken(refreshToken: String): AccountCallResult<AccountTokenBundle>

    suspend fun revokeToken(refreshToken: String): AccountCallResult<Unit>

    suspend fun getMe(accessToken: String): AccountCallResult<AccountMe>

    suspend fun updateProfile(
        accessToken: String,
        displayName: String,
        avatarDataUrl: String?,
    ): AccountCallResult<AccountMe>

    suspend fun logoutDevice(accessToken: String, deviceId: Int): AccountCallResult<Unit>

    suspend fun logoutAll(accessToken: String): AccountCallResult<Unit>

    suspend fun acknowledgeLoginAlert(accessToken: String, sourceDeviceId: Int): AccountCallResult<Unit>

    suspend fun enableTwoFactor(accessToken: String, seedBase32: String, otp: String): AccountCallResult<AccountMe>

    suspend fun disableTwoFactor(accessToken: String, otp: String): AccountCallResult<AccountMe>

    suspend fun setPassword(accessToken: String, passwordHexOrNull: String?): AccountCallResult<AccountMe>

    suspend fun approveWebLogin(accessToken: String, ticket: String): AccountCallResult<Unit>

    suspend fun chatSync(
        accessToken: String,
        toNumericId: Int,
        history: Boolean = false,
        beforeId: Long? = null,
        fromId: Long? = null,
        knownPictures: Map<Int, String>? = null,
    ): AccountCallResult<ChatSyncResponse>

    suspend fun chatSend(accessToken: String, toNumericId: Int, bodyBase64: String, fileId: String? = null): AccountCallResult<Unit>

    suspend fun chatUploadReserve(accessToken: String, toNumericId: Int, sizeBytes: Long, requestIdHex: String): AccountCallResult<String>

    suspend fun chatUploadChunk(accessToken: String, fileId: String, chunkIndex: Int, encryptedChunk: ByteArray): AccountCallResult<Unit>

    suspend fun chatRead(accessToken: String, toNumericId: Int, upToMessageId: Int): AccountCallResult<Unit>

    suspend fun chatRemove(accessToken: String, messageId: Int): AccountCallResult<Unit>

    suspend fun chatBlock(accessToken: String, targetNumericId: Int): AccountCallResult<Unit>

    suspend fun chatUnblock(accessToken: String, targetNumericId: Int): AccountCallResult<Unit>

    suspend fun chatFriendLink(accessToken: String): AccountCallResult<Pair<String, Long>>

    suspend fun chatFriendAdd(accessToken: String, code: String): AccountCallResult<String>

    suspend fun chatDownloadChunk(accessToken: String, fileId: String, chunkIndex: Int): AccountCallResult<ByteArray>
}

/**
 * `AUTH_FLOW.md` / `openapi.yaml` 1.0.0 準拠の HTTP クライアント。
 * - Cookie を送らない・保持しない（`AUTH_FLOW.md` 手順4・5）
 * - Origin ヘッダーを送らない
 * - HTTP リダイレクト自動追従を無効化
 * - UTF-8 JSON とエラー応答（HTML等非JSONも含む）を安全にパース
 * - トークン・認可コード・復号文を絶対にログ出力しない
 */
class EssentialAccountHttpApi(
    private val config: AccountEndpointConfig,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : AccountApi {

    override suspend fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
        redirectUri: String,
    ): AccountCallResult<AccountTokenBundle> = postFormToken(
        listOf(
            "grant_type" to "authorization_code",
            "client_id" to config.clientId,
            "redirect_uri" to redirectUri,
            "code" to code,
            "code_verifier" to codeVerifier,
        ),
    )

    override suspend fun refreshToken(refreshToken: String): AccountCallResult<AccountTokenBundle> = postFormToken(
        listOf(
            "grant_type" to "refresh_token",
            "client_id" to config.clientId,
            "refresh_token" to refreshToken,
        ),
    )

    override suspend fun revokeToken(refreshToken: String): AccountCallResult<Unit> = withContext(Dispatchers.IO) {
        val formBody = encodeForm(
            listOf(
                "client_id" to config.clientId,
                "token" to refreshToken,
            ),
        )
        val resp = executeRequest(
            method = "POST",
            path = "/v1/revoke",
            contentType = "application/x-www-form-urlencoded; charset=UTF-8",
            bodyBytes = formBody.toByteArray(StandardCharsets.UTF_8),
            bearerToken = null,
        ) ?: return@withContext networkFailure()

        if (resp.status == 200) AccountCallResult.Success(Unit)
        else parseFailure(resp)
    }

    override suspend fun getMe(accessToken: String): AccountCallResult<AccountMe> = withContext(Dispatchers.IO) {
        val resp = executeRequest(
            method = "GET",
            path = "/v1/me",
            contentType = null,
            bodyBytes = null,
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()

        if (resp.status != 200) return@withContext parseFailure(resp)
        parseMeResponse(resp.textBody())
    }

    override suspend fun updateProfile(
        accessToken: String,
        displayName: String,
        avatarDataUrl: String?,
    ): AccountCallResult<AccountMe> = withContext(Dispatchers.IO) {
        val trimmed = displayName.trim()
        if (trimmed.isEmpty() || trimmed.length > 20) {
            return@withContext AccountCallResult.Failure(AccountApiFailure(400, "invalid_request"))
        }
        val bodyJson = EssentialAccountJson.stringify(
            mapOf(
                "display_name" to trimmed,
                "avatar" to avatarDataUrl,
            ),
        )
        val resp = executeRequest(
            method = "POST",
            path = "/v1/me",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()

        if (resp.status != 200) return@withContext parseFailure(resp)
        parseMeResponse(resp.textBody())
    }

    override suspend fun logoutDevice(accessToken: String, deviceId: Int): AccountCallResult<Unit> =
        postLogout(accessToken, mapOf("device_id" to deviceId))

    override suspend fun logoutAll(accessToken: String): AccountCallResult<Unit> =
        postLogout(accessToken, mapOf("all" to true))

    private suspend fun postLogout(accessToken: String, payload: Map<String, Any?>): AccountCallResult<Unit> =
        withContext(Dispatchers.IO) {
            val resp = executeRequest(
                method = "POST",
                path = "/v1/logout",
                contentType = "application/json; charset=UTF-8",
                bodyBytes = EssentialAccountJson.stringify(payload).toByteArray(StandardCharsets.UTF_8),
                bearerToken = accessToken,
            ) ?: return@withContext networkFailure()

            if (resp.status == 204 || resp.status == 200) AccountCallResult.Success(Unit)
            else parseFailure(resp)
        }

    override suspend fun acknowledgeLoginAlert(accessToken: String, sourceDeviceId: Int): AccountCallResult<Unit> =
        withContext(Dispatchers.IO) {
            if (sourceDeviceId < 1) {
                return@withContext AccountCallResult.Failure(AccountApiFailure(400, "invalid_request"))
            }
            val bodyJson = EssentialAccountJson.stringify(mapOf("source" to sourceDeviceId))
            val resp = executeRequest(
                method = "POST",
                path = "/v1/login-alerts",
                contentType = "application/json; charset=UTF-8",
                bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
                bearerToken = accessToken,
            ) ?: return@withContext networkFailure()

            if (resp.status == 200) AccountCallResult.Success(Unit)
            else parseFailure(resp)
        }

    override suspend fun enableTwoFactor(
        accessToken: String,
        seedBase32: String,
        otp: String,
    ): AccountCallResult<AccountMe> = postSecurity(
        accessToken = accessToken,
        payload = mapOf("op" to "enable_otp", "seed" to seedBase32, "otp" to otp.trim()),
    )

    override suspend fun disableTwoFactor(
        accessToken: String,
        otp: String,
    ): AccountCallResult<AccountMe> = postSecurity(
        accessToken = accessToken,
        payload = mapOf("op" to "disable_otp", "otp" to otp.trim()),
    )

    override suspend fun setPassword(
        accessToken: String,
        passwordHexOrNull: String?,
    ): AccountCallResult<AccountMe> = postSecurity(
        accessToken = accessToken,
        payload = mapOf("op" to "set_password", "pw" to passwordHexOrNull),
    )

    override suspend fun approveWebLogin(
        accessToken: String,
        ticket: String,
    ): AccountCallResult<Unit> = withContext(Dispatchers.IO) {
        val resp = executeRequest(
            method = "POST",
            path = "/v1/web-login",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = EssentialAccountJson.stringify(mapOf("ticket" to ticket)).toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()

        if (resp.status == 200) AccountCallResult.Success(Unit)
        else parseFailure(resp)
    }

    private suspend fun postSecurity(
        accessToken: String,
        payload: Map<String, Any?>,
    ): AccountCallResult<AccountMe> = withContext(Dispatchers.IO) {
        val resp = executeRequest(
            method = "POST",
            path = "/v1/security",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = EssentialAccountJson.stringify(payload).toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()

        if (resp.status != 200) return@withContext parseFailure(resp)
        parseMeResponse(resp.textBody())
    }

    override suspend fun chatSync(
        accessToken: String,
        toNumericId: Int,
        history: Boolean,
        beforeId: Long?,
        fromId: Long?,
        knownPictures: Map<Int, String>?,
    ): AccountCallResult<ChatSyncResponse> =
        withContext(Dispatchers.IO) {
            if (beforeId != null && fromId != null) {
                return@withContext AccountCallResult.Failure(AccountApiFailure(400, "chat_rejected"))
            }
            val req = LinkedHashMap<String, Any?>().apply {
                put("op", "sync")
                put("to", toNumericId)
                if (history) {
                    put("history", true)
                    beforeId?.let { put("before", it) }
                    fromId?.let { put("from", it) }
                }
                if (knownPictures != null) {
                    put("pictures", knownPictures.mapKeys { it.key.toString() })
                }
            }
            val bodyJson = EssentialAccountJson.stringify(req)
            val resp = executeRequest(
                method = "POST",
                path = "/v1/chat",
                contentType = "application/json; charset=UTF-8",
                bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
                bearerToken = accessToken,
            ) ?: return@withContext networkFailure()

            if (resp.status != 200) return@withContext parseFailure(resp)
            val obj = EssentialAccountJson.parseObjectOrNull(resp.textBody())
                ?: return@withContext invalidJsonFailure(resp.status)
            val meObj = obj["me"] as? Map<*, *> ?: return@withContext invalidJsonFailure(resp.status)
            val myId = (meObj["id"] as? Number)?.toInt() ?: return@withContext invalidJsonFailure(resp.status)
            val myPub = meObj["pub"] as? String ?: return@withContext invalidJsonFailure(resp.status)
            val myBackup = meObj["backup"] as? String ?: return@withContext invalidJsonFailure(resp.status)

            val users = (obj["users"] as? List<*>)?.mapNotNull { entry ->
                val u = entry as? Map<*, *> ?: return@mapNotNull null
                val unreadObj = u["unread"] as? Map<*, *>
                ChatPeerInfo(
                    id = (u["id"] as? Number)?.toInt() ?: return@mapNotNull null,
                    uid = u["uid"] as? String ?: return@mapNotNull null,
                    name = u["name"] as? String ?: return@mapNotNull null,
                    pubBase64 = u["pub"] as? String ?: return@mapNotNull null,
                    cap = (u["cap"] as? Number)?.toInt() ?: 0,
                    paused = (u["paused"] as? Number)?.toInt() ?: 0,
                    unreadCount = (unreadObj?.get("n") as? Number)?.toInt() ?: 0,
                    unreadLastId = (unreadObj?.get("last") as? Number)?.toInt(),
                )
            }.orEmpty()

            val messages = (obj["messages"] as? List<*>)?.mapNotNull { entry ->
                val m = entry as? Map<*, *> ?: return@mapNotNull null
                ChatEncryptedMessage(
                    id = (m["id"] as? Number)?.toInt() ?: return@mapNotNull null,
                    senderId = (m["s"] as? Number)?.toInt() ?: return@mapNotNull null,
                    receiverId = (m["d"] as? Number)?.toInt() ?: return@mapNotNull null,
                    bodyBase64 = m["body"] as? String ?: return@mapNotNull null,
                    fileId = m["file"] as? String,
                    seen = (m["seen"] as? Number)?.toInt(),
                    timestampMs = (m["t"] as? Number)?.toLong() ?: 0L,
                )
            }.orEmpty()

            val page = (obj["page"] as? Map<*, *>)?.let { p ->
                val older = p["older"] as? Boolean ?: return@let null
                val newer = p["newer"] as? Boolean ?: return@let null
                val firstUnread = (p["firstUnread"] as? Number)?.toLong()
                ChatPageInfo(older = older, newer = newer, firstUnread = firstUnread)
            }

            val blocked = (obj["blocked"] as? List<*>)?.mapNotNull { entry ->
                val b = entry as? Map<*, *> ?: return@mapNotNull null
                BlockedPeerInfo(
                    id = (b["id"] as? Number)?.toInt() ?: return@mapNotNull null,
                    name = b["name"] as? String ?: return@mapNotNull null,
                    uid = b["uid"] as? String ?: return@mapNotNull null,
                )
            }.orEmpty()

            val images = (obj["images"] as? Map<*, *>)?.mapNotNull { (k, v) ->
                val userId = (k as? String)?.toIntOrNull() ?: return@mapNotNull null
                val entry = v as? Map<*, *> ?: return@mapNotNull null
                val version = entry["version"] as? String ?: return@mapNotNull null
                val avatarDataUrl = (entry["avatar"] as? String)
                    ?.takeIf { it.startsWith("data:image/png;base64,") && it.length <= 32_768 }
                userId to ChatAvatarPayload(version = version, avatarDataUrl = avatarDataUrl)
            }?.toMap().orEmpty()

            AccountCallResult.Success(ChatSyncResponse(myId, myPub, myBackup, users, messages, page, blocked, images))
        }

    override suspend fun chatSend(accessToken: String, toNumericId: Int, bodyBase64: String, fileId: String?): AccountCallResult<Unit> {
        if (bodyBase64.length >= 16_000) {
            return AccountCallResult.Failure(AccountApiFailure(413, "too_large"))
        }
        val payload = LinkedHashMap<String, Any?>()
        payload["op"] = "send"
        payload["to"] = toNumericId
        payload["body"] = bodyBase64
        if (!fileId.isNullOrBlank()) payload["f"] = fileId
        return postChatEmptyOk(accessToken, payload)
    }

    override suspend fun chatUploadReserve(
        accessToken: String,
        toNumericId: Int,
        sizeBytes: Long,
        requestIdHex: String,
    ): AccountCallResult<String> = withContext(Dispatchers.IO) {
        val bodyJson = EssentialAccountJson.stringify(
            mapOf("op" to "upload", "to" to toNumericId, "size" to sizeBytes, "request_id" to requestIdHex),
        )
        val resp = executeRequest(
            method = "POST",
            path = "/v1/chat",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()
        if (resp.status != 200) return@withContext parseFailure(resp)
        val obj = EssentialAccountJson.parseObjectOrNull(resp.textBody()) ?: return@withContext invalidJsonFailure(resp.status)
        val fileId = obj["f"] as? String ?: return@withContext invalidJsonFailure(resp.status)
        AccountCallResult.Success(fileId)
    }

    override suspend fun chatUploadChunk(
        accessToken: String,
        fileId: String,
        chunkIndex: Int,
        encryptedChunk: ByteArray,
    ): AccountCallResult<Unit> = withContext(Dispatchers.IO) {
        val encodedFile = URLEncoder.encode(fileId, StandardCharsets.UTF_8.name())
        val resp = executeRequest(
            method = "POST",
            path = "/v1/chat?f=$encodedFile&n=$chunkIndex",
            contentType = "application/octet-stream",
            bodyBytes = encryptedChunk,
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()
        if (resp.status == 200) AccountCallResult.Success(Unit) else parseFailure(resp)
    }

    override suspend fun chatRead(accessToken: String, toNumericId: Int, upToMessageId: Int): AccountCallResult<Unit> =
        postChatEmptyOk(accessToken, mapOf("op" to "read", "to" to toNumericId, "a" to upToMessageId))

    override suspend fun chatRemove(accessToken: String, messageId: Int): AccountCallResult<Unit> =
        postChatEmptyOk(accessToken, mapOf("op" to "remove", "a" to messageId))

    override suspend fun chatBlock(accessToken: String, targetNumericId: Int): AccountCallResult<Unit> =
        if (targetNumericId < 1) AccountCallResult.Failure(AccountApiFailure(400, "invalid_request"))
        else postChatEmptyOk(accessToken, mapOf("op" to "block", "to" to targetNumericId))

    override suspend fun chatUnblock(accessToken: String, targetNumericId: Int): AccountCallResult<Unit> =
        if (targetNumericId < 1) AccountCallResult.Failure(AccountApiFailure(400, "invalid_request"))
        else postChatEmptyOk(accessToken, mapOf("op" to "unblock", "to" to targetNumericId))

    override suspend fun chatFriendLink(accessToken: String): AccountCallResult<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val bodyJson = EssentialAccountJson.stringify(mapOf("op" to "friend_link"))
        val resp = executeRequest(
            method = "POST",
            path = "/v1/chat",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()
        if (resp.status != 200) return@withContext parseFailure(resp)
        val obj = EssentialAccountJson.parseObjectOrNull(resp.textBody()) ?: return@withContext invalidJsonFailure(resp.status)
        val code = obj["code"] as? String ?: return@withContext invalidJsonFailure(resp.status)
        val exp = (obj["expires_at"] as? Number)?.toLong() ?: 0L
        AccountCallResult.Success(code to exp)
    }

    override suspend fun chatFriendAdd(accessToken: String, code: String): AccountCallResult<String> = withContext(Dispatchers.IO) {
        val bodyJson = EssentialAccountJson.stringify(mapOf("op" to "friend_add", "code" to code))
        val resp = executeRequest(
            method = "POST",
            path = "/v1/chat",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()
        if (resp.status != 200) return@withContext parseFailure(resp)
        val obj = EssentialAccountJson.parseObjectOrNull(resp.textBody()) ?: return@withContext invalidJsonFailure(resp.status)
        val peerObj = obj["peer"] as? Map<*, *>
        val peerName = peerObj?.get("name") as? String ?: "相手"
        AccountCallResult.Success(peerName)
    }

    override suspend fun chatDownloadChunk(
        accessToken: String,
        fileId: String,
        chunkIndex: Int,
    ): AccountCallResult<ByteArray> = withContext(Dispatchers.IO) {
        val bodyJson = EssentialAccountJson.stringify(mapOf("op" to "download", "f" to fileId, "n" to chunkIndex))
        val resp = executeRequest(
            method = "POST",
            path = "/v1/chat",
            contentType = "application/json; charset=UTF-8",
            bodyBytes = bodyJson.toByteArray(StandardCharsets.UTF_8),
            bearerToken = accessToken,
        ) ?: return@withContext networkFailure()

        if (resp.status == 200) AccountCallResult.Success(resp.body)
        else parseFailure(resp)
    }

    private suspend fun postChatEmptyOk(accessToken: String, payload: Map<String, Any?>): AccountCallResult<Unit> =
        withContext(Dispatchers.IO) {
            val resp = executeRequest(
                method = "POST",
                path = "/v1/chat",
                contentType = "application/json; charset=UTF-8",
                bodyBytes = EssentialAccountJson.stringify(payload).toByteArray(StandardCharsets.UTF_8),
                bearerToken = accessToken,
            ) ?: return@withContext networkFailure()

            if (resp.status == 200) AccountCallResult.Success(Unit)
            else parseFailure(resp)
        }

    private suspend fun postFormToken(fields: List<Pair<String, String>>): AccountCallResult<AccountTokenBundle> =
        withContext(Dispatchers.IO) {
            val resp = executeRequest(
                method = "POST",
                path = "/v1/token",
                contentType = "application/x-www-form-urlencoded; charset=UTF-8",
                bodyBytes = encodeForm(fields).toByteArray(StandardCharsets.UTF_8),
                bearerToken = null,
            ) ?: return@withContext networkFailure()

            if (resp.status != 200) return@withContext parseFailure(resp)
            val obj = EssentialAccountJson.parseObjectOrNull(resp.textBody())
                ?: return@withContext invalidJsonFailure(resp.status)
            val access = obj["access_token"] as? String ?: return@withContext invalidJsonFailure(resp.status)
            val refresh = obj["refresh_token"] as? String ?: return@withContext invalidJsonFailure(resp.status)
            val tokenType = obj["token_type"] as? String ?: return@withContext invalidJsonFailure(resp.status)
            val expiresIn = (obj["expires_in"] as? Number)?.toLong() ?: return@withContext invalidJsonFailure(resp.status)
            val refreshExpiresIn = (obj["refresh_expires_in"] as? Number)?.toLong() ?: return@withContext invalidJsonFailure(resp.status)
            val scope = obj["scope"] as? String ?: return@withContext invalidJsonFailure(resp.status)
            val now = clockMs()
            AccountCallResult.Success(
                AccountTokenBundle(
                    accessToken = access,
                    refreshToken = refresh,
                    tokenType = tokenType,
                    expiresInSec = expiresIn,
                    refreshExpiresInSec = refreshExpiresIn,
                    scope = scope,
                    accessTokenExpiresAtMs = now + expiresIn * 1000L,
                    refreshTokenExpiresAtMs = now + refreshExpiresIn * 1000L,
                ),
            )
        }

    private fun parseMeResponse(rawText: String): AccountCallResult<AccountMe> {
        val obj = EssentialAccountJson.parseObjectOrNull(rawText) ?: return invalidJsonFailure(200)
        val sub = obj["sub"] as? String ?: return invalidJsonFailure(200)
        val loginId = obj["login_id"] as? String ?: return invalidJsonFailure(200)
        val displayName = obj["display_name"] as? String ?: return invalidJsonFailure(200)
        val avatar = obj["avatar"] as? String
        val rolesObj = obj["roles"] as? Map<*, *> ?: return invalidJsonFailure(200)
        val roles = AccountRoles(
            account = AccountRole.fromWire(rolesObj["account"] as? String),
            android = AccountRole.fromWire(rolesObj["android"] as? String),
            chat = AccountRole.fromWire(rolesObj["chat"] as? String),
            windows = AccountRole.fromWire(rolesObj["windows"] as? String),
        )
        val deviceId = (obj["device_id"] as? Number)?.toInt() ?: return invalidJsonFailure(200)
        val devices = (obj["devices"] as? List<*>)?.mapNotNull { entry ->
            val d = entry as? Map<*, *> ?: return@mapNotNull null
            AccountDeviceInfo(
                id = (d["id"] as? Number)?.toInt() ?: return@mapNotNull null,
                label = d["label"] as? String ?: return@mapNotNull null,
                lastSeenMs = (d["last_seen"] as? Number)?.toLong() ?: 0L,
            )
        }.orEmpty()
        val loginAlerts = (obj["loginAlerts"] as? List<*>)?.mapNotNull { entry ->
            val a = entry as? Map<*, *> ?: return@mapNotNull null
            val source = (a["source"] as? Number)?.toInt() ?: return@mapNotNull null
            if (source < 1) return@mapNotNull null
            LoginAlert(
                source = source,
                label = a["label"] as? String ?: "",
                bornMs = (a["born"] as? Number)?.toLong() ?: 0L,
            )
        }.orEmpty()
        val isOwner = obj["owner"] as? Boolean ?: false
        val twoFactor = obj["two_factor"] as? Boolean ?: false
        val hasPassword = obj["has_password"] as? Boolean ?: false
        return AccountCallResult.Success(
            AccountMe(
                sub = sub,
                loginId = loginId,
                displayName = displayName,
                avatar = avatar,
                roles = roles,
                deviceId = deviceId,
                devices = devices,
                loginAlerts = loginAlerts,
                isOwner = isOwner,
                twoFactor = twoFactor,
                hasPassword = hasPassword,
            ),
        )
    }

    private data class RawHttpResponse(
        val status: Int,
        val body: ByteArray,
        val retryAfterSec: Long?,
    ) {
        fun textBody(): String = String(body, StandardCharsets.UTF_8)
    }

    private fun executeRequest(
        method: String,
        path: String,
        contentType: String?,
        bodyBytes: ByteArray?,
        bearerToken: String?,
    ): RawHttpResponse? = runCatching {
        val conn = (URL("${config.normalizedOrigin}$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            useCaches = false
            // Cookie / Origin は絶対に送らない
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            if (contentType != null) {
                setRequestProperty("Content-Type", contentType)
            }
            if (bodyBytes != null) {
                doOutput = true
            }
        }
        var succeeded = false
        try {
            if (bodyBytes != null) {
                conn.outputStream.use { it.write(bodyBytes) }
            }
            val code = conn.responseCode
            val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: ByteArray(0)
            succeeded = true
            RawHttpResponse(code, bytes, retryAfter)
        } finally {
            // 正常終了時は HTTP Keep-Alive 接続プールへ返却し、TLS ハンドシェイク電力と無線往復を削減する。
            if (!succeeded) conn.disconnect()
        }
    }.getOrNull()

    private fun parseFailure(resp: RawHttpResponse): AccountCallResult.Failure {
        // HTML 等の非 JSON 応答でもクラッシュせず安全にコード判定する。
        val errorCode = EssentialAccountJson.parseObjectOrNull(resp.textBody())
            ?.get("error") as? String
            ?: when (resp.status) {
                401 -> "invalid_token"
                403 -> "access_denied"
                404 -> "not_found"
                409 -> "conflict"
                413 -> "too_large"
                429 -> "rate_limited"
                503 -> "unavailable"
                else -> "http_${resp.status}"
            }
        return AccountCallResult.Failure(
            AccountApiFailure(
                httpStatus = resp.status,
                errorCode = errorCode,
                retryAfterSec = resp.retryAfterSec,
                networkFailure = false,
            ),
        )
    }

    private fun networkFailure(): AccountCallResult.Failure =
        AccountCallResult.Failure(AccountApiFailure(0, "network_error", networkFailure = true))

    private fun invalidJsonFailure(status: Int): AccountCallResult.Failure =
        AccountCallResult.Failure(AccountApiFailure(status, "invalid_response"))

    private fun encodeForm(fields: List<Pair<String, String>>): String =
        fields.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
        }
}
