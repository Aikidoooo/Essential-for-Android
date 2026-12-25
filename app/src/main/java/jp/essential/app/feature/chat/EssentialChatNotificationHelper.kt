package jp.essential.app.feature.chat

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import jp.essential.app.MainActivity
import jp.essential.app.R
import jp.essential.app.feature.account.ChatPeerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Essential Chat の新着メッセージ通知およびバックグラウンド定期確認スケジューラ。
 * - 外部課金・Firebase 不要（Android 標準 `NotificationManager` + `JobScheduler` のみ）。
 * - ロック画面へ本文・鍵情報を出さず、相手表示名（ローカルカスタム名優先）と定型文のみを通知する。
 */
internal object EssentialChatNotificationHelper {
    const val CHANNEL_ID = "essential_chat_messages"
    private const val JOB_ID = 47001
    private const val SUMMARY_ID = 10_000
    private const val GROUP_KEY = "essential_chat_group"
    private const val BG_INTERVAL_MS = 15 * 60_000L
    private const val BG_FLEX_MS = 5 * 60_000L
    private const val BG_POWER_SAVE_MIN_GAP_MS = 30 * 60_000L

    private val _badgeRevision = MutableStateFlow(0)
    val badgeRevision: StateFlow<Int> = _badgeRevision.asStateFlow()

    fun notifyBadgeChanged() {
        _badgeRevision.value++
    }

    /** 現在フォアグラウンドで開いている DM 相手 ID（閲覧中の相手の通知を抑制する）。 */
    @Volatile
    var currentlyOpenPeerId: Int? = null

    /** Chat タブが現在フォアグラウンド表示中か（適応型ポーリング間隔に使用）。 */
    @Volatile
    var isChatTabVisible: Boolean = false

    /** アプリ全体がフォアグラウンド表示中か（背景 Job の二重同期を防止）。 */
    @Volatile
    var isAppForeground: Boolean = false

    @Volatile
    private var lastBgCheckAtMs: Long = 0L

    /** 検証済みインターネット接続がある場合のみ true（オフライン時の無線・TLS 起床を防止）。 */
    fun hasValidatedNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** 省電力モードまたは充電外でバッテリー 20% 未満か判定する。 */
    fun isLowPowerState(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm?.isPowerSaveMode == true) return true
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        return plugged == 0 && level >= 0 && scale > 0 && (level * 100 / scale) < 20
    }

    /** 省電力と体感速度を両立したフォアグラウンド同期間隔を返す。 */
    fun computeForegroundPollDelayMs(context: Context): Long {
        val lowPower = isLowPowerState(context)
        return when {
            isChatTabVisible && !lowPower -> 60_000L
            isChatTabVisible && lowPower -> 120_000L
            !isChatTabVisible && !lowPower -> 180_000L
            else -> 300_000L
        }
    }

    /** 背景 Job が実際に通信して良いか判定する（二重同期・低電力過剰起床を防止）。 */
    fun shouldRunBackgroundCheck(context: Context): Boolean {
        if (isAppForeground) return false
        if (!hasNotificationPermission(context)) return false
        if (!hasValidatedNetwork(context)) return false
        val now = System.currentTimeMillis()
        if (isLowPowerState(context) && lastBgCheckAtMs > 0L && now - lastBgCheckAtMs < BG_POWER_SAVE_MIN_GAP_MS) {
            return false
        }
        lastBgCheckAtMs = now
        return true
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Essential Chat メッセージ",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Essential Chat の新着メッセージ通知"
            enableVibration(true)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * `syncChatDirectory` の結果から未通知の新着を検出し、ミュート・閲覧中を除いて通知を発行する。
     * 初回シード時は既存未読の ID のみ記録し、過去メッセージの大量誤通知を防ぐ。
     */
    fun notifyNewMessagesIfNeeded(
        context: Context,
        peers: List<ChatPeerInfo>,
        activePeerId: Int?,
    ) {
        val appContext = context.applicationContext
        val store = EssentialChatLocalStore(appContext)
        if (!store.isNotificationSeeded()) {
            for (peer in peers) {
                val lastId = peer.unreadLastId ?: continue
                if (peer.unreadCount > 0) store.setLastNotifiedUnreadId(peer.id, lastId)
            }
            store.markNotificationSeeded()
            return
        }
        // 未読が 0 件なら通知・アプリアイコンバッジを消去して高速リターン（省電力高速パス）。
        val activeUnreadPeers = peers.filter { it.unreadCount > 0 && !store.isPeerMuted(it.id) }
        val totalUnread = activeUnreadPeers.sumOf { it.unreadCount }
        val nm = NotificationManagerCompat.from(appContext)
        for (peer in peers) {
            if (peer.unreadCount <= 0 || store.isPeerMuted(peer.id)) {
                nm.cancel(10_000 + peer.id)
            }
        }
        if (totalUnread == 0) {
            nm.cancel(SUMMARY_ID)
            return
        }
        if (!hasNotificationPermission(appContext)) return
        val aliases = store.getPeerAliases()
        ensureChannel(appContext)

        var postedAny = false
        for (peer in activeUnreadPeers) {
            val unreadLastId = peer.unreadLastId ?: continue
            val prevId = store.getLastNotifiedUnreadId(peer.id)
            if (unreadLastId <= prevId) continue
            // 通知済み ID を先に更新し、同一メッセージの重複通知を防止。
            store.setLastNotifiedUnreadId(peer.id, unreadLastId)
            if (activePeerId != null && activePeerId == peer.id) continue

            val title = aliases[peer.id]?.takeIf { it.isNotBlank() } ?: peer.name
            val body = if (peer.unreadCount > 1) {
                "${peer.unreadCount} 件の新しいメッセージがあります"
            } else {
                "新しいメッセージが届きました"
            }
            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_FEATURE, MainActivity.FEATURE_CHAT)
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                peer.id,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_essential_app)
                .setContentTitle(title)
                .setContentText(body)
                .setNumber(peer.unreadCount)
                .setGroup(GROUP_KEY)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                continue
            }
            try {
                nm.notify(10_000 + peer.id, notification)
                postedAny = true
            } catch (_: SecurityException) {
                // 通知権限が実行時に取り消された場合は安全に無視する。
            }
        }
        // アプリアイコンの未読バッジ数を正確に反映するサマリー通知を更新。
        if (postedAny || totalUnread > 0) {
            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_FEATURE, MainActivity.FEATURE_CHAT)
            }
            val summaryPi = PendingIntent.getActivity(
                appContext,
                SUMMARY_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val summary = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_essential_app)
                .setContentTitle("Essential Chat")
                .setContentText("${totalUnread} 件の未読メッセージ")
                .setNumber(totalUnread)
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setAutoCancel(true)
                .setContentIntent(summaryPi)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            try {
                nm.notify(SUMMARY_ID, summary)
            } catch (_: SecurityException) {
                // 通知権限が実行時に取り消された場合は安全に無視する。
            }
        }
    }

    /**
     * アプリ終了中も省電力で新着確認を行う JobScheduler を登録する。
     * - フレックス枠（5 分）を設け、OS が他アプリと無線起床をバッチ集約できるようにする。
     * - Android 13+ で通知許可が未付与の場合は無駄な起床を防ぐため登録しない。
     */
    fun scheduleBackgroundCheck(context: Context) {
        if (!hasNotificationPermission(context)) {
            cancelBackgroundCheck(context)
            return
        }
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val component = ComponentName(context, EssentialChatNotifyJobService::class.java)
        val info = JobInfo.Builder(JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(BG_INTERVAL_MS, BG_FLEX_MS)
            .setPersisted(true)
            .build()
        runCatching { scheduler.schedule(info) }
    }

    fun cancelBackgroundCheck(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching { scheduler.cancel(JOB_ID) }
    }
}
