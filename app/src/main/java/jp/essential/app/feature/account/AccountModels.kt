package jp.essential.app.feature.account

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Essential Account 契約 1.5.0（`shared-contracts`）準拠モデル。
 * 参照: `VERSION` (1.5.0), `openapi.yaml`, `AUTH_FLOW.md`, `ACCOUNT_SPEC.md`, `ERROR_CODES.md`, `CRYPTO_SPEC.md`
 */

/** OAuth 2.0 認可スコープ（契約 1.0.0）。 */
object AccountScopes {
    const val ACCOUNT = "account"
    const val ACCOUNT_CHAT = "account chat"
}

/** 固定クライアント識別子（契約 1.0.0）。 */
const val ESSENTIAL_ANDROID_CLIENT_ID = "essential-android"

/** App Links コールバックパス（完全一致・独自スキーム禁止）。 */
const val ANDROID_CALLBACK_PATH = "/android/callback"

/** 契約バージョンの参照定数。 */
const val SHARED_CONTRACTS_VERSION = "1.6.0"

/** サービス別ロール。 */
enum class AccountRole(val wireValue: String) {
    None("none"),
    Member("member"),
    Admin("admin"),
    ;

    companion object {
        fun fromWire(value: String?): AccountRole = when (value) {
            "member" -> Member
            "admin" -> Admin
            else -> None
        }
    }
}

/** `/v1/me` の `roles` 構造。 */
data class AccountRoles(
    val account: AccountRole = AccountRole.None,
    val android: AccountRole = AccountRole.None,
    val chat: AccountRole = AccountRole.None,
    val windows: AccountRole = AccountRole.None,
)

/** `/v1/me` の登録端末1件。 */
data class AccountDeviceInfo(
    val id: Int,
    val label: String,
    val lastSeenMs: Long,
)

/** `/v1/me` の新規端末ログイン通知1件（1.4.0 追加）。 */
data class LoginAlert(
    val source: Int,
    val label: String,
    val bornMs: Long,
)

/** `/v1/me` の共通プロフィール応答。未知の追加フィールドは無視する。 */
data class AccountMe(
    val sub: String,
    val loginId: String,
    val displayName: String,
    val avatar: String?,
    val roles: AccountRoles,
    val deviceId: Int,
    val devices: List<AccountDeviceInfo>,
    val loginAlerts: List<LoginAlert> = emptyList(),
    val isOwner: Boolean = false,
    val twoFactor: Boolean = false,
    val hasPassword: Boolean = false,
)

/** `/v1/token` のトークン応答。誤ログ出力防止のため `toString()` を必ずマスクする。 */
data class AccountTokenBundle(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String,
    val expiresInSec: Long,
    val refreshExpiresInSec: Long,
    val scope: String,
    val accessTokenExpiresAtMs: Long,
    val refreshTokenExpiresAtMs: Long,
) {
    val hasChatScope: Boolean
        get() = scope.split(' ').contains("chat")

    override fun toString(): String =
        "AccountTokenBundle(tokenType=$tokenType, scope=$scope, accessToken=<redacted>, refreshToken=<redacted>)"
}

/** UI が監視する Essential Account 認証状態（契約 1.0.0 準拠）。 */
sealed interface AccountAuthState {
    /** 未認証（Essential のローカル機能はそのまま利用可能）。 */
    data object SignedOut : AccountAuthState

    /** 外部システムブラウザでログイン・同意確認中。 */
    data class AuthorizingInBrowser(val requestedScope: String) : AccountAuthState

    /** トークン交換・セッション復元・更新中。 */
    data class Authenticating(val message: String = "認証中") : AccountAuthState

    /** ログイン済み（Chat 権限・鍵復元状態は `ChatAccessState` で別管理）。 */
    data class SignedIn(
        val origin: String,
        val me: AccountMe,
        val scope: String,
    ) : AccountAuthState {
        val hasChatScope: Boolean get() = scope.split(' ').contains("chat")
        val hasChatRole: Boolean get() = me.roles.chat != AccountRole.None
    }

    /** セッション期限切れ・失効（暗黙再ログインは行わず再認可を促す）。 */
    data class SessionExpired(val lastSub: String? = null) : AccountAuthState

    /** 停止・利用制限中。 */
    data class Suspended(val message: String) : AccountAuthState

    /** API エラーまたは認可拒否。 */
    data class Error(
        val errorCode: String,
        val message: String,
        val retryAfterSec: Long? = null,
        val canRetry: Boolean = true,
    ) : AccountAuthState
}

/** Essential Chat のアクセス段階（`ANTIGRAVITY_HANDOFF.md` 手順2で必須区別）。 */
sealed interface ChatAccessState {
    data object SignedOut : ChatAccessState
    data object NoChatScope : ChatAccessState
    data object NoChatRole : ChatAccessState
    data object KeyNotCreated : ChatAccessState
    data class KeyNotRestored(
        val myNumericId: Int,
        val myPubBase64: String,
        val backupBase64: String,
    ) : ChatAccessState

    data class Ready(
        val myNumericId: Int,
        val myPubBase64: String,
        val users: List<ChatPeerInfo>,
        val blocked: List<BlockedPeerInfo> = emptyList(),
    ) : ChatAccessState

    data class RateLimited(val message: String, val retryAfterSec: Long?) : ChatAccessState
    data class Error(val errorCode: String, val message: String) : ChatAccessState
}

/** `/v1/chat` `users` の相手情報。 */
data class ChatPeerInfo(
    val id: Int,
    val uid: String,
    val name: String,
    val pubBase64: String,
    val cap: Int = 0,
    val paused: Int = 0,
    val unreadCount: Int = 0,
    val unreadLastId: Int? = null,
    val avatarDataUrl: String? = null,
)

/** `/v1/chat` `images` の差分アバター情報。 */
data class ChatAvatarPayload(
    val version: String,
    val avatarDataUrl: String?,
)

/** `/v1/chat` `messages` の暗号化済みメッセージ。 */
data class ChatEncryptedMessage(
    val id: Int,
    val senderId: Int,
    val receiverId: Int,
    val bodyBase64: String,
    val fileId: String?,
    val seen: Int?,
    val timestampMs: Long,
)

/** `/v1/chat` `sync.blocked` の相手情報（1.4.0 追加）。 */
data class BlockedPeerInfo(
    val id: Int,
    val name: String,
    val uid: String,
)

/** `/v1/chat` `sync.page` の履歴ページ情報（1.2.0 追加）。 */
data class ChatPageInfo(
    val older: Boolean,
    val newer: Boolean,
    val firstUnread: Long?,
)

/** `/v1/chat` `op=sync` 応答。 */
data class ChatSyncResponse(
    val myId: Int,
    val myPubBase64: String,
    val myBackupBase64: String,
    val users: List<ChatPeerInfo>,
    val messages: List<ChatEncryptedMessage>,
    val page: ChatPageInfo? = null,
    val blocked: List<BlockedPeerInfo> = emptyList(),
    val images: Map<Int, ChatAvatarPayload> = emptyMap(),
)

/** 暗号化前の任意引用情報（`CRYPTO_SPEC.md` 1.3.0）。 */
data class ChatReplyReference(
    val id: Long,
    val text: String,
)

/** 復号済み DM メッセージ平文（テキストまたは添付メタデータ）。 */
sealed interface DecryptedChatPayload {
    val reply: ChatReplyReference?

    data class Text(
        val text: String,
        override val reply: ChatReplyReference? = null,
    ) : DecryptedChatPayload

    data class AttachmentMeta(
        val sanitizedName: String,
        val sizeBytes: Long,
        val secretBase64: String,
        override val reply: ChatReplyReference? = null,
    ) : DecryptedChatPayload {
        override fun toString(): String =
            "AttachmentMeta(name=$sanitizedName, sizeBytes=$sizeBytes, secret=<redacted>, hasReply=${reply != null})"
    }
}

/** API 応答のエラー（`ERROR_CODES.md` 1.0.0 準拠）。 */
data class AccountApiFailure(
    val httpStatus: Int,
    val errorCode: String,
    val retryAfterSec: Long? = null,
    val networkFailure: Boolean = false,
) {
    val userMessage: String get() = AccountErrorMapper.toJapaneseMessage(errorCode, httpStatus, retryAfterSec, networkFailure)
}

/** API 呼び出し結果。 */
sealed interface AccountCallResult<out T> {
    data class Success<T>(val value: T) : AccountCallResult<T>
    data class Failure(val error: AccountApiFailure) : AccountCallResult<Nothing>
}

/** `ERROR_CODES.md` 1.0.0 に基づく機械判定エラーコード → 日本語説明マッパー。 */
object AccountErrorMapper {
    fun toJapaneseMessage(
        errorCode: String,
        httpStatus: Int,
        retryAfterSec: Long? = null,
        networkFailure: Boolean = false,
    ): String {
        if (networkFailure) return "通信に失敗しました。接続状態を確認してください。"
        return when (errorCode) {
            "access_denied" -> when (httpStatus) {
                0 -> "認可がキャンセルされました。"
                else -> "アクセス権限がないか、チャット鍵の準備が完了していません。"
            }
            "invalid_request", "invalid_scope", "unsupported_grant_type" -> "リクエストの内容が正しくありません。"
            "invalid_otp" -> "6桁の認証コードが正しくありません。最新のコードを確認してください。"
            "otp_replayed" -> "同じ認証コードは再利用できません。次のコードをお待ちください。"
            "invalid_grant" -> "認可の有効期限切れ、または既に無効化されています。もう一度サインインしてください。"
            "chat_rejected" -> "メッセージを送信できませんでした。相手の許可状態・サイズ・権限を確認してください。"
            "invalid_token" -> "認証の有効期限が切れました。"
            "login_required" -> "Web ブラウザで Essential Account へログインしてください。"
            "not_found" -> "対象が見つかりませんでした。"
            "conflict" -> "ID重複・端末上限・またはチャット参加枠の上限に達しています。端末整理か管理者へ相談してください。"
            "too_large" -> "送信データが大きすぎます。"
            "rate_limited" -> if (retryAfterSec != null && retryAfterSec > 0) {
                "リクエスト制限中です。${retryAfterSec}秒ほど待ってから再試行してください。"
            } else {
                "リクエスト制限中です。しばらく待ってから再試行してください。"
            }
            "quota_exceeded" -> "本日の利用上限に達しました。日本時間午前9時以降にお試しください。"
            "unavailable" -> "サーバーが一時的に利用できません。しばらく待ってからお試しください。"
            else -> when (httpStatus) {
                401 -> "認証の有効期限が切れました。"
                403 -> "この操作は許可されていません。"
                429 -> "リクエスト制限中です。しばらく待ってからお試しください。"
                503 -> "サーバーが一時的に利用できません。"
                else -> "処理に失敗しました（$httpStatus）。"
            }
        }
    }
}

/**
 * 固定 HTTPS origin 設定（末尾 `/` なし）。
 * 本番ビルドでは必ず `https://` の固定値を使用し、`allowLoopbackForTests` は MockWebServer 試験専用。
 */
data class AccountEndpointConfig(
    val origin: String,
    val clientId: String = ESSENTIAL_ANDROID_CLIENT_ID,
    val allowLoopbackForTests: Boolean = false,
) {
    val normalizedOrigin: String = origin.trimEnd('/')
    val redirectUri: String = "$normalizedOrigin$ANDROID_CALLBACK_PATH"

    init {
        val uri = URI(normalizedOrigin)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host.orEmpty()
        val isLoopback = host == "127.0.0.1" || host == "localhost"
        require(host.isNotBlank()) { "origin にホスト名がありません。" }
        require(scheme == "https" || (allowLoopbackForTests && scheme == "http" && isLoopback)) {
            "ACCOUNT_ORIGIN は HTTPS である必要があります。"
        }
        require(uri.rawUserInfo == null) {
            "ACCOUNT_ORIGIN に認証情報を含めないでください。"
        }
        require(allowLoopbackForTests || uri.port == -1 || uri.port == 443) {
            "ACCOUNT_ORIGIN に独自ポートを含めないでください。"
        }
        require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") {
            "ACCOUNT_ORIGIN にパスを含めないでください。"
        }
        require(uri.rawQuery == null && uri.rawFragment == null) {
            "ACCOUNT_ORIGIN にクエリやフラグメントを含めないでください。"
        }
    }

    val expectedHost: String get() = URI(normalizedOrigin).host
    val expectedPort: Int get() = effectivePort(URI(normalizedOrigin))
    val expectedScheme: String get() = URI(normalizedOrigin).scheme.lowercase()

    private fun effectivePort(uri: URI): Int = when {
        uri.port != -1 -> uri.port
        uri.scheme.equals("https", ignoreCase = true) -> 443
        else -> 80
    }
}

/** PKCE 認可開始時に生成するリクエスト情報（`codeVerifier` と `state` はログ出力禁止）。 */
data class PendingAuthorization(
    val authorizeUrl: String,
    val redirectUri: String,
    val scope: String,
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
    val createdAtMs: Long,
) {
    override fun toString(): String =
        "PendingAuthorization(redirectUri=$redirectUri, scope=$scope, state=<redacted>, verifier=<redacted>)"
}

/** App Links コールバック URL の検証結果。 */
sealed interface CallbackValidationResult {
    data class ValidCode(val code: String, val state: String) : CallbackValidationResult
    data class Denied(val error: String, val state: String) : CallbackValidationResult
    data class Rejected(val reason: String) : CallbackValidationResult
}

/**
 * `AUTH_FLOW.md` 手順3に完全準拠した App Links コールバック検証器。
 * scheme / host / port / path 完全一致、単一パラメータ、state 一致を検証し、不一致は破棄する。
 */
object AppLinkCallbackValidator {
    fun validate(
        rawUrl: String,
        config: AccountEndpointConfig,
        expectedState: String?,
    ): CallbackValidationResult {
        val uri = runCatching { URI(rawUrl) }.getOrNull()
            ?: return CallbackValidationResult.Rejected("invalid_url")
        val scheme = uri.scheme?.lowercase() ?: return CallbackValidationResult.Rejected("missing_scheme")
        val host = uri.host ?: return CallbackValidationResult.Rejected("missing_host")
        val port = when {
            uri.port != -1 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        if (scheme != config.expectedScheme) return CallbackValidationResult.Rejected("scheme_mismatch")
        if (!host.equals(config.expectedHost, ignoreCase = true)) return CallbackValidationResult.Rejected("host_mismatch")
        if (port != config.expectedPort) return CallbackValidationResult.Rejected("port_mismatch")
        if (uri.rawPath != ANDROID_CALLBACK_PATH) return CallbackValidationResult.Rejected("path_mismatch")
        if (uri.rawFragment != null) return CallbackValidationResult.Rejected("unexpected_fragment")

        val params = parseQueryStrict(uri.rawQuery)
            ?: return CallbackValidationResult.Rejected("duplicate_or_invalid_param")

        val stateValues = params["state"] ?: return CallbackValidationResult.Rejected("missing_state")
        if (stateValues.size != 1) return CallbackValidationResult.Rejected("duplicate_state")
        val state = stateValues.first()
        if (!PkceHelper.isValidState(expectedState, state)) {
            return CallbackValidationResult.Rejected("state_mismatch")
        }

        val errorValues = params["error"]
        if (errorValues != null) {
            if (errorValues.size != 1 || params.containsKey("code")) {
                return CallbackValidationResult.Rejected("invalid_error_params")
            }
            return CallbackValidationResult.Denied(errorValues.first(), state)
        }

        val codeValues = params["code"] ?: return CallbackValidationResult.Rejected("missing_code")
        if (codeValues.size != 1 || codeValues.first().isBlank()) {
            return CallbackValidationResult.Rejected("invalid_code_param")
        }
        return CallbackValidationResult.ValidCode(codeValues.first(), state)
    }

    private fun parseQueryStrict(rawQuery: String?): Map<String, List<String>>? {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val map = LinkedHashMap<String, MutableList<String>>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawValue = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name()) }.getOrNull() ?: return null
            val value = runCatching { URLDecoder.decode(rawValue, StandardCharsets.UTF_8.name()) }.getOrNull() ?: return null
            val list = map.getOrPut(key) { mutableListOf() }
            if (list.isNotEmpty()) return null // 重複パラメータを拒否
            list.add(value)
        }
        return map
    }
}
