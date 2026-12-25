package jp.essential.app.feature.account

import android.content.Context
import jp.essential.app.BuildConfig

/**
 * Essential Account の依存性ホルダ。
 * 本番 `ACCOUNT_ORIGIN` はビルド設定 `BuildConfig.ACCOUNT_ORIGIN` の固定 HTTPS 値を使用する。
 * テスト時は `configure(...)` で MockWebServer 向け設定へ差し替え可能。
 */
object AccountServiceLocator {
    @Volatile
    private var config: AccountEndpointConfig = AccountEndpointConfig(
        origin = BuildConfig.ACCOUNT_ORIGIN,
        clientId = BuildConfig.ACCOUNT_CLIENT_ID,
    )

    @Volatile
    private var instance: AccountServices? = null

    @Volatile
    private var customApiProvider: ((AccountEndpointConfig) -> AccountApi)? = null

    fun currentConfig(): AccountEndpointConfig = config

    /** 公開先確定時の設定変更または MockWebServer 試験用の差し替え。 */
    @Synchronized
    fun configure(
        newConfig: AccountEndpointConfig,
        apiProvider: ((AccountEndpointConfig) -> AccountApi)? = null,
    ) {
        config = newConfig
        customApiProvider = apiProvider
        instance = null
    }

    fun get(context: Context): AccountServices {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val appContext = context.applicationContext
            val storage = AndroidKeystoreSecureStorage(appContext)
            val tokenManager = TokenManager(storage)
            val api = customApiProvider?.invoke(config) ?: EssentialAccountHttpApi(config)
            val sessionManager = SessionManager(api, tokenManager, config)
            return AccountServices(
                config = config,
                api = api,
                tokenManager = tokenManager,
                sessionManager = sessionManager,
                authRepository = AuthRepository(sessionManager),
                accountRepository = AccountRepository(sessionManager),
            ).also { instance = it }
        }
    }
}

/** UI 層へ渡す Essential Account サービス一式。 */
class AccountServices(
    val config: AccountEndpointConfig,
    val api: AccountApi,
    val tokenManager: TokenManager,
    val sessionManager: SessionManager,
    val authRepository: AuthRepository,
    val accountRepository: AccountRepository,
)
