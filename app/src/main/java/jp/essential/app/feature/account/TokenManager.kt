package jp.essential.app.feature.account

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * `(origin, sub)` を主キーにアカウント別の認証情報と Chat 秘密鍵を分離保護する。
 * - `AUTH_FLOW.md`: 更新時は新ペアを不可分保存し、ログアウト時は認証情報を削除する。
 * - `ANTIGRAVITY_HANDOFF.md`: ログアウトと復旧コード／バックアップ鍵の破棄は別の操作として扱う。
 * - パスワード平文は一切受け取らず保存しない。ログ出力もしない。
 */
class TokenManager(
    private val secureStorage: SecureStorage,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    /** 現在のアクティブアカウント `(origin, sub)` を取得する。 */
    fun getActiveAccountKey(): Pair<String, String>? {
        val origin = secureStorage.getString(KEY_ACTIVE_ORIGIN) ?: return null
        val sub = secureStorage.getString(KEY_ACTIVE_SUB) ?: return null
        if (origin.isBlank() || sub.isBlank()) return null
        return origin to sub
    }

    /** トークンペアを単一 JSON エントリへ不可分に保存し、アクティブ `(origin, sub)` を更新する。 */
    @Synchronized
    fun saveAccountTokensAtomic(origin: String, sub: String, tokens: AccountTokenBundle) {
        val slot = slotPrefix(origin, sub)
        val payload = EssentialAccountJson.stringify(
            mapOf(
                "access_token" to tokens.accessToken,
                "refresh_token" to tokens.refreshToken,
                "token_type" to tokens.tokenType,
                "expires_in" to tokens.expiresInSec,
                "refresh_expires_in" to tokens.refreshExpiresInSec,
                "scope" to tokens.scope,
                "access_expires_at" to tokens.accessTokenExpiresAtMs,
                "refresh_expires_at" to tokens.refreshTokenExpiresAtMs,
            ),
        )
        secureStorage.putString("${slot}tokens", payload)
        secureStorage.putString(KEY_ACTIVE_ORIGIN, origin)
        secureStorage.putString(KEY_ACTIVE_SUB, sub)
    }

    /** 指定 `(origin, sub)` のトークンペアを読み込む。 */
    @Synchronized
    fun loadAccountTokens(origin: String, sub: String): AccountTokenBundle? {
        val raw = secureStorage.getString("${slotPrefix(origin, sub)}tokens") ?: return null
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return null
        val access = obj["access_token"] as? String ?: return null
        val refresh = obj["refresh_token"] as? String ?: return null
        val tokenType = obj["token_type"] as? String ?: "Bearer"
        val expiresIn = (obj["expires_in"] as? Number)?.toLong() ?: return null
        val refreshExpiresIn = (obj["refresh_expires_in"] as? Number)?.toLong() ?: return null
        val scope = obj["scope"] as? String ?: return null
        val accessExpiresAt = (obj["access_expires_at"] as? Number)?.toLong() ?: return null
        val refreshExpiresAt = (obj["refresh_expires_at"] as? Number)?.toLong() ?: return null
        return AccountTokenBundle(
            accessToken = access,
            refreshToken = refresh,
            tokenType = tokenType,
            expiresInSec = expiresIn,
            refreshExpiresInSec = refreshExpiresIn,
            scope = scope,
            accessTokenExpiresAtMs = accessExpiresAt,
            refreshTokenExpiresAtMs = refreshExpiresAt,
        )
    }

    /** 期限の 60 秒前（既定）から更新対象とみなす。 */
    fun isAccessTokenExpiring(tokens: AccountTokenBundle, skewMs: Long = DEFAULT_REFRESH_SKEW_MS): Boolean =
        clockMs() + skewMs >= tokens.accessTokenExpiresAtMs

    fun isRefreshTokenExpired(tokens: AccountTokenBundle): Boolean =
        clockMs() >= tokens.refreshTokenExpiresAtMs

    /** PKCE 認可開始時の一時情報を短時間だけ保護保存する。 */
    @Synchronized
    fun savePendingAuthorization(pending: PendingAuthorization) {
        val payload = EssentialAccountJson.stringify(
            mapOf(
                "redirect_uri" to pending.redirectUri,
                "scope" to pending.scope,
                "code_verifier" to pending.codeVerifier,
                "state" to pending.state,
                "created_at" to pending.createdAtMs,
            ),
        )
        secureStorage.putString(KEY_PENDING_AUTH, payload)
    }

    /** 保留中認可情報を取り出し、同時に削除する（再利用防止）。期限切れ時は `null`。 */
    @Synchronized
    fun consumePendingAuthorization(maxAgeMs: Long = PENDING_AUTH_MAX_AGE_MS): PendingAuthorization? {
        val raw = secureStorage.getString(KEY_PENDING_AUTH)
        secureStorage.remove(KEY_PENDING_AUTH)
        if (raw.isNullOrBlank()) return null
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return null
        val redirectUri = obj["redirect_uri"] as? String ?: return null
        val scope = obj["scope"] as? String ?: return null
        val verifier = obj["code_verifier"] as? String ?: return null
        val state = obj["state"] as? String ?: return null
        val createdAt = (obj["created_at"] as? Number)?.toLong() ?: return null
        if (clockMs() - createdAt > maxAgeMs) return null
        return PendingAuthorization(
            authorizeUrl = "",
            redirectUri = redirectUri,
            scope = scope,
            codeVerifier = verifier,
            codeChallenge = "",
            state = state,
            createdAtMs = createdAt,
        )
    }

    /** 保留中の認可情報のみを参照する（state検証前の確認用、状態は消費しない）。 */
    @Synchronized
    fun peekPendingAuthorization(): PendingAuthorization? {
        val raw = secureStorage.getString(KEY_PENDING_AUTH) ?: return null
        val obj = EssentialAccountJson.parseObjectOrNull(raw) ?: return null
        val createdAt = (obj["created_at"] as? Number)?.toLong() ?: return null
        if (clockMs() - createdAt > PENDING_AUTH_MAX_AGE_MS) {
            secureStorage.remove(KEY_PENDING_AUTH)
            return null
        }
        return PendingAuthorization(
            authorizeUrl = "",
            redirectUri = obj["redirect_uri"] as? String ?: return null,
            scope = obj["scope"] as? String ?: return null,
            codeVerifier = obj["code_verifier"] as? String ?: return null,
            codeChallenge = "",
            state = obj["state"] as? String ?: return null,
            createdAtMs = createdAt,
        )
    }

    /** ログアウト時：対象 `(origin, sub)` の認証トークンとアクティブ印のみを削除（復旧鍵は別管理）。 */
    @Synchronized
    fun clearAuthTokens(origin: String, sub: String) {
        secureStorage.remove("${slotPrefix(origin, sub)}tokens")
        secureStorage.remove(KEY_PENDING_AUTH)
        if (secureStorage.getString(KEY_ACTIVE_ORIGIN) == origin &&
            secureStorage.getString(KEY_ACTIVE_SUB) == sub
        ) {
            secureStorage.remove(KEY_ACTIVE_ORIGIN)
            secureStorage.remove(KEY_ACTIVE_SUB)
        }
    }

    /** 指定 `(origin, sub)` の復旧済み Chat 秘密 JWK を保護保存する（ログ・送信禁止）。 */
    @Synchronized
    fun saveChatPrivateJwk(origin: String, sub: String, pubBase64: String, privateJwkJson: String) {
        val slot = slotPrefix(origin, sub)
        secureStorage.putString("${slot}chat_pub", pubBase64)
        secureStorage.putString("${slot}chat_jwk", privateJwkJson)
    }

    /** 指定 `(origin, sub)` の保存済み Chat 秘密 JWK と公開鍵を読み込む。 */
    @Synchronized
    fun loadChatKeyMaterial(origin: String, sub: String): Pair<String, String>? {
        val slot = slotPrefix(origin, sub)
        val pub = secureStorage.getString("${slot}chat_pub") ?: return null
        val jwk = secureStorage.getString("${slot}chat_jwk") ?: return null
        return pub to jwk
    }

    /** 相手公開鍵のピン留め値を保存する（鍵変更検知用）。 */
    @Synchronized
    fun savePinnedPeerPub(origin: String, sub: String, peerNumericId: Int, pubBase64: String) {
        secureStorage.putString("${slotPrefix(origin, sub)}peer_pub_$peerNumericId", pubBase64)
    }

    fun loadPinnedPeerPub(origin: String, sub: String, peerNumericId: Int): String? =
        secureStorage.getString("${slotPrefix(origin, sub)}peer_pub_$peerNumericId")

    /**
     * 明示的な別操作として、端末に保存された Chat 復旧鍵材料（秘密 JWK）のみを破棄する。
     */
    @Synchronized
    fun clearChatKeyMaterial(origin: String, sub: String) {
        val slot = slotPrefix(origin, sub)
        secureStorage.remove("${slot}chat_pub")
        secureStorage.remove("${slot}chat_jwk")
    }

    private fun slotPrefix(origin: String, sub: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$origin\n$sub".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return "acct_${digest}_"
    }

    companion object {
        const val DEFAULT_REFRESH_SKEW_MS = 60_000L
        const val PENDING_AUTH_MAX_AGE_MS = 10 * 60_000L
        private const val KEY_ACTIVE_ORIGIN = "active_origin"
        private const val KEY_ACTIVE_SUB = "active_sub"
        private const val KEY_PENDING_AUTH = "pending_auth"
    }
}
