package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
import kotlin.math.abs

class PhotoLayerMaskTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun change(tag:String,value:Float)=compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    private fun solid(color:Int):Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file=File(context.cacheDir,"layer-mask-${System.nanoTime()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
    }

    @Test fun maskAffectsOnlyItsLayerAndRespectsBlendDensityFeatherAndEraser()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.BLUE);val (redFile,red)=solid(Color.RED)
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        try {
            val original=engine.load(base).also { bitmaps+=it }
            val image=PhotoImageLayer(red,scale=1f)
            val key="image:${image.id}"
            val mask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))
            val maskCache=PhotoLayerMaskCache()
            val rawMask=maskCache.bitmap(mask,100,100)
            val bytes=java.nio.ByteBuffer.allocate(rawMask.allocationByteCount)
            rawMask.copyPixelsToBuffer(bytes)
            assertEquals("マスク左の格納アルファ",255,bytes.get(50*rawMask.rowBytes+25).toInt() and 255)
            assertEquals("マスク右の格納アルファ",0,bytes.get(50*rawMask.rowBytes+75).toInt() and 255)
            maskCache.clear()
            val document=PhotoDocument(imageLayers=listOf(image),layerMasks=mapOf(key to mask))
            suspend fun draw(value:PhotoDocument)=engine.render(original,value).also { bitmaps+=it }
            val result=draw(document)
            assertEquals(Color.RED,result.getPixel(25,50));assertEquals(Color.BLUE,result.getPixel(75,50))
            val inverse=draw(document.copy(layerMasks=mapOf(key to mask.copy(inverted=true))))
            assertEquals(Color.BLUE,inverse.getPixel(25,50));assertEquals(Color.RED,inverse.getPixel(75,50))
            val density=draw(document.copy(layerMasks=mapOf(key to mask.copy(density=.5f))))
            assertTrue(Color.red(density.getPixel(75,50)) in 126..129)
            assertTrue(Color.blue(density.getPixel(75,50)) in 126..129)
            val multiply=draw(document.copy(imageLayers=listOf(image.copy(blend=PhotoBlendMode.Multiply))))
            assertEquals(Color.BLACK,multiply.getPixel(25,50));assertEquals(Color.BLUE,multiply.getPixel(75,50))
            val legacy=PhotoEditEngine(context,forceLegacyMultiply=true)
            try {
                val half=document.copy(imageLayers=listOf(image.copy(blend=PhotoBlendMode.Multiply,opacity=.5f)))
                val native=draw(half)
                val compatible=legacy.render(original,half).also { bitmaps+=it }
                for(x in listOf(25,75)) {
                    assertEquals(255,Color.alpha(native.getPixel(x,50)))
                    assertEquals(native.getPixel(x,50),compatible.getPixel(x,50))
                }
                assertTrue(Color.blue(native.getPixel(25,50)) in 126..129)
            } finally { legacy.releaseLayerCache() }
            val soft=draw(document.copy(layerMasks=mapOf(key to mask.copy(feather=.1f))))
            assertTrue(Color.red(soft.getPixel(45,50))>Color.red(soft.getPixel(55,50)))
            assertTrue(Color.red(soft.getPixel(50,50)) in 80..175)
            val eraser=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),1f,Color.WHITE,erase=true)
            val erased=draw(PhotoDocument(strokes=listOf(eraser),layerMasks=mapOf("stroke:${eraser.id}" to mask)))
            assertEquals(0,Color.alpha(erased.getPixel(25,50)));assertEquals(Color.BLUE,erased.getPixel(75,50))
            assertEquals(Color.BLUE,original.getPixel(25,50))
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };baseFile.delete();redFile.delete() }
    }

    @Test fun adjustmentsFollowStackOrderPreserveAlphaAndExportMaskedPixels()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.argb(128,80,60,40));val (redFile,red)=solid(Color.RED)
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var export:File?=null
        try {
            val original=engine.load(base).also { bitmaps+=it }
            val image=PhotoImageLayer(red,scale=1f)
            val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(saturation=0f))
            val key="adjustment:${adjustment.id}"
            val document=PhotoDocument(imageLayers=listOf(image),adjustmentLayers=listOf(adjustment),layerMasks=mapOf(key to PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))))
            suspend fun draw(value:PhotoDocument)=engine.render(original,value).also { bitmaps+=it }
            val result=draw(document)
            val gray=result.getPixel(25,50)
            assertEquals(Color.red(gray),Color.green(gray));assertEquals(Color.green(gray),Color.blue(gray))
            assertEquals(Color.RED,result.getPixel(75,50))
            val lower=draw(document.moveLayer(key,-1))
            assertEquals(Color.RED,lower.getPixel(25,50))
            val transparent=draw(PhotoDocument(adjustmentLayers=listOf(adjustment.copy(adjustments=PhotoAdjustments(exposure=1f)))))
            assertEquals(128,Color.alpha(transparent.getPixel(25,50)))
            val value=PhotoAdjustments(exposure=.5f,temperature=.2f,curves=PhotoCurves(rgb=PhotoCurve(listOf(0f,.3f,.6f,.85f,1f))))
            val global=draw(PhotoDocument(all=value));val layered=draw(PhotoDocument(adjustmentLayers=listOf(adjustment.copy(adjustments=value))))
            val a=global.getPixel(50,50);val b=layered.getPixel(50,50)
            assertEquals(Color.alpha(a),Color.alpha(b))
            for(shift in listOf(16,8,0))assertTrue(abs((a ushr shift and 255)-(b ushr shift and 255))<=2)
            export=engine.export(base,document,null)
            val decoded=BitmapFactory.decodeFile(export!!.absolutePath).also { bitmaps+=it }
            assertTrue(result.sameAs(decoded))
            assertEquals(128,Color.alpha(original.getPixel(25,50)))
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };export?.delete();baseFile.delete();redFile.delete() }
    }

    @Test fun commonPanelMasksAdjustmentDraftAndUndoAreOneOperation() {
        val (source,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(file)),selection=PhotoRegion(.2f,.2f,.8f,.8f))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-add-adjustment-layer").performClick()
            change("photo-adjustment-layer-exposure",1.5f)
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-add-adjustment-layer").performClick()
            change("photo-adjustment-layer-exposure",1.5f)
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-add").performScrollTo().performClick()
            change("photo-mask-density",.6f);change("photo-mask-feather",.1f)
            compose.onNodeWithTag("photo-mask-invert").performScrollTo().performClick()
            compose.onNodeWithTag("photo-add-adjustment-layer").assertIsDisplayed()
            compose.onNodeWithTag("photo-apply").assertIsDisplayed()
            val image=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-masks-adjustments-20261025.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val adjustment=latest.adjustmentLayers.single();assertEquals(1.5f,adjustment.adjustments.exposure,.001f)
                val mask=latest.layerMasks["adjustment:${adjustment.id}"]!!
                assertEquals(initial.selection,mask.region);assertTrue(mask.inverted);assertEquals(.6f,mask.density,.001f);assertEquals(.1f,mask.feather,.001f)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(1,latest.adjustmentLayers.size);assertEquals(1,latest.layerMasks.size) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun maskAndAdjustmentProjectRestoresPixelsAndSupportsOldManifest()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val engine=PhotoEditEngine(context)
        var directory:File?=null;val bitmaps=mutableListOf<Bitmap>()
        try {
            val image=PhotoImageLayer(file)
            val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(exposure=.7f,mixer=PhotoColorMixer(List(8) { PhotoColorBand(saturation=-.2f) })))
            val mask=PhotoLayerMask(PhotoRegion(.2f,.1f,.8f,.7f),inverted=true,feather=.08f,density=.7f)
            val document=PhotoDocument(imageLayers=listOf(image),adjustmentLayers=listOf(adjustment),layerMasks=mapOf("image:${image.id}" to mask,"adjustment:${adjustment.id}" to mask.copy(inverted=false)))
            val store=EditorProjectStore(context);val entry=store.savePhoto(file,document)
            val folder=File(context.filesDir,"fast-edit-projects/${entry.id}").also { directory=it }
            val restored=store.load(entry.id)
            assertEquals(document.adjustmentLayers,restored.photo!!.adjustmentLayers);assertEquals(document.layerMasks,restored.photo.layerMasks)
            val a=engine.load(file).also { bitmaps+=it };val b=engine.load(restored.file).also { bitmaps+=it }
            val rendered=engine.render(a,document).also { bitmaps+=it };val reloaded=engine.render(b,restored.photo).also { bitmaps+=it }
            assertTrue(rendered.sameAs(reloaded))
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText());val saved=json.getJSONObject("payload").getJSONObject("document")
            saved.remove("adjustmentLayers");saved.remove("layerMasks");manifest.writeText(json.toString())
            val old=store.load(entry.id).photo!!
            assertTrue(old.adjustmentLayers.isEmpty());assertTrue(old.layerMasks.isEmpty());assertEquals(1,old.layers().size)
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };directory?.deleteRecursively();source.delete() }
    }
}
