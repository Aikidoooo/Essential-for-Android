package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoEllipseIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun solid(color:Int):Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file=File(context.cacheDir,"ellipse-${System.nanoTime()}.png")
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=200,heightPixels=100)
    }
    @Test fun nonSquarePixelsFeatherBrushAdjustmentAndRotatedPngKeepShape()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.BLUE);val (redFile,red)=solid(Color.RED)
        val engine=PhotoEditEngine(context);val source=engine.load(base);val bytes=baseFile.readBytes()
        try {
            val layer=PhotoImageLayer(red,scale=1f);val key="image:${layer.id}"
            val mask=PhotoLayerMask(PhotoRegion(.1f,.1f,.9f,.9f),shape=PhotoMaskShape.Ellipse)
            val document=PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf(key to mask))
            suspend fun draw(value:PhotoLayerMask)=engine.render(source,document.copy(layerMasks=mapOf(key to value)))
            val result=draw(mask)
            try { assertEquals(Color.RED,result.getPixel(100,50));assertEquals(Color.BLUE,result.getPixel(40,15)) } finally { result.recycle() }
            val inverse=draw(mask.copy(inverted=true))
            try { assertEquals(Color.BLUE,inverse.getPixel(100,50));assertEquals(Color.RED,inverse.getPixel(40,15)) } finally { inverse.recycle() }
            val soft=draw(mask.copy(feather=.05f));try { assertTrue(Color.red(soft.getPixel(180,50)) in 80..170) } finally { soft.recycle() }
            val brush=draw(mask.copy(brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.5f,.5f)),.15f))))
            try { assertEquals(Color.BLUE,brush.getPixel(100,50));assertEquals(Color.RED,brush.getPixel(75,50)) } finally { brush.recycle() }
            val redSource=engine.load(red)
            try {
                val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(saturation=0f))
                val adjusted=engine.render(redSource,PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf("adjustment:${adjustment.id}" to mask)))
                try { val center=adjusted.getPixel(100,50);assertEquals(Color.red(center),Color.green(center));assertEquals(Color.RED,adjusted.getPixel(40,15)) } finally { adjusted.recycle() }
            } finally { redSource.recycle() }
            val transformed=document.copy(crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=14f)
            val rendered=engine.render(source,transformed)
            val png=engine.export(base,transformed,null)
            try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(rendered.sameAs(decoded)) } finally { decoded.recycle() } } finally { rendered.recycle();png.delete() }
            assertArrayEquals(bytes,baseFile.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();baseFile.delete();redFile.delete() }
    }
    @Test fun commonShapeRowCancelUndoSaveAndLegacyRectangleRemainConnected()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);var saved:EditorProjectEntry?=null
        val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.15f));val key="adjustment:${adjustment.id}"
        val initial=PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf(key to PhotoLayerMask(PhotoRegion(.15f,.15f,.85f,.85f))))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick();compose.onNodeWithTag("photo-mask-ellipse").performScrollTo().performClick() }
        fun progress(tag:String,value:Float)=compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();progress("photo-mask-left",.25f);progress("photo-mask-feather",.06f);progress("photo-mask-density",.75f)
            compose.onNodeWithTag("photo-mask-ellipse").performScrollTo().assertIsSelected()
            compose.onNodeWithTag("photo-mask-rectangle").assertIsDisplayed();compose.onNodeWithTag("photo-mask-polygon-open").assertIsDisplayed()
            compose.waitForIdle()
            val shot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-ellipse-mask.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(PhotoMaskShape.Ellipse,latest.layerMasks.getValue(key).shape);assertEquals(.25f,latest.layerMasks.getValue(key).region.left,0f) }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
            saved=EditorProjectStore(context).savePhoto(file,latest)
            val store=EditorProjectStore(context);assertEquals(latest.copy(layerOrder=latest.layers().map { it.key }),store.load(saved!!.id).photo)
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONObject("document").getJSONArray("layerMasks").getJSONObject(0).remove("shape")
            manifest.writeText(json.toString())
            assertEquals(PhotoMaskShape.Rectangle,store.load(saved!!.id).photo!!.layerMasks.getValue(key).shape)
        } finally { scenario.close();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };source.delete() }
    }
}
