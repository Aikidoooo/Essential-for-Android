package jp.essential.app.feature.chat

import android.app.job.JobParameters
import android.app.job.JobService
import jp.essential.app.feature.account.AccountServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * アプリ終了中・バックグラウンド中も省電力（1 リクエストのみ・無線起床抑制）で Essential Chat の新着を確認する `JobService`。
 */
class EssentialChatNotifyJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        if (!EssentialChatNotificationHelper.shouldRunBackgroundCheck(applicationContext)) {
            return false
        }
        runningJob?.cancel()
        runningJob = serviceScope.launch {
            try {
                val services = AccountServiceLocator.get(applicationContext)
                // `/v1/me` を呼ばず `/v1/chat` 1 回のみで新着確認し、電力と通信量を半減。
                val peers = services.accountRepository.checkChatUnreadBackground() ?: return@launch
                EssentialChatNotificationHelper.notifyNewMessagesIfNeeded(
                    context = applicationContext,
                    peers = peers,
                    activePeerId = EssentialChatNotificationHelper.currentlyOpenPeerId,
                )
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        return false
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
