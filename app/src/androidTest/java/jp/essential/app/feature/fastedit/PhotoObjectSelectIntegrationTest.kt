package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class PhotoObjectSelectIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun openSelectionSheet(scenario:ActivityScenario<MainActivity>,source:Bitmap,document:PhotoDocument,
        maskProvider:suspend (Bitmap)->Bitmap,onDraft:(PhotoLayerMask)->Unit,onApply:(PhotoLayerMask)->Unit,onCancel:()->Unit) {
        scenario.onActivity { activity -> activity.setContent {
            EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,document,null,onDraft,onCancel,onApply,subjectMaskProvider=maskProvider)
            }
        } }
    }

    private fun openObjectSelect() {
        compose.onNodeWithTag("photo-selection-object-select-open").performScrollTo().performClick()
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("photo-object-select-canvas").fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
        }
    }

    @Test fun fastObjectSelectUsesPromptBoxAndPersistsWithoutChangingConfirmedRegions()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val originalBytes=input.readBytes()
        val engine=PhotoEditEngine(context)
        val source=engine.load(reference)
        val initial=PhotoDocument(selection=PhotoRegion(.05f,.05f,.95f,.95f),rotation=1,mirror=true,removeBackground=true,
            subject=PhotoAdjustments(exposure=.2f),background=PhotoAdjustments(contrast=-.15f))
            .capturePhotoCutout().capturePhotoRegionalSelection()
        val providerWidth=AtomicInteger();val providerHeight=AtomicInteger()
        var applied:PhotoLayerMask?=null;var observedDraft:PhotoLayerMask?=null;var parentCancelled=false;var entry:EditorProjectEntry?=null;var png:File?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            openSelectionSheet(scenario,source,initial,{crop ->
                providerWidth.set(crop.width);providerHeight.set(crop.height)
                Bitmap.createBitmap(crop.width,crop.height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            },{observedDraft=it},{applied=it},{parentCancelled=true})
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-object-select-open").fetchSemanticsNodes().isNotEmpty() }
            openObjectSelect()
            compose.onNodeWithTag("photo-object-select-fast").assertIsSelected()
            val canvas=compose.onNodeWithTag("photo-object-select-canvas")
            canvas.performTouchInput {
                swipe(Offset(width*.16f,height*.16f),Offset(width*.84f,height*.84f),500)
            }
            val selectionCreated=runCatching {
                compose.waitUntil(20000) { providerWidth.get()>0 && compose.onAllNodesWithTag("photo-object-select-canvas").fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(SemanticsProperties.StateDescription)=="選択済み" }
            }.isSuccess
            val canvasState=compose.onAllNodesWithTag("photo-object-select-canvas").fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.StateDescription)
            assertTrue("高速選択UIがドラッグを受け取る: state=$canvasState provider=${providerWidth.get()}x${providerHeight.get()}",selectionCreated)
            assertTrue("高速モードは推論画像の長辺を512px以下へ制限する: ${providerWidth.get()}x${providerHeight.get()}",
                maxOf(providerWidth.get(),providerHeight.get()) in 1..512)
            compose.onNodeWithTag("photo-object-select-undo").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-object-select-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-object-select-redo").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-object-select-undo").assertIsEnabled()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-object-select-canvas").fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.StateDescription)=="選択済み" }
            compose.onNodeWithTag("photo-object-select-apply").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-object-select-canvas").fetchSemanticsNodes().isEmpty() }
            compose.waitForIdle()
            compose.runOnIdle {
                assertFalse("子画面の適用で親選択を取消さない",parentCancelled)
                assertNull("子画面の適用は親画面の確定を呼ばない",applied)
            }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-apply").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle { assertNotNull("親の選択画面へ結果を確定",applied) }

            val selected=requireNotNull(applied)
            val geometry=PhotoDisplayGeometry(initial,source.width.toFloat()/source.height)
            val bounds=photoObjectPromptBounds(source.width,source.height,geometry,PhotoPoint(.16f,.16f),PhotoPoint(.84f,.84f))
            val raster=requireNotNull(selected.rasterAlpha)
            assertEquals(source.width,raster.width);assertEquals(source.height,raster.height)
            val alpha=raster.decode()
            try {
                assertEquals(255,Color.alpha(alpha.getPixel(bounds.centerX(),bounds.centerY())))
                assertEquals(0,Color.alpha(alpha.getPixel(if(bounds.left>0)bounds.left-1 else source.width-1,if(bounds.left>0)bounds.centerY() else 0)))
            } finally { alpha.recycle() }

            val committed=initial.copy(selection=null,selectionMask=selected)
            assertTrue(committed.cutoutCaptured && committed.regionalCaptured)
            assertEquals(initial.cutoutMask,committed.cutoutMask)
            assertEquals(initial.regionalMask,committed.regionalMask)
            entry=EditorProjectStore(context).savePhoto(reference,committed,null)
            val restored=EditorProjectStore(context).load(entry!!.id).photo!!
            assertEquals("Project保存／再読込",committed,restored)
            assertArrayEquals("選択作成で元素材bytesは変えない",originalBytes,input.readBytes())
            val before=engine.render(source,initial)
            val after=engine.render(source,restored)
            try { assertTrue("選択だけでは確定済み編集画素を変えない",before.sameAs(after)) }
            finally { before.recycle();after.recycle() }
            val expectedPng=engine.render(source,restored)
            png=engine.export(reference,restored,null,false)
            val decoded=BitmapFactory.decodeFile(png!!.absolutePath)!!
            try { assertTrue("Project再読込後のPNG全画素",expectedPng.sameAs(decoded)) }
            finally { expectedPng.recycle();decoded.recycle() }
        } finally {
            scenario.close();png?.delete();entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source.recycle();engine.releaseLayerCache();input.delete()
        }
    }

    @Test fun preciseObjectSelectCanBeCancelledWithoutApplyingToParent() {
        val (input,reference)=PhotoEditFixture.file(context)
        val source=BitmapFactory.decodeFile(input.absolutePath)!!
        val initial=PhotoDocument(selection=PhotoRegion(.12f,.12f,.82f,.86f))
        var applied:PhotoLayerMask?=null;var observedDraft:PhotoLayerMask?=null;var parentCancelled=false
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            openSelectionSheet(scenario,source,initial,{crop -> Bitmap.createBitmap(crop.width,crop.height,Bitmap.Config.ARGB_8888).apply {
                Canvas(this).drawCircle(width/2f,height/2f,minOf(width,height)*.35f,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE })
            } },{observedDraft=it},{applied=it},{parentCancelled=true})
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-object-select-open").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(10000) { observedDraft!=null }
            openObjectSelect()
            compose.onNodeWithTag("photo-object-select-precise").performClick().assertIsSelected()
            compose.onNodeWithTag("photo-object-select-canvas").performTouchInput {
                swipe(Offset(width*.16f,height*.18f),Offset(width*.84f,height*.82f),420)
            }
            compose.waitUntil(20000) { compose.onAllNodesWithTag("photo-object-select-canvas").fetchSemanticsNodes().singleOrNull()
                ?.config?.getOrNull(SemanticsProperties.StateDescription)=="選択済み" }
            compose.onNodeWithTag("photo-object-select-cancel").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-apply").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle {
                assertNull("子画面取消では親の適用callbackを呼ばない",applied)
                assertFalse("親の選択シートは閉じない",parentCancelled)
                assertEquals("子画面を開く前の選択下書きを維持",PhotoLayerMask(initial.selection!!),observedDraft)
            }
        } finally { scenario.close();source.recycle();input.delete() }
    }

}
