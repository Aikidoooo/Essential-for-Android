package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoCropFrameIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun ready() {
        try { compose.waitUntil(8000) {
            compose.onAllNodesWithTag("photo-crop-frame-canvas").fetchSemanticsNodes().singleOrNull()?.let { it.config[SemanticsProperties.StateDescription]=="表示中" }==true
        } } catch(error:Throwable) {
            println(compose.onAllNodes(isRoot(),useUnmergedTree=true).printToString())
            val shot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-crop-frame-failure.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { shot.recycle() }
            throw error
        }
    }
    private fun swipe(from:PhotoPoint,to:PhotoPoint)=compose.onNodeWithTag("photo-crop-frame-canvas").performTouchInput {
        down(Offset(width*from.x,height*from.y));moveTo(Offset(width*to.x,height*to.y),150);up()
    }

    @Test fun rotatedMirroredHandlesCancelExtraFingerUndoAndLockedRatio() {
        val source=PhotoEditFixture.bitmap();val initial=PhotoDocument(crop=PhotoRegion(.25f,.25f,.75f,.75f),rotation=1,mirror=true,flip=true,straighten=12f)
        val geometry=PhotoDisplayGeometry(initial.copy(crop=PhotoRegion(),straighten=0f),640f/420)
        fun display(x:Float,y:Float)=geometry.display(PhotoPoint(x,y))
        var result:PhotoRegion?=null;var visible by mutableStateOf(true)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { if(visible)PhotoCropFrameEditor(source,initial,null,{visible=false},{result=it;visible=false}) } } }
            ready();val center=display(.5f,.5f);val target=display(.55f,.55f)
            compose.onNodeWithTag("photo-crop-frame-canvas").performTouchInput { down(Offset(width*center.x,height*center.y));moveTo(Offset(width*target.x,height*target.y));cancel() }
            compose.onNodeWithTag("photo-crop-frame-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-crop-frame-canvas").performTouchInput {
                down(0,Offset(width*center.x,height*center.y));moveTo(0,Offset(width*target.x,height*target.y))
                down(1,Offset(width*center.x+20,height*center.y+20));up(1);up(0)
            }
            compose.onNodeWithTag("photo-crop-frame-undo").assertIsNotEnabled()
            swipe(center,target);swipe(display(.3f,.3f),display(.2f,.2f))
            compose.onNodeWithTag("photo-crop-frame-undo").performClick();compose.onNodeWithTag("photo-crop-frame-redo").performClick()
            compose.onNodeWithTag("photo-crop-frame-ratio-4:3").performScrollTo().performClick()
            val region=photoAspectCrop(PhotoRegion(.2f,.2f,.8f,.8f),640f/420,4f/3,1)
            swipe(display(region.right,region.bottom),display(region.right+.1f,region.bottom+.05f))
            val shot=compose.onNodeWithTag("photo-crop-frame-editor").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-crop-frame.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-crop-frame-apply").performClick()
            compose.runOnIdle {
                val value=result!!
                assertEquals(region.left,value.left,.003f);assertEquals(region.top,value.top,.003f)
                assertTrue(value.right>region.right);assertEquals(4f/3,(value.bottom-value.top)/((value.right-value.left)*640/420),.003f)
            }
        } finally { scenario.close();source.recycle() }
    }

    @Test fun childCancelParentCancelSingleUndoSaveAndPngKeepOtherGeometry()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val original=source.readBytes()
        val initial=PhotoDocument(crop=PhotoRegion(.2f,.2f,.8f,.8f),rotation=1,mirror=true,straighten=12.5f)
        val geometry=PhotoDisplayGeometry(initial.copy(crop=PhotoRegion(),straighten=0f),640f/420)
        var latest=initial;var saved:EditorProjectEntry?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("切り抜き").performScrollTo().performClick();compose.onNodeWithText("範囲を選択").performClick();ready() }
        fun move()=swipe(geometry.display(PhotoPoint(.5f,.5f)),geometry.display(PhotoPoint(.55f,.55f)))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();move();compose.onNodeWithTag("photo-crop-frame-cancel").performClick();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();move();compose.onNodeWithTag("photo-crop-frame-apply").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();move();compose.onNodeWithTag("photo-crop-frame-apply").performClick();compose.onNodeWithTag("photo-geometry-apply").performClick()
            compose.runOnIdle {
                assertEquals(.25f,latest.crop.left,.003f);assertEquals(.25f,latest.crop.top,.003f)
                assertEquals(.85f,latest.crop.right,.003f);assertEquals(.85f,latest.crop.bottom,.003f)
                assertEquals(initial.copy(crop=latest.crop),latest)
            }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
            val store=EditorProjectStore(context);saved=store.savePhoto(file,latest);assertEquals(latest,store.load(saved!!.id).photo)
            val engine=PhotoEditEngine(context);val bitmap=engine.load(file)
            try {
                val rendered=engine.render(bitmap,latest);val output=engine.export(file,latest,null)
                try { val png=BitmapFactory.decodeFile(output.absolutePath);try { assertTrue(rendered.sameAs(png)) } finally { png.recycle() } } finally { rendered.recycle();output.delete() }
            } finally { engine.releaseLayerCache();bitmap.recycle() }
            assertArrayEquals(original,source.readBytes())
        } finally { scenario.close();source.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }

    @Test fun croppedMirrorRotationUsesKnownSourcePixelsAndOutputDimensions()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val engine=PhotoEditEngine(context);val bitmap=engine.load(file)
        try {
            val document=PhotoDocument(crop=PhotoRegion(.25f,.25f,.75f,.75f),mirror=true,rotation=1)
            val rendered=engine.render(bitmap,document)
            try {
                assertEquals(210,rendered.width);assertEquals(320,rendered.height)
                for(x in listOf(10,80,180))for(y in listOf(15,100,290))assertEquals(bitmap.getPixel(160+319-y,105+209-x),rendered.getPixel(x,y))
            } finally { rendered.recycle() }
        } finally { engine.releaseLayerCache();bitmap.recycle();source.delete() }
    }
}
