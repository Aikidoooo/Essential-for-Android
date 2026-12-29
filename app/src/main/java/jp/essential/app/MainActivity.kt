package jp.essential.app

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.unit.dp
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import java.security.KeyStore
import jp.essential.app.ui.EssentialRoot
import jp.essential.app.storage.StorageMaintenance
import jp.essential.app.update.GitHubUpdateRepository
import jp.essential.app.feature.fastedit.sharedPhotoUriFromIntent
import jp.essential.app.feature.run.RunStepSyncCoordinator

class MainActivity : ComponentActivity() {
    private val sharedUrl = mutableStateOf<String?>(null)
    private val sharedPhotoUri = mutableStateOf<String?>(null)
    private val sharedPhotoRevision = mutableIntStateOf(0)
    private val pendingInviteUrl = mutableStateOf<String?>(null)
    private val pendingWebLoginTicket = mutableStateOf<String?>(null)
    private val requestedFeature = mutableStateOf<String?>(null)
    private val motionFps = mutableStateOf(120)
    private val homeShortcut = mutableStateOf(FEATURE_DOWNLOADER)
    private var appIconOption: AppIconOption = AppIconManager.defaultBackground
    private var lastAppliedTaskIcon: AppLauncherIcon? = null

    private val powerReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) { applyAutomaticMotionRate() }
    }

    private fun applyAutomaticMotionRate() {
        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val mode = display.mode
        val supportedRate = display.supportedModes.filter {
            it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight
        }.maxOfOrNull { it.refreshRate } ?: 120f
        val saving = getSystemService(android.os.PowerManager::class.java).isPowerSaveMode
        motionFps.value = kotlin.math.min(supportedRate, if (saving) 60f else 120f).toInt()
        // 表示モードを固定せず、ユーザーのHz設定・省電力・OSの動的制限を優先する。
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = 0
            preferredRefreshRate = 0f
        }
    }

    private fun isDarkAppearance(): Boolean {
        val preferences = getSharedPreferences("appearance", MODE_PRIVATE)
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return preferences.getBoolean("dark_theme", systemDark)
    }

    private fun applyDarkAppearance(dark: Boolean) {
        getSharedPreferences("appearance", MODE_PRIVATE).edit().putBoolean("dark_theme", dark).apply()
        syncWindowAppearance(dark)
    }

    /** アプリアイコンのみを切り替え、ライト／ダークテーマ設定には一切触れない。 */
    private fun applyLauncherIcon(icon: AppLauncherIcon) {
        AppIconManager.saveLauncherIcon(this, icon)
        AppIconManager.syncLauncherAppearance(this, icon)
        AppIconManager.applyTaskDescription(this, icon)
        lastAppliedTaskIcon = icon
    }

    /** 保存設定を書き換えずに、ウィンドウ配色・ステータスバーのみを同期する（アイコンは変更しない）。 */
    private fun syncWindowAppearance(dark: Boolean) {
        val savedOption = AppIconManager.load(this)
        appIconOption = savedOption
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        applyWindowBackground(appIconOption)
    }

    private fun applyAppIcon(styleId: String) {
        val requested = AppIconManager.optionForId(styleId)
        AppIconManager.apply(this, requested)
        // 押下直後に期限を越えた場合も、実際に許可された選択へ背景を合わせる。
        appIconOption = AppIconManager.load(this)
        applyWindowBackground(appIconOption)
    }

    private fun applyWindowBackground(option: AppIconOption) {
        window.setBackgroundDrawable(android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            option.backgroundColors(isDarkAppearance()),
        ))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 起動直後のファイル整理をUIスレッドから外し、初回描画を先に進める。
        lifecycleScope.launch(Dispatchers.IO) {
            cleanupRetiredClassiData()
            // 更新によるプロセス終了で結果通知が戻らない場合も、旧APKと.partを次回起動で回収する。
            GitHubUpdateRepository(applicationContext).cleanupAfterAppStart()
            val result = StorageMaintenance.runIfNeeded(applicationContext)
            if (result.reclaimedBytes > 0L) {
                android.util.Log.i(
                    "MainActivity",
                    "ストレージ保守で${result.reclaimedBytes}バイトを回収しました（${result.removedEntries}項目）",
                )
            }
        }
        // UIがXPを読み込む前に、インストール済み更新への報酬を確定する。
        @Suppress("DEPRECATION")
        val installedPackage = packageManager.getPackageInfo(packageName, 0)
        jp.essential.app.profile.AppProgressStore(this).awardAppUpdate(
            BuildConfig.VERSION_CODE,
            installedPackage.lastUpdateTime > installedPackage.firstInstallTime + 1000L,
        )
        enableEdgeToEdge()
        val preferences = getSharedPreferences("appearance", MODE_PRIVATE)
        homeShortcut.value = preferences.getString("home_shortcut_feature", FEATURE_DOWNLOADER) ?: FEATURE_DOWNLOADER
        val initialDark = isDarkAppearance()
        val initialLauncherIcon = AppIconManager.loadLauncherIcon(this)
        // 初回Compose描画とクロスフェードの下地を、現在の表示モードに合わせる。
        appIconOption = AppIconManager.load(this)
        AppIconManager.applyTaskDescription(this, initialLauncherIcon)
        lastAppliedTaskIcon = initialLauncherIcon
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !initialDark
            isAppearanceLightNavigationBars = !initialDark
        }
        lifecycleScope.launch(Dispatchers.IO) {
            AppIconManager.syncLauncherAppearance(applicationContext, initialLauncherIcon)
        }
        applyWindowBackground(appIconOption)
        preferences.edit().remove("motion_fps").apply()
        androidx.core.content.ContextCompat.registerReceiver(this, powerReceiver,
            android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        applyAutomaticMotionRate()
        val handledAppLink = handleIntent(intent)
        // アプリ更新や再起動後もログイン状態とプロフィール同期を自動復元する（App Links 受信時は二重処理を避ける）。
        val accountServices = jp.essential.app.feature.account.AccountServiceLocator.get(applicationContext)
        jp.essential.app.feature.chat.EssentialChatNotificationHelper.ensureChannel(applicationContext)
        lifecycleScope.launch(Dispatchers.IO) {
            accountServices.authRepository.authState.collect { state ->
                when (state) {
                    is jp.essential.app.feature.account.AccountAuthState.SignedIn -> {
                        val needsAvatarUpload = jp.essential.app.feature.account.AccountProfileSync.applyRemoteProfileToLocal(
                            applicationContext,
                            state.me,
                        )
                        // サーバー側にアイコン未登録かつローカルに設定済み画像がある場合は自動でWeb版へ反映する。
                        if (needsAvatarUpload) {
                            jp.essential.app.feature.account.AccountProfileSync.pushLocalProfileToServer(
                                context = applicationContext,
                                force = false,
                                clearAvatarWhenMissing = false,
                            )
                        }
                        if (state.hasChatScope && state.hasChatRole) {
                            jp.essential.app.feature.chat.EssentialChatNotificationHelper.scheduleBackgroundCheck(
                                applicationContext,
                            )
                        } else {
                            jp.essential.app.feature.chat.EssentialChatNotificationHelper.cancelBackgroundCheck(
                                applicationContext,
                            )
                        }
                    }
                    jp.essential.app.feature.account.AccountAuthState.SignedOut,
                    is jp.essential.app.feature.account.AccountAuthState.SessionExpired,
                    -> jp.essential.app.feature.chat.EssentialChatNotificationHelper.cancelBackgroundCheck(
                        applicationContext,
                    )
                    else -> Unit
                }
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            accountServices.authRepository.chatState.collect { cState ->
                if (cState is jp.essential.app.feature.account.ChatAccessState.Ready) {
                    jp.essential.app.feature.chat.EssentialChatNotificationHelper.notifyNewMessagesIfNeeded(
                        context = applicationContext,
                        peers = cState.users,
                        activePeerId = jp.essential.app.feature.chat.EssentialChatNotificationHelper.currentlyOpenPeerId,
                    )
                }
            }
        }
        // フォアグラウンド表示中のみ適応型間隔で新着確認（バックグラウンド・画面オフ時は即時停止して電力ゼロ）。
        lifecycleScope.launch(Dispatchers.IO) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                jp.essential.app.feature.chat.EssentialChatNotificationHelper.isAppForeground = true
                try {
                    val powerManager = getSystemService(android.os.PowerManager::class.java)
                    // 復帰直後の 1 回だけ確認（60 秒間隔制限・オフライン時スキップ）。
                    val initialAuth = accountServices.authRepository.authState.value
                    if (initialAuth is jp.essential.app.feature.account.AccountAuthState.SignedIn &&
                        initialAuth.hasChatScope && initialAuth.hasChatRole &&
                        powerManager?.isInteractive != false &&
                        jp.essential.app.feature.chat.EssentialChatNotificationHelper.hasValidatedNetwork(applicationContext) &&
                        accountServices.authRepository.chatState.value !is jp.essential.app.feature.account.ChatAccessState.RateLimited
                    ) {
                        accountServices.accountRepository.syncChatDirectory(force = false)
                    }
                    while (true) {
                        val waitMs = jp.essential.app.feature.chat.EssentialChatNotificationHelper
                            .computeForegroundPollDelayMs(applicationContext)
                        kotlinx.coroutines.delay(waitMs)
                        val auth = accountServices.authRepository.authState.value
                        if (auth is jp.essential.app.feature.account.AccountAuthState.SignedIn &&
                            auth.hasChatScope && auth.hasChatRole &&
                            powerManager?.isInteractive != false &&
                            jp.essential.app.feature.chat.EssentialChatNotificationHelper.hasValidatedNetwork(applicationContext) &&
                            accountServices.authRepository.chatState.value !is jp.essential.app.feature.account.ChatAccessState.RateLimited
                        ) {
                            accountServices.accountRepository.syncChatDirectory(force = false)
                        }
                    }
                } finally {
                    jp.essential.app.feature.chat.EssentialChatNotificationHelper.isAppForeground = false
                }
            }
        }
        if (!handledAppLink) {
            lifecycleScope.launch(Dispatchers.IO) {
                accountServices.authRepository.restoreSession()
            }
        }
        val startedBefore = preferences.getBoolean(KEY_APP_STARTED, false)
        val firstSetup = !startedBefore &&
            !preferences.getBoolean("home_shortcut_configured", false) &&
            sharedUrl.value.isNullOrBlank() && requestedFeature.value.isNullOrBlank()
        // 初回起動のプロフィール案内だけを残し、2回目以降は必ずホームから始める。
        preferences.edit().putBoolean(KEY_APP_STARTED, true).apply()
        setContent {
            EssentialRoot(
                sharedUrl = sharedUrl.value,
                requestedFeature = requestedFeature.value,
                sharedPhotoUri = sharedPhotoUri.value,
                sharedPhotoRevision = sharedPhotoRevision.intValue,
                onSharedPhotoConsumed = { sharedPhotoUri.value = null },
                initialDarkTheme = initialDark,
                onDarkThemeApplied = ::applyDarkAppearance,
                initialAppIconId = appIconOption.id,
                onAppIconChange = ::applyAppIcon,
                initialLauncherIconId = initialLauncherIcon.id,
                onLauncherIconChange = { id ->
                    AppLauncherIcon.fromId(id)?.let(::applyLauncherIcon)
                },
                motionFps = motionFps.value,
                initialHomeShortcut = homeShortcut.value,
                initialSetupRequired = firstSetup,
                onHomeShortcutChange = { route ->
                    homeShortcut.value = route
                    preferences.edit().putString("home_shortcut_feature", route)
                        .putBoolean("home_shortcut_configured", true).apply()
                },
            )
            // Web 版 QR / ワンタップログイン承認ダイアログ（Essential アプリログイン済み時に即承認）
            pendingWebLoginTicket.value?.let { ticket ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { pendingWebLoginTicket.value = null },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    title = { androidx.compose.material3.Text("Web 版にログインしますか？") },
                    text = {
                        androidx.compose.material3.Text(
                            "Essential Account のログイン状態を使って、Web 版 Essential Chat にログインします。",
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                pendingWebLoginTicket.value = null
                                val services = jp.essential.app.feature.account.AccountServiceLocator.get(applicationContext)
                                lifecycleScope.launch {
                                    val res = services.accountRepository.approveWebLogin(ticket)
                                    val msg = when (res) {
                                        is jp.essential.app.feature.account.AccountCallResult.Success ->
                                            "Web 版のログインを承認しました。ブラウザへ戻ってください。"
                                        is jp.essential.app.feature.account.AccountCallResult.Failure ->
                                            res.error.userMessage
                                    }
                                    android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show()
                                }
                            },
                        ) { androidx.compose.material3.Text("承認してログイン") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            onClick = { pendingWebLoginTicket.value = null },
                        ) { androidx.compose.material3.Text("キャンセル") }
                    },
                )
            }
            // 招待リンクを App Links で受け取った際に、Essential アプリ側で確認してから安全に参加手続きへ進める。
            pendingInviteUrl.value?.let { inviteUrl ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { pendingInviteUrl.value = null },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                    title = { androidx.compose.material3.Text("Essential Account への招待") },
                    text = {
                        androidx.compose.material3.Text(
                            "招待リンクを受け取りました。安全な認証フローで Essential Account に参加しますか？",
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                pendingInviteUrl.value = null
                                openInviteInExternalBrowser(inviteUrl)
                            },
                        ) { androidx.compose.material3.Text("参加を続行") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            onClick = { pendingInviteUrl.value = null },
                        ) { androidx.compose.material3.Text("キャンセル") }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // HyperOSの省電力・画面復帰後も、実際の対応モードから描画設定を再適用する。
        applyAutomaticMotionRate()
        val launcherIcon = AppIconManager.loadLauncherIcon(this)
        if (lastAppliedTaskIcon != launcherIcon) {
            AppIconManager.applyTaskDescription(this, launcherIcon)
            lastAppliedTaskIcon = launcherIcon
        }
        // 省電力のためクールダウン付きで最新歩数を自動同期する。
        RunStepSyncCoordinator.syncOnAppOpen(applicationContext)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            val launcherIcon = AppIconManager.loadLauncherIcon(this)
            if (lastAppliedTaskIcon != launcherIcon) {
                AppIconManager.applyTaskDescription(this, launcherIcon)
                lastAppliedTaskIcon = launcherIcon
            }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(powerReceiver)
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?): Boolean {
        if (intent == null) return false

        // Essential Account App Links コールバック受信（scheme/host/port/path 一致時のみ処理し、URL は絶対にログ出力しない）。
        val incomingData = intent.data
        val expectedOrigin = runCatching {
            jp.essential.app.feature.account.AccountEndpointConfig(BuildConfig.ACCOUNT_ORIGIN)
        }.getOrNull()
        val incomingPort = when {
            incomingData == null -> -1
            incomingData.port != -1 -> incomingData.port
            incomingData.scheme.equals("https", ignoreCase = true) -> 443
            else -> 80
        }
        if (intent.action == Intent.ACTION_VIEW && incomingData != null && expectedOrigin != null &&
            incomingData.scheme.equals(expectedOrigin.expectedScheme, ignoreCase = true) &&
            incomingData.host.equals(expectedOrigin.expectedHost, ignoreCase = true) &&
            incomingPort == expectedOrigin.expectedPort &&
            incomingData.path == jp.essential.app.feature.account.ANDROID_CALLBACK_PATH
        ) {
            val rawUrl = incomingData.toString()
            intent.data = null
            val services = jp.essential.app.feature.account.AccountServiceLocator.get(applicationContext)
            lifecycleScope.launch {
                services.authRepository.handleCallbackUrl(rawUrl)
            }
            return true
        }
        // 招待リンク・フレンドリンク（/#<code> / /#friend-...）をアプリで最優先受信（秘密保護のためログ出力禁止）。
        if (intent.action == Intent.ACTION_VIEW && incomingData != null && expectedOrigin != null &&
            incomingData.scheme.equals(expectedOrigin.expectedScheme, ignoreCase = true) &&
            incomingData.host.equals(expectedOrigin.expectedHost, ignoreCase = true) &&
            incomingPort == expectedOrigin.expectedPort &&
            (incomingData.path.isNullOrEmpty() || incomingData.path == "/")
        ) {
            val fragment = incomingData.fragment.orEmpty()
            val fullUrl = incomingData.toString()
            intent.data = null
            if (fragment.startsWith("weblogin-") && fragment.length >= 41) {
                pendingWebLoginTicket.value = fragment.removePrefix("weblogin-")
                return false
            } else if (fragment.startsWith("friend-") && fragment.length >= 43) {
                requestedFeature.value = FEATURE_CHAT
                val services = jp.essential.app.feature.account.AccountServiceLocator.get(applicationContext)
                lifecycleScope.launch(Dispatchers.IO) {
                    val added = services.accountRepository.addFriendByCode(fragment)
                    if (added is jp.essential.app.feature.account.AccountCallResult.Success) {
                        services.accountRepository.syncChatDirectory(force = true)
                    }
                }
                return true
            } else if (fragment.length >= 16) {
                pendingInviteUrl.value = fullUrl
                return false
            }
        }

        requestedFeature.value = intent.getStringExtra(EXTRA_OPEN_FEATURE)
        if (intent.action == TileService.ACTION_QS_TILE_PREFERENCES) {
            requestedFeature.value = FEATURE_QR_SCANNER
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            sharedUrl.value = extractFirstHttpUrl(sharedText)
            if (sharedUrl.value != null) {
                requestedFeature.value = FEATURE_DOWNLOADER
            }
        }
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            @Suppress("DEPRECATION")
            val streamUri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            val photoUri = sharedPhotoUriFromIntent(intent.action, intent.type, streamUri?.toString())
            if (photoUri != null) {
                sharedUrl.value = null
                sharedPhotoUri.value = photoUri
                sharedPhotoRevision.intValue++
                requestedFeature.value = FEATURE_PHOTO_EDIT
            }
        }
        return false
    }

    private fun extractFirstHttpUrl(text: String): String? =
        URL_PATTERN.find(text)?.value

    /**
     * App Links の自己再入（無限ループ）を防ぎつつ、招待リンクを Essential 以外のシステムブラウザで安全に開く。
     */
    private fun openInviteInExternalBrowser(url: String) {
        val baseIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val probeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browserPkg = packageManager.queryIntentActivities(probeIntent, 0)
            .firstOrNull { it.activityInfo.packageName != packageName }
            ?.activityInfo
            ?.packageName
        if (browserPkg != null) {
            baseIntent.setPackage(browserPkg)
        }
        runCatching { startActivity(baseIntent) }
    }

    /** 廃止したClassi機能の秘密情報、Cookie、ブラウザキャッシュだけを端末から回収する。 */
    private fun cleanupRetiredClassiData() {
        deleteSharedPreferences("classi_secure_credentials")
        listOf(
            filesDir.resolve("mozilla"),
            cacheDir.resolve("gecko_temp"),
        ).forEach { target ->
            runCatching { target.deleteRecursively() }
        }
        runCatching {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (keyStore.containsAlias("essential_classi_credentials")) {
                keyStore.deleteEntry("essential_classi_credentials")
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_FEATURE = "open_feature"
        const val FEATURE_DOWNLOADER = "downloader"
        const val FEATURE_CHAT = "chat"
        const val FEATURE_WEATHER = "weather"
        const val FEATURE_QR_SCANNER = "scanner"
        const val FEATURE_PHOTO_EDIT = "photo_edit"

        private const val KEY_APP_STARTED = "app_started_once"
        private val URL_PATTERN = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
    }
}
