package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.*
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoGroupsIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun near(expected:Int,actual:Int,tolerance:Int=2) {
        for(shift in listOf(24,16,8,0))assertTrue("$expected != $actual at $shift",kotlin.math.abs((expected ushr shift and 255)-(actual ushr shift and 255))<=tolerance)
    }
    private fun patch(color:Int,id:String,x:Float=.5f)=PhotoStroke(listOf(PhotoPoint(x,.5f)),.5f,color,id=id)

    @Test fun isolatedOpacityMaskAndAllModesApplyOnceToCombinedChildren()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        try {
            val group=PhotoLayerGroup(id="group",opacity=.5f,passThrough=false)
            val red=patch(Color.RED,"red",.35f);val blue=patch(Color.BLUE,"blue",.65f)
            val document=PhotoDocument(strokes=listOf(red,blue),groups=listOf(group),parentGroups=mapOf("stroke:red" to "group:group","stroke:blue" to "group:group"))
            val rendered=engine.render(source,document).also { bitmaps+=it }
            near(Color.rgb(0,0,128),rendered.getPixel(50,50))
            near(Color.rgb(128,0,0),rendered.getPixel(20,50))
            val masked=engine.render(source,document.copy(layerMasks=mapOf("group:group" to PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))))).also { bitmaps+=it }
            near(rendered.getPixel(20,50),masked.getPixel(20,50));assertEquals(Color.BLACK,masked.getPixel(70,50))
            val hidden=engine.render(source,document.copy(groups=listOf(group.copy(visible=false)))).also { bitmaps+=it }
            assertEquals(Color.BLACK,hidden.getPixel(50,50))
            source.eraseColor(Color.rgb(128,128,128))
            for(mode in PhotoBlendMode.entries) {
                val actual=engine.render(source,document.copy(strokes=listOf(patch(Color.BLUE,"blue")),groups=listOf(group.copy(blend=mode)),parentGroups=mapOf("stroke:blue" to "group:group"))).also { bitmaps+=it }
                val expected=engine.render(source,PhotoDocument(strokes=listOf(patch(Color.BLUE,"single").copy(opacity=.5f,blend=mode)))).also { bitmaps+=it }
                near(expected.getPixel(50,50),actual.getPixel(50,50),3)
            }
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() } }
    }

    @Test fun passThroughAdjustmentErasureAndNestedClippingUseContainerSemantics()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(128,128,128)) }
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        suspend fun draw(document:PhotoDocument)=engine.render(source,document).also { bitmaps+=it }
        try {
            val group=PhotoLayerGroup(id="group")
            val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.2f),id="adjust")
            val document=PhotoDocument(groups=listOf(group),adjustmentLayers=listOf(adjustment),parentGroups=mapOf("adjustment:adjust" to "group:group"))
            near(Color.rgb(179,179,179),draw(document).getPixel(50,50))
            near(Color.rgb(128,128,128),draw(document.copy(groups=listOf(group.copy(passThrough=false)))).getPixel(50,50))
            near(Color.rgb(154,154,154),draw(document.copy(groups=listOf(group.copy(opacity=.5f)))).getPixel(50,50))
            val eraser=patch(Color.WHITE,"erase").copy(erase=true)
            val erasing=PhotoDocument(groups=listOf(group.copy(opacity=.5f)),strokes=listOf(eraser),parentGroups=mapOf("stroke:erase" to "group:group"))
            assertTrue(Color.alpha(draw(erasing).getPixel(50,50)) in 127..129)
            assertEquals(255,Color.alpha(draw(erasing.copy(groups=listOf(group.copy(passThrough=false)))).getPixel(50,50)))
            source.eraseColor(Color.BLACK)
            val inner=PhotoLayerGroup(id="inner",opacity=.5f,passThrough=false)
            val red=patch(Color.RED,"red");val green=patch(Color.GREEN,"green").copy(width=1f)
            val nested=PhotoDocument(groups=listOf(group.copy(opacity=.5f),inner),strokes=listOf(red,green),
                parentGroups=mapOf("group:inner" to "group:group","stroke:red" to "group:inner","stroke:green" to "group:inner"),clippedLayers=setOf("stroke:green"))
            near(Color.rgb(0,64,0),draw(nested).getPixel(50,50))
            assertEquals(Color.BLACK,draw(nested).getPixel(5,5))
            val clippedGroup=nested.copy(parentGroups=mapOf("stroke:red" to "group:inner","stroke:green" to "group:group"),
                groups=listOf(group.copy(passThrough=false,opacity=1f),inner.copy(opacity=1f)),clippedLayers=setOf("group:group"),layerOrder=listOf("group:inner","group:group"))
            assertEquals(Color.GREEN,draw(clippedGroup).getPixel(50,50));assertEquals(Color.BLACK,draw(clippedGroup).getPixel(5,5))
            source.eraseColor(Color.rgb(80,100,120))
            val clone=patch(Color.WHITE,"clone").copy(cloneSource=PhotoPoint(.05f,.05f))
            val cloned=PhotoDocument(groups=listOf(group.copy(passThrough=false),inner),strokes=listOf(clone),
                parentGroups=mapOf("group:inner" to "group:group","stroke:clone" to "group:inner"))
            near(Color.rgb(80,100,120),draw(cloned).getPixel(50,50))
            // 下層の色を採ったスタンプが、透明なグループ内でも不透明な形を持つ。
            val blue=patch(Color.BLUE,"blue").copy(width=1f)
            val clippedClone=cloned.copy(strokes=listOf(clone,blue),parentGroups=cloned.parentGroups+("stroke:blue" to "group:inner"),clippedLayers=setOf("stroke:blue"))
            near(Color.rgb(40,50,188),draw(clippedClone).getPixel(50,50),3)
        } finally { engine.releaseLayerCache();source.recycle();bitmaps.forEach { it.recycle() } }
    }

    @Test fun nestedSnapshotDuplicatePngAndLegacyRestoreKeepSourceUntouched()=runBlocking<Unit> {
        val (file,reference)=PhotoEditFixture.file(context);val original=file.readBytes()
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>();var folder:File?=null;var exported:File?=null
        try {
            val outer=PhotoLayerGroup(id="outer",name="外側",opacity=.7f)
            val inner=PhotoLayerGroup(id="inner",name="内側",passThrough=false,blend=PhotoBlendMode.Screen)
            val text=PhotoText("文字",id="text");val stroke=patch(Color.RED,"stroke")
            val document=PhotoDocument(groups=listOf(outer,inner),texts=listOf(text),strokes=listOf(stroke),
                parentGroups=mapOf("group:inner" to "group:outer","text:text" to "group:inner","stroke:stroke" to "group:inner"),
                layerMasks=mapOf("group:outer" to PhotoLayerMask(shape=PhotoMaskShape.Ellipse)),clippedLayers=setOf("text:text"))
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,document)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=store.load(entry.id).photo!!
            assertEquals(document.copy(layerOrder=document.layers().map { it.key }),restored)
            val source=engine.load(reference).also { bitmaps+=it }
            val rendered=engine.render(source,document).also { bitmaps+=it }
            val loaded=engine.render(source,restored).also { bitmaps+=it };assertTrue(rendered.sameAs(loaded))
            exported=engine.export(reference,restored,null)
            val png=BitmapFactory.decodeFile(exported.absolutePath).also { bitmaps+=it };assertTrue(loaded.sameAs(png))
            val copied=restored.duplicateLayer(PhotoLayer.Group(restored.groups.first()))
            assertEquals(4,copied.groups.size);assertEquals(2,copied.texts.size);assertEquals(2,copied.strokes.size)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            val payload=json.getJSONObject("payload").getJSONObject("document");payload.remove("groups");payload.remove("parents")
            manifest.writeText(json.toString())
            val legacy=store.load(entry.id).photo!!;assertTrue(legacy.groups.isEmpty());assertTrue(legacy.parentGroups.isEmpty())
            assertEquals(document.texts,legacy.texts)
            assertArrayEquals(original,file.readBytes())
        } finally { engine.releaseLayerCache();bitmaps.forEach { it.recycle() };exported?.delete();folder?.deleteRecursively();file.delete() }
    }

    @Test fun multipleSelectionGroupFoldRenameParentMoveUngroupAndUndoStayInOneWorkflow() {
        val (file,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(strokes=listOf(patch(Color.RED,"red"),patch(Color.BLUE,"blue")),texts=listOf(PhotoText("見出し")))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open()=compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
        fun row(tag:String):SemanticsNodeInteraction {
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag(tag))
            return compose.onNodeWithTag(tag)
        }
        fun create() {
            compose.onNodeWithTag("photo-layer-multiple").performClick()
            row("photo-stroke-layer-0").performClick()
            row("photo-stroke-layer-1").performClick()
            compose.onNodeWithTag("photo-layer-group").assertIsEnabled().performClick()
        }
        fun progress(value:Float)=compose.onNodeWithTag("photo-layer-opacity").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            open();create();progress(.5f);compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();create()
            compose.onNodeWithTag("photo-group-name").performScrollTo().performTextReplacement("色の組")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            progress(.5f)
            compose.onNodeWithTag("photo-blend-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-blend-Normal").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(1,latest.groups.size);assertEquals("色の組",latest.groups.single().name);assertFalse(latest.groups.single().passThrough);assertEquals(.5f,latest.groups.single().opacity,0f) }
            val grouped=latest;val id=grouped.groups.single().id
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(grouped,latest) }
            open()
            row("photo-group-fold-$id").performClick()
            compose.onNodeWithContentDescription("色の組を展開").assertExists()
            compose.onNodeWithTag("photo-stroke-layer-0").assertDoesNotExist()
            compose.onNodeWithTag("photo-group-fold-$id").performClick()
            compose.onNodeWithContentDescription("色の組を折り畳む").assertExists()
            row("photo-stroke-layer-0").assertIsDisplayed()
            row("photo-text-layer-0").performClick()
            compose.onNodeWithTag("photo-layer-parent").performScrollTo().performClick()
            compose.onNodeWithTag("photo-parent-$id").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals("group:$id",latest.parentGroups["text:${initial.texts.single().id}"]) }
            open();row("photo-group-layer-$id").performClick()
            compose.onNodeWithTag("photo-group-name").performScrollTo()
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"photo-groups.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            val beforeUngroup=latest
            compose.onNodeWithTag("photo-group-ungroup").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertEquals(beforeUngroup,latest)
                assertEquals(.5f,latest.groups.single().opacity,0f)
                assertFalse(latest.groups.single().passThrough)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(grouped,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(beforeUngroup,latest) }
        } finally { scenario.close();file.delete() }
    }

    @Test fun multipleSelectionGroupsMixedLayerKindsAndRoundTripsRenderedPixels()=runBlocking<Unit> {
        val (file,reference)=PhotoEditFixture.file(context);val original=file.readBytes()
        val base=PhotoImageLayer(reference,id="multi-base",x=.5f,y=.5f,scale=1f)
        val overlay=PhotoImageLayer(reference,id="multi-overlay",x=.5f,y=.5f,scale=.48f,opacity=.72f,blend=PhotoBlendMode.Multiply)
        val stroke=patch(Color.RED,"multi-stroke",.47f).copy(width=.22f,opacity=.68f)
        val text=PhotoText("選択",id="multi-text",x=.62f,y=.38f,size=.09f,blend=PhotoBlendMode.Screen)
        val adjustment=PhotoAdjustmentLayer(PhotoAdjustments(brightness=.12f),id="multi-adjustment")
        val initial=PhotoDocument(imageLayers=listOf(base,overlay),strokes=listOf(stroke),texts=listOf(text),
            adjustmentLayers=listOf(adjustment),layerOrder=listOf("image:multi-base","image:multi-overlay","stroke:multi-stroke","text:multi-text","adjustment:multi-adjustment"))
        var latest=initial;var projectFolder:File?=null;var exported:File?=null
        val engine=PhotoEditEngine(context);val bitmaps=mutableListOf<Bitmap>()
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open()=compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
        fun row(tag:String):SemanticsNodeInteraction {
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag(tag))
            return compose.onNodeWithTag(tag)
        }
        try {
            val source=engine.load(reference).also { bitmaps+=it }
            val before=engine.render(source,initial).also { bitmaps+=it }
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            open()
            compose.onNodeWithTag("photo-layer-multiple").performClick()
            row("photo-image-layer-1").performClick()
            row("photo-stroke-layer-0").performClick()
            row("photo-text-layer-0").performClick()
            row("photo-adjustment-layer-0").performClick()
            compose.onNodeWithText("選択 4").assertExists()
            compose.onNodeWithTag("photo-layer-group").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(1,latest.groups.size) }
            val grouped=latest;val groupKey="group:${grouped.groups.single().id}"
            assertEquals(setOf("image:multi-overlay","stroke:multi-stroke","text:multi-text","adjustment:multi-adjustment"),
                grouped.parentGroups.filterValues { it==groupKey }.keys)
            assertNull(grouped.parentGroups["image:multi-base"])
            assertTrue(grouped.groups.single().passThrough)
            val rendered=engine.render(source,grouped).also { bitmaps+=it }
            assertTrue("複数選択から作った通過グループで出力画素を保つ",before.sameAs(rendered))
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(grouped,latest) }

            val normalized=grouped.copy(layerOrder=grouped.layers().map { it.key })
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,normalized)
            projectFolder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            val restored=store.load(entry.id).photo!!
            val restoredWithOriginalReferences=restored.copy(imageLayers=restored.imageLayers.mapIndexed { index,layer ->
                layer.copy(file=normalized.imageLayers[index].file)
            })
            assertEquals(normalized,restoredWithOriginalReferences)
            val restoredRender=engine.render(source,restored).also { bitmaps+=it }
            assertTrue(rendered.sameAs(restoredRender))
            exported=engine.export(reference,restored,null)
            val png=BitmapFactory.decodeFile(exported.absolutePath).also { bitmaps+=it }
            assertTrue(restoredRender.sameAs(png))
            assertArrayEquals(original,file.readBytes())
        } finally {
            scenario.close();engine.releaseLayerCache();bitmaps.forEach { if(!it.isRecycled)it.recycle() }
            exported?.delete();projectFolder?.deleteRecursively();file.delete()
        }
    }
}
