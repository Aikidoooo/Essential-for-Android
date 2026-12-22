package jp.essential.app.feature.downloader

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class YtDlpUpdateResult(
    val previousVersion: String,
    val currentVersion: String,
    val updated: Boolean,
)

class YtDlpUpdateManager(context: Context) {
    private val applicationContext = context.applicationContext
    private val preferences by lazy {
        applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    }

    suspend fun currentVersion(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            initialize()
            readVersion()
        }
    }

    suspend fun updateStable(): Result<YtDlpUpdateResult> = withContext(Dispatchers.IO) {
        updateMutex.withLock {
            runCatching {
                initialize()
                val previousVersion = readVersion()
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    applicationContext,
                    YoutubeDL.UpdateChannel._STABLE,
                )
                preferences.edit().putLong(LAST_UPDATE_MS_KEY, System.currentTimeMillis()).apply()
                YtDlpUpdateResult(
                    previousVersion = previousVersion,
                    currentVersion = readVersion(),
                    updated = status == YoutubeDL.UpdateStatus.DONE,
                )
            }
        }
    }

    /** 前回の更新確認から一定時間が経過している場合のみ安定版yt-dlpを自動更新する。 */
    suspend fun updateIfStale(maxAgeMs: Long = FAILURE_RECOVERY_COOLDOWN_MS): Result<YtDlpUpdateResult?> =
        withContext(Dispatchers.IO) {
            val lastUpdatedAt = preferences.getLong(LAST_UPDATE_MS_KEY, 0L)
            val now = System.currentTimeMillis()
            if (lastUpdatedAt > 0L && now - lastUpdatedAt in 0 until maxAgeMs) {
                return@withContext Result.success(null)
            }
            updateStable().map { it }
        }

    private fun initialize() {
        YoutubeDL.getInstance().init(applicationContext)
    }

    private fun readVersion(): String = YoutubeDL.getInstance()
        .version(applicationContext)
        ?.trim()
        ?.ifBlank { "不明" }
        ?: "不明"

    companion object {
        private const val PREFERENCES_NAME = "downloader_runtime"
        private const val LAST_UPDATE_MS_KEY = "ytdlp_last_auto_update_ms"
        // 同一端末からの連続失敗時にGitHubへ過度な更新要求を送らないためのクールダウン時間（6時間）。
        const val FAILURE_RECOVERY_COOLDOWN_MS = 6L * 60 * 60 * 1000
        // 定期バックグラウンド更新確認の間隔（24時間）。
        const val SCHEDULED_UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000
        private val updateMutex = Mutex()
    }
}
