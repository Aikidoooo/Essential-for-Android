package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PhotoKeyboardHistoryIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun workspaceRestoresPriorKeyboardFocusAndGuardsOpenMenuAndSheet() {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument()
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{},{},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            waitForCanvas()
            focusWorkspace()
            pressShortcut(redo=false, key=Key.C)
            compose.onNodeWithText("調整をコピー").assertIsDisplayed()
            compose.onNodeWithText("キャンセル").performClick()
            compose.onNodeWithTag("photo-edit-workspace").assertIsFocused()
            compose.onNodeWithContentDescription("自動").performClick()
            compose.runOnIdle { assertTrue("自動補正の変更",latest.all.automatic) }
            focusWorkspace()

            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithTag("photo-library-search-open").performClick()
            compose.onNodeWithTag("photo-library-search-query").performTextInput("sample")
            pressShortcut(redo=false)
            compose.runOnIdle { assertTrue("入力sheet中に文書Undoを実行しない",latest.all.automatic) }
            compose.onNodeWithText("キャンセル").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("photo-edit-workspace").assertIsFocused()

            pressShortcut(redo=false)
            compose.runOnIdle { assertFalse("以前フォーカスしていた編集画面へ戻してUndo",latest.all.automatic) }
            pressShortcut(redo=true)
            compose.runOnIdle { assertTrue("Ctrl+Shift+ZでRedo",latest.all.automatic) }

            compose.onNodeWithContentDescription("その他").performClick()
            pressShortcut(redo=false)
            compose.runOnIdle { assertTrue("メニュー表示中は背面Documentを変更しない",latest.all.automatic) }
            compose.onNodeWithTag("photo-expand-preview").performClick()
            compose.onNodeWithContentDescription("編集画面に戻る").assertIsDisplayed()
            pressShortcut(redo=false)
            compose.runOnIdle { assertTrue("全画面プレビュー中は背面Documentを変更しない",latest.all.automatic) }
            compose.onNodeWithContentDescription("編集画面に戻る").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("photo-edit-workspace").assertIsFocused()
            pressShortcut(redo=false)
            compose.runOnIdle { assertFalse("全画面を閉じた後にUndoへ復帰",latest.all.automatic) }
        } finally {
            scenario?.close()
            sourceFile.delete()
        }
    }

    private fun waitForCanvas() {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
                runCatching { it.config[SemanticsProperties.StateDescription]=="表示中" }.getOrDefault(false)
            }
        }
    }

    private fun focusWorkspace() {
        compose.onNodeWithTag("photo-edit-workspace")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
    }

    private fun pressShortcut(redo:Boolean, key:Key=Key.Z) {
        compose.onNodeWithTag("photo-edit-workspace").performKeyInput {
            keyDown(Key.CtrlLeft)
            if(redo)keyDown(Key.ShiftLeft)
            pressKey(key)
            if(redo)keyUp(Key.ShiftLeft)
            keyUp(Key.CtrlLeft)
        }
    }
}
