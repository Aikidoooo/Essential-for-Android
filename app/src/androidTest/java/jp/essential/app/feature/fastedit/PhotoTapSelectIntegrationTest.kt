package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.feature.files.SubjectAlphaMask
import jp.essential.app.ui.theme.EssentialTheme
import jp.essential.app.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoTapSelectIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun subject(left:Int,top:Int,width:Int,height:Int,cx:Float,cy:Float,radius:Float)=SubjectAlphaMask(
        left,top,width,height,ByteArray(width*height) { index ->
            val x=index%width+.5f;val y=index/width+.5f
            if((x-cx)*(x-cx)+(y-cy)*(y-cy)<=radius*radius)255.toByte() else 0
        })

    private fun recognizedSubjects()=listOf(subject(245,105,190,190,95f,95f,82f),subject(435,60,80,80,40f,40f,34f))

    private fun combinedAlpha(width:Int,height:Int,subjects:List<SubjectAlphaMask>):ByteArray {
        val result=ByteArray(width*height)
        subjects.forEach { mask ->
            for(y in 0 until mask.height)for(x in 0 until mask.width) {
                val index=(mask.top+y)*width+mask.left+x
                val alpha=mask.alpha[y*mask.width+x].toInt() and 255
                if(alpha>(result[index].toInt() and 255))result[index]=alpha.toByte()
            }
        }
        return result
    }

    private fun tapCanvasState()=compose.onAllNodesWithTag("photo-tap-select-canvas").fetchSemanticsNodes().singleOrNull()
        ?.config?.getOrNull(SemanticsProperties.StateDescription).orEmpty()

    private fun tapCanvasError()=compose.onAllNodesWithTag("photo-tap-select-error").fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

    private fun waitForTapCanvasReady() { compose.waitUntil(15000) { tapCanvasState()=="表示中" } }

    private fun waitForTapCanvasUpdate() {
        compose.waitUntil(15000) { tapCanvasState()!="表示中" || tapCanvasError().isNotEmpty() }
        compose.waitUntil(15000) { tapCanvasState()=="表示中" || tapCanvasError().isNotEmpty() }
        assertTrue("タップ選択後にcanvasを再描画できる: ${tapCanvasError()}",tapCanvasError().isEmpty())
    }

    @Test fun tapAddUndoRedoApplyAndProjectReopenKeepSelectedSubjectsAndConfirmedRegions()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val originalBytes=input.readBytes()
        val source=PhotoEditFixture.bitmap()
        val initial=PhotoDocument(selection=PhotoRegion(.1f,.1f,.9f,.9f),removeBackground=true,
            subject=PhotoAdjustments(exposure=.2f),background=PhotoAdjustments(contrast=-.15f))
            .capturePhotoCutout().capturePhotoRegionalSelection()
        var applied:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        val engine=PhotoEditEngine(context)
        try {
            val display=initial.copy(selection=null,selectionMask=PhotoLayerMask())
            val preview=renderPhotoMaskEditorPreview(engine,source,display,PhotoLayer.Adjustment(PhotoAdjustmentLayer(id="tap-select-preview")),
                PhotoLayerMask(density=0f),null,true,PhotoMaskOverlayMode.ColorOverlay,PhotoMaskOverlayColor.Blue.color,.48f)
            preview.recycle()
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoSelectionSheet(source,initial,null,{}, {},{ value -> applied=value },
                        subjectAlphaMaskProvider={ recognizedSubjects() })
                }
            } }
            compose.onNodeWithTag("photo-selection-tap-select-open").performScrollTo().performClick()
            waitForTapCanvasReady()
            val canvas=compose.onNodeWithTag("photo-tap-select-canvas")
            canvas.performTouchInput { click() }
            waitForTapCanvasUpdate()
            compose.onNodeWithTag("photo-tap-select-undo").assertIsEnabled()
            compose.onNodeWithTag("photo-tap-select-mode-add").performClick()
            waitForTapCanvasReady()
            canvas.performTouchInput { click(Offset(width*(475f/640f),height*(100f/420f))) }
            waitForTapCanvasUpdate()
            compose.onNodeWithTag("photo-tap-select-undo").assertIsEnabled()
            compose.onNodeWithTag("photo-tap-select-undo").assertIsEnabled().performClick()
            compose.waitUntil(15000) { runCatching { compose.onNodeWithTag("photo-tap-select-redo").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("photo-tap-select-redo").performClick()
            compose.waitUntil(15000) { runCatching { compose.onNodeWithTag("photo-tap-select-apply").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("photo-tap-select-apply").performClick()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()

            val selected=requireNotNull(applied)
            val committed=initial.copy(selection=null,selectionMask=selected).preservePhotoEditRegionsFrom(initial)
            assertEquals("確定済みの背景除去領域は保持",initial.cutoutMask,committed.cutoutMask)
            assertEquals("確定済みの被写体／背景補正領域は保持",initial.regionalMask,committed.regionalMask)
            assertTrue(committed.cutoutCaptured && committed.regionalCaptured)
            saved=EditorProjectStore(context).savePhoto(reference,committed,null)
            val reopened=EditorProjectStore(context).load(saved.id).photo!!
            assertEquals("Photo Projectの保存／読み戻し",committed,reopened)
            val cache=PhotoLayerMaskCache()
            val actual=cache.bitmap(reopened.selectionMask!!,source.width,source.height,source=source).copy(Bitmap.Config.ARGB_8888,false)!!
            try {
                assertEquals("1つ目の被写体",255,Color.alpha(actual.getPixel(340,200)))
                assertEquals("加算した2つ目の被写体",255,Color.alpha(actual.getPixel(475,100)))
                assertEquals("背景は未選択",0,Color.alpha(actual.getPixel(120,100)))
            } finally { actual.recycle();cache.clear() }
            val before=engine.render(source,initial)
            val after=engine.render(source,reopened)
            try { assertTrue("一般選択で確定済み編集画素を変えない",before.sameAs(after)) }
            finally { before.recycle();after.recycle() }
            assertArrayEquals("元画像bytesを変更しない",originalBytes,input.readBytes())
        } finally {
            scenario.close();source.recycle();engine.releaseLayerCache();input.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun subtractTapRemovesOnlyTappedSubjectAndUndoRedoRestoreTheCombinedSelection()=runBlocking<Unit> {
        val source=PhotoEditFixture.bitmap()
        val subjects=recognizedSubjects()
        val initialAlpha=combinedAlpha(source.width,source.height,subjects)
        val initialMask=PhotoLayerMask(rasterAlpha=PhotoRasterAlpha.fromAlpha(source.width,source.height,initialAlpha))
        var applied:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoSelectionSheet(source,PhotoDocument(selectionMask=initialMask),null,{}, {},{ value -> applied=value },
                        subjectAlphaMaskProvider={ subjects })
                }
            } }
            compose.onNodeWithTag("photo-selection-tap-select-open").performScrollTo().performClick()
            waitForTapCanvasReady()
            compose.onNodeWithTag("photo-tap-select-mode-subtract").performClick()
            waitForTapCanvasReady()
            compose.onNodeWithTag("photo-tap-select-canvas").performTouchInput {
                click(Offset(width*(475f/640f),height*(100f/420f)))
            }
            waitForTapCanvasUpdate()
            compose.onNodeWithTag("photo-tap-select-undo").assertIsEnabled().performClick()
            compose.waitUntil(15000) { runCatching { compose.onNodeWithTag("photo-tap-select-redo").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("photo-tap-select-redo").performClick()
            compose.waitUntil(15000) { runCatching { compose.onNodeWithTag("photo-tap-select-apply").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("photo-tap-select-apply").performClick()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()

            val selected=requireNotNull(applied)
            val cache=PhotoLayerMaskCache()
            val actual=cache.bitmap(selected,source.width,source.height,source=source).copy(Bitmap.Config.ARGB_8888,false)!!
            try {
                assertEquals("減算後も残す被写体",255,Color.alpha(actual.getPixel(340,200)))
                assertEquals("タップした被写体だけ減算",0,Color.alpha(actual.getPixel(475,100)))
                assertEquals("背景は未選択",0,Color.alpha(actual.getPixel(120,100)))
            } finally { actual.recycle();cache.clear() }
        } finally { scenario.close();source.recycle() }
    }
}
