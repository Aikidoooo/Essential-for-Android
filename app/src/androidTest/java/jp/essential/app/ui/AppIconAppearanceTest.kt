package jp.essential.app.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.AppIconManager
import jp.essential.app.AppLauncherIcon
import jp.essential.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 全背景で表示モードが独立し、再起動後も両方の選択を保持することを確認する。 */
class AppIconAppearanceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun allBackgroundsSupportBothModesWithoutChangingTheirSelection() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val progress = context.getSharedPreferences("app_progress", Context.MODE_PRIVATE)
        val originalXp = progress.getInt("total_xp", 0)
        val level60Xp = (1 until 60).sumOf { jp.essential.app.profile.requiredAppXp(it) }
        progress.edit().putInt("total_xp", maxOf(originalXp, level60Xp)).commit()
        val originalIcon = AppIconManager.load(context)
        val originalLauncherIcon = AppIconManager.loadLauncherIcon(context)
        val originalDark = preferences.getBoolean("dark_theme", false)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            compose.onNodeWithContentDescription("プロフィール").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("設定").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("設定").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("ダークテーマ").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollAction()).performScrollToNode(hasText("アプリ背景"))
            compose.onNodeWithText("アプリ背景").performClick()
            for (dark in listOf(false, true)) {
                compose.onNode(hasScrollAction()).performScrollToIndex(0)
                compose.waitForIdle()
                compose.waitUntil(5_000) {
                    compose.onAllNodesWithTag("settings-theme-toggle", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                val toggle = compose.onNodeWithTag("settings-theme-toggle", useUnmergedTree = true)
                if (preferences.getBoolean("dark_theme", false) != dark) toggle.performClick()
                compose.waitForIdle()
                for (option in AppIconManager.options) {
                    val light = option.backgroundColors(false)
                    val night = option.backgroundColors(true)
                    for (index in 0..1) {
                        assertTrue("${option.id}のライト背景で本文のコントラストを確保", androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.BLACK, light[index]) >= 4.5)
                        assertTrue("${option.id}のダーク背景で本文のコントラストを確保", androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.WHITE, night[index]) >= 4.5)
                    }
                    // 下部タブとの重なりに左右されず、各選択項目の操作と状態の連動を検証する。
                    compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag("app-background-${option.id}"))
                    compose.onNodeWithTag("app-background-${option.id}")
                        .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
                    compose.waitForIdle()
                    assertEquals(option.id, AppIconManager.load(context).id)
                    assertEquals(dark, preferences.getBoolean("dark_theme", false))
                    assertLauncherAppearance(context, originalLauncherIcon)
                }
                compose.onNode(hasScrollAction()).performScrollToIndex(0)
                compose.waitForIdle()
                compose.onNodeWithTag("settings-theme-toggle", useUnmergedTree = true).performClick()
                compose.waitForIdle()
                assertEquals("reference", AppIconManager.load(context).id)
                assertEquals(!dark, preferences.getBoolean("dark_theme", false))
                assertLauncherAppearance(context, originalLauncherIcon)
            }
            scenario.recreate()
            compose.waitForIdle()
            assertEquals("reference", AppIconManager.load(context).id)
            assertEquals(false, preferences.getBoolean("dark_theme", true))
        } finally {
            scenario.close()
            AppIconManager.apply(context, originalIcon)
            progress.edit().putInt("total_xp", originalXp).commit()
            preferences.edit().putBoolean("dark_theme", originalDark).commit()
            AppIconManager.syncLauncherAppearance(context, originalLauncherIcon)
        }
    }

    @Suppress("DEPRECATION")
    private fun assertLauncherAppearance(context: Context, expectedIcon: AppLauncherIcon) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        val activities = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        assertEquals(1, activities.size)
        assertEquals(AppIconManager.launcherClassName(expectedIcon.aliasName), activities.single().activityInfo.name)
        assertEquals(expectedIcon.mipmapRes, activities.single().iconResource)
        val activityManager = context.getSystemService(android.app.ActivityManager::class.java)
        val currentTask = activityManager?.appTasks?.firstOrNull()?.taskInfo?.taskDescription
        if (currentTask != null) {
            assertEquals(context.getString(jp.essential.app.R.string.app_name), currentTask.label)
        }
    }
}
