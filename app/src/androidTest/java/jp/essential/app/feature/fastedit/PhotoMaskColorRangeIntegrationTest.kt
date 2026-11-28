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
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoMaskColorRangeIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun progress(tag:String,value:Float) { compose.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) } }
    private fun pickerReady() {
        try { compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-color-picker").fetchSemanticsNodes().size==1 } }
        catch(error:Throwable) {
            File(context.getExternalFilesDir(null),"photo-mask-color-failure.txt").writeText(compose.onAllNodes(isRoot(),useUnmergedTree=true).printToString())
            val image=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null),"photo-mask-color-failure.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } } finally { image.recycle() }
            throw error
        }
    }
    private fun hex(value:String) { pickerReady();compose.onNodeWithTag("photo-color-hex").performScrollTo().performTextClearance();compose.onNodeWithTag("photo-color-hex").performTextInput(value) }
    private fun cancelPicker() { pickerReady();compose.onNode(hasTestTag("editor-cancel") and hasAnyAncestor(hasTestTag("photo-color-picker"))).performClick() }
    private fun clickColor(tag:String) {
        compose.onNodeWithTag("photo-mask-color-tolerance").performScrollTo()
        compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    @Test fun colorAlphaCacheTracksMutationTransparentPixelsLinkBilinearAndLuminanceIntersection()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(6,2,Bitmap.Config.ARGB_8888)
        val colors=listOf(0x80ff0000.toInt(),Color.GREEN,Color.BLUE,Color.RED,Color.BLACK,Color.TRANSPARENT)
        for(y in 0..1)for(x in colors.indices)source.setPixel(x,y,colors[x])
        val other=source.copy(Bitmap.Config.ARGB_8888,true);val cache=PhotoLayerMaskCache();var pair:Bitmap?=null
        try {
            val mask=PhotoLayerMask(colorRange=PhotoMaskColorRange(listOf(Color.RED,Color.BLUE),.01f,0f))
            assertThrows(IllegalArgumentException::class.java) { runBlocking { cache.bitmap(mask,6,2) } }
            val alpha=cache.bitmap(mask,6,2,source=source)
            for(x in 0..5)assertEquals(if(x in listOf(0,2,3))255 else 0,Color.alpha(alpha.getPixel(x,0)))
            assertSame(alpha,cache.bitmap(mask,6,2,source=source))
            val full=cache.bitmap(mask.copy(colorRange=PhotoMaskColorRange(tolerance=1f)),6,2,source=source)
            assertEquals(255,Color.alpha(full.getPixel(0,0)));assertEquals(0,Color.alpha(full.getPixel(5,0)))
            val intersect=cache.bitmap(mask.copy(luminance=PhotoMaskLuminance(.2f,.3f,0f)),6,2,source=source)
            assertEquals(255,Color.alpha(intersect.getPixel(0,0)));assertEquals(0,Color.alpha(intersect.getPixel(2,0)))
            val origin=PhotoMaskTransform(.5f,.5f,1f,0f)
            val moved=cache.bitmap(mask.withLink(true,origin,3f),6,2,origin.copy(x=.5f+1f/6),source)
            for(x in 0 until 5)assertEquals(Color.alpha(alpha.getPixel(x,0)).toFloat(),Color.alpha(moved.getPixel(x+1,0)).toFloat(),1f)
            val compound=PhotoLayerMask(components=listOf(PhotoMaskComponent(mask,PhotoMaskOperation.Intersect)))
            assertTrue(alpha.sameAs(cache.bitmap(compound,6,2,source=source)))
            source.setPixel(0,0,Color.GREEN)
            val changed=cache.bitmap(mask,6,2,source=source);assertNotSame(alpha,changed);assertEquals(0,Color.alpha(changed.getPixel(0,0)))
            assertEquals(255,Color.alpha(cache.bitmap(mask,6,2,source=other).getPixel(0,0)))
            pair=Bitmap.createBitmap(2,1,Bitmap.Config.ARGB_8888).apply { setPixel(0,0,Color.RED);setPixel(1,0,Color.BLUE) }
            val plane=PhotoMaskColorPlane.create(pair!!);val purple=PhotoMaskColorRange(listOf(0xff800080.toInt()),.01f,0f)
            assertEquals(1f,plane.coverage(.5f,.5f,purple),0f);assertEquals(0f,plane.coverage(.25f,.5f,purple),0f)
            assertEquals(0f,plane.coverage(-.1f,.5f,purple),0f)
        } finally { cache.clear();source.recycle();other.recycle();pair?.recycle() }
    }

    @Test fun originalRgbDrivesGlobalLayerGroupBackgroundPngAndNewLegacySave()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(90,60,Bitmap.Config.ARGB_8888)
        for(y in 0 until 60)for(x in 0 until 90)source.setPixel(x,y,when { x<30->Color.argb(128,200,20,20);x<60->Color.argb(128,20,200,20);else->Color.argb(128,20,20,200) })
        val input=File(context.cacheDir,"color-mask-${System.nanoTime()}.png")
        input.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val file=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=90,heightPixels=60)
        val original=input.readBytes();val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var saved:EditorProjectEntry?=null;var exported:File?=null
        try {
            val range=PhotoMaskColorRange(listOf(Color.rgb(200,20,20)),.02f,0f);val mask=PhotoLayerMask(colorRange=range)
            val adjusted=PhotoAdjustments(brightness=.1f)
            fun verify(bitmap:Bitmap,expected:Int) {
                assertEquals(source.getPixel(45,30),bitmap.getPixel(45,30));assertEquals(source.getPixel(75,30),bitmap.getPixel(75,30))
                assertEquals(128,Color.alpha(bitmap.getPixel(15,30)));assertEquals(expected.toFloat(),Color.red(bitmap.getPixel(15,30)).toFloat(),3f)
            }
            val global=PhotoDocument(selectionMask=mask,subject=adjusted)
            verify(engine.render(source,global).also { bitmaps+=it },226)
            val layer=PhotoAdjustmentLayer(adjusted);val key="adjustment:${layer.id}"
            val local=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf(key to mask))
            verify(engine.render(source,local).also { bitmaps+=it },226)
            val group=PhotoLayerGroup(id="color-group",opacity=.5f);val groupKey="group:${group.id}"
            val grouped=local.copy(groups=listOf(group),parentGroups=mapOf(key to groupKey),layerMasks=local.layerMasks+(groupKey to mask))
            verify(engine.render(source,grouped).also { bitmaps+=it },213)
            val cut=engine.render(source,global.copy(subject=PhotoAdjustments(),removeBackground=true)).also { bitmaps+=it }
            assertEquals(128,Color.alpha(cut.getPixel(15,30)));assertEquals(0,Color.alpha(cut.getPixel(45,30)))
            val combined=PhotoLayerMask(luminance=PhotoMaskLuminance(.2f,.3f,0f),components=listOf(PhotoMaskComponent(mask,PhotoMaskOperation.Intersect)))
            val document=grouped.copy(selectionMask=combined,crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=12f)
            val rendered=engine.render(source,document).also { bitmaps+=it };exported=engine.export(file,document,null)
            val png=BitmapFactory.decodeFile(exported!!.absolutePath).also { bitmaps+=it };assertTrue(rendered.sameAs(png))
            val store=EditorProjectStore(context);saved=store.savePhoto(file,document);val restored=store.load(saved!!.id).photo!!
            assertEquals(document.copy(layerOrder=document.layers().map { it.key }),restored)
            assertTrue(rendered.sameAs(engine.render(source,restored).also { bitmaps+=it }))
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText());val nodes=json.getJSONObject("payload").getJSONObject("document").getJSONArray("layerMasks")
            for(index in 0 until nodes.length())nodes.getJSONObject(index).remove("colorRange")
            manifest.writeText(json.toString());assertTrue(store.load(saved!!.id).photo!!.layerMasks.values.all { it.colorRange==null })
            assertArrayEquals(original,input.readBytes())
        } finally { exported?.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };engine.releaseLayerCache();bitmaps.forEach { it.recycle() };source.recycle();input.delete() }
    }

    @Test fun layerColorPickerSamplingCancelParentUndoAndMultipleSamplesStayNonDestructive() {
        val (source,file)=PhotoEditFixture.file(context);val layer=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f));val key="adjustment:${layer.id}"
        val initial=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf(key to PhotoLayerMask()));var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() { compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick();compose.onNodeWithTag("photo-mask-color-enabled").performScrollTo().performClick() }
        fun pick() { clickColor("photo-mask-color-sample-0");pickerReady();compose.onNodeWithTag("photo-color-canvas").performTouchInput { click(center) };compose.onNodeWithTag("photo-color-apply").performClick() }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();pick();compose.onNodeWithTag("editor-cancel").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();clickColor("photo-mask-color-sample-0");hex("#FFFF0000");cancelPicker()
            pick();progress("photo-mask-color-tolerance",.2f);progress("photo-mask-color-smoothness",.1f)
            clickColor("photo-mask-color-add");hex("#8000FF00");compose.onNodeWithTag("photo-color-apply").performClick()
            clickColor("photo-mask-color-add");cancelPicker()
            compose.onNodeWithTag("photo-mask-color-sample-2").assertDoesNotExist()
            clickColor("photo-mask-color-add");hex("#FF0000FF");compose.onNodeWithTag("photo-color-apply").performClick()
            clickColor("photo-mask-color-remove")
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-mask-color-tolerance").performScrollTo()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-mask-color-range.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(PhotoMaskColorRange(listOf(0xffc39b73.toInt(),Color.GREEN),.2f,.1f),latest.layerMasks.getValue(key).colorRange) }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun globalAndComponentColorRangesReusePickerAndCommitOnlyWithParent() {
        val (source,file)=PhotoEditFixture.file(context);val initial=PhotoDocument(selectionMask=PhotoLayerMask());var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick();compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-mask-color-enabled").performScrollTo().performClick();clickColor("photo-mask-color-sample-0")
            hex("#FF445566");compose.onNodeWithTag("photo-color-apply").performClick()
            compose.onNodeWithTag("photo-mask-set-open").performScrollTo().performClick();compose.onNodeWithTag("photo-mask-set-add").performScrollTo().performClick()
            val enabled=hasTestTag("photo-mask-color-enabled") and hasAnyAncestor(hasTestTag("photo-mask-set-editor"))
            compose.onNode(enabled).performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-apply").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-selection-apply").performClick();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(listOf(0xff445566.toInt()),latest.selectionMask!!.colorRange!!.samples);assertNotNull(latest.selectionMask!!.components.single().mask.colorRange) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
        } finally { scenario.close();source.delete() }
    }
}
