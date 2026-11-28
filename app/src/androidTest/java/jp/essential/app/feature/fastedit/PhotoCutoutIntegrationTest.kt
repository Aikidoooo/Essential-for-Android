package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

class PhotoCutoutIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun unchangedSelectionEnteringChildKeepsCutoutWhenChildShapeChanges() {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selectionMask=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f)),removeBackground=true)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial) } } }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-mask-frame-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-frame-Ellipse").performClick()
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-mask-frame-canvas").fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
            }
            val image=compose.onNodeWithTag("photo-mask-frame-canvas").captureToImage().asAndroidBitmap()
            val original=PhotoEditFixture.bitmap()
            try {
                val pixel=image.getPixel((image.width*.05f).toInt(),(image.height*.1f).toInt())
                val expected=original.getPixel(32,42)
                for(shift in listOf(16,8,0))assertTrue("子画面の形状変更でも確定矩形内の元画素を保持",kotlin.math.abs((pixel ushr shift and 255)-(expected ushr shift and 255))<=4)
            } finally { image.recycle();original.recycle() }
        } finally { scenario.close();input.delete() }
    }

    @Test fun nestedSelectionFramePreviewKeepsLegacyCutoutAfterInversionAndCancel() {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selection=PhotoRegion(0f,0f,.5f,1f),removeBackground=true)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-mask-invert").performScrollTo().performClick()
            compose.onNodeWithTag("photo-mask-frame-open").performScrollTo().performClick()
            compose.waitUntil(15000) {
                compose.onAllNodesWithTag("photo-mask-frame-canvas").fetchSemanticsNodes().singleOrNull()
                    ?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
            }
            val image=compose.onNodeWithTag("photo-mask-frame-canvas").captureToImage().asAndroidBitmap()
            try {
                val pixel=image.getPixel((image.width*.8f).toInt(),(image.height*.6f).toInt())
                assertEquals("確定範囲の外側は透明なまま",Color.rgb(36,38,46),pixel)
                File(context.getExternalFilesDir(null),"photo-cutout-nested-ui.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            } finally { image.recycle() }
            compose.onNodeWithTag("photo-mask-frame-cancel").performClick()
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
        } finally { scenario.close();input.delete() }
    }

    @Test fun fractionalLegacyEdgesAndCompositeColorMasksKeepEveryPixel()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(37,29,Bitmap.Config.ARGB_8888)
        for(y in 0 until source.height)for(x in 0 until source.width)
            source.setPixel(x,y,Color.argb(80+(x+y)%176,x*6,y*8,100))
        val engine=PhotoEditEngine(context)
        val masks=listOf(
            PhotoLayerMask(PhotoRegion(.137f,.193f,.823f,.871f)),
            PhotoLayerMask(feather=.08f,density=.63f,colorRange=PhotoMaskColorRange(listOf(Color.rgb(90,120,100)),.18f,.2f),
                components=listOf(PhotoMaskComponent(PhotoLayerMask(PhotoRegion(.2f,.1f,.8f,.9f),shape=PhotoMaskShape.Ellipse),PhotoMaskOperation.Intersect)))
        )
        try {
            val documents=listOf(PhotoDocument(selection=masks.first().region,removeBackground=true))+
                masks.map { PhotoDocument(selectionMask=it,removeBackground=true) }
            for((index,legacy) in documents.withIndex()) {
                val before=engine.render(source,legacy)
                val captured=legacy.copy(selection=null,selectionMask=null).preservePhotoCutoutFrom(legacy)
                val after=engine.render(source,captured)
                try { assertTrue("選択解除後の全画素一致 $index",before.sameAs(after)) }
                finally { before.recycle();after.recycle() }
                val store=EditorProjectStore(context)
                val (input,reference)=PhotoEditFixture.file(context)
                var entry:EditorProjectEntry?=null
                try {
                    entry=runBlocking { store.savePhoto(reference,captured,null) }
                    assertEquals(captured,runBlocking { store.load(entry!!.id).photo!! })
                } finally { entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };input.delete() }
            }
        } finally { source.recycle();engine.releaseLayerCache() }
    }

    @Test fun capturedShapeSurvivesSelectionClearPngSaveAndLegacyWhileAiStaysSeparate()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context);val original=input.readBytes()
        val engine=PhotoEditEngine(context);val source=engine.load(reference)
        val left=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f))
        val document=PhotoDocument(selectionMask=left).capturePhotoCutout().copy(selectionMask=null)
        var saved:EditorProjectEntry?=null
        val images=mutableListOf<Bitmap>();var output:File?=null
        try {
            val cut=engine.render(source,document).also { images+=it }
            assertEquals(source.getPixel(100,200),cut.getPixel(100,200));assertEquals(0,Color.alpha(cut.getPixel(500,200)))
            val moved=engine.render(source,document.copy(selectionMask=left.copy(inverted=true))).also { images+=it }
            assertTrue(cut.sameAs(moved))
            output=engine.export(reference,document,null,false)
            val decoded=BitmapFactory.decodeFile(output!!.absolutePath).also { images+=it };assertTrue(cut.sameAs(decoded))
            val store=EditorProjectStore(context);saved=store.savePhoto(reference,document,null)
            val restored=store.load(saved!!.id).photo!!
            assertEquals(document,restored);assertTrue(cut.sameAs(engine.render(source,restored).also { images+=it }))
            val manifest=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json")
            val json=JSONObject(manifest.readText());val payload=json.getJSONObject("payload").getJSONObject("document")
            payload.remove("cutoutCaptured");payload.remove("cutoutMask")
            payload.put("selectionMask",JSONObject().put("region",JSONObject().put("left",0).put("top",0).put("right",.5).put("bottom",1))
                .put("inverted",false).put("feather",0).put("density",1))
            manifest.writeText(json.toString())
            val legacy=store.load(saved!!.id).photo!!;assertFalse(legacy.cutoutCaptured)
            assertTrue(cut.sameAs(engine.render(source,legacy).also { images+=it }))
            val ai=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128,255,255,255)) }.also { images+=it }
            val capturedAi=PhotoDocument().capturePhotoCutout().copy(selectionMask=left)
            val aiResult=engine.render(source,capturedAi,ai).also { images+=it }
            assertEquals(128,Color.alpha(aiResult.getPixel(100,200)));assertEquals(128,Color.alpha(aiResult.getPixel(500,200)))
            assertArrayEquals(original,input.readBytes())
        } finally { images.forEach { it.recycle() };source.recycle();engine.releaseLayerCache();output?.delete();saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() };input.delete() }
    }

    @Test fun legacySelectionDraftCancelCommitUndoAndReapplyKeepIndependentCutout() {
        val (input,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(selection=PhotoRegion(0f,0f,.5f,1f),removeBackground=true)
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open() {
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-mask-invert").performScrollTo().performClick()
        }
        try {
            scenario.onActivity { it.setContent { EssentialTheme(darkTheme=true) { PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it}) } } }
            open();compose.onNodeWithText("キャンセル").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            open();compose.onNodeWithTag("photo-selection-apply").performClick()
            compose.runOnIdle { assertTrue(latest.cutoutCaptured);assertEquals(PhotoLayerMask(initial.selection!!),latest.cutoutMask);assertTrue(latest.selectionMask!!.inverted) }
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("背景を削除").performScrollTo().performClick();compose.runOnIdle { assertFalse(latest.removeBackground) }
            compose.onNodeWithContentDescription("背景を削除").performScrollTo().performClick()
            compose.runOnIdle { assertTrue(latest.removeBackground);assertEquals(latest.selectionMask,latest.cutoutMask) }
        } finally { scenario.close();input.delete() }
    }
}
