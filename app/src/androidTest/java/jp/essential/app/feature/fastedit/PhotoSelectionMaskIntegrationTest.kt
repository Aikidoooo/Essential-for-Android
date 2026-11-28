package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

class PhotoSelectionMaskIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun near(expected:Int,actual:Int,tolerance:Int=2) {
        for(shift in listOf(24,16,8,0))assertTrue("$expected != $actual at $shift",kotlin.math.abs((expected ushr shift and 255)-(actual ushr shift and 255))<=tolerance)
    }
    private fun constant()=Bitmap.createBitmap(100,80,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128,80,100,120)) }

    @Test fun ellipsePolygonBrushAndFeatherMixRegionalColorOnceWithOriginalAlpha()=runBlocking<Unit> {
        val source=constant();val ai=Bitmap.createBitmap(100,80,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        suspend fun draw(document:PhotoDocument)=engine.render(source,document,ai).also { bitmaps+=it }
        try {
            val ellipse=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),shape=PhotoMaskShape.Ellipse)
            val document=PhotoDocument(selection=PhotoRegion(),selectionMask=ellipse,
                subject=PhotoAdjustments(brightness=.2f),background=PhotoAdjustments(brightness=-.2f))
            val rendered=draw(document)
            near(Color.argb(128,131,151,171),rendered.getPixel(50,40))
            near(Color.argb(128,29,49,69),rendered.getPixel(22,18))
            val feathered=draw(document.copy(selectionMask=PhotoLayerMask(PhotoRegion(.205f,.2f,.8f,.8f),feather=.1f)))
            near(Color.argb(128,80,100,120),feathered.getPixel(20,40))
            val triangle=ellipse.copy(polygon=listOf(PhotoPoint(.2f,.2f),PhotoPoint(.8f,.2f),PhotoPoint(.5f,.8f)))
            val polygon=draw(document.copy(selectionMask=triangle))
            near(Color.argb(128,131,151,171),polygon.getPixel(50,35))
            near(Color.argb(128,29,49,69),polygon.getPixel(25,56))
            val inverted=draw(document.copy(selectionMask=triangle.copy(inverted=true)))
            near(Color.argb(128,29,49,69),inverted.getPixel(50,35))
            val brushed=draw(document.copy(selectionMask=ellipse.copy(brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.5f,.5f)),.3f)))))
            near(Color.argb(128,29,49,69),brushed.getPixel(50,40))
            val disabled=draw(document.copy(selectionMask=ellipse.copy(enabled=false)))
            near(Color.argb(128,131,151,171),disabled.getPixel(0,0))
            val subject=PhotoAdjustments(exposure=.5f,curves=PhotoCurves(rgb=PhotoCurve(listOf(0f,.1f,.4f,.8f,1f))))
            val background=PhotoAdjustments(exposure=-.5f)
            val toned=draw(document.copy(subject=subject,background=background))
            val inside=draw(PhotoDocument(all=subject));val outside=draw(PhotoDocument(all=background))
            near(inside.getPixel(50,40),toned.getPixel(50,40))
            near(outside.getPixel(0,0),toned.getPixel(0,0))
            val legacy=draw(document.copy(selectionMask=null))
            near(Color.argb(128,131,151,171),legacy.getPixel(0,0))
            ai.eraseColor(Color.argb(128,255,255,255))
            val softAi=draw(document.copy(selectionMask=null,selection=null))
            near(Color.argb(128,80,100,120),softAi.getPixel(50,40))
        } finally { engine.releaseLayerCache();source.recycle();ai.recycle();bitmaps.forEach { it.recycle() } }
    }

    @Test fun backgroundAlphaGeometryPngAndNewLegacySaveShareSourceCoordinates()=runBlocking<Unit> {
        val source=constant();val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var folder:File?=null;var exported:File?=null
        val file=File(context.cacheDir,"selection-${System.nanoTime()}.png")
        source.outputStream(file)
        val reference=ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=100,heightPixels=80)
        val original=file.readBytes()
        try {
            val ellipse=PhotoLayerMask(PhotoRegion(.2f,.2f,.8f,.8f),shape=PhotoMaskShape.Ellipse)
            val cut=engine.render(source,PhotoDocument(selectionMask=ellipse,removeBackground=true)).also { bitmaps+=it }
            assertEquals(128,Color.alpha(cut.getPixel(50,40)));assertEquals(0,Color.alpha(cut.getPixel(0,0)))
            val soft=engine.render(source,PhotoDocument(selectionMask=PhotoLayerMask(PhotoRegion(.205f,.2f,.8f,.8f),feather=.1f),removeBackground=true)).also { bitmaps+=it }
            assertTrue(Color.alpha(soft.getPixel(20,40)) in 63..65)
            val region=PhotoRegion(.2f,.2f,.8f,.8f)
            val legacy=PhotoDocument(selection=region,removeBackground=true,crop=PhotoRegion(.1f,.1f,.9f,.9f),rotation=1,mirror=true,straighten=17f)
            val modern=legacy.copy(selectionMask=PhotoLayerMask(region))
            val a=engine.render(source,legacy).also { bitmaps+=it };val b=engine.render(source,modern).also { bitmaps+=it }
            assertTrue(a.sameAs(b))
            exported=engine.export(reference,modern,null)
            val png=BitmapFactory.decodeFile(exported.absolutePath).also { bitmaps+=it };assertTrue(b.sameAs(png))
            val complex=ellipse.copy(feather=.08f,density=.7f,inverted=true,polygon=listOf(PhotoPoint(.1f,.2f),PhotoPoint(.8f,.2f),PhotoPoint(.5f,.9f)),
                brushes=listOf(PhotoMaskBrushStroke(listOf(PhotoPoint(.4f,.4f),PhotoPoint(.6f,.6f)),.08f,opacity=.6f,hardness=.5f)))
            val savedDocument=modern.copy(selectionMask=complex,texts=listOf(PhotoText("保存",id="saved")),layerMasks=mapOf("text:saved" to complex))
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,savedDocument)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            assertEquals(savedDocument.copy(layerOrder=savedDocument.layers().map { it.key }),store.load(entry.id).photo!!)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").getJSONObject("document").remove("selectionMask");manifest.writeText(json.toString())
            val restored=store.load(entry.id).photo!!
            assertNull(restored.selectionMask);assertEquals(region,restored.selection);assertEquals(savedDocument.layerMasks,restored.layerMasks)
            assertArrayEquals(original,file.readBytes())
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() };exported?.delete();folder?.deleteRecursively();file.delete() }
    }
    private fun Bitmap.outputStream(file:File) { file.outputStream().use { compress(Bitmap.CompressFormat.PNG,100,it) } }

    @Test fun globalEllipseChildCancelParentOneUndoAndLayerMaskCopyKeepOriginal() {
        val (source,file)=PhotoEditFixture.file(context);val original=source.readBytes()
        val initial=PhotoDocument(selection=PhotoRegion(.2f,.2f,.8f,.8f),texts=listOf(PhotoText("文字",id="text")))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() {
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-mask-ellipse").performScrollTo().performClick()
        }
        fun frameReady()=compose.waitUntil(15000) {
            compose.onAllNodesWithTag("photo-mask-frame-canvas").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
        }
        fun moveFrame() {
            frameReady()
            compose.onNodeWithTag("photo-mask-frame-canvas").performTouchInput { down(center);moveBy(Offset(width*.08f,height*.03f),150);up() }
            frameReady();compose.onNodeWithTag("photo-mask-frame-undo").assertIsEnabled()
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(file,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            open();compose.onNodeWithTag("photo-mask-frame-open").performScrollTo().performClick();moveFrame()
            compose.onNodeWithTag("photo-mask-frame-cancel").performClick()
            compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();compose.onNodeWithTag("photo-mask-feather").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.1f) }
            compose.onNodeWithTag("photo-mask-frame-open").performScrollTo().performClick();moveFrame()
            compose.onNodeWithTag("photo-mask-frame-apply").performClick()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-selection-mask.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle {
                assertNull(latest.selection);assertEquals(PhotoMaskShape.Ellipse,latest.selectionMask!!.shape)
                assertEquals(.1f,latest.selectionMask!!.feather,.001f);assertTrue("移動後の領域=${latest.selectionMask!!.region}",latest.selectionMask!!.region.left>.25f)
            }
            val committed=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(committed,latest) }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-add").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(committed.selectionMask,latest.layerMasks["text:text"]);assertEquals(committed.selectionMask,latest.selectionMask) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(committed,latest) }
            compose.onNodeWithContentDescription("背景を削除").performScrollTo().performClick()
            compose.runOnIdle { assertTrue(latest.removeBackground);assertEquals(committed.selectionMask,latest.selectionMask) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(committed,latest) }
            assertArrayEquals(original,source.readBytes())
        } finally { scenario.close();source.delete() }
    }

    @Test fun directBrushSelectPaintsOnlyTouchedPixelsAndKeepsThemAfterSave() = runBlocking<Unit> {
        val (file, reference) = PhotoEditFixture.file(context)
        val source = constant()
        source.outputStream(file)
        val store = EditorProjectStore(context)
        val engine = PhotoEditEngine(context)
        var applied: PhotoLayerMask? = null
        var projectId: String? = null
        var output: File? = null
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                PhotoSelectionSheet(source, PhotoDocument(), null, {}, {}, { applied = it })
            } } }
            compose.onNodeWithTag("photo-selection-brush-select-open").performScrollTo().performClick()
            compose.waitUntil(8000) {
                compose.onAllNodesWithTag("photo-mask-brush-canvas").fetchSemanticsNodes().any {
                    it.config.getOrNull(SemanticsProperties.StateDescription) == "表示中"
                }
            }
            compose.onNodeWithTag("photo-mask-brush-apply").assertIsNotEnabled()
            val canvas = compose.onNodeWithTag("photo-mask-brush-canvas")
            canvas.performTouchInput { click(Offset(width * .25f, height * .5f)) }
            canvas.performTouchInput { click(Offset(width * .75f, height * .5f)) }
            compose.onNodeWithTag("photo-mask-brush-hide").assertTextContains("除外").performClick()
            canvas.performTouchInput { click(Offset(width * .75f, height * .5f)) }
            compose.onNodeWithTag("photo-mask-brush-apply").performClick()
            compose.runOnIdle { assertNull(applied) }
            compose.onNodeWithTag("photo-selection-apply").performClick()
            val mask = requireNotNull(compose.runOnIdle { applied })
            val entry = store.savePhoto(
                reference.copy(sizeBytes = file.length(), widthPixels = source.width, heightPixels = source.height),
                PhotoDocument(selectionMask = mask),
            )
            projectId = entry.id
            val snapshot = store.load(entry.id)
            val restoredDocument = requireNotNull(snapshot.photo)
            val restored = requireNotNull(restoredDocument.selectionMask)
            assertEquals(mask, restored)
            val alpha = PhotoLayerMaskCache().bitmap(restored, 200, 160)
            try {
                assertEquals(255, Color.alpha(alpha.getPixel(50, 80)))
                assertEquals(0, Color.alpha(alpha.getPixel(150, 80)))
                assertEquals(0, Color.alpha(alpha.getPixel(100, 20)))
            } finally { alpha.recycle() }
            val exported = engine.export(snapshot.file, restoredDocument.copy(removeBackground = true), null)
            output = exported
            val png = requireNotNull(BitmapFactory.decodeFile(exported.absolutePath))
            try {
                assertEquals(128, Color.alpha(png.getPixel(25, 40)))
                assertEquals(0, Color.alpha(png.getPixel(75, 40)))
                assertEquals(0, Color.alpha(png.getPixel(50, 10)))
            } finally { png.recycle() }
        } finally {
            scenario.close()
            projectId?.let { File(context.filesDir, "fast-edit-projects/$it").deleteRecursively() }
            engine.releaseLayerCache()
            output?.delete()
            source.recycle()
            file.delete()
        }
    }

    @Test fun polygonAndBrushEditorsUpdateGlobalDraftOnlyOnParentApply() {
        val source=PhotoEditFixture.bitmap();var result:PhotoLayerMask?=null;var preview:PhotoLayerMask?=null
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun waitForBrush()=compose.waitUntil(8000) {
            compose.onAllNodesWithTag("photo-mask-brush-canvas").fetchSemanticsNodes().any {
                it.config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]=="表示中"
            }
        }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,PhotoDocument(),null,{preview=it},{},{result=it})
            } } }
            compose.onNodeWithTag("photo-mask-polygon-open").performScrollTo().performClick()
            for(point in listOf(Offset(.2f,.2f),Offset(.8f,.2f),Offset(.5f,.8f)))compose.onNodeWithTag("photo-polygon-canvas").performTouchInput { click(Offset(width*point.x,height*point.y)) }
            compose.onNodeWithTag("photo-polygon-apply").performClick()
            compose.runOnIdle { assertNull(result);assertEquals(3,preview!!.polygon.size) }
            compose.onNodeWithTag("photo-mask-brush-open").performScrollTo().performClick()
            waitForBrush()
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput { down(center);moveBy(Offset(width*.05f,0f),100);up() }
            compose.onNodeWithTag("photo-mask-brush-cancel").performClick()
            compose.runOnIdle { assertTrue(preview!!.brushes.isEmpty()) }
            compose.onNodeWithTag("photo-mask-brush-open").performScrollTo().performClick()
            waitForBrush()
            compose.onNodeWithTag("photo-mask-brush-canvas").performTouchInput { down(center);moveBy(Offset(width*.05f,0f),100);up() }
            compose.onNodeWithTag("photo-mask-brush-apply").performClick()
            compose.runOnIdle { assertNull(result);assertEquals(1,preview!!.brushes.size) }
            compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle { assertEquals(3,result!!.polygon.size);assertEquals(1,result!!.brushes.size);assertFalse(result!!.linked) }
        } finally { scenario.close();source.recycle() }
    }
}
