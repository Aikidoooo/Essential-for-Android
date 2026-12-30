package jp.essential.app.update

import jp.essential.app.ui.GlassSwitch
import jp.essential.app.ui.GlassButton
import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import jp.essential.app.BuildConfig
import jp.essential.app.ui.EssentialBubblyProgressBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class AppUpdateModel @JvmOverloads constructor(
    application: Application,
    private val repository: AppUpdateRepository = GitHubUpdateRepository(application),
) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("app_update", 0)
    var startupCheck by mutableStateOf(preferences.getBoolean("startup_check", true)); private set
    var betaUpdatesEnabled by mutableStateOf(preferences.getBoolean(PendingAppRelease.KEY_BETA_ENABLED, false)); private set
    var busy by mutableStateOf(false); private set
    var progress by mutableStateOf<Float?>(null); private set
    var message by mutableStateOf(""); private set
    var release by mutableStateOf(PendingAppRelease.load(preferences)); private set
    var showDialog by mutableStateOf(false)
    var downloaded by mutableStateOf(false); private set
    var downloadFailed by mutableStateOf(false); private set
    var showUpdatePage by mutableStateOf(false)
    var downloading by mutableStateOf(false); private set
    var detailOpen = false
    var installedNotes by mutableStateOf(preferences.getString("notes_${BuildConfig.VERSION_NAME.removeSuffix("-debug")}", "").orEmpty()); private set
    var notesMessage by mutableStateOf(""); private set
    private var started = false

    fun onStart() {
        if (started) return
        started = true
        if (startupCheck && BuildConfig.UPDATE_REPOSITORY.isNotBlank()) check(manual = false)
    }
    fun changeStartupCheck(value: Boolean) {
        startupCheck = value
        preferences.edit().putBoolean("startup_check", value).apply()
    }
    fun changeBetaUpdatesEnabled(value: Boolean) {
        if (betaUpdatesEnabled == value) return
        betaUpdatesEnabled = value
        preferences.edit().putBoolean(PendingAppRelease.KEY_BETA_ENABLED, value).apply()
        release = null
        downloaded = false
        downloadFailed = false
        PendingAppRelease.save(preferences, null)
        if (BuildConfig.UPDATE_REPOSITORY.isNotBlank()) check(manual = true, showPrompt = false)
    }
    fun check(manual: Boolean = true, showPrompt: Boolean = true) {
        if (busy) return
        busy = true
        message = if (betaUpdatesEnabled) "ベータ版の更新を確認しています" else "更新を確認しています"
        viewModelScope.launch {
            try {
                val latest = repository.latest(includeBeta = betaUpdatesEnabled)
                if (latest?.version != release?.version || latest?.url != release?.url) {
                    downloaded = false
                    downloadFailed = false
                }
                release = latest
                PendingAppRelease.save(preferences, latest)
                message = if (release == null) {
                    if (betaUpdatesEnabled) "利用可能な新しいベータ版はありません" else "最新版を使用しています"
                } else {
                    if (release?.isBeta == true) "新しいベータ版があります" else "新しいバージョンがあります"
                }
                showDialog = showPrompt && release != null && !detailOpen
                if (release == null && detailOpen) {
                    try {
                        installedNotes = repository.installedReleaseNotes()
                        preferences.edit().putString("notes_${BuildConfig.VERSION_NAME.removeSuffix("-debug")}", installedNotes).apply()
                        notesMessage = ""
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        notesMessage = error.message ?: "更新詳細を取得できませんでした"
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message = if (manual) error.message ?: "確認できませんでした。再試行してください" else "起動時の更新確認に失敗しました。設定から再試行できます"
            } finally { busy = false }
        }
    }
    fun openUpdatePage(startDownload: Boolean = false) {
        showDialog = false
        showUpdatePage = true
        if (startDownload && !downloaded) download()
    }

    fun download() {
        val target = release ?: return
        if (busy) return
        busy = true
        downloadFailed = false
        downloading = true
        progress = 0f
        message = "APKをダウンロードしています"
        viewModelScope.launch {
            try {
                var publishedProgress = -1f
                repository.download(target) { value ->
                    // 通知を1%単位にまとめ、ダウンロード中のCompose再描画を抑える。
                    if (publishedProgress < 0f || value >= 1f || value - publishedProgress >= 0.01f) {
                        publishedProgress = value
                        viewModelScope.launch { progress = value }
                    }
                }
                preferences.edit().putString("notes_${target.version}", target.notes).apply()
                downloaded = true
                message = "検証済みです。インストールへ進めます"
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                downloadFailed = true
                message = error.message ?: "ダウンロードに失敗しました。再試行してください"
            } finally { busy = false; downloading = false; progress = null }
        }
    }

    fun beginInstallation(): Boolean {
        if (!repository.apk.isFile) {
            downloaded = false
            downloadFailed = true
            message = "更新APKを再取得してください"
            return false
        }
        // PackageInstallerへ渡した後に元APKを削除するため、戻った場合は再取得できる状態にする。
        downloaded = false
        return true
    }
}

@Composable
internal fun AppUpdateHost(model: AppUpdateModel = viewModel()) {
    val context = LocalContext.current
    LaunchedEffect(model) { model.onStart() }
    val release = model.release
    if (model.showDialog && release != null) {
        UpdateAvailableDialog(
            release = release,
            currentVersion = UpdatePolicy.displayVersion(BuildConfig.VERSION_NAME),
            busy = model.busy,
            progress = model.progress,
            downloaded = model.downloaded,
            failed = model.downloadFailed,
            message = model.message,
            onDismiss = { model.showDialog = false },
            onUpdate = {
                model.openUpdatePage()
                if (model.downloaded && model.beginInstallation()) context.startActivity(Intent(context, UpdateInstallActivity::class.java))
                else model.download()
            },
        )
    }
    if (model.showUpdatePage) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { model.showUpdatePage = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            AppUpdatesScreen(onBack = { model.showUpdatePage = false }, bottomPadding = 0.dp, model = model)
        }
    }
}
