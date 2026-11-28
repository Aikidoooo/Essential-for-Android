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

class PhotoMaskLinkTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun change(tag:String,value:Float)=compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
    private fun solid(color:Int):Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val file=File(context.cacheDir,"mask-link-${System.nanoTime()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=100)
    }
    @Test fun linkedImageAndTextFollowTransformsFreezeRelinkAndRestore()=runBlocking<Unit> {
        val (baseFile,base)=solid(Color.BLUE);val (redFile,red)=solid(Color.RED)
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        var savedDirectory:File?=null;var exported:File?=null
        try {
            val source=engine.load(base).also { bitmaps+=it }
            val image=PhotoImageLayer(red,scale=.8f)
            val key="image:${image.id}"
            val mask=PhotoLayerMask(PhotoRegion(.1f,.1f,.5f,.9f))
            val linked=mask.withLink(true,PhotoLayer.Image(image).maskTransform()!!,1f)
            suspend fun draw(layer:PhotoImageLayer,value:PhotoLayerMask)=engine.render(source,PhotoDocument(imageLayers=listOf(layer),layerMasks=mapOf(key to value))).also { bitmaps+=it }
            draw(image,linked)
            val moved=image.copy(x=.7f)
            val following=draw(moved,linked)
            assertEquals(Color.RED,following.getPixel(60,50));assertEquals(Color.BLUE,following.getPixel(80,50))
            assertEquals(Color.BLUE,draw(moved,mask).getPixel(60,50))
            val rotated=draw(image.copy(rotation=90f),linked)
            assertEquals(Color.RED,rotated.getPixel(50,30));assertEquals(Color.BLUE,rotated.getPixel(50,70))
            val scaled=draw(image.copy(scale=.4f),linked)
            assertEquals(Color.RED,scaled.getPixel(40,50));assertEquals(Color.BLUE,scaled.getPixel(60,50));assertEquals(Color.BLUE,scaled.getPixel(20,50))
            val frozen=linked.withLink(false,PhotoLayer.Image(moved).maskTransform()!!,1f)
            assertTrue(following.sameAs(draw(image,frozen)))
            val reconnected=frozen.withLink(true,PhotoLayer.Image(image).maskTransform()!!,1f)
            assertTrue(draw(image,frozen).sameAs(draw(image,reconnected)))
            assertEquals(Color.RED,draw(image.copy(x=.6f),reconnected).getPixel(75,50))
            assertEquals(Color.RED,draw(image,linked.copy(enabled=false)).getPixel(80,50))
            val text=PhotoText("M",y=.7f,size=.3f)
            val textKey="text:${text.id}"
            val textMask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f)).withLink(true,PhotoLayer.Text(text).maskTransform()!!,1f)
            suspend fun glyph(value:PhotoLayerMask)=engine.render(source,PhotoDocument(texts=listOf(text.copy(x=.75f)),layerMasks=mapOf(textKey to value))).also { bitmaps+=it }
            fun whites(bitmap:Bitmap):Int {
                var count=0
                for(y in 0 until bitmap.height)for(x in 0 until bitmap.width) { val p=bitmap.getPixel(x,y);if(Color.red(p)>220 && Color.green(p)>220)count++ }
                return count
            }
            assertTrue(whites(glyph(textMask))>0)
            assertEquals(0,whites(glyph(textMask.copy(linked=false,origin=null,pose=null))))
            val document=PhotoDocument(imageLayers=listOf(moved),layerMasks=mapOf(key to linked.copy(enabled=false)))
            val store=EditorProjectStore(context);val entry=store.savePhoto(base,document)
            val folder=File(context.filesDir,"fast-edit-projects/${entry.id}").also { savedDirectory=it }
            val restored=store.load(entry.id)
            assertEquals(document.layerMasks,restored.photo!!.layerMasks)
            val restoredSource=engine.load(restored.file).also { bitmaps+=it }
            val active=restored.photo.copy(layerMasks=mapOf(key to restored.photo.layerMasks.getValue(key).copy(enabled=true)))
            val result=engine.render(restoredSource,active).also { bitmaps+=it }
            assertTrue(following.sameAs(result))
            exported=engine.export(restored.file,active,null)
            val png=BitmapFactory.decodeFile(exported!!.absolutePath).also { bitmaps+=it }
            assertTrue(result.sameAs(png))
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            val oldMask=json.getJSONObject("payload").getJSONObject("document").getJSONArray("layerMasks").getJSONObject(0)
            listOf("enabled","linked","origin","pose").forEach { oldMask.remove(it) };manifest.writeText(json.toString())
            val old=store.load(entry.id).photo!!.layerMasks.getValue(key)
            assertTrue(old.enabled);assertFalse(old.linked);assertNull(old.origin);assertNull(old.pose)
            assertEquals(Color.BLUE,source.getPixel(60,50))
        } finally { engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() };exported?.delete();savedDirectory?.deleteRecursively();baseFile.delete();redFile.delete() }
    }

    @Test fun linkedVisibilityAndUnlinkPoseShareDraftAndUndo() {
        val (source,file)=PhotoEditFixture.file(context)
        val image=PhotoImageLayer(file)
        val key="image:${image.id}"
        val initial=PhotoDocument(imageLayers=listOf(image),selection=PhotoRegion(.2f,.2f,.8f,.8f),layerMasks=mapOf(key to PhotoLayerMask(PhotoRegion(.2f,.2f,.5f,.8f))))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-linked").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-enabled").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertTrue(latest.layerMasks.getValue(key).linked);assertFalse(latest.layerMasks.getValue(key).enabled) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-enabled").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-content-tab").performScrollTo().performClick()
            change("photo-layer-x",.7f)
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-linked").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val mask=latest.layerMasks.getValue(key)
                assertTrue(mask.enabled);assertFalse(mask.linked)
                assertEquals(.7f,mask.pose!!.x,.001f);assertEquals(.5f,mask.origin!!.x,.001f)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(.5f,latest.imageLayers.single().x,0f);assertTrue(latest.layerMasks.getValue(key).linked);assertFalse(latest.layerMasks.getValue(key).enabled) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-mask-link-20261025.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-mask-selection").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { val mask=latest.layerMasks.getValue(key);assertEquals(initial.selection,mask.region);assertNull(mask.origin);assertNull(mask.pose);assertFalse(mask.linked) }
        } finally { scenario.close();source.delete() }
    }
}