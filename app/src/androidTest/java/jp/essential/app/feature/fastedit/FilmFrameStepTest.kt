package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class FilmFrameStepTest {
    @get:Rule val compose=createEmptyComposeRule()
    @Test fun rapidStepsKeepLogicalFramesAcrossSlowClipBoundary() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val (source,file)=FilmEditFixture.video(context)
        val first=FilmClip(file,FastEditSettings(end=.02f,speed=.25f))
        val second=first.copy(id="second")
        val initial=FilmProject(listOf(first,second),exportSettings=FilmExportSettings(frameRate=60))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},initial) { latest=it }
            } } }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("1フレーム進む").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            } }
            compose.onNodeWithContentDescription("1フレーム戻る").assertIsNotEnabled()
            compose.onNodeWithContentDescription("1フレーム進む").performSemanticsAction(SemanticsActions.OnClick) { action -> repeat(3) { action() } }
            compose.onNodeWithTag("film-project-time").assertTextContains("00:00:00:03",substring=true)
            val workspace = compose.onNodeWithTag("film-edit-workspace")
            workspace.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            workspace.performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithTag("film-project-time").assertTextContains("00:00:00:04",substring=true)
            workspace.performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionLeft) }
            compose.onNodeWithTag("film-project-time").assertTextContains("00:00:00:02",substring=true)
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(250f) }
            compose.runOnIdle { assertEquals(second.id,latest.selectedId) }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(50f) }
            compose.onNodeWithContentDescription("分割").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(3,latest.clips.size) }
            workspace.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            workspace.performKeyInput {
                keyDown(Key.CtrlLeft)
                pressKey(Key.Z)
                keyUp(Key.CtrlLeft)
            }
            compose.runOnIdle { assertEquals(initial.clips,latest.clips) }
            workspace.performKeyInput {
                keyDown(Key.CtrlLeft)
                keyDown(Key.ShiftLeft)
                pressKey(Key.Z)
                keyUp(Key.ShiftLeft)
                keyUp(Key.CtrlLeft)
            }
            compose.runOnIdle { assertEquals(3, latest.clips.size) }
            assertTrue(source.exists())
        } finally { scenario.close();source.delete() }
    }
}
