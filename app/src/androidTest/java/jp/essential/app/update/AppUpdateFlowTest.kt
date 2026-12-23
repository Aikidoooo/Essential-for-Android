package jp.essential.app.update

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import jp.essential.app.BuildConfig
import jp.essential.app.ui.SettingsIdentityHeader
import jp.essential.app.ui.SettingsGradientBackground
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AppUpdateFlowTest {
    @get:Rule val compose = createComposeRule()
    private val base = ApplicationProvider.getApplicationContext<Context>()
    private val prefix = "update_flow_${java.util.UUID.randomUUID()}_"
    private val application = object : Application() {
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
    }
    private val preferences get() = application.getSharedPreferences("app_update", 0)
    private val release = AppRelease("99.0.0", "## システム\n\n・動作の安定性を改善しました。\n\n## ホーム画面\n\n・操作表示を改善しました。\n\n".repeat(12),
        "https://github.com/${BuildConfig.UPDATE_REPOSITORY}/releases/download/v99.0.0/test.apk", 100_000_000, null)
    private class Source(override val apk: File, val release: AppRelease) : AppUpdateRepository {
        val finish = CompletableDeferred<Unit>()
        override suspend fun latest(includeBeta: Boolean) = release
        override suspend fun installedReleaseNotes() = release.notes
        override suspend fun download(release: AppRelease, progress: (Float) -> Unit): File {
            progress(.71f)
            finish.await()
            progress(1f)
            return apk
        }
    }
    private fun model(source: Source): AppUpdateModel {
        preferences.edit().putBoolean("startup_check", false).commit()
        PendingAppRelease.save(preferences, release)
        return AppUpdateModel(application, source)
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Dialogを閉じた後のネイティブ描画も待ってから記録する。
        Thread.sleep(350)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    @Test fun laterKeepsSettingsButtonAndRestoresAfterRecreation() {
        val source = Source(File(base.cacheDir, "nonexistent-update.apk"), release)
        val model = model(source)
        try {
            compose.setContent { EssentialTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    SettingsGradientBackground()
                    Column(Modifier.statusBarsPadding().padding(20.dp)) {
                        SettingsIdentityHeader(onClick = { model.openUpdatePage() }, updateModel = model)
                    }
                    AppUpdateHost(model)
                }
            } }
            compose.runOnIdle { model.showDialog = true }
            compose.onNodeWithText("後で").performClick()
            compose.onNodeWithTag("settings-pending-update").assertIsDisplayed()
            screenshot("update-settings-pending.png")
            assertEquals("99.0.0", AppUpdateModel(application, source).release?.version)
            compose.onNodeWithTag("settings-pending-update").performClick()
            compose.onNodeWithTag("app-updates-screen").assertIsDisplayed()
            compose.onNodeWithText("アップデートをダウンロード").assertIsDisplayed()
            screenshot("update-details-ready.png")
            compose.onNodeWithTag("updates-back").performClick()
            compose.onNodeWithTag("settings-pending-update").assertIsDisplayed()
        } finally { preferences.edit().clear().commit() }
    }
    @Test fun transferSurvivesBackAndReopenWithoutLosingProgress() {
        val source = Source(File(base.cacheDir, "nonexistent-update.apk"), release)
        val model = model(source)
        try {
            compose.setContent { EssentialTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    SettingsGradientBackground()
                    Column(Modifier.statusBarsPadding().padding(20.dp)) {
                        SettingsIdentityHeader(onClick = { model.openUpdatePage() }, updateModel = model)
                    }
                    AppUpdateHost(model)
                }
            } }
            compose.onNodeWithTag("settings-pending-update").performClick()
            compose.onNodeWithTag("app-update-action").performClick()
            compose.waitUntil(5000) { model.progress == .71f }
            compose.onNodeWithText("ダウンロード中 71%").assertIsDisplayed()
            compose.onNodeWithTag("app-update-action").assertIsNotEnabled()
            screenshot("update-details-downloading.png")
            compose.onNodeWithTag("updates-back").performClick()
            assertTrue(model.downloading)
            compose.onNodeWithTag("settings-pending-update").performClick()
            compose.onNodeWithText("ダウンロード中 71%").assertIsDisplayed()
            compose.onNodeWithTag("app-updates-screen").performTouchInput { swipeUp() }
            compose.onNodeWithText("ダウンロード中 71%").assertIsDisplayed()
            screenshot("update-details-scrolled.png")
            compose.runOnIdle { source.finish.complete(Unit) }
            compose.waitUntil(5000) { model.downloaded }
            compose.onNodeWithText("インストールへ進む").assertIsDisplayed()
        } finally { source.finish.complete(Unit); preferences.edit().clear().commit() }
    }
    @Test fun progressVerificationFailureAndLargeTextRemainAccessible() {
        var downloading by mutableStateOf(true)
        var progress by mutableStateOf(.71f)
        try {
            compose.setContent { EssentialTheme(darkTheme = false) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                    AppUpdateDownloadButton(busy = downloading, downloading = downloading, progress = progress,
                        downloaded = false, failed = !downloading, onClick = {}, modifier = Modifier.fillMaxWidth().padding(24.dp))
                }
            } }
            compose.onNodeWithText("ダウンロード中 71%").assertIsDisplayed()
            compose.runOnIdle { progress = 1f }
            compose.onNodeWithText("ファイルを検証中").assertIsDisplayed()
            compose.runOnIdle { downloading = false }
            compose.onNodeWithText("再試行").assertIsEnabled()
        } finally { preferences.edit().clear().commit() }
    }
    @Test fun invalidOrInstalledPendingReleaseIsIgnored() {
        try {
            PendingAppRelease.save(preferences, release.copy(version = BuildConfig.VERSION_NAME.removeSuffix("-debug")))
            assertNull(PendingAppRelease.load(preferences))
            PendingAppRelease.save(preferences, release.copy(url = "https://example.com/unsafe.apk"))
            assertNull(PendingAppRelease.load(preferences))
            PendingAppRelease.save(preferences, release)
            assertNotNull(PendingAppRelease.load(preferences))
            PendingAppRelease.save(preferences, null)
            assertNull(PendingAppRelease.load(preferences))
        } finally { preferences.edit().clear().commit() }
    }
}
