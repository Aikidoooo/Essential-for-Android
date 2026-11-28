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
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoMaskLuminanceIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun progress(tag:String,value:Float) { compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }

    @Test fun alphaCacheTracksSourceIdentityMutationTransparentPixelsLinkAndBilinearSamples()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(6,2,Bitmap.Config.ARGB_8888)
        for(y in 0..1)for((x,value) in listOf(0,64,128,192,255,255).withIndex())source.setPixel(x,y,Color.argb(if(x==5)0 else if(x==2)128 else 255,value,value,value))
        val other=source.copy(Bitmap.Config.ARGB_8888,true);val cache=PhotoLayerMaskCache();var pair:Bitmap?=null
        try {
            val mask=PhotoLayerMask(luminance=PhotoMaskLuminance(.3f,.6f,0f))
            assertThrows(IllegalArgumentException::class.java) { runBlocking { cache.bitmap(mask,6,2) } }
            val alpha=cache.bitmap(mask,6,2,source=source)
            for(x in 0..5)assertEquals(if(x==2)255 else 0,Color.alpha(alpha.getPixel(x,0)))
            assertSame(alpha,cache.bitmap(mask,6,2,source=source))
            val full=cache.bitmap(mask.copy(luminance=PhotoMaskLuminance()),6,2,source=source)
            assertEquals(255,Color.alpha(full.getPixel(2,0)));assertEquals(0,Color.alpha(full.getPixel(5,0)))
            val frame=PhotoMaskTransform(.5f,.5f,1f,0f)
            val moved=cache.bitmap(mask.withLink(true,frame,3f),6,2,frame.copy(x=.5f+1f/6),source)
            assertEquals(255,Color.alpha(moved.getPixel(3,0)));assertEquals(0,Color.alpha(moved.getPixel(2,0)))
            val compound=PhotoLayerMask(components=listOf(PhotoMaskComponent(mask,PhotoMaskOperation.Intersect)))
            assertTrue(alpha.sameAs(cache.bitmap(compound,6,2,source=source)))
            val inverted=cache.bitmap(compound.copy(inverted=true,density=.5f),6,2,source=source)
            assertEquals(128,Color.alpha(inverted.getPixel(2,0)));assertEquals(255,Color.alpha(inverted.getPixel(1,0)))
            source.setPixel(2,0,Color.BLACK)
            val changed=cache.bitmap(mask,6,2,source=source)
            assertNotSame(alpha,changed);assertEquals(0,Color.alpha(changed.getPixel(2,0)))
            assertEquals(255,Color.alpha(cache.bitmap(mask,6,2,source=other).getPixel(2,0)))
            pair=Bitmap.createBitmap(2,1,Bitmap.Config.ARGB_8888).apply { setPixel(0,0,Color.BLACK);setPixel(1,0,Color.WHITE) }
            val plane=PhotoMaskLuminancePlane.create(pair!!);val middle=PhotoMaskLuminance(.4f,.6f,0f)
            assertEquals(1f,plane.coverage(.5f,.5f,middle),0f);assertEquals(0f,plane.coverage(.25f,.5f,middle),0f)
            assertEquals(0f,plane.coverage(-.1f,.5f,middle),0f)
        } finally { cache.clear();source.recycle();other.recycle();pair?.recycle() }
    }

    @Test fun originalLuminanceDrivesGlobalLayerGroupBackgroundPngAndNewLegacySave()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(90,60,Bitmap.Config.ARGB_8888)
        for(y in 0 until 60)for(x in 0 until 90) { val value=when { x<30->64;x<60->128;else->192 };source.setPixel(x,y,Color.argb(128,value,value,value)) }
        val input=File(context.cacheDir,"luma-mask-${System.nanoTime()}.png")
        input.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val file=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=90,heightPixels=60)
        val original=input.readBytes();val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var saved:EditorProjectEntry?=null;var exported:File?=null
        try {
            val range=PhotoMaskLuminance(.4f,.6f,0f);val mask=PhotoLayerMask(luminance=range)
            val adjusted=PhotoAdjustments(brightness=.1f)
            fun verify(bitmap:Bitmap,expected:Int) {
                assertEquals(source.getPixel(15,30),bitmap.getPixel(15,30));assertEquals(source.getPixel(75,30),bitmap.getPixel(75,30))
                assertEquals(128,Color.alpha(bitmap.getPixel(45,30)));assertEquals(expected.toFloat(),Color.red(bitmap.getPixel(45,30)).toFloat(),3f)
            }
            val global=PhotoDocument(selectionMask=mask,subject=adjusted)
            verify(engine.render(source,global).also { bitmaps+=it },154)
            val layer=PhotoAdjustmentLayer(adjusted);val key="adjustment:${layer.id}"
            val local=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf(key to mask))
            verify(engine.render(source,local).also { bitmaps+=it },154)
            val group=PhotoLayerGroup(id="luma-group",opacity=.5f);val groupKey="group:${group.id}"
            val grouped=local.copy(groups=listOf(group),parentGroups=mapOf(key to groupKey),layerMasks=local.layerMasks+(groupKey to mask))
            verify(engine.render(source,grouped).also { bitmaps+=it },141)
            val cut=engine.render(source,global.copy(subject=PhotoAdjustments(),removeBackground=true)).also { bitmaps+=it }
            assertEquals(128,Color.alpha(cut.getPixel(45,30)));assertEquals(0,Color.alpha(cut.getPixel(15,30)))
            val intersection=PhotoLayerMask(components=listOf(PhotoMaskComponent(mask,PhotoMaskOperation.Intersect),PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.7f,0f,1f,1f)))))
            val loose=engine.render(source,PhotoDocument(selectionMask=intersection,removeBackground=true)).also { bitmaps+=it }
            assertEquals(128,Color.alpha(loose.getPixel(75,30)))
            val restricted=engine.render(source,PhotoDocument(selectionMask=intersection.copy(luminance=range),removeBackground=true)).also { bitmaps+=it }
            assertEquals(0,Color.alpha(restricted.getPixel(75,30)));assertEquals(128,Color.alpha(restricted.getPixel(45,30)))
            val document=grouped.copy(selectionMask=intersection.copy(luminance=range),crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=12f)
            val rendered=engine.render(source,document).also { bitmaps+=it };exported=engine.export(file,document,null)
            val png=BitmapFactory.decodeFile(exported!!.absolutePath).also { bitmaps+=it };assertTrue(rendered.sameAs(png))
            val store=EditorProjectStore(context);saved=store.savePhoto(file,document)
            val restored=store.load(saved!!.id).photo!!
            assertEquals(document.copy(layerOrder=document.layers().map { it.key }),restored)
            assertTrue(rendered.sameAs(engine.render(source,restored).also { bitmaps+=it }))
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONObject("document").getJSONObject("selectionMask").remove("luminance");manifest.writeText(json.toString())
            assertNull(store.load(saved!!.id).photo!!.selectionMask!!.luminance)
            assertArrayEquals(original,input.readBytes())
        } finally { exported?.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };engine.releaseLayerCache();bitmaps.forEach { it.recycle() };source.recycle();input.delete() }
    }

    @Test fun layerRangeCancelApplyUndoAndComponentRangeUseSharedControls() {
        val (source,file)=PhotoEditFixture.file(context);val layer=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f));val key="adjustment:${layer.id}"
        val initial=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf(key to PhotoLayerMask()));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick() }
        fun configure() {
            compose.onNodeWithTag("photo-mask-luminance-enabled").performScrollTo().performClick()
            progress("photo-mask-luminance-lower",.3f);progress("photo-mask-luminance-upper",.7f);progress("photo-mask-luminance-smoothness",.1f)
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();configure();compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();configure();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-mask-luminance-lower").performScrollTo()
            val shot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-mask-luminance.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(PhotoMaskLuminance(.3f,.7f,.1f),latest.layerMasks.getValue(key).luminance) }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
            open();compose.onNodeWithTag("photo-mask-set-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-add").performScrollTo().performClick()
            val enabled=hasTestTag("photo-mask-luminance-enabled") and hasAnyAncestor(hasTestTag("photo-mask-set-editor"))
            compose.onNode(enabled).performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-apply").performClick();compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(PhotoMaskLuminance(),latest.layerMasks.getValue(key).components.single().mask.luminance) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun globalRangeCancelAndCommitRemainOneDocumentUndo() {
        val (source,file)=PhotoEditFixture.file(context);val initial=PhotoDocument(selectionMask=PhotoLayerMask());var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick();compose.onNodeWithTag("photo-selection-shape").performClick() }
        fun configure() { compose.onNodeWithTag("photo-mask-luminance-enabled").performScrollTo().performClick();progress("photo-mask-luminance-lower",.25f);progress("photo-mask-luminance-upper",.8f) }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();configure();compose.onNodeWithTag("editor-cancel").performClick();compose.onNodeWithText("完了").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();configure();compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(PhotoMaskLuminance(.25f,.8f),latest.selectionMask!!.luminance) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
        } finally { scenario.close();source.delete() }
    }
}
