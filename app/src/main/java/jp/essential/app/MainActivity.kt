package jp.essential.app

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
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
        handleIntent(intent)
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

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return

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
    }

    private fun extractFirstHttpUrl(text: String): String? =
        URL_PATTERN.find(text)?.value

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
        const val FEATURE_QR_SCANNER = "scanner"
        const val FEATURE_PHOTO_EDIT = "photo_edit"

        private const val KEY_APP_STARTED = "app_started_once"
        private val URL_PATTERN = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
    }
}
