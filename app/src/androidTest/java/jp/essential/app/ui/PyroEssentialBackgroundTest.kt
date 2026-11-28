package jp.essential.app.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.AppIconManager
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Pyro Essential（マーヴィカ）の動き・火の粉と停止時の同一描画を実描画で確認する。 */
class PyroEssentialBackgroundTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun embersRiseFromBottomAndFadeOut() {
        assertTrue("発生直前は透明", pyroEmberOpacity(0f, false) == 0f)
        assertTrue("下方から上昇中は明るく光る", pyroEmberOpacity(.18f, false) > .9f)
        assertTrue("短命の火の粉は中上段で消える", pyroEmberOpacity(.75f, true) == 0f)
        assertTrue("上端で消える", pyroEmberOpacity(1f, false) == 0f)
    }

    @Test fun characterAndEmbersAnimateAndStopInBothModes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val enabled = mutableStateOf(true)
        val dark = mutableStateOf(true)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = dark.value) {
                        Box(Modifier.fillMaxSize().testTag("pyro-background")) {
                            AnimatedBackdrop(AppIconManager.optionForId("ruby"), motionEnabled = false)
                            ThemeMotifBackground("ruby", dark.value, motionEnabled = enabled.value)
                        }
                    }
                }
            }
            compose.mainClock.autoAdvance = false
            compose.mainClock.advanceTimeBy(1500)
            for (mode in listOf(true, false)) {
                compose.runOnIdle { dark.value = mode; enabled.value = true }
                compose.mainClock.advanceTimeBy(200)
                val first = compose.onNodeWithTag("pyro-background").captureToImage().asAndroidBitmap()
                compose.mainClock.advanceTimeBy(1400)
                val second = compose.onNodeWithTag("pyro-background").captureToImage().asAndroidBitmap()
                assertFalse("Pyro Essentialの動きで描画が変化する", first.sameAs(second))
                var characterChangedPixels = 0
                for (y in (first.height * .20f).toInt() until (first.height * .75f).toInt() step 2) {
                    for (x in (first.width * .18f).toInt() until (first.width * .82f).toInt() step 2) {
                        if (first.getPixel(x, y) != second.getPixel(x, y)) characterChangedPixels++
                    }
                }
                assertTrue("キャラクター領域の画素が変化する ($characterChangedPixels)", characterChangedPixels > 100)
                java.io.File(context.getExternalFilesDir(null), "pyro-${if (mode) "dark" else "light"}.png")
                    .outputStream().use { second.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                compose.runOnIdle { enabled.value = false }
                compose.mainClock.advanceTimeBy(100)
                val stopped = compose.onNodeWithTag("pyro-background").captureToImage().asAndroidBitmap()
                compose.mainClock.advanceTimeBy(2000)
                val later = compose.onNodeWithTag("pyro-background").captureToImage().asAndroidBitmap()
                assertTrue("停止中は描画が変わらない", stopped.sameAs(later))
                listOf(first, second, stopped, later).forEach { it.recycle() }
            }
        } finally {
            compose.mainClock.autoAdvance = true
            scenario.close()
        }
    }
}
