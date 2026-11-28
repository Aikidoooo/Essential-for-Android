package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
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

class PhotoClippingIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun asset(color:Int,patch:Boolean=false):Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
        if(patch)Canvas(bitmap).drawRect(20f,20f,80f,80f,Paint().apply { this.color=color }) else bitmap.eraseColor(color)
        val file=File(context.cacheDir,"clipping-${java.util.UUID.randomUUID()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
    }
    private fun near(expected:Int,actual:Int,tolerance:Int=2,context:String="") {
        for(shift in listOf(24,16,8,0))assertTrue("$expected != $actual at $shift $context",kotlin.math.abs((expected ushr shift and 255)-(actual ushr shift and 255))<=tolerance)
    }

    @Test fun semitransparentStackMasksVisibilityAndAllBaseModesMatchFlattenedShape()=runBlocking<Unit> {
        val assets=listOf(asset(Color.argb(128,255,0,0),true),asset(Color.GREEN),asset(Color.BLUE),asset(Color.argb(128,0,255,0),true),asset(Color.TRANSPARENT))
        val source=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();val outputs=mutableListOf<File>()
        val originals=assets.map { it.first.readBytes() }
        suspend fun render(document:PhotoDocument)=engine.render(source,document).also { bitmaps+=it }
        try {
            val base=PhotoImageLayer(assets[0].second,id="base",scale=1f,opacity=.5f)
            val green=PhotoImageLayer(assets[1].second,id="green",scale=1f,opacity=.5f)
            val blue=PhotoImageLayer(assets[2].second,id="blue",scale=1f,opacity=.5f)
            val document=PhotoDocument(imageLayers=listOf(base,green,blue),clippedLayers=setOf("image:green","image:blue"))
            val stacked=render(document)
            near(Color.argb(64,64,64,128),stacked.getPixel(40,40),4)
            assertEquals(0,stacked.getPixel(5,5))
            val hidden=render(document.copy(imageLayers=listOf(base.copy(visible=false),green,blue)))
            assertEquals(0,hidden.getPixel(40,40))
            val masked=document.copy(layerMasks=mapOf("image:base" to PhotoLayerMask(PhotoRegion(.2f,.2f,.5f,.8f))))
            val maskedImage=render(masked)
            near(stacked.getPixel(35,40),maskedImage.getPixel(35,40))
            assertEquals(0,maskedImage.getPixel(65,40))
            val png=engine.export(assets[4].second,masked,null).also { outputs+=it }
            val decoded=BitmapFactory.decodeFile(png.absolutePath).also { bitmaps+=it }
            assertTrue(maskedImage.sameAs(decoded))
            source.eraseColor(Color.rgb(128,128,128))
            for(mode in PhotoBlendMode.entries) {
                val clipped=render(PhotoDocument(imageLayers=listOf(base.copy(blend=mode),green.copy(opacity=1f)),clippedLayers=setOf("image:green")))
                val flattened=render(PhotoDocument(imageLayers=listOf(PhotoImageLayer(assets[3].second,id="base",scale=1f,opacity=.5f,blend=mode))))
                for(y in 0 until 100)for(x in 0 until 100)near(flattened.getPixel(x,y),clipped.getPixel(x,y),3,"mode=$mode x=$x y=$y")
            }
            assets.forEachIndexed { index,pair -> assertArrayEquals(originals[index],pair.first.readBytes()) }
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() };outputs.forEach { it.delete() };assets.forEach { it.first.delete() } }
    }

    @Test fun adjustmentAndCloneSamplingStayInsideBaseWithoutChangingBackdrop()=runBlocking<Unit> {
        val (file,reference)=asset(Color.rgb(100,80,60),true)
        val source=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(128,128,128)) }
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        try {
            val base=PhotoImageLayer(reference,id="base",scale=1f)
            val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f),id="adjustment")
            val adjusted=engine.render(source,PhotoDocument(imageLayers=listOf(base),adjustmentLayers=listOf(adjustment),clippedLayers=setOf("adjustment:adjustment"))).also { bitmaps+=it }
            near(Color.rgb(151,131,111),adjusted.getPixel(50,50))
            assertEquals(Color.rgb(128,128,128),adjusted.getPixel(5,5))
            val clone=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.3f,Color.WHITE,id="clone",cloneSource=PhotoPoint(.05f,.05f))
            val cloned=engine.render(source,PhotoDocument(imageLayers=listOf(base),strokes=listOf(clone),clippedLayers=setOf("stroke:clone"))).also { bitmaps+=it }
            near(Color.rgb(128,128,128),cloned.getPixel(50,50))
            near(Color.rgb(100,80,60),cloned.getPixel(25,25))
            val upper=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),1f,Color.BLUE,id="upper")
            val cloneBase=engine.render(source,PhotoDocument(strokes=listOf(clone,upper),clippedLayers=setOf("stroke:upper"))).also { bitmaps+=it }
            assertEquals(Color.BLUE,cloneBase.getPixel(50,50))
            assertEquals(Color.rgb(128,128,128),cloneBase.getPixel(5,5))
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() };file.delete() }
    }

    @Test fun clippingUiCancelOneUndoAndSnapshotRestoreKeepLayerIdentity()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context);val original=source.readBytes()
        val base=PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.5f,Color.BLUE,id="base")
        val text=PhotoText("文字",id="upper")
        val initial=PhotoDocument(strokes=listOf(base),texts=listOf(text))
        var latest=initial;var folder:File?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open()=compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
        fun clip()=compose.onNodeWithTag("photo-layer-clipping").performScrollTo().performClick()
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            open();clip();compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();clip();compose.onNodeWithTag("photo-layer-clipping").assertIsSelected()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-clipping.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(setOf("text:upper"),latest.clippedLayers);assertEquals(initial.texts,latest.texts) }
            val committed=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(committed,latest) }
            val store=EditorProjectStore(context);val entry=store.savePhoto(file,committed)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=store.load(entry.id).photo!!
            assertEquals(committed.copy(layerOrder=committed.layers().map { it.key }),restored)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONObject("document").remove("clippedLayers");manifest.writeText(json.toString())
            assertTrue(store.load(entry.id).photo!!.clippedLayers.isEmpty())
            assertArrayEquals(original,source.readBytes())
        } finally { scenario.close();folder?.deleteRecursively();source.delete() }
    }
}
