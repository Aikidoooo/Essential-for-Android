package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmCompositionWorkspaceTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun change(tag:String,value:Float) = compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    @Test fun titlesLayersTransitionsAndOverlapSeekShareHistoryAndPreview() {
        val (source,file)=FilmEditFixture.video(context)
        val first=FilmClip(file);val second=FilmClip(file.copy(name="クリップ2"))
        val initial=FilmProject(listOf(first,second),visuals=listOf(FilmVisualLayer(file,settings=FastEditSettings(volume=0f),scale=.3f)))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { FilmProjectWorkspace(file,{},initial) { latest=it } } } }
            compose.onNodeWithContentDescription("テキスト").performScrollTo().performClick()
            compose.onNodeWithTag("film-title-add").performClick()
            compose.onNodeWithTag("film-title-text").performTextInput("Essential")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            change("film-title-size",.12f)
            compose.onNodeWithTag("film-title-apply").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("Essential",latest.titles.single().text);assertEquals(.12f,latest.titles.single().size,.001f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertTrue(latest.titles.isEmpty()) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            change("film-visual-opacity",.4f)
            compose.onNodeWithTag("film-visual-apply").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(.4f,latest.visuals.single().opacity,.001f) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(1f,latest.visuals.single().opacity,0f) }
            compose.onNodeWithContentDescription("接続").performScrollTo().performClick()
            compose.onNodeWithTag("film-transition-Dissolve").performClick()
            compose.onNodeWithTag("film-transition-duration").assertIsDisplayed().performSemanticsAction(SemanticsActions.SetProgress) { it(600f) }
            compose.onNodeWithTag("film-transition-apply").performClick()
            compose.runOnIdle { assertEquals(5400L,latest.durationMillis);assertEquals(2400L,latest.offsetOf(second.id)) }
            change("film-project-seek",2700f)
            compose.waitUntil(8000) { latest.selectedId==second.id }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("再生").fetchSemanticsNodes().singleOrNull()?.config?.contains(SemanticsProperties.Disabled)==false }
            compose.onNodeWithTag("film-overlay-preview").assertIsDisplayed()
            compose.onNodeWithText("レイヤーを表示できません").assertDoesNotExist()
            compose.waitUntil(8000) {
                val main=compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)=="映像を表示中"
                val layers=compose.onAllNodes(SemanticsMatcher("映像レイヤー") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("film-visual-content-")==true }).fetchSemanticsNodes()
                main && layers.isNotEmpty() && layers.all { it.config.getOrNull(SemanticsProperties.StateDescription)=="映像を表示中" }
            }
            compose.waitForIdle()
            compose.waitUntil(15000) {
                val frames = compose.onAllNodesWithTag("film-sequence-frames", useUnmergedTree = true).fetchSemanticsNodes()
                frames.size == latest.clips.size &&
                    frames.all { it.config.getOrNull(SemanticsProperties.StateDescription) == "フレームを表示中" }
            }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val bounds=compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInWindow
            var colored=0
            for(y in bounds.top.toInt() until bounds.bottom.toInt() step 8)for(x in bounds.left.toInt() until bounds.right.toInt() step 8) {
                val p=screenshot.getPixel(x.coerceIn(0,screenshot.width-1),y.coerceIn(0,screenshot.height-1))
                val channels=listOf(android.graphics.Color.red(p),android.graphics.Color.green(p),android.graphics.Color.blue(p))
                if(channels.max()-channels.min()>40 && channels.max()>80)colored++
            }
            assertTrue("プレビューに試験動画の色が表示される: $colored",colored>10)
            File(context.getExternalFilesDir(null),"film-composition-studio-20261025.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(FilmTransition.Cut,latest.clips.first().transition);assertEquals(6000L,latest.durationMillis) }
        } finally { scenario.close();source.delete() }
    }
}
