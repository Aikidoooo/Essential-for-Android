package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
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
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoPolygonIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val triangle=listOf(PhotoPoint(.1f,.1f),PhotoPoint(.9f,.1f),PhotoPoint(.1f,.9f))
    private fun solid(color:Int):Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file=File(context.cacheDir,"polygon-${System.nanoTime()}.png")
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { bitmap.recycle() }
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
    }
    @Test fun realPolygonPixelsFeatherBrushLinkAndAdjustmentRespectLayerBoundaries()=runBlocking<Unit> {
        val (blueFile,blue)=solid(Color.BLUE);val (redFile,red)=solid(Color.RED)
        val engine=PhotoEditEngine(context);val source=engine.load(blue)
        try {
            val layer=PhotoImageLayer(red,scale=1f);val key="image:${layer.id}";val mask=PhotoLayerMask(polygon=triangle)
            suspend fun draw(mask:PhotoLayerMask,image:PhotoImageLayer=layer)=engine.render(source,PhotoDocument(imageLayers=listOf(image),layerMasks=mapOf(key to mask)))
            val normal=draw(mask)
            try { assertEquals(Color.RED,normal.getPixel(20,20));assertEquals(Color.BLUE,normal.getPixel(80,80)) } finally { normal.recycle() }
            val inverted=draw(mask.copy(inverted=true));try { assertEquals(Color.BLUE,inverted.getPixel(20,20));assertEquals(Color.RED,inverted.getPixel(80,80)) } finally { inverted.recycle() }
            val soft=draw(mask.copy(feather=.05f));try { assertTrue(Color.red(soft.getPixel(50,49)) in 90..165) } finally { soft.recycle() }
            val brushed=draw(mask.copy(brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.2f,.2f)),.15f))))
            try { assertEquals(Color.BLUE,brushed.getPixel(20,20));assertEquals(Color.RED,brushed.getPixel(40,20)) } finally { brushed.recycle() }
            val linked=mask.withLink(true,PhotoLayer.Image(layer).maskTransform()!!,1f)
            val moved=draw(linked,layer.copy(x=.7f));try { assertEquals(Color.BLUE,moved.getPixel(20,20));assertEquals(Color.RED,moved.getPixel(50,20)) } finally { moved.recycle() }
            val colored=engine.load(red)
            try {
                val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(saturation=0f))
                val output=engine.render(colored,PhotoDocument(adjustmentLayers=listOf(adjustment),layerMasks=mapOf("adjustment:${adjustment.id}" to mask)))
                try { val gray=output.getPixel(20,20);assertEquals(Color.red(gray),Color.green(gray));assertEquals(Color.RED,output.getPixel(80,80)) } finally { output.recycle() }
            } finally { colored.recycle() }
            assertEquals(Color.BLUE,source.getPixel(20,20))
        } finally { source.recycle();engine.releaseLayerCache();blueFile.delete();redFile.delete() }
    }
    private fun ready(count:Int)=compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-polygon-canvas").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)==count.toString() }
    private fun tap(x:Float,y:Float) { compose.onNodeWithTag("photo-polygon-canvas").performTouchInput { click(Offset(width*x,height*y)) } }
    @Test fun verticesFollowTransformedCanvasCancelGesturesAndCommitOneParentUndo() {
        val (source,file)=PhotoEditFixture.file(context)
        val image=PhotoImageLayer(file,scale=.8f);val key="image:${image.id}"
        val initial=PhotoDocument(imageLayers=listOf(image),crop=PhotoRegion(.1f,.15f,.9f,.85f),rotation=1,mirror=true,straighten=12f,layerMasks=mapOf(key to PhotoLayerMask()))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick();compose.onNodeWithTag("photo-mask-polygon-open").performScrollTo().performClick();ready(0) }
        fun shape() { tap(.2f,.2f);ready(1);tap(.8f,.2f);ready(2);tap(.2f,.8f);ready(3) }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();tap(.2f,.2f);ready(1);pressBack();compose.onNodeWithTag("photo-polygon-editor").assertDoesNotExist()
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();shape()
            compose.onNodeWithTag("photo-polygon-canvas").performTouchInput { down(Offset(width*.2f,height*.2f));moveTo(Offset(width*.3f,height*.3f));cancel() };ready(3)
            compose.onNodeWithTag("photo-polygon-canvas").performTouchInput { swipe(Offset(width*.2f,height*.2f),Offset(width*.3f,height*.3f),250) };ready(3)
            compose.onNodeWithTag("photo-polygon-undo").performClick();ready(3)
            compose.onNodeWithTag("photo-polygon-redo").performClick();ready(3)
            tap(.3f,.3f);ready(3)
            compose.onNodeWithTag("photo-polygon-delete").performClick();ready(2);compose.onNodeWithTag("photo-polygon-apply").assertIsNotEnabled()
            compose.onNodeWithTag("photo-polygon-undo").performClick();ready(3)
            compose.onNodeWithTag("photo-polygon-view").performClick();ready(3)
            val screenshot=compose.onNodeWithTag("photo-polygon-editor").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-polygon-editor.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-polygon-apply").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val expected=listOf(PhotoPoint(.3f,.3f),PhotoPoint(.8f,.2f),PhotoPoint(.2f,.8f)).map { photoSourcePoint(it,initial,640f/420f) }
                val actual=latest.layerMasks.getValue(key).polygon
                assertEquals(3,actual.size)
                expected.zip(actual).forEach { (a,b) -> assertEquals(a.x,b.x,.002f);assertEquals(a.y,b.y,.002f) }
            }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
        } finally { scenario.close();source.delete() }
    }
    @Test fun polygonDuplicateSaveLegacyAndTransformedPngKeepOriginalPixels()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val bytes=source.readBytes();val engine=PhotoEditEngine(context)
        var directory:File?=null;var png:File?=null
        val bitmaps=mutableListOf<Bitmap>()
        try {
            val image=PhotoImageLayer(file,scale=.8f);val key="image:${image.id}"
            val mask=PhotoLayerMask(polygon=triangle,feather=.03f,density=.8f).withLink(true,PhotoLayer.Image(image).maskTransform()!!,640f/420f)
            val document=PhotoDocument(imageLayers=listOf(image),layerMasks=mapOf(key to mask),crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=-13f)
            val duplicated=document.duplicateLayer(document.layers().single())
            assertEquals(listOf(mask,mask),duplicated.layerMasks.values.toList())
            val store=EditorProjectStore(context);val entry=store.savePhoto(file,duplicated)
            directory=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=store.load(entry.id)
            assertEquals(duplicated.layerMasks,restored.photo!!.layerMasks)
            val original=engine.load(file).also { bitmaps+=it }
            val rendered=engine.render(original,document).also { bitmaps+=it }
            png=engine.export(file,document,null)
            val decoded=BitmapFactory.decodeFile(png!!.absolutePath).also { bitmaps+=it };assertTrue(rendered.sameAs(decoded))
            val manifest=File(directory,"manifest.json");val json=JSONObject(manifest.readText())
            val masks=json.getJSONObject("payload").getJSONObject("document").getJSONArray("layerMasks")
            for(index in 0 until masks.length())masks.getJSONObject(index).remove("polygon")
            manifest.writeText(json.toString());assertTrue(store.load(entry.id).photo!!.layerMasks.values.all { it.polygon.isEmpty() })
            assertArrayEquals(bytes,source.readBytes())
        } finally { engine.releaseLayerCache();bitmaps.forEach { it.recycle() };png?.delete();directory?.deleteRecursively();source.delete() }
    }
}
