package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoSelectionCommandsIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun ready()=compose.waitUntil(15000) {
        compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
    }
    private fun alphaDifferenceCount(first:Bitmap,second:Bitmap):Int {
        require(first.width==second.width && first.height==second.height)
        val firstRow=IntArray(first.width);val secondRow=IntArray(second.width);var different=0
        for(y in 0 until first.height) {
            first.getPixels(firstRow,0,first.width,0,y,first.width,1)
            second.getPixels(secondRow,0,second.width,0,y,second.width,1)
            for(x in firstRow.indices)if(Color.alpha(firstRow[x])!=Color.alpha(secondRow[x]))different++
        }
        return different
    }

    @Test fun confirmedSelectionOutlineFollowsCoverageAndDisappearsAfterClear()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selectionMask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=.02f))
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        val engine=PhotoEditEngine(context);var source:Bitmap?=null;var generated:Bitmap?=null;var expected:Bitmap?=null;var expectedDisplay:Bitmap?=null;var root:Bitmap?=null
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial) } } }
            ready()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-outline").fetchSemanticsNodes().isNotEmpty() }
            source=engine.load(reference);generated=engine.selectionOutline(source!!,initial);expected=engine.render(source!!,initial)
            val bounds=compose.onNodeWithTag("photo-canvas").fetchSemanticsNode().boundsInRoot
            expectedDisplay=Bitmap.createScaledBitmap(expected!!,bounds.width.toInt().coerceAtLeast(1),bounds.height.toInt().coerceAtLeast(1),true)
            root=compose.onRoot().captureToImage().asAndroidBitmap()
            try {
                val outline=generated!!
                assertEquals("生成した選択境界",232,Color.alpha(outline.getPixel(outline.width/2-1,outline.height/2)))
                assertEquals("生成した選択内側",24,Color.alpha(outline.getPixel(outline.width/4,outline.height/2)))
                assertEquals("生成した選択外",0,Color.alpha(outline.getPixel(outline.width*3/4,outline.height/2)))
                val scaled=expectedDisplay!!;val screenshot=root!!
                fun pixel(x:Float,y:Float):Int {
                    val localX=(scaled.width*x).toInt().coerceIn(0,scaled.width-1);val localY=(scaled.height*y).toInt().coerceIn(0,scaled.height-1)
                    return screenshot.getPixel((bounds.left+localX).toInt().coerceIn(0,screenshot.width-1),(bounds.top+localY).toInt().coerceIn(0,screenshot.height-1))
                }
                var strongestEdge=0
                var fraction=.47f
                while(fraction<=.53f) {
                    val x=fraction
                    val localX=(scaled.width*x).toInt().coerceIn(0,scaled.width-1);val localY=(scaled.height*.5f).toInt().coerceIn(0,scaled.height-1)
                    val actual=pixel(x,.5f);val base=scaled.getPixel(localX,localY)
                    strongestEdge=maxOf(strongestEdge,Color.blue(actual)-Color.blue(base))
                    fraction+=.002f
                }
                assertTrue("画面上で選択境界を高コントラスト表示 差=$strongestEdge",strongestEdge>18)
                val inside=pixel(.25f,.5f);val baseInside=scaled.getPixel((scaled.width*.25f).toInt(),(scaled.height*.5f).toInt())
                assertTrue("画面上で選択内側へ薄い色を重ねる",Color.blue(inside)>Color.blue(baseInside) && Color.blue(inside)-Color.blue(baseInside)<=32)
                val outside=pixel(.75f,.5f);val baseOutside=scaled.getPixel((scaled.width*.75f).toInt(),(scaled.height*.5f).toInt())
                assertTrue("選択外の画素は変えない",kotlin.math.abs(Color.red(outside)-Color.red(baseOutside))<=5 &&
                    kotlin.math.abs(Color.green(outside)-Color.green(baseOutside))<=5 && kotlin.math.abs(Color.blue(outside)-Color.blue(baseOutside))<=5)
                File(context.getExternalFilesDir(null),"photo-selection-outline-ui.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
                File(context.getExternalFilesDir(null),"photo-selection-outline-generated.png").outputStream().use { outline.compress(Bitmap.CompressFormat.PNG,100,it) }
            } finally { generated?.recycle();expected?.recycle();expectedDisplay?.recycle();root?.recycle();source?.recycle();engine.releaseLayerCache() }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-clear").performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-outline").fetchSemanticsNodes().isEmpty() }
        } finally { scenario.close();input.delete() }
    }

    @Test fun topLevelUnlinkedMaskLoadsIntoSelectionWithUndoRedoAndProjectPersistence()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val original=input.readBytes()
        val layer=PhotoAdjustmentLayer(id="masked-adjustment")
        val key="adjustment:${layer.id}"
        val mask=PhotoLayerMask(PhotoRegion(.2f,.15f,.8f,.85f),feather=.035f,density=.82f,
            components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.4f,.3f,.9f,.75f),shape=PhotoMaskShape.Ellipse),PhotoMaskOperation.Subtract)))
        val initial=PhotoDocument(adjustmentLayers=listOf(layer),layerOrder=listOf(key),layerMasks=mapOf(key to mask),
            selection=PhotoRegion(0f,0f,.45f,1f),subject=PhotoAdjustments(exposure=.25f),removeBackground=true)
        var latest=initial
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val before=engine.render(source,initial)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-load-selection").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick();ready()
            compose.runOnIdle {
                assertEquals(mask,latest.selectionMask)
                assertNull(latest.selection)
                assertTrue(latest.cutoutCaptured)
                assertEquals(PhotoLayerMask(PhotoRegion(0f,0f,.45f,1f)),latest.cutoutMask)
                assertTrue(latest.regionalCaptured)
                assertEquals(PhotoRegion(0f,0f,.45f,1f),latest.regionalRectangle)
            }
            val loaded=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(loaded,latest) }

            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,latest,null)
            try {
                val restored=store.load(entry.id).photo!!
                assertEquals(latest,restored)
                val after=engine.render(source,restored)
                try { assertTrue("確定済み補正と背景除去の画素保持",before.sameAs(after)) } finally { after.recycle() }
                val png=engine.export(reference,restored,null,false)
                try {
                    val decoded=BitmapFactory.decodeFile(png.absolutePath)
                    try { assertTrue("PNG出力",before.sameAs(decoded)) } finally { decoded.recycle() }
                } finally { png.delete() }
            } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals(original,input.readBytes())
        } finally { before.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete() }
    }

    @Test fun nestedTransformedGroupMaskLoadsAtCanvasPoseThroughUiAndPersists()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val original=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val aspect=source.width.toFloat()/source.height
        val outer=PhotoLayerGroup(id="outer",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.51f,.48f,.88f,12f)))
        val warp=PhotoWarp(listOf(PhotoPoint(.07f,.03f),PhotoPoint(.97f,.12f),PhotoPoint(.9f,.96f),PhotoPoint(.02f,.86f)),aspect)
        val inner=PhotoLayerGroup(id="inner",transform=PhotoStrokeTransform(PhotoRegion(.08f,.1f,.92f,.9f),
            PhotoLayerPose(.61f,.43f,.76f,-19f,warp)))
        val layer=PhotoAdjustmentLayer(id="nested-adjustment")
        val key="adjustment:${layer.id}"
        val sampledColor=source.getPixel(source.width/3,source.height/2) or -0x1000000
        val mask=PhotoLayerMask(PhotoRegion(.14f,.16f,.86f,.88f),feather=.03f,density=.84f,
            polygon=listOf(PhotoPoint(.18f,.24f),PhotoPoint(.77f,.14f),PhotoPoint(.86f,.61f),PhotoPoint(.48f,.87f),PhotoPoint(.12f,.66f)),
            luminance=PhotoMaskLuminance(.12f,.88f,.09f),colorRange=PhotoMaskColorRange(listOf(sampledColor),.2f,.12f))
        val initial=PhotoDocument(adjustmentLayers=listOf(layer),groups=listOf(outer,inner),
            layerOrder=listOf("group:${outer.id}","group:${inner.id}",key),
            parentGroups=mapOf("group:${inner.id}" to "group:${outer.id}",key to "group:${inner.id}"),
            layerMasks=mapOf(key to mask),selection=PhotoRegion(.04f,.05f,.53f,.73f),
            subject=PhotoAdjustments(exposure=.25f),removeBackground=true)
        val before=engine.render(source,initial)
        val sampledLuminance=PhotoMaskLuminancePlane.create(source)
        val sampledColors=PhotoMaskColorPlane.create(source)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-load-selection").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick();ready()
            val loaded=latest
            val parentInverse=initial.parentPlane(key,aspect).inverse()
            val expected=PhotoMaskSampler(mask,aspect)
            val actual=PhotoMaskSampler(loaded.selectionMask!!,aspect)
            compose.runOnIdle {
                assertNull(loaded.selection)
                assertTrue(loaded.layerMasks.containsKey(key))
                assertTrue(loaded.cutoutCaptured)
                assertEquals(PhotoLayerMask(PhotoRegion(.04f,.05f,.53f,.73f)),loaded.cutoutMask)
                assertTrue(loaded.regionalCaptured)
                for(y in 0 until source.height)for(x in 0 until source.width) {
                    val u=(x+.5f)/source.width;val v=(y+.5f)/source.height
                    val local=parentInverse.point(PhotoPoint(u,v))
                    assertEquals("入れ子グループ後の選択形状 ($x,$y)",expected.rawCoverage(local.x,local.y),actual.rawCoverage(u,v),.00002f)
                    val expectedSample=expected.point(local.x,local.y);val actualSample=actual.point(u,v)
                    assertEquals("入れ子グループ後の輝度採取X ($x,$y)",expectedSample.x,actualSample.x,.00002f)
                    assertEquals("入れ子グループ後の輝度採取Y ($x,$y)",expectedSample.y,actualSample.y,.00002f)
                    assertEquals("入れ子グループ後の輝度範囲 ($x,$y)",
                        sampledLuminance.coverage(expectedSample.x,expectedSample.y,mask.luminance!!),
                        sampledLuminance.coverage(actualSample.x,actualSample.y,mask.luminance!!),.00002f)
                    assertEquals("入れ子グループ後の色範囲 ($x,$y)",
                        sampledColors.coverage(expectedSample.x,expectedSample.y,mask.colorRange!!),
                        sampledColors.coverage(actualSample.x,actualSample.y,mask.colorRange!!),.00002f)
                }
            }
            val after=engine.render(source,loaded)
            try { assertTrue("選択読み込み後も確定補正と背景除去の出力を保持",before.sameAs(after)) } finally { after.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(loaded,latest) }

            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,loaded,null)
            try {
                val restored=store.load(entry.id).photo!!
                assertEquals(loaded,restored)
                val rendered=engine.render(source,restored)
                try { assertTrue("保存再読込後の確定出力",before.sameAs(rendered)) } finally { rendered.recycle() }
                val png=engine.export(reference,restored,null,false)
                try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue("PNG出力",before.sameAs(decoded)) } finally { decoded.recycle() } }
                finally { png.delete() }
            } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals(original,input.readBytes())
        } finally { before.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete() }
    }

    @Test fun linkedProjectiveGroupMaskLoadsAtCurrentPoseAndKeepsRenderedPixelsAfterSave()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val original=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val aspect=source.width.toFloat()/source.height
        val warp=PhotoWarp(listOf(PhotoPoint(.08f,.02f),PhotoPoint(1.02f,.12f),PhotoPoint(.91f,.98f),PhotoPoint(-.04f,.88f)),aspect)
        val group=PhotoLayerGroup(id="linked-group",transform=PhotoStrokeTransform(PhotoRegion(.1f,.1f,.9f,.9f),
            PhotoLayerPose(.64f,.46f,.82f,23f,warp)))
        val key="group:${group.id}"
        val origin=PhotoMaskTransform(.5f,.5f,1f,0f)
        val mask=PhotoLayerMask(PhotoRegion(.18f,.16f,.83f,.86f),feather=.045f,density=.78f,
            polygon=listOf(PhotoPoint(.2f,.2f),PhotoPoint(.8f,.15f),PhotoPoint(.7f,.82f),PhotoPoint(.25f,.76f)))
            .withLink(true,origin,aspect)
        val initial=PhotoDocument(groups=listOf(group),layerOrder=listOf(key),layerMasks=mapOf(key to mask))
        var latest=initial
        val expectedMask=engine.maskPreview(source,initial,PhotoLayer.Group(group),mask)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-load-selection").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick();ready()
            val expectedFrozen=mask.withLink(false,PhotoLayer.Group(group).maskTransform(aspect)!!,aspect)
            compose.runOnIdle {
                assertEquals(expectedFrozen,latest.selectionMask)
                assertTrue(latest.layerMasks.containsKey(key))
            }
            val cutout=engine.render(source,latest.copy(removeBackground=true))
            try {
                val expectedRow=IntArray(source.width);val actualRow=IntArray(source.width)
                for(y in 0 until source.height) {
                    expectedMask.getPixels(expectedRow,0,source.width,0,y,source.width,1)
                    cutout.getPixels(actualRow,0,source.width,0,y,source.width,1)
                    for(x in expectedRow.indices) {
                        val expectedAlpha=(Color.alpha(source.getPixel(x,y))*Color.red(expectedRow[x])+127)/255
                        assertTrue("変形マスクからの選択alpha ($x,$y)",kotlin.math.abs(expectedAlpha-Color.alpha(actualRow[x]))<=1)
                    }
                }
                val store=EditorProjectStore(context);val entry=store.savePhoto(reference,latest,null)
                try {
                    val restored=store.load(entry.id).photo!!
                    assertEquals(latest,restored)
                    val rendered=engine.render(source,restored.copy(removeBackground=true))
                    try { assertTrue("保存後の選択PNG画素",cutout.sameAs(rendered)) } finally { rendered.recycle() }
                    val png=engine.export(reference,restored.copy(removeBackground=true),null,false)
                    try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue("保存後のPNG",cutout.sameAs(decoded)) } finally { decoded.recycle() } }
                    finally { png.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            } finally { cutout.recycle() }
            assertArrayEquals(original,input.readBytes())
        } finally { expectedMask.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete() }
    }

    @Test fun sharedCommandsKeepConfirmedPixelsAndUndoRedoWhileShapeCancellationKeepsDocument()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selection=PhotoRegion(0f,0f,.5f,1f),subject=PhotoAdjustments(brightness=.2f),background=PhotoAdjustments(exposure=-.5f),removeBackground=true)
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val expected=engine.render(source,initial);val store=EditorProjectStore(context)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            suspend fun savedRoundTrip(label:String,expectedPixels:android.graphics.Bitmap=expected) {
                val snapshot=latest;val entry=store.savePhoto(reference,snapshot,null)
                try {
                    val restored=store.load(entry.id).photo!!
                    assertEquals("$label 選択状態の保存／再読込",snapshot,restored)
                    assertTrue("$label 確定範囲",restored.cutoutCaptured && restored.regionalCaptured)
                    val rendered=engine.render(source,restored)
                    try { assertTrue("$label 確定済み画素",expectedPixels.sameAs(rendered)) } finally { rendered.recycle() }
                    val png=engine.export(reference,restored,null,false)
                    try {
                        val decoded=BitmapFactory.decodeFile(png.absolutePath) ?: error("$label PNGを読み込めません")
                        try { assertTrue("$label 確定済みPNG",expectedPixels.sameAs(decoded)) } finally { decoded.recycle() }
                    } finally { png.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            }
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick();ready()
            fun renderSettled()=ready()
            compose.onNodeWithTag("photo-selection-invert").performClick();renderSettled()
            val inverted=latest;assertTrue(inverted.regionalCaptured);assertTrue(inverted.cutoutCaptured)
            savedRoundTrip("反転")
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) };renderSettled()
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(inverted,latest) };renderSettled()
            compose.onNodeWithTag("photo-selection-clear").performClick();renderSettled()
            compose.runOnIdle { assertNull(latest.selection);assertNull(latest.selectionMask) }
            compose.onNodeWithTag("photo-selection-invert").assertIsNotEnabled()
            compose.onNodeWithTag("photo-selection-clear").assertIsNotEnabled()
            savedRoundTrip("解除")
            val cleared=latest
            compose.onNodeWithContentDescription("背景").performScrollTo().performClick()
            compose.onNodeWithText("背景を調整").assertExists()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(cleared,latest) };renderSettled()
            compose.onNodeWithContentDescription("背景").performScrollTo().performClick()
            compose.onNodeWithTag("photo-exposure").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
            compose.onNodeWithTag("photo-apply").performClick();renderSettled()
            val adjusted=cleared.copy(background=cleared.background.copy(exposure=.25f))
            compose.runOnIdle { assertEquals(adjusted,latest) }
            compose.onNodeWithContentDescription("元に戻す").performClick();renderSettled()
            compose.runOnIdle { assertEquals(cleared,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();renderSettled()
            compose.runOnIdle { assertEquals(adjusted,latest) }
            val adjustedPixels=engine.render(source,adjusted)
            try { savedRoundTrip("解除後の背景補正",adjustedPixels) } finally { adjustedPixels.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick();renderSettled()
            compose.runOnIdle { assertEquals(cleared,latest) }
            compose.onNodeWithTag("photo-selection-all").performClick();renderSettled()
            compose.runOnIdle { assertEquals(1f,latest.selectionMask!!.coverage(.5f,.5f),0f) }
            savedRoundTrip("全選択")
            compose.onNodeWithTag("photo-selection-invert").performClick();renderSettled()
            compose.runOnIdle { assertEquals(0f,latest.selectionMask!!.coverage(.5f,.5f),0f) }
            savedRoundTrip("空選択")
            val empty=latest
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-mask-invert").performScrollTo().performClick()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(empty,latest) };renderSettled()
            val image=compose.onRoot().captureToImage().asAndroidBitmap()
            try { File(context.getExternalFilesDir(null),"photo-selection-commands-ui.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { image.recycle() }
            compose.onNodeWithTag("photo-selection-all").performClick();renderSettled()
            val beforeRetarget=latest
            fun openSubjectAndChange() {
                compose.onNodeWithContentDescription("被写体").performScrollTo().performClick()
                compose.onNodeWithTag("photo-exposure").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
            }
            openSubjectAndChange();compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(beforeRetarget,latest) };renderSettled()
            openSubjectAndChange();compose.onNodeWithTag("photo-apply").performClick();ready()
            compose.runOnIdle {
                assertEquals(PhotoLayerMask(),latest.regionalMask)
                assertEquals(.5f,latest.subject.exposure,0f)
                assertEquals(beforeRetarget.cutoutMask,latest.cutoutMask)
            }
            val retargeted=latest
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(beforeRetarget,latest) };renderSettled()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(retargeted,latest) }

            compose.onNodeWithTag("photo-selection-invert").performClick()
            renderSettled()
            val beforeBackground = latest
            fun openBackgroundAndChange() {
                compose.onNodeWithContentDescription("背景").performScrollTo().performClick()
                compose.onNodeWithTag("photo-exposure").performScrollTo()
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(.25f) }
            }
            openBackgroundAndChange()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(beforeBackground, latest) }
            openBackgroundAndChange()
            compose.onNodeWithTag("photo-apply").performClick()
            renderSettled()
            val backgroundAdjusted = latest
            compose.runOnIdle {
                assertEquals(.25f, backgroundAdjusted.background.exposure, 0f)
                assertEquals(0f, backgroundAdjusted.regionalMask!!.coverage(.5f, .5f), 0f)
                assertEquals(beforeBackground.subject, backgroundAdjusted.subject)
                assertEquals(beforeBackground.cutoutMask, backgroundAdjusted.cutoutMask)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(beforeBackground, latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(backgroundAdjusted, latest) }
            val backgroundEntry = store.savePhoto(reference, backgroundAdjusted, null)
            try {
                val restored = requireNotNull(store.load(backgroundEntry.id).photo)
                assertEquals(backgroundAdjusted, restored)
                val currentRender = engine.render(source, backgroundAdjusted)
                try {
                    val png = engine.export(reference, restored, null, false)
                    try {
                        val reopenedRender = requireNotNull(BitmapFactory.decodeFile(png.absolutePath))
                        try {
                            assertTrue("背景補正の再読込後もPNG全画素一致", currentRender.sameAs(reopenedRender))
                        } finally {
                            reopenedRender.recycle()
                        }
                    } finally {
                        png.delete()
                    }
                } finally {
                    currentRender.recycle()
                }
            } finally {
                File(context.filesDir, "fast-edit-projects/${backgroundEntry.id}").deleteRecursively()
            }
        } finally { expected.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete() }
    }

    @Test fun softCompositeInverseComplementsRasterAndSurvivesCutoutPngAndSave()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val original=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val cache=PhotoLayerMaskCache()
        val shape=PhotoLayerMask(PhotoRegion(.1f,.1f,.9f,.9f),feather=.1f,density=.45f,
            colorRange=PhotoMaskColorRange(listOf(0xff9b7d64.toInt()),.15f,.3f),
            components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.3f,.2f,.8f,.9f),shape=PhotoMaskShape.Ellipse),PhotoMaskOperation.Subtract)))
        val inverse=PhotoDocument(selectionMask=shape).applyPhotoSelection(PhotoSelectionCommand.Invert)
        val first=cache.bitmap(shape,source.width,source.height,source=source)
        val second=cache.bitmap(inverse.selectionMask!!,source.width,source.height,source=source)
        try {
            for(y in 0 until source.height)for(x in 0 until source.width)
                assertEquals("柔らかい選択の補集合",255,(first.getPixel(x,y) ushr 24)+(second.getPixel(x,y) ushr 24))
            val document=inverse.capturePhotoCutout().capturePhotoRegionalSelection().copy(subject=PhotoAdjustments(exposure=.5f))
            val expected=engine.render(source,document)
            val store=EditorProjectStore(context);val entry=store.savePhoto(reference,document,null)
            try {
                val loaded=store.load(entry.id);assertEquals(document,loaded.photo)
                val restored=engine.render(source,loaded.photo!!)
                try { assertTrue(expected.sameAs(restored)) } finally { restored.recycle() }
                val png=engine.export(reference,loaded.photo!!,null,false)
                try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(expected.sameAs(decoded)) } finally { decoded.recycle() } }
                finally { png.delete() }
            } finally { expected.recycle();File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            assertArrayEquals(original,input.readBytes())
        } finally { source.recycle();cache.clear();engine.releaseLayerCache();input.delete() }
    }

    @Test fun hiddenAndClippedImageAlphaLoadsThroughUiAndPersists()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val inputBytes=input.readBytes()
        val layerFile=File(context.cacheDir,"photo-alpha-hidden-clipped-${System.nanoTime()}.png")
        val alphaBitmap=Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until alphaBitmap.height)for(x in 0 until alphaBitmap.width) {
                val alpha=when { x<8 -> 0; x<16 -> 128; else -> 255 }
                alphaBitmap.setPixel(x,y,(alpha shl 24) or 0x003b78a4)
            }
            layerFile.outputStream().use { assertTrue(alphaBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { alphaBitmap.recycle() }
        val layerBytes=layerFile.readBytes()
        val layerReference=jp.essential.app.feature.files.ReferencedFile(android.net.Uri.fromFile(layerFile),layerFile.name,"image/png",
            jp.essential.app.feature.files.ReferencedMediaType.Image,layerFile.length(),widthPixels=32,heightPixels=24)
        val engine=PhotoEditEngine(context)
        val source=engine.load(reference)
        try {
            for((caseName,visible,clipped) in listOf(Triple("hidden",false,false),Triple("clipped",true,true))) {
                val base=PhotoImageLayer(reference,id="$caseName-base",scale=.7f)
                val image=PhotoImageLayer(layerReference,id="$caseName-alpha",scale=.5f,opacity=.75f,visible=visible)
                val baseKey="image:${base.id}"
                val key="image:${image.id}"
                val selection=PhotoLayerMask(PhotoRegion(.08f,.12f,.92f,.88f),feather=.015f)
                val initial=PhotoDocument(imageLayers=listOf(base,image),layerOrder=listOf(baseKey,key),
                    layerMasks=mapOf(key to selection),clippedLayers=if(clipped)setOf(key)else emptySet(),
                    selectionMask=PhotoLayerMask(PhotoRegion(.1f,.1f,.7f,.9f)),removeBackground=true)
                    .capturePhotoCutout().capturePhotoRegionalSelection().copy(selection=null,selectionMask=null)
                assertTrue("${caseName}画像のalpha選択を受け付ける",initial.canLoadImageLayerAlphaAsSelection(key))
                val expected=engine.loadImageLayerAlphaAsSelection(source,initial,key)
                    ?: error("${caseName}画像のalpha選択を作成できません")
                val expectedAlpha=PhotoLayerMaskCache().bitmap(expected.selectionMask!!,source.width,source.height)
                try {
                    assertTrue("${caseName}半透明画素",kotlin.math.abs(Color.alpha(expectedAlpha.getPixel(280,210))-96)<=2)
                    assertTrue("${caseName}不透明画素",kotlin.math.abs(Color.alpha(expectedAlpha.getPixel(400,210))-191)<=2)
                } finally { expectedAlpha.recycle() }

                var latest=initial
                val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
                var savedId:String?=null
                try {
                    scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                        PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                    } } }
                    ready()
                    compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
                    compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-image-layer-1"))
                    compose.onNodeWithTag("photo-image-layer-1").performClick()
                    compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
                    compose.onNodeWithTag("photo-layer-alpha-load-selection").performScrollTo().assertIsEnabled().performClick()
                    compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-outline").fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithTag("photo-apply").performClick();ready()
                    compose.runOnIdle {
                        assertEquals(expected,latest)
                        assertEquals("レイヤーの可視状態を変えない",visible,latest.imageLayers.single { it.id==image.id }.visible)
                        assertEquals("クリッピング設定を変えない",clipped,key in latest.clippedLayers)
                        assertEquals(initial.cutoutMask,latest.cutoutMask)
                        assertEquals(initial.regionalMask,latest.regionalMask)
                    }
                    compose.onNodeWithContentDescription("元に戻す").performClick();ready()
                    compose.runOnIdle { assertEquals(initial,latest) }
                    compose.onNodeWithContentDescription("やり直す").performClick();ready()
                    compose.runOnIdle { assertEquals(expected,latest) }

                    val store=EditorProjectStore(context)
                    val entry=store.savePhoto(reference,latest,null)
                    savedId=entry.id
                    val restored=store.load(entry.id).photo!!
                    assertEquals("保存後のalpha選択",latest.selectionMask,restored.selectionMask)
                    assertEquals("保存後のレイヤーID",latest.imageLayers.map { it.id },restored.imageLayers.map { it.id })
                    assertEquals("保存後の可視状態",latest.imageLayers.map { it.visible },restored.imageLayers.map { it.visible })
                    assertEquals("保存後のレイヤーalpha",latest.imageLayers.map { it.opacity },restored.imageLayers.map { it.opacity })
                    assertEquals("保存後のclip状態",latest.clippedLayers,restored.clippedLayers)
                    val rendered=engine.render(source,restored)
                    try {
                        val png=engine.export(reference,restored,null)
                        try {
                            val decoded=BitmapFactory.decodeFile(png.absolutePath) ?: error("${caseName}のPNGを読み込めません")
                            try { assertTrue("${caseName}保存PNG全画素",rendered.sameAs(decoded)) } finally { decoded.recycle() }
                        } finally { png.delete() }
                    } finally { rendered.recycle() }
                    assertArrayEquals("元画像bytes",inputBytes,input.readBytes())
                    assertArrayEquals("alpha素材bytes",layerBytes,layerFile.readBytes())
                } finally {
                    scenario.close()
                    savedId?.let { File(context.filesDir,"fast-edit-projects/$it").deleteRecursively() }
                }
            }
        } finally {
            source.recycle();engine.releaseLayerCache();input.delete();layerFile.delete()
        }
    }

    @Test fun imageLayerAlphaLoadsThroughUiAndSurvivesUndoRedoProjectAndPng()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val layerFile=File(context.cacheDir,"photo-alpha-layer-${System.nanoTime()}.png")
        val alphaBitmap=Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until alphaBitmap.height)for(x in 0 until alphaBitmap.width) {
                val alpha=when { x<8 -> 0; x<16 -> 128; else -> 255 }
                alphaBitmap.setPixel(x,y,(alpha shl 24) or 0x003b78a4)
            }
            layerFile.outputStream().use { assertTrue(alphaBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { alphaBitmap.recycle() }
        val layerBytes=layerFile.readBytes()
        val layerReference=jp.essential.app.feature.files.ReferencedFile(android.net.Uri.fromFile(layerFile),layerFile.name,"image/png",
            jp.essential.app.feature.files.ReferencedMediaType.Image,layerFile.length(),widthPixels=32,heightPixels=24)
        val image=PhotoImageLayer(layerReference,id="alpha-layer",scale=.5f,opacity=.75f)
        val key="image:${image.id}"
        val originalSelection=PhotoLayerMask(PhotoRegion(.1f,.1f,.9f,.9f),feather=.02f)
        val initial=PhotoDocument(imageLayers=listOf(image),layerOrder=listOf(key),selectionMask=originalSelection,removeBackground=true)
            .capturePhotoCutout().capturePhotoRegionalSelection().copy(selection=null,selectionMask=null)
        var latest=initial
        val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val expected=engine.loadImageLayerAlphaAsSelection(source,initial,key) ?: error("alpha選択を作成できません")
        val cache=PhotoLayerMaskCache();val expectedAlpha=cache.bitmap(expected.selectionMask!!,source.width,source.height)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            assertTrue(initial.cutoutCaptured && initial.regionalCaptured)
            assertEquals(initial.cutoutMask,expected.cutoutMask)
            assertEquals(initial.regionalMask,expected.regionalMask)
            assertEquals(0,Color.alpha(expectedAlpha.getPixel(120,210)))
            val semiAlpha=Color.alpha(expectedAlpha.getPixel(280,210))
            assertTrue("半透明レイヤーのalpha=$semiAlpha",kotlin.math.abs(semiAlpha-96)<=2)
            assertTrue("不透明レイヤーのalpha",kotlin.math.abs(Color.alpha(expectedAlpha.getPixel(400,210))-191)<=2)
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            ready()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-alpha-load-selection").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-outline").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-apply").performClick();ready()
            compose.runOnIdle {
                assertEquals(expected.selectionMask,latest.selectionMask)
                assertEquals(initial.cutoutMask,latest.cutoutMask)
                assertEquals(initial.regionalMask,latest.regionalMask)
            }
            val selectedRender=engine.render(source,expected)
            try {
                val actualRender=engine.render(source,latest)
                try { assertTrue("選択alphaの実画素",selectedRender.sameAs(actualRender)) } finally { actualRender.recycle() }
                val store=EditorProjectStore(context);val entry=store.savePhoto(reference,latest,null)
                try {
                    val restored=store.load(entry.id).photo!!
                    assertEquals("保存後の選択alpha",latest.selectionMask,restored.selectionMask)
                    assertEquals("確定済み背景除去範囲",latest.cutoutMask,restored.cutoutMask)
                    assertEquals("確定済み補正範囲",latest.regionalMask,restored.regionalMask)
                    val restoredRender=engine.render(source,restored)
                    try { assertTrue("保存後の選択alpha画素",selectedRender.sameAs(restoredRender)) } finally { restoredRender.recycle() }
                    val png=engine.export(reference,restored,null,false)
                    try {
                        val decoded=BitmapFactory.decodeFile(png.absolutePath) ?: error("PNGを読み込めません")
                        try { assertTrue("保存後のPNG全画素",selectedRender.sameAs(decoded)) } finally { decoded.recycle() }
                    } finally { png.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            } finally { selectedRender.recycle() }
            assertArrayEquals("レイヤー素材を変更しない",layerBytes,layerFile.readBytes())
            compose.onNodeWithContentDescription("元に戻す").performClick();ready()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();ready()
            compose.runOnIdle { assertEquals(expected,latest) }
        } finally {
            cache.clear();expectedAlpha.recycle();source.recycle();engine.releaseLayerCache();scenario.close();input.delete();layerFile.delete()
        }
    }

    @Test fun imageLayerAlphaCombinesWithSelectionThroughUiAndPreservesProjectPixels()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val layerFile=File(context.cacheDir,"photo-alpha-merge-${System.nanoTime()}.png")
        val alphaBitmap=Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until alphaBitmap.height)for(x in 0 until alphaBitmap.width) {
                val alpha=when { x<8 -> 0; x<16 -> 128; else -> 255 }
                alphaBitmap.setPixel(x,y,(alpha shl 24) or 0x003b78a4)
            }
            layerFile.outputStream().use { assertTrue(alphaBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { alphaBitmap.recycle() }
        val layerBytes=layerFile.readBytes()
        val layerReference=jp.essential.app.feature.files.ReferencedFile(android.net.Uri.fromFile(layerFile),layerFile.name,"image/png",
            jp.essential.app.feature.files.ReferencedMediaType.Image,layerFile.length(),widthPixels=32,heightPixels=24)
        val image=PhotoImageLayer(layerReference,id="alpha-merge-layer",scale=.5f,opacity=.75f)
        val key="image:${image.id}"
        val initial=PhotoDocument(imageLayers=listOf(image),layerOrder=listOf(key),
            selectionMask=PhotoLayerMask(PhotoRegion(.12f,.12f,.56f,.88f),feather=.025f))
            .capturePhotoCutout().capturePhotoRegionalSelection()
        var latest=initial
        val engine=PhotoEditEngine(context);val source=engine.load(reference);val cache=PhotoLayerMaskCache()
        val expected=PhotoSelectionMergeMode.entries.filter { it!=PhotoSelectionMergeMode.Replace }
            .associateWith { mode -> engine.loadImageLayerAlphaAsSelection(source,initial,key,mode) ?: error("${mode.label}を作成できません") }
        try {
            val base=cache.bitmap(initial.selectionMask!!,source.width,source.height,source=source)
            val layerSelection=engine.loadImageLayerAlphaAsSelection(source,initial,key) ?: error("置換alphaを作成できません")
            val area=cache.bitmap(layerSelection.selectionMask!!,source.width,source.height,source=source)
            for((mode,document) in expected) {
                val actual=cache.bitmap(document.selectionMask!!,source.width,source.height,source=source)
                val baseRow=IntArray(source.width);val areaRow=IntArray(source.width);val actualRow=IntArray(source.width)
                val operation=requireNotNull(mode.operation)
                for(y in 0 until source.height) {
                    base.getPixels(baseRow,0,source.width,0,y,source.width,1)
                    area.getPixels(areaRow,0,source.width,0,y,source.width,1)
                    actual.getPixels(actualRow,0,source.width,0,y,source.width,1)
                    for(x in baseRow.indices) {
                        val wanted=(combinePhotoMaskCoverage(Color.alpha(baseRow[x])/255f,Color.alpha(areaRow[x])/255f,operation)*255).toInt()
                        assertTrue("${mode.label}のcoverage ($x,$y)",kotlin.math.abs(Color.alpha(actualRow[x])-wanted)<=1)
                    }
                }
            }

            val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            try {
                scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                } } }
                ready()
                compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
                compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
                compose.onNodeWithTag("photo-layer-alpha-merge-menu").performScrollTo().performClick()
                compose.onNodeWithTag("photo-layer-alpha-merge-Add").performClick()
                compose.waitUntil(15000) {
                    compose.onAllNodesWithTag("photo-apply").fetchSemanticsNodes().singleOrNull()?.let { !it.config.contains(SemanticsProperties.Disabled) }==true
                }
                compose.onNodeWithTag("photo-apply").performClick();ready()
                compose.runOnIdle {
                    assertEquals(expected.getValue(PhotoSelectionMergeMode.Add),latest)
                    assertEquals(initial.cutoutMask,latest.cutoutMask)
                    assertEquals(initial.regionalMask,latest.regionalMask)
                }
                val rendered=engine.render(source,latest)
                val expectedRendered=engine.render(source,expected.getValue(PhotoSelectionMergeMode.Add))
                try { assertTrue("追加後のPhoto画素",expectedRendered.sameAs(rendered)) }
                finally { rendered.recycle();expectedRendered.recycle() }
                val store=EditorProjectStore(context);val entry=store.savePhoto(reference,latest,null)
                try {
                    val restored=store.load(entry.id).photo!!
                    assertEquals("追加後の選択を保存／再読込",latest.selectionMask,restored.selectionMask)
                    val expectedPng=engine.render(source,latest)
                    try {
                        val exported=engine.export(reference,restored,null,false)
                        try {
                            val decoded=BitmapFactory.decodeFile(exported.absolutePath) ?: error("追加後のPNGを読み込めません")
                            try { assertTrue("保存後PNG全画素",expectedPng.sameAs(decoded)) } finally { decoded.recycle() }
                        } finally { exported.delete() }
                    } finally { expectedPng.recycle() }
                } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
                compose.onNodeWithContentDescription("元に戻す").performClick();ready()
                compose.runOnIdle { assertEquals(initial,latest) }
                compose.onNodeWithContentDescription("やり直す").performClick();ready()
                compose.runOnIdle { assertEquals(expected.getValue(PhotoSelectionMergeMode.Add),latest) }
                assertArrayEquals("画像レイヤーの元bytes",layerBytes,layerFile.readBytes())
            } finally { scenario.close() }
        } finally {
            cache.clear();engine.releaseLayerCache();source.recycle();input.delete();layerFile.delete()
        }
    }

    @Test fun imageLayerAlphaFollowsNestedTransformedGroupsThroughUiAndPersists()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val layerFile=File(context.cacheDir,"photo-nested-alpha-"+"${System.nanoTime()}.png")
        val alphaBitmap=Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until alphaBitmap.height)for(x in 0 until alphaBitmap.width) {
                val alpha=when { x<8 -> 0; x<16 -> 128; else -> 255 }
                alphaBitmap.setPixel(x,y,(alpha shl 24) or 0x003b78a4)
            }
            layerFile.outputStream().use { assertTrue(alphaBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { alphaBitmap.recycle() }
        val layerBytes=layerFile.readBytes()
        val layerReference=jp.essential.app.feature.files.ReferencedFile(android.net.Uri.fromFile(layerFile),layerFile.name,"image/png",
            jp.essential.app.feature.files.ReferencedMediaType.Image,layerFile.length(),widthPixels=32,heightPixels=24)
        val image=PhotoImageLayer(layerReference,id="nested-alpha-layer",scale=.5f,opacity=.75f)
        val key="image:"+"${image.id}"
        val outer=PhotoLayerGroup(id="outer-alpha",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.53f,.47f,.91f,12f)))
        val inner=PhotoLayerGroup(id="inner-alpha",transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.46f,.55f,.84f,-9f)))
        val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val sampledColor=source.getPixel(source.width/2,source.height/2) or -0x1000000
        val layerMask=PhotoLayerMask(luminance=PhotoMaskLuminance(.24f,.86f,.08f),
            colorRange=PhotoMaskColorRange(listOf(sampledColor),.08f,.12f))
        val initial=PhotoDocument(imageLayers=listOf(image),groups=listOf(outer,inner),
            layerOrder=listOf("group:"+"${outer.id}","group:"+"${inner.id}",key),
            parentGroups=mapOf("group:"+"${inner.id}" to "group:"+"${outer.id}",key to "group:"+"${inner.id}"),
            layerMasks=mapOf(key to layerMask),
            selection=PhotoRegion(.1f,.12f,.8f,.86f),subject=PhotoAdjustments(exposure=.45f),removeBackground=true)
            .capturePhotoCutout().capturePhotoRegionalSelection().copy(selection=null,selectionMask=null)
        assertTrue("変形親を持つ表示画像を選択へ読み込める",initial.canLoadImageLayerAlphaAsSelection(key))

        val ungrouped=initial.copy(groups=emptyList(),parentGroups=emptyMap(),layerOrder=listOf(key))
        val local=engine.loadImageLayerAlphaAsSelection(source,ungrouped,key) ?: error("ローカルalphaを作成できません")
        assertTrue("変形親下の画像サンプル依存マスクも選択へ読み込める",initial.canLoadImageLayerAlphaAsSelection(key))
        val localAlpha=requireNotNull(local.selectionMask?.rasterAlpha).decode()
        val plainLocal=engine.loadImageLayerAlphaAsSelection(source,ungrouped.copy(layerMasks=emptyMap()),key)
            ?: error("マスクなしの比較alphaを作成できません")
        val plainAlpha=requireNotNull(plainLocal.selectionMask?.rasterAlpha).decode()
        try { assertTrue("色域／輝度マスクが画像alphaへ反映される",alphaDifferenceCount(localAlpha,plainAlpha)>0) }
        finally { plainAlpha.recycle() }
        var expectedBitmap:Bitmap?=null
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            var projected:Bitmap=localAlpha
            val aspect=source.width.toFloat()/source.height
            for(group in listOf(inner,outer)) {
                val next=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
                val before=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
                try { mixProjectedPhotoGroup(next,before,projected,requireNotNull(group.transform).plane(aspect),group.opacity,null) }
                finally { before.recycle() }
                if(projected!==localAlpha)projected.recycle()
                projected=next
            }
            expectedBitmap=projected
            val expectedRaster=PhotoRasterAlpha.fromBitmap(projected)
            val expected=initial.loadImageLayerAlphaAsSelection(key,expectedRaster) ?: error("変形後alphaを組み立てられません")
            val direct=engine.loadImageLayerAlphaAsSelection(source,initial,key) ?: error("変形親alphaを直接作成できません")
            val directBitmap=requireNotNull(direct.selectionMask?.rasterAlpha).decode()
            try { assertEquals("直接エンジン出力のalpha画素差",0,alphaDifferenceCount(projected,directBitmap)) }
            finally { directBitmap.recycle() }
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            ready()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-image-layer-0").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-alpha-load-selection").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-outline").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-apply").performClick();ready()
            var actualSelection:PhotoLayerMask?=null
            compose.runOnIdle {
                actualSelection=latest.selectionMask
                assertEquals(initial.cutoutMask,latest.cutoutMask)
                assertEquals(initial.regionalMask,latest.regionalMask)
            }
            val actualAlpha=requireNotNull(actualSelection?.rasterAlpha).decode()
            try { assertEquals("UI alpha画素差",0,alphaDifferenceCount(projected,actualAlpha)) }
            finally { actualAlpha.recycle() }
            val expectedRender=engine.render(source,expected)
            try {
                val actualRender=engine.render(source,latest)
                try { assertTrue("変形後alphaを使った実画素",expectedRender.sameAs(actualRender)) }
                finally { actualRender.recycle() }
                val store=EditorProjectStore(context);val entry=store.savePhoto(reference,latest,null)
                try {
                    val restored=store.load(entry.id).photo!!
                    assertEquals("保存後の親階層",latest.parentGroups,restored.parentGroups)
                    assertEquals("保存後のグループ変形",latest.groups,restored.groups)
                    assertEquals("保存後の画像alpha",latest.selectionMask,restored.selectionMask)
                    assertEquals("保存後の背景除去範囲",latest.cutoutMask,restored.cutoutMask)
                    assertEquals("保存後の補正範囲",latest.regionalMask,restored.regionalMask)
                    val restoredRender=engine.render(source,restored)
                    try { assertTrue("再読込後の描画",expectedRender.sameAs(restoredRender)) } finally { restoredRender.recycle() }
                    val png=engine.export(reference,restored,null,false)
                    try {
                        val decoded=BitmapFactory.decodeFile(png.absolutePath) ?: error("変形後alphaのPNGを読み込めません")
                        try { assertTrue("保存後PNG全画素",expectedRender.sameAs(decoded)) } finally { decoded.recycle() }
                    } finally { png.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/"+"${entry.id}").deleteRecursively() }
            } finally { expectedRender.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick();ready()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();ready()
            compose.runOnIdle { assertEquals(expected,latest) }
            assertArrayEquals("画像レイヤーの元bytes",layerBytes,layerFile.readBytes())
        } finally {
            expectedBitmap?.recycle();localAlpha.recycle();engine.releaseLayerCache();source.recycle();scenario.close();input.delete();layerFile.delete()
        }
    }

    @Test fun imageLayerAlphaIncludesNestedGroupMasksAndOpacityThroughUiAndPersists()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val image=PhotoImageLayer(reference,id="group-alpha-image",scale=.58f,opacity=.83f)
        val imageKey="image:${image.id}"
        val flatPass=PhotoLayerGroup(id="flat-pass",opacity=.72f,passThrough=true)
        val transformedPass=PhotoLayerGroup(id="transformed-pass",opacity=.67f,passThrough=true,
            transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.54f,.47f,.9f,11f)))
        val transformedIsolated=PhotoLayerGroup(id="transformed-isolated",opacity=.74f,passThrough=false,blend=PhotoBlendMode.Screen,
            transform=PhotoStrokeTransform(PhotoRegion(),PhotoLayerPose(.47f,.53f,.88f,-8f)))
        val flatIsolated=PhotoLayerGroup(id="flat-isolated",opacity=.69f,passThrough=false,blend=PhotoBlendMode.Multiply)
        val groups=listOf(flatPass,transformedPass,transformedIsolated,flatIsolated)
        val groupMasks=mapOf(
            "group:${flatPass.id}" to PhotoLayerMask(PhotoRegion(.04f,.06f,.94f,.92f),feather=.018f),
            "group:${transformedPass.id}" to PhotoLayerMask(PhotoRegion(.08f,.12f,.9f,.88f),shape=PhotoMaskShape.Ellipse,feather=.025f),
            "group:${transformedIsolated.id}" to PhotoLayerMask(PhotoRegion(.14f,.05f,.88f,.94f),feather=.02f),
            "group:${flatIsolated.id}" to PhotoLayerMask(PhotoRegion(.06f,.1f,.96f,.9f),shape=PhotoMaskShape.Ellipse,feather=.016f))
        val initial=PhotoDocument(imageLayers=listOf(image),groups=groups,
            layerOrder=groups.asReversed().map { "group:${it.id}" }+imageKey,
            parentGroups=mapOf("group:${transformedPass.id}" to "group:${flatPass.id}",
                "group:${transformedIsolated.id}" to "group:${transformedPass.id}",
                "group:${flatIsolated.id}" to "group:${transformedIsolated.id}",imageKey to "group:${flatIsolated.id}"),
            layerMasks=groupMasks)
        val originalBytes=input.readBytes()
        var latest=initial
        var folder:File?=null
        var png:File?=null
        val engine=PhotoEditEngine(context)
        var source:Bitmap?=null
        var transparent:Bitmap?=null
        var expected:Bitmap?=null
        var withoutGroupSettings:Bitmap?=null
        var directAlpha:Bitmap?=null
        var savedRender:Bitmap?=null
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            source=engine.load(reference)
            transparent=Bitmap.createBitmap(source!!.width,source!!.height,Bitmap.Config.ARGB_8888)
            transparent!!.eraseColor(Color.TRANSPARENT)
            expected=engine.render(transparent!!,initial)
            val direct=engine.loadImageLayerAlphaAsSelection(source!!,initial,imageKey) ?: error("親グループ付きalphaを選択へ読み込めません")
            directAlpha=requireNotNull(direct.selectionMask?.rasterAlpha).decode()
            assertEquals("4階層のmask／opacity適用後のalpha",0,alphaDifferenceCount(expected!!,directAlpha!!))
            val plain=initial.copy(groups=groups.map { it.copy(opacity=1f) },layerMasks=emptyMap())
            withoutGroupSettings=engine.render(transparent!!,plain)
            assertTrue("親グループのmask／opacityが選択coverageへ反映される",
                alphaDifferenceCount(expected!!,withoutGroupSettings!!)>0)

            scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
            scenario!!.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            ready()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick();ready()
            compose.onNodeWithTag("photo-layer-list").performScrollToNode(hasTestTag("photo-image-layer-0"))
            compose.onNodeWithTag("photo-image-layer-0").performClick()
            compose.onNodeWithTag("photo-layer-mask-tab").performScrollTo().performClick()
            compose.onNodeWithTag("photo-layer-alpha-load-selection").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-selection-outline").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-apply").performClick();ready()
            val selected=latest
            val selectedAlpha=requireNotNull(selected.selectionMask?.rasterAlpha).decode()
            try { assertEquals("UIで確定した親mask込みalpha",0,alphaDifferenceCount(expected!!,selectedAlpha)) }
            finally { selectedAlpha.recycle() }
            compose.onNodeWithContentDescription("元に戻す").performClick();ready()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();ready()
            compose.runOnIdle { assertEquals(selected,latest) }

            val store=EditorProjectStore(context)
            val entry=store.savePhoto(reference,latest,null)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            try {
                val restored=store.load(entry.id).photo ?: error("保存した親mask付き選択を復元できません")
                assertEquals("親グループ設定の保存",latest.groups,restored.groups)
                assertEquals("親グループmaskの保存",latest.layerMasks,restored.layerMasks)
                assertEquals("alpha選択の保存",latest.selectionMask,restored.selectionMask)
                val restoredAlpha=requireNotNull(restored.selectionMask?.rasterAlpha).decode()
                try { assertEquals("再読込alpha",0,alphaDifferenceCount(expected!!,restoredAlpha)) }
                finally { restoredAlpha.recycle() }
                val restoredRender=engine.render(transparent!!,restored)
                try { assertEquals("再読込後の出力alpha",0,alphaDifferenceCount(expected!!,restoredRender)) }
                finally { restoredRender.recycle() }
            } finally { folder?.deleteRecursively();folder=null }

            savedRender=engine.render(source!!,latest)
            png=engine.export(reference,latest,null,false)
            val decoded=BitmapFactory.decodeFile(png!!.absolutePath) ?: error("保存PNGを読み込めません")
            try { assertTrue("PNGの出力画素",savedRender!!.sameAs(decoded)) } finally { decoded.recycle() }
            assertArrayEquals("入力ファイルbytes",originalBytes,input.readBytes())
        } finally {
            folder?.deleteRecursively();png?.delete();savedRender?.recycle();directAlpha?.recycle();withoutGroupSettings?.recycle()
            expected?.recycle();transparent?.recycle();source?.recycle();engine.releaseLayerCache();scenario?.close();input.delete()
        }
    }
}
