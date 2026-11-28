package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.*

class PhotoLayerTransformIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun layer():Pair<File,PhotoImageLayer> {
        val file=File(context.cacheDir,"transform-${System.nanoTime()}.png")
        val bitmap=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        return file to PhotoImageLayer(ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=40,heightPixels=40),scale=.2f)
    }
    private fun ready() { compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-transform-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } } }
    @Test fun cornerDragCancelsAndTransitionsToTwoFingersWithoutJump() {
        val (file,layer)=layer()
        val source=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val document=PhotoDocument(imageLayers=listOf(layer));var result:PhotoImageLayer?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        val start=layer.transformPose();val corners=start.corners(2f,1f)
        val anchor=corners[2];val corner=corners[0]
        val angle=Math.toRadians(20.0);val dx=corner.x-anchor.x;val dy=(corner.y-anchor.y)/2
        val target=PhotoPoint(anchor.x+(cos(angle)*dx-sin(angle)*dy).toFloat()*1.25f,anchor.y+(sin(angle)*dx+cos(angle)*dy).toFloat()*2*1.25f)
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoLayerTransformEditor(source,document,layer,null,{}, { result=it }) } } }
            ready()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(Offset(corner.x*width,corner.y*height));moveTo(Offset(target.x*width,target.y*height),150);cancel() }
            ready();compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                val first=Offset(target.x*width,target.y*height)
                down(0,Offset(corner.x*width,corner.y*height));moveTo(0,first,150)
                down(1,center)
                val delta=Offset(width*.02f,height*.03f)
                updatePointerTo(0,first+delta);updatePointerTo(1,center+delta);move(32)
                up(0);moveTo(1,center+delta+Offset(width*.01f,height*.01f),32);up(1)
            }
            ready();compose.onNodeWithTag("photo-transform-apply").performClick()
            val expected=photoCornerPose(start,anchor,corner,target,2f)
            assertEquals(expected.x+.03f,result!!.x,.003f);assertEquals(expected.y+.04f,result!!.y,.003f)
            assertEquals(.25f,result!!.scale,.003f);assertEquals(20f,result!!.rotation,.5f)
            compose.onNodeWithTag("photo-transform-undo").performClick();ready()
            compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
        } finally { scenario.close();file.delete();source.recycle() }
    }
    @Test fun dragPinchRotateCancelUndoAndApplyUseSourceCoordinates()=runBlocking<Unit> {
        val (file,layer)=layer();val bytes=file.readBytes()
        val source=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val base=File(context.cacheDir,"transform-base-${System.nanoTime()}.png")
        base.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val reference=ReferencedFile(Uri.fromFile(base),base.name,"image/png",ReferencedMediaType.Image,base.length(),widthPixels=200,heightPixels=100)
        var saved:EditorProjectEntry?=null
        val document=PhotoDocument(crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=15f,imageLayers=listOf(layer))
        var result:PhotoImageLayer?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoLayerTransformEditor(source,document,layer,null,{}, { result=it }) } } }
            ready()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(center);moveBy(Offset(width*.1f,height*.05f),150);cancel() }
            ready();compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(center);moveBy(Offset(width*.1f,height*.05f),150);up() }
            ready();compose.onNodeWithTag("photo-transform-undo").assertIsEnabled()
            compose.onNodeWithTag("photo-transform-undo").performClick();ready()
            compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-transform-redo").performClick();ready()
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                val radius=min(width,height)*.12f
                down(0,center+Offset(-radius,0f));down(1,center+Offset(radius,0f))
                for(index in 1..10) {
                    val angle=Math.toRadians(index*3.0);val distance=radius*(1+index*.05f)
                    val offset=Offset(cos(angle).toFloat()*distance,sin(angle).toFloat()*distance)
                    updatePointerTo(0,center-offset);updatePointerTo(1,center+offset);move(16)
                }
                up(0);up(1)
            }
            ready();compose.runOnIdle { assertNull(result) }
            val screenshot=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-direct-transform.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { screenshot.recycle() }
            compose.onNodeWithTag("photo-transform-apply").performClick()
            val actual=result!!
            val geometry=PhotoDisplayGeometry(document,2f)
            val moved=geometry.source(PhotoPoint(.6f,.55f))
            val expected=transformPhotoLayer(PhotoLayerPose(moved.x,moved.y,.2f,0f),geometry.source(PhotoPoint(.5f,.5f)),geometry.source(PhotoPoint(.5f,.5f)),1.5f,-30f,2f)
            assertEquals(expected.x,actual.x,.005f);assertEquals(expected.y,actual.y,.005f)
            assertEquals(.3f,actual.scale,.003f);assertEquals(-30f,actual.rotation,.5f)
            val engine=PhotoEditEngine(context)
            val updated=document.updateLayer(PhotoLayer.Image(actual))
            val output=engine.render(source,updated)
            try {
                val point=geometry.display(PhotoPoint(actual.x,actual.y))
                assertTrue(Color.red(output.getPixel((point.x*output.width).toInt(),(point.y*output.height).toInt()))>240)
                val exported=engine.export(reference,updated,null)
                try {
                    val decoded=BitmapFactory.decodeFile(exported.absolutePath)
                    try { assertTrue(output.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { exported.delete() }
                saved=EditorProjectStore(context).savePhoto(reference,updated)
                val restored=EditorProjectStore(context).load(saved!!.id).photo!!
                assertEquals(actual.transformPose(),restored.imageLayers.single().transformPose())
                assertEquals(updated.crop,restored.crop);assertEquals(updated.straighten,restored.straighten,0f)
            } finally { output.recycle();engine.releaseLayerCache() }
            assertArrayEquals(bytes,file.readBytes())
        } finally { scenario.close();file.delete();base.delete();source.recycle();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() } }
    }
    @Test fun parentCancelAndCommitKeepOneDocumentUndo() {
        val (file,layer)=layer();val (base,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(imageLayers=listOf(layer));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-layer-transform").performScrollTo().performClick();ready() }
        fun move() { compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(center);moveBy(Offset(width*.1f,0f),150);up() };ready() }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" } }
            open();move();compose.onNodeWithTag("photo-transform-cancel").performClick()
            compose.onNodeWithTag("photo-apply").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();move();compose.onNodeWithTag("photo-transform-apply").performClick()
            compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();move();compose.onNodeWithTag("photo-transform-apply").performClick()
            compose.onNodeWithTag("photo-apply").performClick();compose.runOnIdle { assertEquals(.6f,latest.imageLayers.single().x,.005f) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(.6f,latest.imageLayers.single().x,.005f) }
        } finally { scenario.close();file.delete();base.delete() }
    }
}
