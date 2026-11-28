package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoWarpGestureIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun layer():Pair<File,PhotoImageLayer> {
        val bitmap=Bitmap.createBitmap(40,40,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val file=File(context.cacheDir,"warp-ui-${System.nanoTime()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        return file to PhotoImageLayer(ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=40,heightPixels=40),scale=.4f)
    }
    private fun ready()=compose.waitUntil(15000) {
        compose.onAllNodesWithTag("photo-transform-canvas").fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription]=="表示中" }
    }
    private fun mode(value:PhotoTransformMode) {
        try { compose.waitUntil(15000) {
            compose.onAllNodesWithTag("photo-transform-mode-${value.name}").fetchSemanticsNodes().any { !it.config.contains(SemanticsProperties.Disabled) }
        } } catch(error:ComposeTimeoutException) { throw AssertionError(compose.onNodeWithTag("photo-transform-mode-${value.name}").printToString(),error) }
        compose.onNodeWithTag("photo-transform-mode-${value.name}").performScrollTo().assertIsEnabled().performClick().assertIsSelected()
    }

    @Test fun distortedCornerUsesSourceCoordinatesAfterCropRotationAndMirror() {
        val (file,originalLayer)=layer();val layer=originalLayer.copy(scale=.25f)
        val source=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val document=PhotoDocument(crop=PhotoRegion(.1f,.05f,.9f,.95f),rotation=1,mirror=true,straighten=8f,imageLayers=listOf(layer))
        val geometry=PhotoDisplayGeometry(document,2f)
        val corner=layer.transformPose().corners(2f,1f)[0]
        val start=geometry.display(corner)
        val target=geometry.display(PhotoPoint(corner.x+.025f,corner.y+.0375f))
        assertTrue("操作する隅が切抜き後の画面内にある",start.x in 0f..1f && start.y in 0f..1f)
        var result:PhotoImageLayer?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoLayerTransformEditor(source,document,layer,null,{}, {result=it}) } } }
            ready();mode(PhotoTransformMode.Distort)
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                swipe(Offset(width*start.x,height*start.y),Offset(width*target.x,height*target.y),250)
            }
            ready();compose.onNodeWithTag("photo-transform-apply").performClick()
            assertNotNull(result!!.warp)
            assertEquals(.1f,result!!.warp!!.corners[0].x,.006f)
            assertEquals(.075f,result!!.warp!!.corners[0].y,.006f)
            assertEquals(layer.x,result!!.x,0f);assertEquals(layer.rotation,result!!.rotation,0f)
        } finally { scenario.close();source.recycle();file.delete() }
    }

    @Test fun modesCancelReverseAndUndoRedoKeepTheirDifferentCornerRules() {
        val (file,layer)=layer();val source=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        try {
            for(selected in listOf(PhotoTransformMode.Distort,PhotoTransformMode.Perspective,PhotoTransformMode.Skew)) {
                var result:PhotoImageLayer?=null
                val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
                val delta=when(selected) { PhotoTransformMode.Distort->PhotoPoint(.04f,.06f);PhotoTransformMode.Perspective->PhotoPoint(.06f,.015f);else->PhotoPoint(.005f,.08f) }
                try {
                    scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoLayerTransformEditor(source,PhotoDocument(imageLayers=listOf(layer)),layer,null,{}, {value->result=value}) } } }
                    ready();mode(selected);compose.onNodeWithTag("photo-transform-mode-${selected.name}").assertIsSelected()
                    val initialImage=compose.onNodeWithTag("photo-transform-canvas").captureToImage().asAndroidBitmap()
                    try { File(context.getExternalFilesDir(null),"photo-warp-${selected.name}-initial.png").outputStream().use { initialImage.compress(Bitmap.CompressFormat.PNG,100,it) } }
                    finally { initialImage.recycle() }
                    compose.onNodeWithTag("photo-transform-canvas").performTouchInput { down(Offset(width*.3f,height*.1f));moveBy(Offset(width*delta.x,height*delta.y),150);cancel() }
                    ready();compose.onNodeWithTag("photo-transform-undo").assertIsNotEnabled()
                    compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                        val start=Offset(width*.3f,height*.1f)
                        down(start);moveTo(start+Offset(width*delta.x*1.2f,height*delta.y*1.2f),100)
                        moveTo(start+Offset(width*delta.x*.5f,height*delta.y*.5f),100)
                        moveTo(start+Offset(width*delta.x,height*delta.y),100);up()
                    }
                    ready();compose.onNodeWithTag("photo-transform-apply").performClick()
                    assertNotNull("四隅モード=$selected 結果=${result!!.transformPose()}",result!!.warp)
                    val corners=result!!.warp!!.corners
                    when(selected) {
                        PhotoTransformMode.Distort -> { assertEquals(.1f,corners[0].x,.006f);assertEquals(.075f,corners[0].y,.006f);assertEquals(PhotoWarp.UnitCorners[1],corners[1]) }
                        PhotoTransformMode.Perspective -> { assertEquals(.15f,corners[0].x,.006f);assertEquals(.85f,corners[1].x,.006f);assertEquals(0f,corners[0].y,0f) }
                        else -> { assertEquals(.1f,corners[0].y,.006f);assertEquals(1.1f,corners[3].y,.006f);assertEquals(0f,corners[0].x,0f) }
                    }
                    val applied=result!!.transformPose()
                    compose.onNodeWithTag("photo-transform-undo").performClick();ready()
                    compose.onNodeWithTag("photo-transform-apply").performClick();assertNull(result!!.warp)
                    compose.onNodeWithTag("photo-transform-redo").performClick();ready()
                    compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(applied,result!!.transformPose())
                    val image=compose.onNodeWithTag("photo-transform-editor").captureToImage().asAndroidBitmap()
                    try { File(context.getExternalFilesDir(null),"photo-warp-${selected.name}-ui.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } }
                    finally { image.recycle() }
                } finally { scenario.close() }
            }
        } finally { source.recycle();file.delete() }
    }

    @Test fun cornerToTwoFingersKeepsWarpAndAddsOnlyContinuousTranslation() {
        val (file,layer)=layer();val source=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        var result:PhotoImageLayer?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoLayerTransformEditor(source,PhotoDocument(imageLayers=listOf(layer)),layer,null,{}, {result=it}) } } }
            ready();mode(PhotoTransformMode.Distort)
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                val first=Offset(width*.34f,height*.16f)
                down(0,Offset(width*.3f,height*.1f));moveTo(0,first,150);down(1,center)
                val delta=Offset(width*.02f,height*.03f)
                updatePointerTo(0,first+delta);updatePointerTo(1,center+delta);move(32)
                up(0);moveTo(1,center+delta+Offset(width*.01f,height*.01f),32);up(1)
            }
            ready();compose.onNodeWithTag("photo-transform-apply").performClick()
            assertNotNull("二指移行前の四隅 結果=${result!!.transformPose()}",result!!.warp)
            assertEquals("二指移行 結果=${result!!.transformPose()}",.53f,result!!.x,.004f);assertEquals(.54f,result!!.y,.004f)
            assertEquals(.4f,result!!.scale,.003f)
            assertEquals(.1f,result!!.warp!!.corners[0].x,.006f);assertEquals(.075f,result!!.warp!!.corners[0].y,.006f)
            compose.onNodeWithTag("photo-transform-undo").performClick();ready()
            compose.onNodeWithTag("photo-transform-apply").performClick();assertEquals(layer.transformPose(),result!!.transformPose())
        } finally { scenario.close();source.recycle();file.delete() }
    }

    @Test fun parentCancelApplyUndoAndSavedPngKeepLinkedMaskAndWarp()=runBlocking<Unit> {
        val (overlay,layer)=layer();val (input,reference)=PhotoEditFixture.file(context)
        val bytes=input.readBytes();val overlayBytes=overlay.readBytes()
        val area=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),feather=.03f).withLink(true,PhotoLayer.Image(layer).maskTransform(640f/420)!!,640f/420)
        val initial=PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf("image:${layer.id}" to area))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun openAndDrag() {
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-transform").performScrollTo().performClick();ready();mode(PhotoTransformMode.Distort)
            val corner=layer.transformPose().corners(640f/420,1f)[0]
            compose.onNodeWithTag("photo-transform-canvas").performTouchInput {
                swipe(Offset(width*corner.x,height*corner.y),Offset(width*(corner.x+.04f),height*(corner.y+.04f)),250)
            };ready()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            openAndDrag();compose.onNodeWithTag("photo-transform-cancel").performClick()
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            openAndDrag();compose.onNodeWithTag("photo-transform-apply").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            openAndDrag();compose.onNodeWithTag("photo-transform-apply").performClick();compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertNotNull(latest.imageLayers.single().warp);assertEquals(initial.layerMasks,latest.layerMasks) }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(applied,latest) }
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,applied,null)
            val engine=PhotoEditEngine(context);val source=engine.load(reference)
            try {
                val restored=store.load(entry.id).photo!!
                assertEquals(applied.imageLayers.single().warp,restored.imageLayers.single().warp)
                val expected=engine.render(source,applied)
                try {
                    val png=engine.export(reference,restored,null,false)
                    try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(expected.sameAs(decoded)) } finally { decoded.recycle() } }
                    finally { png.delete() }
                } finally { expected.recycle() }
            } finally { source.recycle();engine.releaseLayerCache();File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals(bytes,input.readBytes());assertArrayEquals(overlayBytes,overlay.readBytes())
        } finally { scenario.close();input.delete();overlay.delete() }
    }
}
