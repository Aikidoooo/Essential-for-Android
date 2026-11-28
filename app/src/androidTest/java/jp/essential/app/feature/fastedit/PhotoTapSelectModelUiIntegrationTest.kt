package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.MediaFileEngine
import jp.essential.app.feature.files.SubjectAlphaMask
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit

class PhotoTapSelectModelUiIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun uniquePixel(masks:List<SubjectAlphaMask>,subjectIndex:Int):Pair<Int,Int> {
        val subject=masks[subjectIndex]
        var strongest=31
        var bestX=-1
        var bestY=-1
        for(y in 0 until subject.height)for(x in 0 until subject.width) {
            val confidence=subject.alpha[y*subject.width+x].toInt() and 255
            val sourceX=subject.left+x
            val sourceY=subject.top+y
            if(confidence>strongest && photoSubjectIndexAt(masks,sourceX,sourceY)==subjectIndex) {
                strongest=confidence
                bestX=sourceX
                bestY=sourceY
            }
        }
        require(bestX>=0 && bestY>=0) { "選択対象のconfidence pixelがありません: $subjectIndex" }
        return bestX to bestY
    }

    private fun canvasState():String=compose.onAllNodesWithTag("photo-tap-select-canvas").fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.StateDescription).orEmpty()

    private fun canvasError():String=compose.onAllNodesWithTag("photo-tap-select-error").fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

    private fun waitForCanvasReady() { compose.waitUntil(20000) { canvasState()=="表示中" } }

    private fun waitForCanvasUpdate() {
        compose.waitUntil(20000) { canvasState()!="表示中" || canvasError().isNotEmpty() }
        compose.waitUntil(20000) { canvasState()=="表示中" || canvasError().isNotEmpty() }
        assertTrue("Tap Select canvasの更新: ${canvasError()}",canvasError().isEmpty())
    }

    @Test fun installedModelTapSelectAppliesOnlyTheTappedIndividualSubject()=runBlocking<Unit> {
        val options=SubjectSegmenterOptions.Builder().enableMultipleSubjects(
            SubjectSegmenterOptions.SubjectResultOptions.Builder().enableConfidenceMask().build()).build()
        val segmenter=SubjectSegmentation.getClient(options)
        val available=try {
            Tasks.await(ModuleInstall.getClient(context).areModulesAvailable(segmenter),30,TimeUnit.SECONDS).areModulesAvailable()
        } catch(error:Exception) {
            assumeNoException("複数被写体モデルのローカル状態を確認できませんでした",error)
            false
        } finally { segmenter.close() }
        assumeTrue("モデルが端末にないため、取得要求を出さずUI試験を省略しました",available)

        val source=PhotoEditFixture.bitmap()
        val masks=try { MediaFileEngine(context).subjectAlphaMasks(source) }
        catch(error:Exception) { source.recycle();throw error }
        assertTrue("実モデルが個別被写体を2件以上返す",masks.size>=2)
        val selectedPoint=uniquePixel(masks,0)
        val untouchedPoint=uniquePixel(masks,1)
        Log.i("PhotoTapSelectModelProbe","ui_subjects=${masks.size} selected_point=$selectedPoint untouched_point=$untouchedPoint")

        var applied:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoSelectionSheet(source,PhotoDocument(),null,{}, {},{ value -> applied=value })
                }
            } }
            compose.onNodeWithTag("photo-selection-tap-select-open").performScrollTo().performClick()
            waitForCanvasReady()
            compose.onNodeWithTag("photo-tap-select-canvas").performTouchInput {
                click(Offset(width*((selectedPoint.first+.5f)/source.width),height*((selectedPoint.second+.5f)/source.height)))
            }
            waitForCanvasUpdate()
            compose.onNodeWithTag("photo-tap-select-apply").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()

            val selection=requireNotNull(applied)
            val cache=PhotoLayerMaskCache()
            val actual=cache.bitmap(selection,source.width,source.height,source=source).copy(Bitmap.Config.ARGB_8888,false)!!
            try {
                assertTrue("タップした実モデル被写体を選択する",Color.alpha(actual.getPixel(selectedPoint.first,selectedPoint.second))>31)
                assertEquals("別の実モデル被写体は選択しない",0,Color.alpha(actual.getPixel(untouchedPoint.first,untouchedPoint.second)))
                assertEquals("背景は選択しない",0,Color.alpha(actual.getPixel(120,100)))
            } finally { actual.recycle();cache.clear() }
        } finally { scenario.close();source.recycle() }
    }
}
