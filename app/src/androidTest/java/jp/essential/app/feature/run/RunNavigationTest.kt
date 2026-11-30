package jp.essential.app.feature.run

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

class RunNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun opensDashboardAndTokyoWithoutRemovedPanels() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACTIVITY_RECOGNITION)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("open_feature", "run")).use {
            compose.onNodeWithText("Run").assertIsDisplayed()
            compose.onNodeWithText("開始").assertDoesNotExist()
            compose.onNodeWithText("停止").assertDoesNotExist()
            compose.onNodeWithText("steps").assertIsDisplayed()
            compose.onNodeWithText("kcal").assertIsDisplayed()
            compose.onNodeWithText("mins").assertIsDisplayed()
            compose.onNodeWithText("m").assertIsDisplayed()
            compose.waitUntil(10000) { compose.onAllNodesWithText("東京都").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("東京都").assertIsDisplayed()
            compose.onNodeWithText("計測設定").assertDoesNotExist()
            compose.onNodeWithText("今日のメモ").assertDoesNotExist()
            compose.onNodeWithText("記録 · 最新30日").assertDoesNotExist()
            compose.waitForIdle()
            // Composeの状態とは別に起動スプラッシュのネイティブ描画完了を待つ。
            Thread.sleep(1200)
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            File(context.getExternalFilesDir(null), "run-screen-20261024.png").outputStream().use { stream ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()
        }
    }
    @Test fun recordsSurviveStoreRecreation() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val name = "run_test_${java.util.UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(ignored: String, mode: Int) = base.getSharedPreferences(name, mode)
        }
        try {
            val store = RunStore(context)
            store.save(RunRecord("2026-10-24", 123, 86.1, 2.583, "朝の散歩"))
            store.strideCm = 80.0
            val restored = RunStore(context)
            assertEquals("朝の散歩", restored.read("2026-10-24").memo)
            assertEquals(123L, restored.history().single().steps)
            assertEquals(80.0, restored.strideCm, 0.001)
        } finally { base.deleteSharedPreferences(name) }
    }

    @Test fun syncEngineReflectsOfflineStepsBeforeOpeningRunScreen() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val name = "run_sync_test_${java.util.UUID.randomUUID()}"
        val isolated = object : ContextWrapper(base) {
            override fun getSharedPreferences(ignored: String, mode: Int) = base.getSharedPreferences(name, mode)
        }
        try {
            val store = RunStore(isolated)
            val engine = RunStepSyncEngine(store)
            val today = java.time.LocalDate.now().toString()
            engine.applySensorTotal(total = 2000L, date = today, addInactiveDuration = true, prefectures = emptyList())
            val synced = engine.applySensorTotal(total = 2120L, date = today, addInactiveDuration = true, prefectures = emptyList())
            assertEquals(120L, synced?.first?.steps)
            assertEquals(120L, store.read(today).steps)
            assertEquals(2120L to today, store.readSensorAnchor())
        } finally {
            base.deleteSharedPreferences(name)
        }
    }
}
