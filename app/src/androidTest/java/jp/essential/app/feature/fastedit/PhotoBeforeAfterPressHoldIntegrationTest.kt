package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.ViewConfiguration
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class PhotoBeforeAfterPressHoldIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun beginCanvasHold(canvas: SemanticsNodeInteraction) {
        canvas.performTouchInput { down(center) }

        val indicator=compose.onNodeWithTag("photo-version-original-indicator")
        val timeoutMillis=ViewConfiguration.getLongPressTimeout().toLong()
        val beforeTimeoutMillis=(timeoutMillis/2L).coerceAtLeast(1L)
        val waitStartedAt=SystemClock.uptimeMillis()
        compose.waitUntil(timeoutMillis+500L) {
            SystemClock.uptimeMillis()-waitStartedAt>=beforeTimeoutMillis
        }
        indicator.assertDoesNotExist()

        // DOWNだけでは実時間の長押しtimeoutは発火しないため、semanticsが出るまで指を保持して待つ。
        compose.waitUntil(timeoutMillis+1_500L) {
            compose.onAllNodesWithTag("photo-version-original-indicator").fetchSemanticsNodes().isNotEmpty()
        }
        indicator.assertExists()
    }

    @Test fun holdingCanvasShowsOriginalAndReleaseRestoresCurrentWithoutChangingHistory() {
        val (source,file)=PhotoEditFixture.file(context)
        val expectedSource=PhotoEditFixture.bitmap()
        val initial=PhotoDocument(all=PhotoAdjustments(exposure=.25f))
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        var originalFrame:Bitmap?=null
        var currentFrame:Bitmap?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()?.let { node ->
                    runCatching { node.config[SemanticsProperties.StateDescription]=="表示中" }.getOrDefault(false)
                }==true
            }
            val sourcePixel=expectedSource.getPixel(320,210)
            val canvas=compose.onNodeWithTag("photo-canvas")

            canvas.performTouchInput { down(center);moveBy(Offset(width*.1f,0f),100);up() }
            compose.onNodeWithTag("photo-version-original-indicator").assertDoesNotExist()
            canvas.performTouchInput {
                down(0,center);down(1,center+Offset(width*.15f,0f));advanceEventTime(700);up(1);up(0)
            }
            compose.onNodeWithTag("photo-version-original-indicator").assertDoesNotExist()

            beginCanvasHold(canvas)
            originalFrame=canvas.captureToImage().asAndroidBitmap()
            assertEquals("長押し中は元画像を表示",sourcePixel,originalFrame!!.getPixel(originalFrame!!.width/2,originalFrame!!.height/2))
            compose.onNodeWithContentDescription("元に戻す",substring=false).assertIsNotEnabled()
            compose.runOnIdle { assertEquals("比較操作では編集Documentを変えない",initial,latest) }

            canvas.performTouchInput { advanceEventTime(16);up() }
            compose.onNodeWithTag("photo-version-original-indicator").assertDoesNotExist()
            currentFrame=canvas.captureToImage().asAndroidBitmap()
            assertNotEquals("指を離すと現在の編集結果へ戻る",sourcePixel,currentFrame!!.getPixel(currentFrame!!.width/2,currentFrame!!.height/2))
            compose.onNodeWithContentDescription("元に戻す",substring=false).assertIsNotEnabled()
            compose.runOnIdle { assertEquals("解放後も編集Documentと履歴は不変",initial,latest) }

            beginCanvasHold(canvas)
            canvas.performTouchInput { moveBy(Offset(width*.1f,0f),100) }
            compose.onNodeWithTag("photo-version-original-indicator").assertDoesNotExist()
            canvas.performTouchInput { up() }
            compose.runOnIdle { assertEquals("長押し後のdragも履歴を変えない",initial,latest) }

            beginCanvasHold(canvas)
            canvas.performTouchInput { down(1,center+Offset(width*.15f,0f)) }
            compose.onNodeWithTag("photo-version-original-indicator").assertDoesNotExist()
            canvas.performTouchInput { up(1);up(0) }
            compose.runOnIdle { assertEquals("長押し中の第二指も履歴を変えない",initial,latest) }
        } finally {
            scenario?.close()
            originalFrame?.recycle()
            currentFrame?.recycle()
            expectedSource.recycle()
            source.delete()
        }
    }
}
