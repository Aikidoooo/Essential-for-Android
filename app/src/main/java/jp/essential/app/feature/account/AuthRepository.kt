package jp.essential.app.feature.account

import kotlinx.coroutines.flow.StateFlow

/** 認証操作の窓口リポジトリ（UI 層は HTTP / 暗号詳細を意識しない）。 */
class AuthRepository(
    private val sessionManager: SessionManager,
) {
    val authState: StateFlow<AccountAuthState> = sessionManager.authState
    val chatState: StateFlow<ChatAccessState> = sessionManager.chatState

    fun beginAuthorization(scope: String): PendingAuthorization =
        sessionManager.beginAuthorization(scope)

    suspend fun handleCallbackUrl(rawUrl: String): Boolean =
        sessionManager.handleCallbackUrl(rawUrl)

    suspend fun restoreSession() =
        sessionManager.restoreSession()

    fun cancelPendingAuthorization() =
        sessionManager.cancelPendingAuthorization()

    suspend fun logoutCurrentDevice() =
        sessionManager.logoutCurrentDevice()

    suspend fun logoutAllDevices(): AccountCallResult<Unit> =
        sessionManager.logoutAllDevices()
}
