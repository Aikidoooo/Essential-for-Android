package jp.essential.app.feature.account

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * `AUTH_FLOW.md` 1.0.0（RFC 7636）完全準拠の Authorization Code + PKCE ヘルパー。
 * - `state` と `code_verifier` はそれぞれ `SecureRandom` 32 バイト → Base64URL 無パディング（43 文字）
 * - `code_challenge = BASE64URL(SHA256(ASCII(verifier)))`（43 文字）
 */
object PkceHelper {
    const val METHOD_S256 = "S256"
    private const val RANDOM_BYTES = 32

    private val secureRandom = SecureRandom()

    /** `code_verifier` を生成する（32バイト → 43文字 URL-safe Base64 パディングなし）。 */
    fun generateCodeVerifier(): String {
        val buffer = ByteArray(RANDOM_BYTES)
        secureRandom.nextBytes(buffer)
        return base64UrlNoPadding(buffer)
    }

    /** `code_verifier` から S256 形式の `code_challenge` を算出する。 */
    fun computeCodeChallengeS256(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return base64UrlNoPadding(digest)
    }

    /** CSRF 検証用の `state` を生成する（32バイト → 43文字 URL-safe Base64 パディングなし）。 */
    fun generateState(): String {
        val buffer = ByteArray(RANDOM_BYTES)
        secureRandom.nextBytes(buffer)
        return base64UrlNoPadding(buffer)
    }

    /** コールバックの `state` を定数時間比較で検証する。 */
    fun isValidState(expectedState: String?, receivedState: String?): Boolean {
        if (expectedState.isNullOrBlank() || receivedState.isNullOrBlank()) return false
        return MessageDigest.isEqual(
            expectedState.toByteArray(StandardCharsets.UTF_8),
            receivedState.toByteArray(StandardCharsets.UTF_8),
        )
    }

    /** `AUTH_FLOW.md` 手順2完全準拠の `/v1/authorize` URL と一時検証情報を生成する。 */
    fun createPendingAuthorization(
        config: AccountEndpointConfig,
        scope: String,
        nowMs: Long = System.currentTimeMillis(),
    ): PendingAuthorization {
        require(scope == AccountScopes.ACCOUNT || scope == AccountScopes.ACCOUNT_CHAT) {
            "無効な scope です。"
        }
        val verifier = generateCodeVerifier()
        val challenge = computeCodeChallengeS256(verifier)
        val state = generateState()
        val query = listOf(
            "response_type" to "code",
            "client_id" to config.clientId,
            "redirect_uri" to config.redirectUri,
            "scope" to scope,
            "code_challenge_method" to METHOD_S256,
            "code_challenge" to challenge,
            "state" to state,
        ).joinToString("&") { (k, v) -> "$k=${encodeQueryComponent(v)}" }
        return PendingAuthorization(
            authorizeUrl = "${config.normalizedOrigin}/v1/authorize?$query",
            redirectUri = config.redirectUri,
            scope = scope,
            codeVerifier = verifier,
            codeChallenge = challenge,
            state = state,
            createdAtMs = nowMs,
        )
    }

    /** URL クエリ用に RFC 3986 準拠で `%20` エンコードする（`+` ではなく `%20`）。 */
    private fun encodeQueryComponent(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun base64UrlNoPadding(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
