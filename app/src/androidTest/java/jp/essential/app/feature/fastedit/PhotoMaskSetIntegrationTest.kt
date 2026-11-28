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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoMaskSetIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun complex():PhotoLayerMask {
        val add=PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.5f,.1f,.9f,.9f),shape=PhotoMaskShape.Ellipse))
        val brush=PhotoLayerMask(inverted=true,brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.7f,.5f)),.15f)))
        val subtract=PhotoMaskComponent(brush,PhotoMaskOperation.Subtract)
        val intersect=PhotoMaskComponent(PhotoLayerMask(polygon=listOf(PhotoPoint(0f,.4f),PhotoPoint(1f,.4f),PhotoPoint(1f,1f),PhotoPoint(0f,1f))),PhotoMaskOperation.Intersect)
        return PhotoLayerMask(PhotoRegion(.05f,.05f,.3f,.95f),components=listOf(add,subtract,intersect))
    }
    private fun ready(tag:String,state:String="表示中")=compose.waitUntil(8000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().singleOrNull()?.let { it.config[SemanticsProperties.StateDescription]==state }==true
    }
    private data class BitmapDifference(val changed:Int,val greaterThanOne:Int,val greaterThanFour:Int,val maximumDelta:Int,val summary:String)
    private fun bitmapDifference(expected:Bitmap,actual:Bitmap,source:Bitmap):BitmapDifference {
        if(expected.width!=actual.width || expected.height!=actual.height)return BitmapDifference(Int.MAX_VALUE,Int.MAX_VALUE,Int.MAX_VALUE,Int.MAX_VALUE,"size=${expected.width}x${expected.height}/${actual.width}x${actual.height}")
        val scale=minOf(expected.width.toFloat()/source.width,expected.height.toFloat()/source.height)
        val left=(expected.width-source.width*scale)/2f;val top=(expected.height-source.height*scale)/2f
        val startX=(left+2f).toInt().coerceIn(0,expected.width);val endX=(left+source.width*scale-2f).toInt().coerceIn(startX,expected.width)
        val startY=(top+2f).toInt().coerceIn(0,expected.height);val endY=(top+source.height*scale-2f).toInt().coerceIn(startY,expected.height)
        var different=0;var greaterThanOne=0;var greaterThanFour=0;var maximumDelta=0
        var firstX=-1;var firstY=-1;var expectedPixel=0;var actualPixel=0
        val expectedRow=IntArray(expected.width);val actualRow=IntArray(actual.width)
        for(y in startY until endY) {
            expected.getPixels(expectedRow,0,expected.width,0,y,expected.width,1)
            actual.getPixels(actualRow,0,actual.width,0,y,actual.width,1)
            for(x in startX until endX) {
                val first=expectedRow[x];val second=actualRow[x]
                val delta=maxOf(
                    kotlin.math.abs((first ushr 24)-(second ushr 24)),
                    kotlin.math.abs((first ushr 16 and 255)-(second ushr 16 and 255)),
                    kotlin.math.abs((first ushr 8 and 255)-(second ushr 8 and 255)),
                    kotlin.math.abs((first and 255)-(second and 255))
                )
                if(delta>0) {
                    if(different==0){firstX=x;firstY=y;expectedPixel=first;actualPixel=second}
                    different++
                    if(delta>1)greaterThanOne++
                    if(delta>4)greaterThanFour++
                    maximumDelta=maxOf(maximumDelta,delta)
                }
            }
        }
        return BitmapDifference(different,greaterThanOne,greaterThanFour,maximumDelta,"photo=${endX-startX}x${endY-startY}, different=$different, >1=$greaterThanOne, >4=$greaterThanFour, max=$maximumDelta, first=($firstX,$firstY) expected=${Integer.toHexString(expectedPixel)} actual=${Integer.toHexString(actualPixel)}")
    }

    @Test fun actualAlphaUsesShapesBrushOrderSoftOperationsAndInheritedLink()=runBlocking<Unit> {
        val cache=PhotoLayerMaskCache()
        try {
            val mask=complex();val alpha=cache.bitmap(mask,200,100)
            fun at(x:Int,y:Int)=Color.alpha(alpha.getPixel(x,y))
            assertEquals(255,at(30,70));assertEquals(0,at(30,20));assertEquals(255,at(140,70))
            assertEquals(0,at(140,50));assertEquals(0,at(190,90))
            val final=cache.bitmap(mask.copy(inverted=true,density=.5f),200,100)
            assertEquals(128,Color.alpha(final.getPixel(30,70)));assertEquals(255,Color.alpha(final.getPixel(140,50)))
            val disabled=cache.bitmap(mask.copy(enabled=false),200,100);assertEquals(255,Color.alpha(disabled.getPixel(190,90)))
            val half=PhotoLayerMask(inverted=true,density=.5f)
            val softBase=PhotoLayerMask(PhotoRegion(.525f,0f,1f,1f),feather=.1f)
            for((operation,expected) in listOf(PhotoMaskOperation.Add to 191,PhotoMaskOperation.Subtract to 64,PhotoMaskOperation.Intersect to 64)) {
                val soft=cache.bitmap(softBase.copy(components=listOf(PhotoMaskComponent(half,operation))),20,20)
                assertEquals(expected.toFloat(),Color.alpha(soft.getPixel(10,10)).toFloat(),1f)
            }
            val origin=PhotoMaskTransform(.5f,.5f,1f,0f)
            val linked=cache.bitmap(mask.withLink(true,origin,2f),200,100,origin.copy(x=.6f))
            for(y in listOf(20,50,70,90))for(x in 0 until 180)assertEquals("連動 x=$x y=$y",Color.alpha(alpha.getPixel(x,y)).toFloat(),Color.alpha(linked.getPixel(x+20,y)).toFloat(),1f)
            assertSame(alpha,cache.bitmap(mask,200,100))
        } finally { cache.clear() }
    }

    @Test fun regionalCorrectionAdjustmentGroupPngAndNewLegacySaveKeepAlpha()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(100,80,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128,60,80,100)) }
        val input=File(context.cacheDir,"mask-set-${System.nanoTime()}.png")
        input.outputStream().use { source.compress(Bitmap.CompressFormat.PNG,100,it) }
        val reference=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=100,heightPixels=80)
        val original=input.readBytes();val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var saved:EditorProjectEntry?=null;var output:File?=null
        try {
            val mask=PhotoLayerMask(PhotoRegion(.05f,.1f,.3f,.9f),components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.6f,.1f,.9f,.9f)))))
            val adjusted=PhotoAdjustments(brightness=.1f)
            fun verify(bitmap:Bitmap,inside:Int) {
                for(x in listOf(15,75)) {
                    val pixel=bitmap.getPixel(x,40);assertEquals(128,Color.alpha(pixel));assertEquals(inside.toFloat(),Color.red(pixel).toFloat(),3f)
                }
                assertEquals(source.getPixel(45,40),bitmap.getPixel(45,40))
            }
            val global=PhotoDocument(selectionMask=mask,subject=adjusted)
            verify(engine.render(source,global).also { bitmaps+=it },86)
            val layer=PhotoAdjustmentLayer(adjusted);val key="adjustment:${layer.id}"
            val local=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf(key to mask))
            verify(engine.render(source,local).also { bitmaps+=it },86)
            val group=PhotoLayerGroup(id="group");val groupKey="group:group"
            val grouped=local.copy(groups=listOf(group),parentGroups=mapOf(key to groupKey),layerMasks=local.layerMasks+(groupKey to mask)).styleLayer(PhotoLayer.Group(group),opacity=.5f)
            verify(engine.render(source,grouped).also { bitmaps+=it },73)
            val cut=engine.render(source,global.copy(subject=PhotoAdjustments(),removeBackground=true)).also { bitmaps+=it }
            assertEquals(128,Color.alpha(cut.getPixel(75,40)));assertEquals(0,Color.alpha(cut.getPixel(45,40)))
            val document=grouped.copy(selectionMask=complex(),crop=PhotoRegion(.1f,.1f,.95f,.9f),rotation=1,mirror=true,straighten=12f)
            val rendered=engine.render(source,document).also { bitmaps+=it };output=engine.export(reference,document,null)
            val png=BitmapFactory.decodeFile(output!!.absolutePath).also { bitmaps+=it };assertTrue(rendered.sameAs(png))
            val store=EditorProjectStore(context);saved=store.savePhoto(reference,document)
            val restored=store.load(saved!!.id).photo!!;assertEquals(document.copy(layerOrder=document.layers().map { it.key }),restored)
            assertTrue(rendered.sameAs(engine.render(source,restored).also { bitmaps+=it }))
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json");val json=JSONObject(manifest.readText());val payload=json.getJSONObject("payload")
            val maskJson=payload.getJSONObject("document").getJSONObject("selectionMask");val originalJson=json.toString()
            maskJson.getJSONArray("components").getJSONObject(0).getJSONObject("mask").put("components",JSONArray().put(JSONObject(maskJson.getJSONArray("components").getJSONObject(0).toString())))
            manifest.writeText(json.toString());assertThrows(IllegalArgumentException::class.java) { runBlocking { store.load(saved!!.id) } }
            val legacy=JSONObject(originalJson);legacy.getJSONObject("payload").getJSONObject("document").getJSONObject("selectionMask").remove("components")
            manifest.writeText(legacy.toString());assertTrue(store.load(saved!!.id).photo!!.selectionMask!!.components.isEmpty())
            assertArrayEquals(original,input.readBytes())
        } finally { output?.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };bitmaps.forEach { it.recycle() };source.recycle();engine.releaseLayerCache();input.delete() }
    }

    @Test fun layerSetAndFrameDraftsCancelReorderAndApplyAsOneUndo() {
        val (source,file)=PhotoEditFixture.file(context);val initialLayer=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f));val key="adjustment:${initialLayer.id}"
        val initial=PhotoDocument(adjustmentLayers=listOf(initialLayer),layerMasks=mapOf(key to PhotoLayerMask()))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() {
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-open").performScrollTo().performClick();ready("photo-mask-set-preview")
        }
        fun control(tag:String)=compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("photo-mask-set-editor")))
        fun configure() {
            compose.onNodeWithTag("photo-mask-set-add").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-operation-Subtract").performScrollTo().performClick()
            control("photo-mask-ellipse").performScrollTo().performClick()
            control("photo-mask-frame-open").performScrollTo().performClick();ready("photo-mask-frame-canvas")
            compose.onNodeWithTag("photo-mask-frame-canvas").performTouchInput { down(center);moveTo(Offset(width*.55f,height*.55f),150);up() }
            compose.onNodeWithTag("photo-mask-frame-apply").performClick();ready("photo-mask-set-preview")
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();configure();compose.onNodeWithTag("photo-mask-set-cancel").performClick();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();configure();compose.onNodeWithTag("photo-mask-set-apply").performClick();compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();configure()
            compose.onNodeWithTag("photo-mask-set-add").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-operation-Intersect").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-previous").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-next").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-delete").performScrollTo().performClick();ready("photo-mask-set-preview")
            val screenshot=compose.onNodeWithTag("photo-mask-set-editor").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-mask-set.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-mask-set-apply").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val component=latest.layerMasks.getValue(key).components.single()
                assertEquals(PhotoMaskOperation.Subtract,component.operation);assertEquals(PhotoMaskShape.Ellipse,component.mask.shape)
                assertEquals(.3f,component.mask.region.left,.003f);assertEquals(.8f,component.mask.region.right,.003f)
            }
            val expected=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(expected,latest) }
        } finally { scenario.close();source.delete() }
    }

    @Test fun globalSelectionUsesCombinedPolygonAndBrushChildDrafts() {
        val source=PhotoEditFixture.bitmap()
        val initial=PhotoDocument(selectionMask=PhotoLayerMask(),crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=8f)
        var result:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun control(tag:String)=compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("photo-mask-set-editor")))
        fun brush() {
            control("photo-mask-brush-open").performScrollTo().performClick();ready("photo-mask-brush-canvas")
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput { down(Offset(width*.45f,height*.5f));moveTo(Offset(width*.55f,height*.55f),150);up() }
            ready("photo-mask-brush-canvas")
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { EditorSurface {
                PhotoSelectionSheet(source,initial,null,{}, {},{result=it})
            } } } }
            compose.onNodeWithTag("photo-mask-set-open").performScrollTo().performClick();ready("photo-mask-set-preview")
            compose.onNodeWithTag("photo-mask-set-add").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-set-operation-Subtract").performScrollTo().performClick()
            control("photo-mask-polygon-open").performScrollTo().performClick();ready("photo-polygon-canvas","0")
            for((index,point) in listOf(PhotoPoint(.2f,.2f),PhotoPoint(.8f,.2f),PhotoPoint(.5f,.8f)).withIndex()) {
                compose.onNodeWithTag("photo-polygon-canvas").performTouchInput { click(Offset(width*point.x,height*point.y)) }
                ready("photo-polygon-canvas","${index+1}")
            }
            compose.onNodeWithTag("photo-polygon-apply").performClick();ready("photo-mask-set-preview")
            brush();compose.onNodeWithTag("photo-mask-brush-cancel").performClick()
            brush();compose.onNodeWithTag("photo-mask-brush-apply").performClick();ready("photo-mask-set-preview")
            assertNull(result)
            compose.onNodeWithTag("photo-mask-set-apply").performClick();assertNull(result)
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle {
                val component=result!!.components.single()
                assertEquals(PhotoMaskOperation.Subtract,component.operation);assertEquals(3,component.mask.polygon.size)
                assertEquals(1,component.mask.brushes.size)
                val expected=photoSourcePoint(PhotoPoint(.45f,.5f),initial,640f/420)
                assertEquals(expected.x,component.mask.brushes.single().points.first().x,.003f)
                assertEquals(expected.y,component.mask.brushes.single().points.first().y,.003f)
                assertNull(component.mask.origin);assertFalse(component.mask.linked)
            }
        } finally { scenario.close();source.recycle() }
    }

    @Test fun combinedMaskPreviewSwitchesOverlayAndKeepsItViewOnly() {
        val source=PhotoEditFixture.bitmap()
        val original=source.copy(Bitmap.Config.ARGB_8888,false)
        val initial=PhotoDocument(selectionMask=PhotoLayerMask(
            PhotoRegion(.08f,.08f,.42f,.92f),
            components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.56f,.08f,.92f,.92f))))
        ))
        var result:PhotoLayerMask?=null
        var whiteOnBlack:Bitmap?=null
        var colorOverlay:Bitmap?=null
        var hiddenOverlay:Bitmap?=null
        var restoredOverlay:Bitmap?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { EditorSurface {
                PhotoSelectionSheet(source,initial,null,{}, {},{result=it})
            } } } }
            compose.onNodeWithTag("photo-mask-set-open").performScrollTo().performClick()
            ready("photo-mask-set-preview")
            compose.onNodeWithTag("photo-mask-set-view").assertContentDescriptionEquals("白／黒")
            whiteOnBlack=compose.onNodeWithTag("photo-mask-set-preview-image").captureToImage().asAndroidBitmap()

            compose.onNodeWithTag("photo-mask-set-view").performClick()
            compose.onNodeWithTag("photo-mask-set-view-ColorOverlay").performClick()
            compose.onNodeWithTag("photo-mask-set-view-color-Yellow").performClick()
            compose.onNodeWithTag("photo-mask-set-view-opacity").performSemanticsAction(SemanticsActions.SetProgress) { it(.8f) }
            compose.onNodeWithTag("photo-mask-set-view").performClick()
            ready("photo-mask-set-preview")
            compose.onNodeWithTag("photo-mask-set-view").assertContentDescriptionEquals("カラーオーバーレイ")
            colorOverlay=compose.onNodeWithTag("photo-mask-set-preview-image").captureToImage().asAndroidBitmap()
            assertFalse("表示モード変更が合成マスクプレビューへ反映される",whiteOnBlack!!.sameAs(colorOverlay))

            compose.onNodeWithTag("photo-mask-set-view").performClick()
            compose.onNodeWithTag("photo-mask-set-view-show-always").performClick()
            compose.onNodeWithTag("photo-mask-set-view").performClick()
            ready("photo-mask-set-preview")
            hiddenOverlay=compose.onNodeWithTag("photo-mask-set-preview-image").captureToImage().asAndroidBitmap()
            assertFalse("常に表示を切るとマスクOverlayが隠れる",colorOverlay!!.sameAs(hiddenOverlay))
            compose.onNodeWithTag("photo-mask-set-view").performClick()
            compose.onNodeWithTag("photo-mask-set-view-show-always").performClick()
            compose.onNodeWithTag("photo-mask-set-view").performClick()
            ready("photo-mask-set-preview")
            restoredOverlay=compose.onNodeWithTag("photo-mask-set-preview-image").captureToImage().asAndroidBitmap()
            val colorDifference=bitmapDifference(colorOverlay!!,restoredOverlay,source)
            val hiddenDifference=bitmapDifference(hiddenOverlay!!,restoredOverlay,source)
            assertEquals("常に表示を戻すと同じOverlayが復元される: ${colorDifference.summary}",0,colorDifference.changed)
            assertTrue("復帰Overlayは非表示状態から視認できる差がある: ${hiddenDifference.summary}",hiddenDifference.greaterThanFour>source.width*source.height/100)
            compose.onNodeWithTag("photo-mask-set-view").assertContentDescriptionEquals("カラーオーバーレイ")
            compose.runOnIdle { assertNull("表示設定だけでは選択maskを確定しない",result) }
            compose.onNodeWithTag("photo-mask-set-cancel").performClick()
            compose.runOnIdle { assertNull(result);assertTrue(source.sameAs(original)) }
        } finally {
            scenario.close()
            whiteOnBlack?.takeUnless { it.isRecycled }?.recycle()
            colorOverlay?.takeUnless { it.isRecycled }?.recycle()
            hiddenOverlay?.takeUnless { it.isRecycled }?.recycle()
            restoredOverlay?.takeUnless { it.isRecycled }?.recycle()
            original.recycle();source.recycle()
        }
    }
}
