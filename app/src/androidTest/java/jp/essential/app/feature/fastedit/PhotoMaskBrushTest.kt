package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoMaskBrushTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun change(tag:String,value:Float)=compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    private fun ready()=compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-mask-brush-canvas").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中" }
    private fun solid(color:Int):Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file=File(context.cacheDir,"mask-brush-${System.nanoTime()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
    }
    @Test fun rawBrushEraseRestoreSoftnessInversionAndAdjustmentUseRealPixels()=runBlocking<Unit> {
        val (blueFile,blue)=solid(Color.BLUE);val (redFile,red)=solid(Color.RED)
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        try {
            val source=engine.load(blue).also { bitmaps+=it }
            val image=PhotoImageLayer(red,scale=1f);val key="image:${image.id}"
            val erase=PhotoMaskBrushStroke(listOf(PhotoPoint(.5f,.5f)),.4f)
            val mask=PhotoLayerMask(brushes=listOf(erase))
            suspend fun draw(value:PhotoLayerMask,layer:PhotoImageLayer=image)=engine.render(source,PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf(key to value))).also { bitmaps+=it }
            val hidden=draw(mask)
            assertEquals(Color.BLUE,hidden.getPixel(50,50));assertEquals(Color.RED,hidden.getPixel(10,10))
            val restored=draw(mask.copy(brushes=listOf(erase,erase.copy(width=.2f,erase=false))))
            assertEquals(Color.RED,restored.getPixel(50,50));assertEquals(Color.BLUE,restored.getPixel(65,50))
            val half=draw(mask.copy(brushes=listOf(erase.copy(opacity=.5f))))
            assertTrue(Color.red(half.getPixel(50,50)) in 126..129);assertTrue(Color.blue(half.getPixel(50,50)) in 126..129)
            val inverse=draw(mask.copy(inverted=true))
            assertEquals(Color.RED,inverse.getPixel(50,50));assertEquals(Color.BLUE,inverse.getPixel(10,10))
            val density=draw(mask.copy(density=.5f))
            assertTrue(Color.red(density.getPixel(50,50)) in 126..129)
            val soft=draw(mask.copy(brushes=listOf(erase.copy(hardness=.3f))))
            assertTrue(Color.blue(soft.getPixel(72,50))>Color.blue(hidden.getPixel(72,50)))
            val maskPreview=engine.maskPreview(source,PhotoDocument(),PhotoLayer.Image(image),mask).also { bitmaps+=it }
            assertEquals(Color.BLACK,maskPreview.getPixel(50,50));assertEquals(Color.WHITE,maskPreview.getPixel(10,10))
            val linked=PhotoLayerMask(brushes=listOf(erase.copy(points=listOf(PhotoPoint(.25f,.5f)),width=.2f))).withLink(true,PhotoLayer.Image(image).maskTransform()!!,1f)
            val following=draw(linked,image.copy(x=.7f))
            assertEquals(Color.BLUE,following.getPixel(45,50));assertEquals(Color.RED,following.getPixel(25,50))
            val redSource=engine.load(red).also { bitmaps+=it }
            val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(saturation=0f))
            val adjusted=engine.render(redSource,PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf("adjustment:${adjustment.id}" to mask))).also { bitmaps+=it }
            assertEquals(Color.RED,adjusted.getPixel(50,50))
            val gray=adjusted.getPixel(10,10);assertEquals(Color.red(gray),Color.green(gray));assertEquals(Color.green(gray),Color.blue(gray))
            assertEquals(Color.BLUE,source.getPixel(50,50))
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };blueFile.delete();redFile.delete() }
    }

    @Test fun brushDialogTracksFingerCancelsAndAppliesThroughParentHistory() {
        val (source,file)=PhotoEditFixture.file(context)
        val image=PhotoImageLayer(file,scale=.8f);val key="image:${image.id}"
        val initial=PhotoDocument(imageLayers=listOf(image),crop=PhotoRegion(.1f,.2f,.8f,.9f),rotation=1,mirror=true,layerMasks=mapOf(key to PhotoLayerMask()))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-brush-open").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput { down(center);moveBy(Offset(30f,0f));cancel() }
            compose.onNodeWithTag("photo-mask-brush-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput { swipe(Offset(width*.3f,height*.5f),Offset(width*.7f,height*.5f),300) }
            ready()
            compose.onNodeWithTag("photo-mask-brush-undo").performClick();ready()
            compose.onNodeWithTag("photo-mask-brush-undo").assertIsNotEnabled()
            compose.onNodeWithTag("photo-mask-brush-redo").performClick();ready()
            pressBack()
            compose.onNodeWithTag("photo-mask-brush-editor").assertDoesNotExist()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-mask-brush-open").performScrollTo().performClick();ready()
            change("photo-mask-brush-size",.15f);change("photo-mask-brush-opacity",.6f);change("photo-mask-brush-hardness",.8f)
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput { click(Offset(width*.3f,height*.4f)) };ready()
            compose.onNodeWithTag("photo-mask-brush-view").performClick()
            compose.onNodeWithTag("photo-mask-brush-view-ColorOverlay").performClick()
            compose.onNodeWithTag("photo-mask-brush-view-color-Yellow").performClick()
            compose.onNodeWithTag("photo-mask-brush-view-custom-color").performClick()
            compose.onNodeWithTag("photo-color-hex").performScrollTo().performTextClearance()
            compose.onNodeWithTag("photo-color-hex").performTextInput("#8000FF00")
            compose.onNodeWithTag("photo-color-apply").performClick()
            change("photo-mask-brush-view-opacity",.6f)
            compose.onNodeWithTag("photo-mask-brush-view").performClick();ready()
            compose.onNodeWithText("マスクを表示できませんでした").assertDoesNotExist()
            val screenshot=compose.onNodeWithTag("photo-mask-brush-editor").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-mask-brush-20261025.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-mask-brush-apply").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val stroke=latest.layerMasks.getValue(key).brushes.single()
                assertEquals(.6f,stroke.opacity,.001f);assertEquals(.8f,stroke.hardness,.001f)
                val expected=PhotoPoint(.52f,.69f)
                assertEquals(expected.x,stroke.points.single().x,.001f);assertEquals(expected.y,stroke.points.single().y,.001f)
                assertTrue(stroke.erase)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(1,latest.layerMasks.getValue(key).brushes.size) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun brushedProjectPngAndMaskPreviewRestoreAndOldFieldsDefault()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val originalBytes=source.readBytes();val engine=PhotoEditEngine(context)
        val bitmaps=mutableListOf<Bitmap>();var directory:File?=null;var png:File?=null
        try {
            val image=PhotoImageLayer(file)
            val mask=PhotoLayerMask(brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.4f,.4f),PhotoPoint(.6f,.6f)),.12f,.7f,.6f),PhotoMaskBrushStroke(listOf(PhotoPoint(.5f,.5f)),.05f,erase=false))).withLink(true,PhotoLayer.Image(image).maskTransform()!!,640f/420f)
            val document=PhotoDocument(imageLayers=listOf(image.copy(x=.65f,rotation=25f)),crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,layerMasks=mapOf("image:${image.id}" to mask))
            val store=EditorProjectStore(context);val entry=store.savePhoto(file,document)
            val folder=File(context.filesDir,"fast-edit-projects/${entry.id}").also { directory=it }
            val restored=store.load(entry.id)
            assertEquals(document.layerMasks,restored.photo!!.layerMasks)
            val a=engine.load(file).also { bitmaps+=it };val b=engine.load(restored.file).also { bitmaps+=it }
            val rendered=engine.render(a,document).also { bitmaps+=it };val reloaded=engine.render(b,restored.photo).also { bitmaps+=it }
            assertTrue(rendered.sameAs(reloaded))
            png=engine.export(file,document,null)
            val decoded=BitmapFactory.decodeFile(png!!.absolutePath).also { bitmaps+=it };assertTrue(rendered.sameAs(decoded))
            val preview=engine.maskPreview(a,document,document.layers().single(),mask).also { bitmaps+=it }
            assertEquals(rendered.width,preview.width);assertEquals(rendered.height,preview.height)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONObject("document").getJSONArray("layerMasks").getJSONObject(0).remove("brushes")
            manifest.writeText(json.toString());assertTrue(store.load(entry.id).photo!!.layerMasks.values.single().brushes.isEmpty())
            assertArrayEquals(originalBytes,source.readBytes())
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };png?.delete();directory?.deleteRecursively();source.delete() }
    }
}
