package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoEditWorkspaceTest{
    @get:Rule val compose=createEmptyComposeRule()
    private var activeActivity:MainActivity?=null
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun capture(name:String){
        compose.waitForIdle()
        // ガラスの共有描画レイヤーも、画面全体を更新してから撮影する。
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            activeActivity?.window?.decorView?.requestLayout()
            activeActivity?.window?.decorView?.invalidate()
        }
        compose.waitForIdle();Thread.sleep(300)
        val bitmap=compose.onNodeWithTag("photo-edit-workspace").captureToImage().asAndroidBitmap()
        File(context.getExternalFilesDir(null),name).outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun automaticEnhancementTargetEditsAndExportPanelAreConnected(){
        val(source,file)=PhotoEditFixture.file(context)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try{
            scenario.onActivity{activity->activeActivity=activity;activity.setContent{EssentialTheme(darkTheme=false){
                PhotoEditWorkspace(file,{}, {}, maskProvider={PhotoEditFixture.mask(it.width,it.height)})
            }}}
            compose.waitUntil(8000){compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty()}
            capture("photo-edit-glass.png")
            compose.onNodeWithContentDescription("自動",substring=false).performClick()
            compose.onNodeWithTag("photo-auto").assertIsSelected()
            compose.onNodeWithContentDescription("強化",substring=false).performClick()
            compose.onNodeWithTag("photo-enhance").assertIsSelected()
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.onNodeWithTag("photo-enhance").assertIsNotSelected()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithTag("photo-enhance").assertIsSelected()
            compose.onNodeWithContentDescription("被写体",substring=false).performScrollTo().performClick()
            compose.onNodeWithText("被写体を調整").assertIsDisplayed()
            compose.onNodeWithTag("photo-brightness").performSemanticsAction(SemanticsActions.SetProgress){it(.2f)}
            compose.onNodeWithTag("photo-apply").performClick()
            compose.onNodeWithContentDescription("背景",substring=false).performScrollTo().performClick()
            compose.onNodeWithText("背景を調整").assertIsDisplayed()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.onNodeWithContentDescription("プレビューを拡大",substring=false).performClick()
            compose.onNodeWithContentDescription("編集画面に戻る").assertExists()
            capture("photo-edit-viewer.png")
            compose.onNodeWithContentDescription("編集画面に戻る").performClick()
            compose.onNodeWithContentDescription("アニメーション化").performScrollTo().performClick()
            compose.onNodeWithTag("photo-save-animation").performScrollTo().assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithTag("photo-save-png").performScrollTo().assertIsDisplayed().assertIsEnabled()
        }finally{scenario.close();source.delete()}
    }
    @Test fun manualRegionPaintTextAndUndoWorkWithoutRecognitionModule(){
        val(source,file)=PhotoEditFixture.file(context)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try{
            scenario.onActivity{activity->activeActivity=activity;activity.setContent{EssentialTheme(darkTheme=true){
                PhotoEditWorkspace(file,{}, {}, maskProvider={throw IllegalStateException("認識モジュールなし")})
            }}}
            compose.waitUntil(8000){compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("被写体",substring=false).performScrollTo().performClick()
            compose.waitUntil(5000){compose.onAllNodesWithText("自動選択を利用できません。",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("photo-canvas").performTouchInput{swipe(Offset(width*.25f,height*.25f),Offset(width*.75f,height*.75f),400)}
            compose.onNodeWithText("被写体を調整").assertIsDisplayed()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.onNodeWithContentDescription("ペイント").performScrollTo().performClick()
            compose.onNodeWithTag("photo-canvas").performTouchInput{swipe(Offset(width*.3f,height*.3f),Offset(width*.7f,height*.45f),300)}
            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.onNodeWithText("完了",substring=false).performClick()
            compose.onNodeWithContentDescription("テキスト追加").performScrollTo().performClick()
            compose.onNodeWithTag("photo-text-input").performTextInput("Photo Edit")
            compose.onNodeWithTag("photo-apply").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled()
            capture("photo-edit-tools.png")
        }finally{scenario.close();source.delete()}
    }
}
