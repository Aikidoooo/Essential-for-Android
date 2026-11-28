package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoWhiteBalanceIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private fun fixture():Pair<File,ReferencedFile> {
        val bitmap=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128,140,130,120)) }
        val file=File(context.cacheDir,"white-balance-${System.nanoTime()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
        return file to ReferencedFile(Uri.fromFile(file),file.name,"image/png",ReferencedMediaType.Image,file.length(),widthPixels=120,heightPixels=80)
    }

    @Test fun regionalCropAiAndTransparentSamplingHaveDefinedResults()=runBlocking<Unit> {
        val bitmap=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888)
        for(y in 0 until 80)for(x in 0 until 120)bitmap.setPixel(x,y,if(x<60)Color.rgb(140,130,120) else Color.rgb(120,130,140))
        val ai=Bitmap.createBitmap(30,20,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        try {
            val document=PhotoDocument(selection=PhotoRegion(0f,0f,.5f,1f))
            val subject=automaticPhotoWhiteBalance(bitmap,document,PhotoTarget.Subject,null)!!
            val background=automaticPhotoWhiteBalance(bitmap,document,PhotoTarget.Background,null)!!
            assertTrue(subject.temperature<0);assertTrue(background.temperature>0)
            val cropped=automaticPhotoWhiteBalance(bitmap,document.copy(crop=document.selection!!),PhotoTarget.All,null)!!
            assertEquals(subject,cropped)
            val leftMask=PhotoLayerMask(document.selection!!)
            assertEquals(subject,automaticPhotoWhiteBalance(bitmap,document.copy(selection=null,selectionMask=leftMask),PhotoTarget.Subject,null))
            assertEquals(automaticPhotoWhiteBalance(bitmap,PhotoDocument(),PhotoTarget.All,null),automaticPhotoWhiteBalance(bitmap,PhotoDocument(),PhotoTarget.Subject,ai))
            bitmap.eraseColor(Color.TRANSPARENT);assertNull(automaticPhotoWhiteBalance(bitmap,PhotoDocument(),PhotoTarget.All,null))
            bitmap.eraseColor(Color.BLACK);assertNull(automaticPhotoWhiteBalance(bitmap,PhotoDocument(),PhotoTarget.All,null))
            bitmap.eraseColor(Color.WHITE);assertNull(automaticPhotoWhiteBalance(bitmap,PhotoDocument(),PhotoTarget.All,null))
            val thin=Bitmap.createBitmap(1200,800,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(140,130,120)) }
            try { assertNotNull(automaticPhotoWhiteBalance(thin,PhotoDocument(crop=PhotoRegion(0f,0f,1f/1200,1f)),PhotoTarget.All,null)) }
            finally { thin.recycle() }
        } finally { bitmap.recycle();ai.recycle() }
    }

    @Test fun estimatedNeutralPixelsAlphaPngAndProjectRestoreAgree()=runBlocking<Unit> {
        val (input,reference)=fixture();val bytes=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference)
        try {
            val estimate=automaticPhotoWhiteBalance(source,PhotoDocument(),PhotoTarget.All,null)!!
            val document=PhotoDocument(all=estimate.applyTo(PhotoAdjustments()))
            val output=engine.render(source,document)
            try {
                val pixel=output.getPixel(60,40)
                assertEquals(128,Color.alpha(pixel))
                assertTrue(kotlin.math.abs(Color.red(pixel)-Color.green(pixel))<=2)
                assertTrue(kotlin.math.abs(Color.blue(pixel)-Color.green(pixel))<=2)
                val store=EditorProjectStore(context);val entry=store.savePhoto(reference,document,null)
                try {
                    val restored=store.load(entry.id).photo!!;assertEquals(document,restored)
                    val png=engine.export(reference,restored,null,false)
                    try { val decoded=BitmapFactory.decodeFile(png.absolutePath);try { assertTrue(output.sameAs(decoded)) } finally { decoded.recycle() } }
                    finally { png.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            } finally { output.recycle() }
            assertArrayEquals(bytes,input.readBytes())
        } finally { source.recycle();engine.releaseLayerCache();input.delete() }
    }

    @Test fun automaticPanelCancelApplyUndoRedoAndManualReplacementKeepOtherValues() {
        val (input,reference)=fixture()
        val initial=PhotoDocument(all=PhotoAdjustments(exposure=.3f,contrast=1.1f))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun openAndEstimate() {
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-white-balance-auto").performScrollTo().performClick()
            compose.waitUntil(10000) { !compose.onNodeWithTag("photo-apply").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            openAndEstimate();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            openAndEstimate();compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertTrue(latest.all.temperature<0);assertEquals(initial.all.exposure,latest.all.exposure,0f);assertEquals(initial.all.contrast,latest.all.contrast,0f) }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(applied,latest) }
            openAndEstimate()
            compose.onNodeWithTag("photo-temperature").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.2f) }
            compose.onNodeWithTag("photo-apply").performClick();compose.runOnIdle { assertEquals(.2f,latest.all.temperature,0f) }
        } finally { scenario.close();input.delete() }
    }

    @Test fun pendingEstimationCancelsOnDismissAndManualOverrideBeforeARealRetry() {
        val (input,reference)=fixture();val initial=PhotoDocument(all=PhotoAdjustments(temperature=.4f,tint=-.2f,exposure=.3f))
        var latest=initial
        val calls=AtomicInteger();val cancelled=AtomicInteger()
        val provider:PhotoWhiteBalanceProvider={ bitmap,document,target,mask ->
            if(calls.incrementAndGet()<=3)try { awaitCancellation() } finally { cancelled.incrementAndGet() }
            else automaticPhotoWhiteBalance(bitmap,document,target,mask)
        }
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun openAndStart() {
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-white-balance-auto").performScrollTo().performClick()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,whiteBalanceProvider=provider,onDocumentChanged={latest=it}) } } }
            openAndStart();compose.waitUntil(10000) { calls.get()==1 }
            compose.onNodeWithTag("photo-apply").assertIsNotEnabled()
            compose.onNodeWithTag("photo-white-balance-auto").assertIsNotEnabled()
            compose.onNodeWithText("キャンセル").performClick();compose.waitUntil(10000) { cancelled.get()==1 }
            compose.runOnIdle { assertEquals(initial,latest) }
            openAndStart();compose.waitUntil(10000) { calls.get()==2 }
            compose.onNodeWithTag("photo-white-balance-as-shot").performScrollTo().performClick()
            compose.waitUntil(10000) { cancelled.get()==2 }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertEquals(0f,latest.all.temperature,0f);assertEquals(0f,latest.all.tint,0f);assertEquals(.3f,latest.all.exposure,0f) }
            openAndStart();compose.waitUntil(10000) { calls.get()==3 }
            compose.onNodeWithTag("photo-temperature").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.2f) }
            compose.waitUntil(10000) { cancelled.get()==3 }
            compose.onNodeWithTag("photo-apply").performClick();compose.runOnIdle { assertEquals(.2f,latest.all.temperature,0f) }
            openAndStart();compose.waitUntil(10000) { calls.get()==4 && !compose.onNodeWithTag("photo-apply").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            compose.onNodeWithTag("photo-apply").performClick();compose.runOnIdle { assertTrue(latest.all.temperature<0) }
        } finally { scenario.close();input.delete() }
    }

    @Test fun adjustmentLayerUsesSameControlAndKeepsItsMaskAndGlobalValues()=runBlocking<Unit> {
        val (input,reference)=fixture()
        val layer=PhotoAdjustmentLayer()
        val area=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=.05f)
        val initial=PhotoDocument(adjustmentLayers=listOf(layer),layerMasks=mapOf("adjustment:${layer.id}" to area))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-adjustment-layer-white-balance-auto").performScrollTo().performClick()
            compose.waitUntil(10000) { !compose.onNodeWithTag("photo-apply").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            compose.waitUntil(10000) { !compose.onNodeWithTag("photo-adjustment-layer-white-balance-picker").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            val image=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            try { File(context.getExternalFilesDir(null),"photo-white-balance-layer-ui.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) } }
            finally { image.recycle() }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertTrue(latest.adjustmentLayers.single().adjustments.temperature<0);assertEquals(initial.all,latest.all);assertEquals(initial.layerMasks,latest.layerMasks) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }

            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.waitUntil(10000) { !compose.onNodeWithTag("photo-adjustment-layer-white-balance-picker").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            compose.onNodeWithTag("photo-adjustment-layer-white-balance-picker").performScrollTo().performClick()
            compose.onNodeWithTag("photo-white-balance-picker-canvas").performTouchInput { click(Offset(width*.25f,height*.5f)) }
            compose.onNodeWithTag("photo-white-balance-picker-apply").performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertTrue(latest.adjustmentLayers.single().adjustments.temperature<0)
                assertEquals(initial.all,latest.all)
                assertEquals(initial.layerMasks,latest.layerMasks)
            }
            val original=PhotoEditEngine(context).load(reference);val output=PhotoEditEngine(context).render(original,latest)
            try {
                val neutral=output.getPixel(30,40)
                assertTrue(kotlin.math.abs(Color.red(neutral)-Color.green(neutral))<=2)
                assertTrue(kotlin.math.abs(Color.blue(neutral)-Color.green(neutral))<=2)
            } finally { original.recycle();output.recycle() }
        } finally { scenario.close();input.delete() }
    }

    @Test fun asShotWhiteBalanceResetsOnlyTemperatureAndTintWithUndoForGlobalAndLayer() {
        val (input,reference)=fixture()
        val adjustment=PhotoAdjustmentLayer(adjustments=PhotoAdjustments(temperature=.5f,tint=-.35f,exposure=.4f))
        val mask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=.05f)
        val initial=PhotoDocument(
            all=PhotoAdjustments(temperature=.65f,tint=-.25f,exposure=.3f,saturation=1.2f),
            adjustmentLayers=listOf(adjustment),
            layerMasks=mapOf("adjustment:${adjustment.id}" to mask)
        )
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-white-balance-as-shot").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertEquals(0f,latest.all.temperature,0f);assertEquals(0f,latest.all.tint,0f)
                assertEquals(initial.all.copy(temperature=0f,tint=0f),latest.all)
            }
            val globalReset=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(globalReset,latest) }

            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-adjustment-layer-white-balance-as-shot").performScrollTo().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                val updated=latest.adjustmentLayers.single().adjustments
                assertEquals(0f,updated.temperature,0f);assertEquals(0f,updated.tint,0f)
                assertEquals(adjustment.adjustments.copy(temperature=0f,tint=0f),updated)
                assertEquals(globalReset.all,latest.all);assertEquals(initial.layerMasks,latest.layerMasks)
            }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(globalReset,latest) }
        } finally { scenario.close();input.delete() }
    }

    @Test fun changingSourceClosesOldPanelCancelsItsEstimateAndUsesNewPixels() {
        val (first,firstReference)=fixture();val (second,secondReference)=fixture()
        val cool=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120,130,140)) }
        second.outputStream().use { cool.compress(Bitmap.CompressFormat.PNG,100,it) };cool.recycle()
        var current by mutableStateOf(firstReference)
        val calls=AtomicInteger();val cancelled=AtomicInteger()
        var latest=PhotoDocument()
        val provider:PhotoWhiteBalanceProvider={ bitmap,document,target,mask ->
            if(calls.incrementAndGet()==1)try { awaitCancellation() } finally { cancelled.incrementAndGet() }
            else automaticPhotoWhiteBalance(bitmap,document,target,mask)
        }
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() {
            compose.waitUntil(10000) { !compose.onNodeWithContentDescription("色調補正").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.onNodeWithTag("photo-white-balance-auto").performScrollTo().performClick()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(current,{}, {},whiteBalanceProvider=provider,onDocumentChanged={latest=it}) } } }
            open();compose.waitUntil(10000) { calls.get()==1 }
            compose.runOnIdle { current=secondReference }
            compose.waitUntil(10000) { cancelled.get()==1 }
            compose.onNodeWithTag("editor-tool-sheet").assertDoesNotExist()
            compose.runOnIdle { assertEquals(PhotoDocument(),latest) }
            open();compose.waitUntil(10000) { calls.get()==2 && !compose.onNodeWithTag("photo-apply").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle { assertTrue("新素材の青かぶりから推定",latest.all.temperature>0) }
        } finally { scenario.close();first.delete();second.delete() }
    }

    @Test fun pointSelectorSamplesTheVisibleImageAndKeepsCancelUndoRedoAndPixelsConsistent()=runBlocking<Unit> {
        val bitmap=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888)
        for(y in 0 until 80)for(x in 0 until 120)
            bitmap.setPixel(x,y,if(x<60)Color.rgb(140,130,120) else Color.rgb(120,130,140))
        val input=File(context.cacheDir,"white-balance-picker-${System.nanoTime()}.png")
        input.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
        val reference=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=120,heightPixels=80)
        val initial=PhotoDocument(all=PhotoAdjustments(temperature=.15f,tint=-.1f,exposure=.3f))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun openPicker() {
            compose.onNodeWithContentDescription("色調補正").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-white-balance-picker").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-white-balance-picker").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-white-balance-picker-canvas").fetchSemanticsNodes().isNotEmpty() }
        }
        fun chooseBluePoint() {
            compose.onNodeWithTag("photo-white-balance-picker-canvas").performTouchInput {
                click(Offset(width*.75f,height*.5f))
            }
            compose.onNodeWithTag("photo-white-balance-picker-apply").assertIsEnabled()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            openPicker();chooseBluePoint()
            compose.onNodeWithTag("photo-white-balance-picker-cancel").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }

            openPicker();chooseBluePoint()
            compose.onNodeWithTag("photo-white-balance-picker-apply").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-apply").performClick()
            compose.runOnIdle {
                assertTrue("青側を中立点に選ぶと温度補正が増える",latest.all.temperature>initial.all.temperature)
                assertEquals(initial.all.exposure,latest.all.exposure,0f)
            }
            val applied=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(applied,latest) }

            val source=PhotoEditEngine(context).load(reference)
            val output=PhotoEditEngine(context).render(source,latest)
            try {
                val neutral=output.getPixel(90,40)
                assertTrue("選択点の赤緑差",kotlin.math.abs(Color.red(neutral)-Color.green(neutral))<=2)
                assertTrue("選択点の青緑差",kotlin.math.abs(Color.blue(neutral)-Color.green(neutral))<=2)
            } finally { source.recycle();output.recycle() }
        } finally { scenario.close();input.delete() }
    }

    @Test fun pointSamplerUsesLocalPixelsAndRejectsTransparentOrClippedAreas() {
        val bitmap=Bitmap.createBitmap(30,20,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until bitmap.height)for(x in 0 until bitmap.width)
                bitmap.setPixel(x,y,if(x<15)Color.rgb(140,130,120) else Color.rgb(120,130,140))
            assertTrue(samplePhotoWhiteBalance(bitmap,PhotoPoint(.25f,.5f))!!.temperature<0f)
            assertTrue(samplePhotoWhiteBalance(bitmap,PhotoPoint(.75f,.5f))!!.temperature>0f)
            bitmap.eraseColor(Color.TRANSPARENT)
            assertNull(samplePhotoWhiteBalance(bitmap,PhotoPoint(.5f,.5f)))
            bitmap.eraseColor(Color.WHITE)
            assertNull(samplePhotoWhiteBalance(bitmap,PhotoPoint(.5f,.5f)))
        } finally { bitmap.recycle() }
    }

    @Test fun pointSelectorAppliesToSubjectAndBackgroundSeparatelyWithUndoSaveAndExport()=runBlocking<Unit> {
        val bitmap=Bitmap.createBitmap(120,80,Bitmap.Config.ARGB_8888)
        for(y in 0 until bitmap.height)for(x in 0 until bitmap.width)
            bitmap.setPixel(x,y,if(x<60)Color.rgb(140,130,120) else Color.rgb(120,130,140))
        val input=File(context.cacheDir,"white-balance-regions-${System.nanoTime()}.png")
        input.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
        val sourceBytes=input.readBytes()
        val reference=ReferencedFile(Uri.fromFile(input),input.name,"image/png",ReferencedMediaType.Image,input.length(),widthPixels=120,heightPixels=80)
        val regionMask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))
        val initial=PhotoDocument(
            all=PhotoAdjustments(exposure=.2f),
            subject=PhotoAdjustments(saturation=1.1f),
            background=PhotoAdjustments(contrast=1.2f),
            selectionMask=regionMask
        )
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun applyPicker(targetDescription:String,pointX:Float) {
            compose.onNodeWithContentDescription(targetDescription).performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-white-balance-picker").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(10000) {
                !compose.onNodeWithTag("photo-white-balance-picker").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)
            }
            compose.onNodeWithTag("photo-white-balance-picker").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-white-balance-picker-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-white-balance-picker-canvas").performTouchInput {
                click(Offset(width*pointX,height*.5f))
            }
            compose.onNodeWithTag("photo-white-balance-picker-apply").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-apply").performClick()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            applyPicker("被写体",.25f)
            compose.waitUntil(10000) { latest.subject.temperature!=initial.subject.temperature || latest.subject.tint!=initial.subject.tint }
            val subjectApplied=latest
            assertEquals(initial.all,subjectApplied.all)
            assertEquals(initial.background,subjectApplied.background)
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(subjectApplied,latest) }

            applyPicker("背景",.75f)
            compose.waitUntil(10000) { latest.background.temperature!=subjectApplied.background.temperature || latest.background.tint!=subjectApplied.background.tint }
            val finalDocument=latest
            assertEquals(subjectApplied.subject,finalDocument.subject)
            assertEquals(initial.all,finalDocument.all)

            val engine=PhotoEditEngine(context)
            val source=engine.load(reference)
            val before=engine.render(source,initial)
            val subjectImage=engine.render(source,subjectApplied)
            val finalImage=engine.render(source,finalDocument)
            try {
                assertNotEquals(before.getPixel(20,40),subjectImage.getPixel(20,40))
                assertEquals(before.getPixel(100,40),subjectImage.getPixel(100,40))
                assertEquals(subjectImage.getPixel(20,40),finalImage.getPixel(20,40))
                assertNotEquals(subjectImage.getPixel(100,40),finalImage.getPixel(100,40))
                val store=EditorProjectStore(context)
                val entry=store.savePhoto(reference,finalDocument,null)
                try {
                    val restored=store.load(entry.id).photo!!
                    assertEquals(finalDocument,restored)
                    val png=engine.export(reference,restored,null,false)
                    try {
                        val decoded=BitmapFactory.decodeFile(png.absolutePath)
                        try { assertTrue(finalImage.sameAs(decoded)) } finally { decoded.recycle() }
                    } finally { png.delete() }
                } finally { File(context.filesDir,"fast-edit-projects/${entry.id}").deleteRecursively() }
            } finally { source.recycle();before.recycle();subjectImage.recycle();finalImage.recycle();engine.releaseLayerCache() }
            assertArrayEquals(sourceBytes,input.readBytes())
        } finally { scenario.close();input.delete() }
    }
}
