package jp.essential.app.feature.minigame

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test

class PocketTetrisTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun holdingWithoutMovingTimesOutOnlyOnce() {
        val scenario = ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) { PocketTetrisScreen({}) } } }
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { down(center) }
            Thread.sleep(1500)
            compose.onNodeWithText("-100 点   /   0 ライン   /   Lv.1").assertExists()
            Thread.sleep(1300)
            compose.onNodeWithText("-100 点   /   0 ライン   /   Lv.1").assertExists()
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { up() }
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { swipeUp() }
            compose.waitForIdle()
            compose.onNodeWithText("-100 点   /   0 ライン   /   Lv.1").assertDoesNotExist()
        } finally { scenario.close() }
    }
    @Test fun releasingWithoutThrowStillExpiresAndRestartCancelsDeadline() {
        val scenario = ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) { PocketTetrisScreen({}) } } }
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { click() }
            compose.mainClock.advanceTimeBy(1500)
            compose.waitForIdle()
            compose.onNodeWithText("-100 点   /   0 ライン   /   Lv.1").assertExists()
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { click() }
            compose.onNodeWithText("もう一度").performClick()
            compose.mainClock.advanceTimeBy(1500)
            compose.waitForIdle()
            compose.onNodeWithText("0 点   /   0 ライン   /   Lv.1").assertExists()
        } finally { scenario.close() }
    }
    @Test fun rotateThrowAndRestart() {
        val scenario = ActivityScenario.launch<MainActivity>(Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) { PocketTetrisScreen({}) } } }
            compose.onNodeWithText("Pocket Tetris").assertExists()
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { click() }
            compose.onNodeWithTag("pocket-tetris-launcher").performTouchInput { swipeUp() }
            compose.waitForIdle()
            val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            val output = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "pocket-tetris.png")
            java.io.FileOutputStream(output).use { instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            compose.onNodeWithText("0 点", substring = true).assertDoesNotExist()
            compose.onNodeWithText("もう一度").performClick()
            compose.onNodeWithText("0 点   /   0 ライン   /   Lv.1").assertExists()
        } finally { scenario.close() }
    }
}

