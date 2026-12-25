package jp.essential.app.feature.account

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 契約 1.0.0（`AUTH_FLOW.md` / `ANTIGRAVITY_HANDOFF.md` / `CRYPTO_SPEC.md`）準拠のセッション管理。
 * - `Mutex` 排他でトークン更新を単一処理化（同時401や期限60秒前の二重更新を完全防止）。
 * - 更新時に通信断・応答紛失した場合は古い `refresh_token` を再試行せず再認可を促す。
 * - `(origin, sub)` 単位で認証情報と Chat 鍵材料を完全分離する。
 * - ログアウトと復旧コード／バックアップ鍵の破棄を別操作として提供する。
 */
class SessionManager(
    private val api: AccountApi,
    private val tokenManager: TokenManager,
    private val config: AccountEndpointConfig,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val _authState = MutableStateFlow<AccountAuthState>(AccountAuthState.SignedOut)
    val authState: StateFlow<AccountAuthState> = _authState.asStateFlow()

    private val _chatState = MutableStateFlow<ChatAccessState>(ChatAccessState.SignedOut)
    val chatState: StateFlow<ChatAccessState> = _chatState.asStateFlow()

    private val refreshMutex = Mutex()
    private val restoreMutex = Mutex()
    private var lastChatSyncAtMs: Long = 0L
    private var rateLimitedUntilMs: Long = 0L
    private var cachedChatKeyPair: AccountCrypto.RestoredChatKeyPair? = null
    // 相手のアイコン（PNG data URL + version）をメモリキャッシュし、変更分のみ取得する。
    private val peerAvatarCache = java.util.concurrent.ConcurrentHashMap<Int, ChatAvatarPayload>()
    private var cachedChatOwnerKey: Pair<String, String>? = null

    /** システムブラウザで開く `/v1/authorize` URL と一時 PKCE 情報を生成・保存する。 */
    fun beginAuthorization(scope: String): PendingAuthorization {
        val pending = PkceHelper.createPendingAuthorization(config, scope, clockMs())
        tokenManager.savePendingAuthorization(pending)
        _authState.value = AccountAuthState.AuthorizingInBrowser(scope)
        return pending
    }

    /** App Links コールバック URL を厳格検証し、コード交換 → `/v1/me` 取得 → `(origin, sub)` 保存を実行。 */
    suspend fun handleCallbackUrl(rawUrl: String): Boolean {
        val pending = tokenManager.peekPendingAuthorization()
        if (pending == null) {
            _authState.value = AccountAuthState.Error("invalid_grant", "保留中の認可情報が見つかりません。もう一度お試しください。")
            return false
        }
        return when (val validated = AppLinkCallbackValidator.validate(rawUrl, config, pending.state)) {
            is CallbackValidationResult.Rejected -> {
                // 不正 URL・state 不一致は即破棄（保留情報は残さない）。
                tokenManager.consumePendingAuthorization()
                _authState.value = AccountAuthState.Error(
                    errorCode = validated.reason,
                    message = "認可応答の検証に失敗しました（${validated.reason}）。",
                )
                false
            }
            is CallbackValidationResult.Denied -> {
                tokenManager.consumePendingAuthorization()
                _authState.value = AccountAuthState.Error(
                    errorCode = validated.error,
                    message = AccountErrorMapper.toJapaneseMessage(validated.error, 0),
                )
                false
            }
            is CallbackValidationResult.ValidCode -> {
                val consumed = tokenManager.consumePendingAuthorization() ?: return false
                _authState.value = AccountAuthState.Authenticating("認可コードを確認中")
                when (val tokenRes = api.exchangeAuthorizationCode(validated.code, consumed.codeVerifier, consumed.redirectUri)) {
                    is AccountCallResult.Failure -> {
                        _authState.value = AccountAuthState.Error(
                            errorCode = tokenRes.error.errorCode,
                            message = tokenRes.error.userMessage,
                            retryAfterSec = tokenRes.error.retryAfterSec,
                        )
                        false
                    }
                    is AccountCallResult.Success -> {
                        val tokens = tokenRes.value
                        when (val meRes = api.getMe(tokens.accessToken)) {
                            is AccountCallResult.Failure -> {
                                // `/v1/me` が失敗した場合は中途半端なトークンを破棄する。
                                runCatching { api.revokeToken(tokens.refreshToken) }
                                applyApiError(meRes.error)
                                false
                            }
                            is AccountCallResult.Success -> {
                                val me = meRes.value
                                tokenManager.saveAccountTokensAtomic(config.normalizedOrigin, me.sub, tokens)
                                _authState.value = AccountAuthState.SignedIn(config.normalizedOrigin, me, tokens.scope)
                                updateInitialChatState(me, tokens.scope)
                                true
                            }
                        }
                    }
                }
            }
        }
    }

    /** アプリ起動時に保存済みトークンを復元（未保存ならローカル機能を妨げず即 `SignedOut`）。 */
    suspend fun restoreSession() = restoreMutex.withLock {
        val current = _authState.value
        if (current is AccountAuthState.SignedIn ||
            current is AccountAuthState.AuthorizingInBrowser ||
            current is AccountAuthState.Authenticating
        ) {
            return@withLock
        }
        val active = tokenManager.getActiveAccountKey()
        if (active == null || active.first != config.normalizedOrigin) {
            _authState.value = AccountAuthState.SignedOut
            _chatState.value = ChatAccessState.SignedOut
            return@withLock
        }
        val (origin, sub) = active
        val tokens = tokenManager.loadAccountTokens(origin, sub)
        if (tokens == null) {
            _authState.value = AccountAuthState.SignedOut
            _chatState.value = ChatAccessState.SignedOut
            return@withLock
        }
        if (tokenManager.isRefreshTokenExpired(tokens)) {
            tokenManager.clearAuthTokens(origin, sub)
            cachedChatKeyPair = null
            _authState.value = AccountAuthState.SessionExpired(sub)
            _chatState.value = ChatAccessState.SignedOut
            return@withLock
        }
        _authState.value = AccountAuthState.Authenticating("セッション確認中")
        when (val meRes = executeWithAuth { token -> api.getMe(token) }) {
            is AccountCallResult.Success -> {
                val refreshedTokens = tokenManager.loadAccountTokens(origin, sub) ?: return@withLock
                _authState.value = AccountAuthState.SignedIn(origin, meRes.value, refreshedTokens.scope)
                updateInitialChatState(meRes.value, refreshedTokens.scope)
                if (refreshedTokens.scope.split(' ').contains("chat") && meRes.value.roles.chat != AccountRole.None) {
                    syncChatDirectory(force = false)
                }
            }
            is AccountCallResult.Failure -> {
                if (meRes.error.httpStatus != 401 && meRes.error.errorCode != "invalid_grant") {
                    applyApiError(meRes.error)
                }
            }
        }
    }

    /**
     * 認証付き API を実行する。
     * - 期限 60 秒前なら `Mutex` 下で 1 回だけ更新
     * - `401 invalid_token` が返ったら `Mutex` 下で **1 回だけ** 更新してリトライ（既に別コルーチンが更新済みなら新トークンで再実行）
     * - 更新中の通信断／応答紛失時は古い `refresh_token` で再試行せず `SessionExpired` へ移行
     */
    suspend fun <T> executeWithAuth(
        call: suspend (accessToken: String) -> AccountCallResult<T>,
    ): AccountCallResult<T> {
        val active = tokenManager.getActiveAccountKey()
            ?: return expiredFailure(null)
        val (origin, sub) = active
        var tokens = tokenManager.loadAccountTokens(origin, sub)
            ?: return expiredFailure(sub)

        if (tokenManager.isAccessTokenExpiring(tokens)) {
            val refreshed = refreshLocked(origin, sub, failedAccessToken = null)
                ?: return expiredFailure(sub)
            tokens = refreshed
        }

        val usedAccessToken = tokens.accessToken
        val first = call(usedAccessToken)
        if (first is AccountCallResult.Success) return first
        val firstErr = (first as AccountCallResult.Failure).error
        if (firstErr.httpStatus == 401 && firstErr.errorCode == "invalid_token") {
            val refreshed = refreshLocked(origin, sub, failedAccessToken = usedAccessToken)
                ?: return first
            return call(refreshed.accessToken)
        }
        return first
    }

    private suspend fun refreshLocked(
        origin: String,
        sub: String,
        failedAccessToken: String?,
    ): AccountTokenBundle? = refreshMutex.withLock {
        val latest = tokenManager.loadAccountTokens(origin, sub)
        if (latest == null) {
            _authState.value = AccountAuthState.SessionExpired(sub)
            _chatState.value = ChatAccessState.SignedOut
            return@withLock null
        }
        // 別コルーチンが既に更新済みなら同じ refresh_token を再利用せず新アクセストークンを返す。
        if (failedAccessToken != null && latest.accessToken != failedAccessToken && !tokenManager.isAccessTokenExpiring(latest)) {
            return@withLock latest
        }
        if (tokenManager.isRefreshTokenExpired(latest)) {
            expireLocalSession(origin, sub)
            return@withLock null
        }
        return@withLock when (val res = api.refreshToken(latest.refreshToken)) {
            is AccountCallResult.Success -> {
                val updated = res.value
                // 新しいペアを不可分に保存してから待機処理を再開する。
                tokenManager.saveAccountTokensAtomic(origin, sub, updated)
                val current = _authState.value
                if (current is AccountAuthState.SignedIn) {
                    _authState.value = current.copy(scope = updated.scope)
                }
                updated
            }
            is AccountCallResult.Failure -> {
                // 応答紛失・通信断・invalid_grant のいずれも古い refresh_token を再試行せず再認可を促す。
                expireLocalSession(origin, sub)
                null
            }
        }
    }

    private fun expireLocalSession(origin: String, sub: String) {
        tokenManager.clearAuthTokens(origin, sub)
        cachedChatKeyPair = null
        cachedChatOwnerKey = null
        _authState.value = AccountAuthState.SessionExpired(sub)
        _chatState.value = ChatAccessState.SignedOut
    }

    /** プロフィール更新（`display_name` と `avatar` の両方を送って置換）。 */
    suspend fun updateProfile(displayName: String, avatarDataUrl: String?): AccountCallResult<AccountMe> {
        val result = executeWithAuth { token -> api.updateProfile(token, displayName, avatarDataUrl) }
        if (result is AccountCallResult.Success) {
            val current = _authState.value
            if (current is AccountAuthState.SignedIn) {
                _authState.value = current.copy(me = result.value)
            }
        } else if (result is AccountCallResult.Failure) {
            if (result.error.httpStatus == 403) {
                _authState.value = AccountAuthState.Suspended(result.error.userMessage)
            }
        }
        return result
    }

    /** `POST /v1/login-alerts` で現在の端末に届いた新規ログイン通知1件を確認済みにする（端末解除とは別操作）。 */
    suspend fun acknowledgeLoginAlert(sourceDeviceId: Int): AccountCallResult<Unit> {
        val result = executeWithAuth { token -> api.acknowledgeLoginAlert(token, sourceDeviceId) }
        if (result is AccountCallResult.Success) {
            val current = _authState.value
            if (current is AccountAuthState.SignedIn) {
                _authState.value = current.copy(
                    me = current.me.copy(
                        loginAlerts = current.me.loginAlerts.filterNot { it.source == sourceDeviceId },
                    ),
                )
            }
        }
        return result
    }

    /** アプリ内から二段階認証（TOTP）を有効化する。 */
    suspend fun enableTwoFactor(seedBase32: String, otp: String): AccountCallResult<AccountMe> {
        val result = executeWithAuth { token -> api.enableTwoFactor(token, seedBase32, otp) }
        if (result is AccountCallResult.Success) {
            val current = _authState.value
            if (current is AccountAuthState.SignedIn) {
                _authState.value = current.copy(me = result.value)
            }
        }
        return result
    }

    /** アプリ内から二段階認証（TOTP）を無効化する。 */
    suspend fun disableTwoFactor(otp: String): AccountCallResult<AccountMe> {
        val result = executeWithAuth { token -> api.disableTwoFactor(token, otp) }
        if (result is AccountCallResult.Success) {
            val current = _authState.value
            if (current is AccountAuthState.SignedIn) {
                _authState.value = current.copy(me = result.value)
            }
        }
        return result
    }

    /** アプリ内から Web ログイン用パスワードを発行または無効化する。 */
    suspend fun setPassword(passwordHexOrNull: String?): AccountCallResult<AccountMe> {
        val result = executeWithAuth { token -> api.setPassword(token, passwordHexOrNull) }
        if (result is AccountCallResult.Success) {
            val current = _authState.value
            if (current is AccountAuthState.SignedIn) {
                _authState.value = current.copy(me = result.value)
            }
        }
        return result
    }

    /** Web 版の QR / ワンタップログイン要求を承認する。 */
    suspend fun approveWebLogin(ticket: String): AccountCallResult<Unit> =
        executeWithAuth { token -> api.approveWebLogin(token, ticket) }

    /** この端末をログアウト（`POST /v1/logout` + `POST /v1/revoke` 試行後にローカル認証情報のみ削除）。 */
    suspend fun logoutCurrentDevice() {
        val active = tokenManager.getActiveAccountKey() ?: run {
            _authState.value = AccountAuthState.SignedOut
            _chatState.value = ChatAccessState.SignedOut
            return
        }
        val (origin, sub) = active
        val tokens = tokenManager.loadAccountTokens(origin, sub)
        val currentDeviceId = (_authState.value as? AccountAuthState.SignedIn)?.me?.deviceId
        if (tokens != null) {
            if (currentDeviceId != null) {
                runCatching { api.logoutDevice(tokens.accessToken, currentDeviceId) }
            }
            runCatching { api.revokeToken(tokens.refreshToken) }
        }
        // ログアウトでは復旧済み Chat 秘密鍵は破棄しない（別操作として提供）。
        tokenManager.clearAuthTokens(origin, sub)
        cachedChatKeyPair = null
        cachedChatOwnerKey = null
        peerAvatarCache.clear()
        _authState.value = AccountAuthState.SignedOut
        _chatState.value = ChatAccessState.SignedOut
    }

    /** 他端末を個別解除（現在端末ならローカル認証情報も削除）。 */
    suspend fun revokeDevice(deviceId: Int): AccountCallResult<Unit> {
        val currentDeviceId = (_authState.value as? AccountAuthState.SignedIn)?.me?.deviceId
        val result = executeWithAuth { token -> api.logoutDevice(token, deviceId) }
        if (result is AccountCallResult.Success) {
            if (deviceId == currentDeviceId) {
                tokenManager.getActiveAccountKey()?.let { (o, s) -> tokenManager.clearAuthTokens(o, s) }
                cachedChatKeyPair = null
                cachedChatOwnerKey = null
                peerAvatarCache.clear()
                _authState.value = AccountAuthState.SignedOut
                _chatState.value = ChatAccessState.SignedOut
            } else {
                refreshMeIfSignedIn()
            }
        }
        return result
    }

    /** 全端末を解除（Web SSO と Android の両方を解除し、ローカル認証情報を削除）。 */
    suspend fun logoutAllDevices(): AccountCallResult<Unit> {
        val result = executeWithAuth { token -> api.logoutAll(token) }
        tokenManager.getActiveAccountKey()?.let { (o, s) -> tokenManager.clearAuthTokens(o, s) }
        cachedChatKeyPair = null
        cachedChatOwnerKey = null
        peerAvatarCache.clear()
        _authState.value = AccountAuthState.SignedOut
        _chatState.value = ChatAccessState.SignedOut
        return result
    }

    /** 別操作：端末に保存された Chat 復旧鍵材料（秘密 JWK）を破棄する。 */
    fun wipeStoredChatKey() {
        tokenManager.getActiveAccountKey()?.let { (origin, sub) ->
            tokenManager.clearChatKeyMaterial(origin, sub)
        }
        cachedChatKeyPair = null
        cachedChatOwnerKey = null
        val signedIn = _authState.value as? AccountAuthState.SignedIn ?: return
        updateInitialChatState(signedIn.me, signedIn.scope)
    }

    /** `/v1/me` を再取得して端末一覧・権限を同期する。 */
    suspend fun refreshMeIfSignedIn(): AccountCallResult<AccountMe> {
        val result = executeWithAuth { token -> api.getMe(token) }
        if (result is AccountCallResult.Success) {
            val active = tokenManager.getActiveAccountKey() ?: return result
            val tokens = tokenManager.loadAccountTokens(active.first, active.second)
            _authState.value = AccountAuthState.SignedIn(active.first, result.value, tokens?.scope ?: AccountScopes.ACCOUNT)
            updateInitialChatState(result.value, tokens?.scope ?: AccountScopes.ACCOUNT)
        }
        return result
    }

    /**
     * `POST /v1/chat {"op":"sync","to":0}` を実行し、Chat 権限・鍵未作成・鍵未復元・利用可能を厳密判定する。
     * `force = false` の定期同期時は最短 60 秒間隔を守り、`429` 中は停止する。
     */
    suspend fun syncChatDirectory(force: Boolean = false): AccountCallResult<ChatSyncResponse>? {
        val signedIn = _authState.value as? AccountAuthState.SignedIn ?: run {
            _chatState.value = ChatAccessState.SignedOut
            return null
        }
        if (!signedIn.hasChatScope) {
            _chatState.value = ChatAccessState.NoChatScope
            return null
        }
        if (!signedIn.hasChatRole) {
            _chatState.value = ChatAccessState.NoChatRole
            return null
        }
        val now = clockMs()
        if (now < rateLimitedUntilMs) return null
        if (!force && lastChatSyncAtMs > 0L && now - lastChatSyncAtMs < MIN_CHAT_SYNC_INTERVAL_MS) {
            return null
        }
        lastChatSyncAtMs = now

        val knownPictures = peerAvatarCache.entries.associate { it.key to it.value.version }
        val result = executeWithAuth { token -> api.chatSync(token, 0, knownPictures = knownPictures) }
        when (result) {
            is AccountCallResult.Failure -> {
                val err = result.error
                when {
                    err.httpStatus == 403 -> _chatState.value = ChatAccessState.KeyNotCreated
                    err.httpStatus == 429 -> {
                        val waitSec = err.retryAfterSec ?: 60L
                        rateLimitedUntilMs = clockMs() + waitSec * 1000L
                        _chatState.value = ChatAccessState.RateLimited(err.userMessage, err.retryAfterSec)
                    }
                    else -> _chatState.value = ChatAccessState.Error(err.errorCode, err.userMessage)
                }
            }
            is AccountCallResult.Success -> {
                val sync = result.value
                sync.images.forEach { (id, payload) -> peerAvatarCache[id] = payload }
                val usersWithAvatars = sync.users.map { user ->
                    val cached = peerAvatarCache[user.id]
                    if (cached != null) user.copy(avatarDataUrl = cached.avatarDataUrl) else user
                }
                val restored = ensureChatKeyLoaded(signedIn.origin, signedIn.me.sub, sync.myPubBase64)
                _chatState.value = if (restored == null) {
                    ChatAccessState.KeyNotRestored(sync.myId, sync.myPubBase64, sync.myBackupBase64)
                } else {
                    ChatAccessState.Ready(sync.myId, sync.myPubBase64, usersWithAvatars, sync.blocked)
                }
            }
        }
        return result
    }

    /** 復旧コード（端末内のみ）で P-256 秘密鍵を復元・検証し、成功時のみ Keystore へ保存する。 */
    fun restoreChatKeyWithRecoveryCode(
        pubBase64: String,
        backupBase64: String,
        recoveryCodeBase64: String,
    ): Result<AccountCrypto.RestoredChatKeyPair> = runCatching {
        val signedIn = _authState.value as? AccountAuthState.SignedIn
            ?: error("先に Essential Account へサインインしてください。")
        val restored = AccountCrypto.restoreKeyPairFromBackup(pubBase64, backupBase64, recoveryCodeBase64)
        val jwkJson = AccountCrypto.exportPrivateJwkJson(restored.privateKey, restored.publicKey)
        tokenManager.saveChatPrivateJwk(signedIn.origin, signedIn.me.sub, pubBase64, jwkJson)
        cachedChatKeyPair = restored
        cachedChatOwnerKey = signedIn.origin to signedIn.me.sub
        val current = _chatState.value
        if (current is ChatAccessState.KeyNotRestored) {
            _chatState.value = ChatAccessState.Ready(current.myNumericId, pubBase64, emptyList())
        }
        restored
    }

    /**
     * バックグラウンド通知専用の省電力 1 リクエスト同期。
     * `/v1/me` を経由せず `/v1/chat` だけを 1 回だけ照会し、無線起床時間と通信量を半減させる。
     */
    suspend fun checkChatUnreadBackground(): List<ChatPeerInfo>? {
        val active = tokenManager.getActiveAccountKey() ?: return null
        if (active.first != config.normalizedOrigin) return null
        val tokens = tokenManager.loadAccountTokens(active.first, active.second) ?: return null
        if (!tokens.scope.split(' ').contains("chat")) return null
        if (tokenManager.isRefreshTokenExpired(tokens)) return null
        val now = clockMs()
        if (now < rateLimitedUntilMs) return null
        if (lastChatSyncAtMs > 0L && now - lastChatSyncAtMs < MIN_CHAT_SYNC_INTERVAL_MS) return null
        lastChatSyncAtMs = now

        return when (val result = executeWithAuth { token -> api.chatSync(token, 0) }) {
            is AccountCallResult.Success -> result.value.users
            is AccountCallResult.Failure -> {
                if (result.error.httpStatus == 429) {
                    val waitSec = result.error.retryAfterSec ?: 60L
                    rateLimitedUntilMs = clockMs() + waitSec * 1000L
                }
                null
            }
        }
    }

    /** 相手をブロックし、成功後に `sync(to=0)` で一覧を再取得する（1.4.0）。 */
    suspend fun blockPeer(targetNumericId: Int): AccountCallResult<Unit> {
        val result = executeWithAuth { token -> api.chatBlock(token, targetNumericId) }
        if (result is AccountCallResult.Success) {
            syncChatDirectory(force = true)
        }
        return result
    }

    /** ブロックを解除し、成功後に `sync(to=0)` で一覧を再取得する（1.4.0）。 */
    suspend fun unblockPeer(targetNumericId: Int): AccountCallResult<Unit> {
        val result = executeWithAuth { token -> api.chatUnblock(token, targetNumericId) }
        if (result is AccountCallResult.Success) {
            syncChatDirectory(force = true)
        }
        return result
    }

    /** フレンドリンク / QR 用の使い捨てコードを発行する（1.6.0）。 */
    suspend fun createFriendLink(): AccountCallResult<Pair<String, Long>> =
        executeWithAuth { token -> api.chatFriendLink(token) }

    /** フレンドリンクのコードで相手を追加し、成功後に `sync(to=0)` で一覧を再取得する（1.6.0）。 */
    suspend fun addFriendByCode(code: String): AccountCallResult<String> {
        val result = executeWithAuth { token -> api.chatFriendAdd(token, code) }
        if (result is AccountCallResult.Success) {
            syncChatDirectory(force = true)
        }
        return result
    }

    /** DM テキストを暗号化して送信する（鍵変更検知時は送信停止、`reply` は内側 JSON のみ）。 */
    suspend fun sendEncryptedDm(
        myNumericId: Int,
        peer: ChatPeerInfo,
        text: String,
        reply: ChatReplyReference? = null,
    ): AccountCallResult<Unit> {
        val signedIn = _authState.value as? AccountAuthState.SignedIn
            ?: return expiredFailure(null)
        val keyPair = ensureChatKeyLoaded(signedIn.origin, signedIn.me.sub, (_chatState.value as? ChatAccessState.Ready)?.myPubBase64.orEmpty())
            ?: return AccountCallResult.Failure(AccountApiFailure(0, "key_not_restored"))

        // 相手公開鍵の変更を検知したら送信を停止する（CRYPTO_SPEC.md）。
        val pinned = tokenManager.loadPinnedPeerPub(signedIn.origin, signedIn.me.sub, peer.id)
        if (pinned != null && pinned != peer.pubBase64) {
            return AccountCallResult.Failure(AccountApiFailure(409, "peer_key_changed"))
        }
        tokenManager.savePinnedPeerPub(signedIn.origin, signedIn.me.sub, peer.id, peer.pubBase64)

        val peerPub = AccountCrypto.decodeUncompressedP256PublicKey(peer.pubBase64)
        val dmKey = AccountCrypto.deriveDmAesKey(keyPair.privateKey, peerPub)
        val bodyBase64 = AccountCrypto.encryptDmText(dmKey, myNumericId, peer.id, text, reply)
        return executeWithAuth { token -> api.chatSend(token, peer.id, bodyBase64) }
    }

    /** 添付ファイル（写真・動画・一般ファイル）を 2MB チャンクごとに E2EE 暗号化して送信する。 */
    suspend fun sendEncryptedAttachment(
        myNumericId: Int,
        peer: ChatPeerInfo,
        fileName: String,
        plainBytes: ByteArray,
        reply: ChatReplyReference? = null,
        onProgress: (Float) -> Unit = {},
    ): AccountCallResult<Unit> {
        if (plainBytes.isEmpty()) return AccountCallResult.Failure(AccountApiFailure(400, "invalid_request"))
        val signedIn = _authState.value as? AccountAuthState.SignedIn
            ?: return expiredFailure(null)
        val keyPair = ensureChatKeyLoaded(signedIn.origin, signedIn.me.sub, (_chatState.value as? ChatAccessState.Ready)?.myPubBase64.orEmpty())
            ?: return AccountCallResult.Failure(AccountApiFailure(0, "key_not_restored"))

        val pinned = tokenManager.loadPinnedPeerPub(signedIn.origin, signedIn.me.sub, peer.id)
        if (pinned != null && pinned != peer.pubBase64) {
            return AccountCallResult.Failure(AccountApiFailure(409, "peer_key_changed"))
        }
        tokenManager.savePinnedPeerPub(signedIn.origin, signedIn.me.sub, peer.id, peer.pubBase64)

        val requestIdBytes = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val requestIdHex = requestIdBytes.joinToString("") { "%02x".format(it) }
        val reserve = executeWithAuth { token ->
            api.chatUploadReserve(token, peer.id, plainBytes.size.toLong(), requestIdHex)
        }
        if (reserve is AccountCallResult.Failure) return reserve
        val fileId = (reserve as AccountCallResult.Success).value

        val secretB64 = AccountCrypto.generateAttachmentSecretBase64()
        val chunkSize = AccountCrypto.ATTACHMENT_CHUNK_PLAIN_BYTES
        val chunkCount = ((plainBytes.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
        for (index in 0 until chunkCount) {
            val from = index * chunkSize
            val toIdx = minOf(from + chunkSize, plainBytes.size)
            val slice = plainBytes.copyOfRange(from, toIdx)
            val encryptedChunk = AccountCrypto.encryptAttachmentChunk(secretB64, fileId, index, slice)
            val partRes = executeWithAuth { token ->
                api.chatUploadChunk(token, fileId, index, encryptedChunk)
            }
            if (partRes is AccountCallResult.Failure) return partRes
            onProgress((index + 1).toFloat() / (chunkCount + 1).toFloat())
        }

        val peerPub = AccountCrypto.decodeUncompressedP256PublicKey(peer.pubBase64)
        val dmKey = AccountCrypto.deriveDmAesKey(keyPair.privateKey, peerPub)
        val metaBody = AccountCrypto.encryptAttachmentMessage(
            dmKey32 = dmKey,
            senderNumericId = myNumericId,
            receiverNumericId = peer.id,
            fileId = fileId,
            fileName = fileName,
            sizeBytes = plainBytes.size.toLong(),
            secretBase64 = secretB64,
            reply = reply,
        )
        val sendRes = executeWithAuth { token -> api.chatSend(token, peer.id, metaBody, fileId) }
        if (sendRes is AccountCallResult.Success) onProgress(1f)
        return sendRes
    }

    /** 履歴ページ付きの復号済み DM 取得結果（1.2.0 / 1.4.0）。 */
    data class DecryptedChatPage(
        val messages: List<Pair<ChatEncryptedMessage, DecryptedChatPayload?>>,
        val page: ChatPageInfo?,
        val users: List<ChatPeerInfo>,
        val blocked: List<BlockedPeerInfo>,
    )

    /** 相手とのメッセージ一覧を取得して端末内で復号する（`history`・`before`・`from` 対応、ID昇順）。 */
    suspend fun syncAndDecryptPeerPage(
        peer: ChatPeerInfo,
        history: Boolean = true,
        beforeId: Long? = null,
        fromId: Long? = null,
    ): AccountCallResult<DecryptedChatPage> {
        val signedIn = _authState.value as? AccountAuthState.SignedIn
            ?: return expiredFailure(null)
        val res = executeWithAuth { token -> api.chatSync(token, peer.id, history, beforeId, fromId) }
        if (res is AccountCallResult.Failure) {
            if (res.error.httpStatus == 429) {
                rateLimitedUntilMs = clockMs() + (res.error.retryAfterSec ?: 60L) * 1000L
                _chatState.value = ChatAccessState.RateLimited(res.error.userMessage, res.error.retryAfterSec)
            }
            return res
        }
        val sync = (res as AccountCallResult.Success).value
        val keyPair = ensureChatKeyLoaded(signedIn.origin, signedIn.me.sub, sync.myPubBase64)
            ?: return AccountCallResult.Failure(AccountApiFailure(0, "key_not_restored"))
        val peerPub = AccountCrypto.decodeUncompressedP256PublicKey(peer.pubBase64)
        val dmKey = AccountCrypto.deriveDmAesKey(keyPair.privateKey, peerPub)
        val decrypted = sync.messages
            .sortedBy { it.id }
            .map { msg ->
                val payload = runCatching {
                    AccountCrypto.decryptDmMessage(dmKey, msg.senderId, msg.receiverId, msg.fileId, msg.bodyBase64)
                }.getOrNull() // タグ不一致等は null とし、表示しない
                msg to payload
            }
        return AccountCallResult.Success(DecryptedChatPage(decrypted, sync.page, sync.users, sync.blocked))
    }

    /** ローカル検索結果（1.3.0: 検索語は送信・記録しない、`read` は送らない）。 */
    data class LocalSearchResult(
        val matches: List<Pair<ChatEncryptedMessage, DecryptedChatPayload>>,
        val nextBeforeId: Long?,
        val hasMore: Boolean,
    )

    /** 1 回最大 5 ページを走査し、最初に一致したページで停止するローカル NFKC 部分一致検索。 */
    suspend fun searchPeerHistoryLocal(
        peer: ChatPeerInfo,
        query: String,
        startBeforeId: Long? = null,
    ): AccountCallResult<LocalSearchResult> {
        val needle = AccountCrypto.normalizeForSearch(query.trim())
        if (needle.isEmpty()) {
            return AccountCallResult.Success(LocalSearchResult(emptyList(), null, false))
        }
        var cursorBefore = startBeforeId
        repeat(5) {
            val pageRes = syncAndDecryptPeerPage(peer, history = true, beforeId = cursorBefore, fromId = null)
            if (pageRes is AccountCallResult.Failure) return pageRes
            val page = (pageRes as AccountCallResult.Success).value
            val hits = page.messages.mapNotNull { (meta, payload) ->
                val nonNull = payload ?: return@mapNotNull null
                val targetText = when (nonNull) {
                    is DecryptedChatPayload.Text -> nonNull.text
                    is DecryptedChatPayload.AttachmentMeta -> nonNull.sanitizedName
                }
                if (AccountCrypto.normalizeForSearch(targetText).contains(needle)) meta to nonNull else null
            }
            val minId = page.messages.minOfOrNull { it.first.id.toLong() }
            val hasOlder = page.page?.older == true && minId != null
            if (hits.isNotEmpty()) {
                return AccountCallResult.Success(LocalSearchResult(hits, if (hasOlder) minId else null, hasOlder))
            }
            if (!hasOlder) {
                return AccountCallResult.Success(LocalSearchResult(emptyList(), null, false))
            }
            cursorBefore = minId
        }
        return AccountCallResult.Success(LocalSearchResult(emptyList(), cursorBefore, cursorBefore != null))
    }

    /** 相手とのメッセージ一覧を取得して端末内で復号する（従来互換ショートカット）。 */
    suspend fun syncAndDecryptPeerMessages(
        peer: ChatPeerInfo,
    ): AccountCallResult<List<Pair<ChatEncryptedMessage, DecryptedChatPayload?>>> =
        when (val res = syncAndDecryptPeerPage(peer, history = true)) {
            is AccountCallResult.Success -> AccountCallResult.Success(res.value.messages)
            is AccountCallResult.Failure -> res
        }

    /** 既読通知（`op=read`）。 */
    suspend fun markChatRead(peerNumericId: Int, upToMessageId: Int): AccountCallResult<Unit> =
        executeWithAuth { token -> api.chatRead(token, peerNumericId, upToMessageId) }

    /** 自分の送信取消（`op=remove`）。 */
    suspend fun removeOwnChatMessage(messageId: Int): AccountCallResult<Unit> =
        executeWithAuth { token -> api.chatRemove(token, messageId) }

    /** 添付ファイルを全チャンク認証復号して返す（1 片でもタグ失敗ならエラーで破棄）。 */
    suspend fun downloadAndDecryptAttachment(
        fileId: String,
        meta: DecryptedChatPayload.AttachmentMeta,
    ): AccountCallResult<ByteArray> {
        val chunkCount = ((meta.sizeBytes + AccountCrypto.ATTACHMENT_CHUNK_PLAIN_BYTES - 1) / AccountCrypto.ATTACHMENT_CHUNK_PLAIN_BYTES)
            .toInt()
            .coerceAtLeast(1)
        val output = java.io.ByteArrayOutputStream()
        for (index in 0 until chunkCount) {
            when (val chunkRes = executeWithAuth { token -> api.chatDownloadChunk(token, fileId, index) }) {
                is AccountCallResult.Failure -> return chunkRes
                is AccountCallResult.Success -> {
                    val plain = runCatching {
                        AccountCrypto.decryptAttachmentChunk(meta.secretBase64, fileId, index, chunkRes.value)
                    }.getOrElse {
                        return AccountCallResult.Failure(AccountApiFailure(0, "attachment_auth_failed"))
                    }
                    output.write(plain)
                }
            }
        }
        return AccountCallResult.Success(output.toByteArray())
    }

    /** キャンセル（ブラウザ確認中やエラー画面から未認証へ復帰）。 */
    fun cancelPendingAuthorization() {
        tokenManager.consumePendingAuthorization()
        if (_authState.value !is AccountAuthState.SignedIn) {
            _authState.value = AccountAuthState.SignedOut
        }
    }

    private fun ensureChatKeyLoaded(
        origin: String,
        sub: String,
        expectedPubBase64: String,
    ): AccountCrypto.RestoredChatKeyPair? {
        val owner = origin to sub
        val cached = cachedChatKeyPair
        if (cached != null && cachedChatOwnerKey == owner && (expectedPubBase64.isEmpty() || cached.pubBase64 == expectedPubBase64)) {
            return cached
        }
        val stored = tokenManager.loadChatKeyMaterial(origin, sub) ?: return null
        val (storedPub, storedJwk) = stored
        if (expectedPubBase64.isNotEmpty() && storedPub != expectedPubBase64) return null
        val jwk = EssentialAccountJson.parseObjectOrNull(storedJwk) ?: return null
        val dHex = runCatching { AccountCrypto.decodeBase64UrlNoPad(jwk["d"] as? String ?: return null) }.getOrNull() ?: return null
        val pubKey = runCatching { AccountCrypto.decodeUncompressedP256PublicKey(storedPub) }.getOrNull() ?: return null
        val kf = java.security.KeyFactory.getInstance("EC")
        val params = pubKey.params
        val privSpec = java.security.spec.ECPrivateKeySpec(java.math.BigInteger(1, dHex), params)
        val privKey = kf.generatePrivate(privSpec) as java.security.interfaces.ECPrivateKey
        return AccountCrypto.RestoredChatKeyPair(privKey, pubKey, storedPub).also {
            cachedChatKeyPair = it
            cachedChatOwnerKey = owner
        }
    }

    private fun updateInitialChatState(me: AccountMe, scope: String) {
        _chatState.value = when {
            !scope.split(' ').contains("chat") -> ChatAccessState.NoChatScope
            me.roles.chat == AccountRole.None -> ChatAccessState.NoChatRole
            else -> _chatState.value.takeIf { it is ChatAccessState.Ready || it is ChatAccessState.KeyNotRestored }
                ?: ChatAccessState.KeyNotCreated
        }
    }

    private fun applyApiError(error: AccountApiFailure) {
        _authState.value = when {
            error.httpStatus == 403 -> AccountAuthState.Suspended(error.userMessage)
            error.httpStatus == 401 -> AccountAuthState.SessionExpired(tokenManager.getActiveAccountKey()?.second)
            else -> AccountAuthState.Error(error.errorCode, error.userMessage, error.retryAfterSec)
        }
    }

    private fun expiredFailure(sub: String?): AccountCallResult.Failure {
        _authState.value = AccountAuthState.SessionExpired(sub)
        _chatState.value = ChatAccessState.SignedOut
        return AccountCallResult.Failure(AccountApiFailure(401, "invalid_token"))
    }

    companion object {
        /** `ANTIGRAVITY_HANDOFF.md`: フォアグラウンド定期同期は最短 60 秒間隔。 */
        const val MIN_CHAT_SYNC_INTERVAL_MS = 60_000L
    }
}
