package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.*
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

class PhotoMaskFrameIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun ready()=compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-mask-frame-canvas").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中" }
    private fun swipe(from:PhotoPoint,to:PhotoPoint) {
        compose.onNodeWithTag("photo-mask-frame-canvas").performTouchInput { swipe(Offset(width*from.x,height*from.y),Offset(width*to.x,height*to.y),250) };ready()
    }
    @Test fun handlesTrackLinkedRotatedCanvasCancelMultiTouchAndKeepOppositeCorner() {
        val (source,file)=PhotoEditFixture.file(context);val bitmap=PhotoEditFixture.bitmap()
        val origin=PhotoMaskTransform(.5f,.5f,.8f,0f)
        val image=PhotoImageLayer(file,x=.55f,scale=.8f,rotation=15f)
        val key="image:${image.id}";val initial=PhotoLayerMask(PhotoRegion(.25f,.25f,.65f,.65f),shape=PhotoMaskShape.Ellipse,linked=true,origin=origin,pose=origin)
        val document=PhotoDocument(imageLayers=listOf(image),layerMasks=mapOf(key to initial),crop=PhotoRegion(.05f,.05f,.95f,.95f),rotation=1,mirror=true,straighten=8f)
        val aspect=640f/420f;val geometry=PhotoDisplayGeometry(document,aspect);val sampler=PhotoMaskSampler(initial,aspect,PhotoLayer.Image(image).maskTransform())
        fun display(x:Float,y:Float)=sampler.canvasPoint(x,y).let(geometry::display)
        var result:PhotoLayerMask?=null;var visible by mutableStateOf(true)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { if(visible)PhotoMaskFrameEditor(bitmap,document,PhotoLayer.Image(image),null,{visible=false},{result=it;visible=false}) } } }
            ready()
            val center=display(.45f,.45f);val moved=display(.49f,.48f)
            compose.onNodeWithTag("photo-mask-frame-canvas").performTouchInput { down(Offset(width*center.x,height*center.y));moveTo(Offset(width*moved.x,height*moved.y));cancel() };ready()
            compose.onNodeWithTag("photo-mask-frame-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-mask-frame-canvas").performTouchInput {
                down(0,Offset(width*center.x,height*center.y));moveTo(0,Offset(width*moved.x,height*moved.y),100)
                down(1,Offset(width*center.x+20,height*center.y+20));up(1);up(0)
            };ready()
            compose.onNodeWithTag("photo-mask-frame-undo").assertIsNotEnabled()
            swipe(center,moved)
            swipe(display(.69f,.68f),display(.74f,.74f))
            compose.onNodeWithTag("photo-mask-frame-undo").performClick();ready()
            compose.onNodeWithTag("photo-mask-frame-redo").performClick();ready()
            compose.onNodeWithTag("photo-mask-frame-Rectangle").performClick();ready()
            compose.onNodeWithTag("photo-mask-frame-undo").performClick();ready()
            compose.onNodeWithTag("photo-mask-frame-Ellipse").assertIsSelected()
            compose.onNodeWithTag("photo-mask-frame-view").performClick()
            compose.onNodeWithTag("photo-mask-frame-view-WhiteOnBlack").performClick();ready()
            val shot=compose.onNodeWithTag("photo-mask-frame-editor").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-mask-frame.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-mask-frame-apply").performClick()
            compose.runOnIdle {
                val value=result!!
                assertEquals(.29f,value.region.left,.003f);assertEquals(.28f,value.region.top,.003f)
                assertEquals(.74f,value.region.right,.003f);assertEquals(.74f,value.region.bottom,.003f)
                assertEquals(initial.copy(region=value.region),value)
            }
        } finally { scenario.close();bitmap.recycle();source.delete() }
    }
    @Test fun parentDraftCancelOneUndoSnapshotAndPngPreserveFrame()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val bytes=source.readBytes()
        val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f));val key="adjustment:${adjustment.id}"
        val initial=PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf(key to PhotoLayerMask(PhotoRegion(.25f,.25f,.75f,.75f),shape=PhotoMaskShape.Ellipse)))
        var latest=initial;var saved:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick();compose.onNodeWithTag("photo-mask-frame-open").performScrollTo().performClick();ready() }
        fun move()=swipe(PhotoPoint(.5f,.5f),PhotoPoint(.55f,.55f))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();move();compose.onNodeWithTag("photo-mask-frame-cancel").performClick();compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();move();compose.onNodeWithTag("photo-mask-frame-apply").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();move();compose.onNodeWithTag("photo-mask-frame-apply").performClick();compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { val region=latest.layerMasks.getValue(key).region;assertEquals(.3f,region.left,.003f);assertEquals(.8f,region.right,.003f) }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
            val store=EditorProjectStore(context);saved=store.savePhoto(file,latest)
            val restored=store.load(saved!!.id)
            assertEquals(latest.copy(layerOrder=latest.layers().map { it.key }),restored.photo)
            val engine=PhotoEditEngine(context);val bitmap=engine.load(file)
            try {
                val rendered=engine.render(bitmap,latest);val output=engine.export(file,latest,null)
                try { val decoded=BitmapFactory.decodeFile(output.absolutePath);try { assertTrue(rendered.sameAs(decoded)) } finally { decoded.recycle() } } finally { rendered.recycle();output.delete() }
            } finally { engine.releaseLayerCache();bitmap.recycle() }
            assertArrayEquals(bytes,source.readBytes())
        } finally { scenario.close();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };source.delete() }
    }
}
