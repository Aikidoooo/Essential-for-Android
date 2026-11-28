package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.IconWindowContent
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class EditorInputIsolationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun photoGapDoesNotOpenRunBehindIt() = verify(false)
    @Test fun filmGapDoesNotOpenRunBehindIt() = verify(true)
    private fun verify(video:Boolean) {
        val(source,file)=if(video) FilmEditFixture.video(context) else PhotoEditFixture.file(context)
        var runClicks=0
        var settings by mutableStateOf(FastEditSettings())
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try{
            scenario.onActivity{activity->activity.setContent{EssentialTheme(darkTheme=true){
                Box(Modifier.fillMaxSize().testTag("input-isolation-root")) {
                    IconWindowContent(true,Modifier.fillMaxSize()){visible->
                        if(visible==null) Button(onClick={runClicks++},modifier=Modifier.fillMaxSize()){Text("Run")}
                        else if(video) FilmEditWorkspace(file,settings,false,null,{settings=it},{},{},{},{})
                        else PhotoEditWorkspace(file,{}, {})
                    }
                }
            }}}
            val target=if(video)"film-preview" else "photo-canvas"
            compose.waitUntil(8000){compose.onAllNodesWithTag(target).fetchSemanticsNodes().isNotEmpty()}
            val root=compose.onNodeWithTag("input-isolation-root").fetchSemanticsNode().boundsInRoot
            val canvas=compose.onNodeWithTag(target).fetchSemanticsNode().boundsInRoot
            val y=if(video)canvas.bottom-8f else (canvas.bottom+compose.onNodeWithTag("photo-tools").fetchSemanticsNode().boundsInRoot.top)/2
            compose.onNodeWithTag("input-isolation-root").performTouchInput{repeat(3){click(Offset(root.width/2,y-root.top))}}
            compose.runOnIdle{assertEquals("編集画面の空白からRunへタップを渡さない",0,runClicks)}
        }finally{scenario.close();source.delete()}
    }
}
