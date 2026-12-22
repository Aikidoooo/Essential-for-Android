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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class RunNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun opensHealthSummaryDetailHighlightsAndMap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACTIVITY_RECOGNITION)
        val store = RunStore(context)
        val today = java.time.LocalDate.now()
        // 画面の比較カード・グラフ検証用に実ストアを壊さず一時確認せず、起動と画面遷移を検証する。
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra("open_feature", "run")).use {
            compose.waitUntil(10_000) { compose.onAllNodesWithText("概要").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("Health").onFirst().assertIsDisplayed()
            compose.onNodeWithContentDescription("ホーム").assertIsDisplayed()
            compose.onNodeWithContentDescription("プロフィール").assertIsDisplayed()
            compose.onAllNodesWithText("概要").onFirst().assertIsDisplayed()
            // 共有・ブラウズ・手動追加は廃止されていること
            compose.onNodeWithText("共有").assertDoesNotExist()
            compose.onNodeWithText("ブラウズ").assertDoesNotExist()
            compose.onAllNodesWithText("歩数").onFirst().assertIsDisplayed()
            Thread.sleep(900)
            captureScreenshot(context, "health-summary-live.png")

            // 歩数詳細画面へ遷移
            compose.onAllNodesWithText("歩数").onFirst().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("トレンド").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("日").onFirst().assertIsDisplayed()
            compose.onNodeWithText("週").assertIsDisplayed()
            compose.onAllNodesWithText("月").onFirst().assertIsDisplayed()
            compose.onNodeWithText("6か月").assertIsDisplayed()
            compose.onNodeWithText("年").assertIsDisplayed()
            compose.waitForIdle()
            Thread.sleep(500)
            captureScreenshot(context, "health-detail-live.png")

            // すべて表示 → 歩数のハイライト → すべてのハイライト
            compose.onNodeWithText("すべて表示").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("歩数のハイライト").fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(400)
            captureScreenshot(context, "health-highlights-live.png")

            compose.onNode(hasScrollAction()).performScrollToNode(hasText("すべてのハイライトを表示"))
            compose.onNodeWithText("すべてのハイライトを表示").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("ヘルスケアのハイライト").fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(400)
            captureScreenshot(context, "health-all-highlights-live.png")

            // 概要ルートへ戻ってから日本縦断マップを確認
            repeat(3) {
                androidx.test.espresso.Espresso.pressBack()
                compose.waitForIdle()
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("概要").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollAction()).performScrollToNode(hasText("日本縦断マップ"))
            compose.onNodeWithText("日本縦断マップ").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("東京都").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(store.dailyStepGoal >= 1_000L && today.year >= 2026)
        }
    }

    private fun captureScreenshot(context: Context, name: String) {
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), name).outputStream().use { stream ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
        }
        bitmap.recycle()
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
