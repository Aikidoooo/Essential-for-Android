package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class PhotoBackgroundBlurIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun savedLegacyRegionCanBeRetunedWithoutGeneratingNewMask() {
        val (source,reference)=PhotoEditFixture.file(context)
        val savedRegion=PhotoLayerMask(PhotoRegion(.15f,.2f,.75f,.8f))
        val initial=PhotoDocument(backgroundBlur=PhotoBackgroundBlur(amount=.25f),backgroundBlurFallbackMask=savedRegion)
        val latest=AtomicReference(initial)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},maskProvider={ error("保存済み領域では認識しない") },
                        initialDocument=initial,onDocumentChanged={latest.set(it)})
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-background-blur-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-background-blur-preset-Strong").assertIsDisplayed().performClick()
            compose.onNodeWithTag("photo-apply").assertIsEnabled().performClick()
            compose.waitUntil(15000) { latest.get().backgroundBlur.amount==PhotoBackgroundBlurPreset.Strong.amount }
            assertEquals(savedRegion,latest.get().backgroundBlurSubjectMask)
            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get()==initial }
        } finally { scenario.close();source.delete() }
    }

    @Test fun quickActionCancelsAppliesPreservesMasksSupportsUndoProjectReloadAndPng()=runBlocking<Unit> {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val subjectMask=PhotoEditFixture.mask(640,420)
        val originalCutout=PhotoLayerMask(region=PhotoRegion(.08f,.1f,.92f,.9f))
        val originalRegional=PhotoLayerMask(region=PhotoRegion(.2f,.22f,.8f,.78f))
        val initial=PhotoDocument(cutoutCaptured=true,cutoutMask=originalCutout,
            regionalCaptured=true,regionalMask=originalRegional)
        val latest=AtomicReference(initial)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},maskProvider={subjectMask.copy(Bitmap.Config.ARGB_8888,false)},
                        initialDocument=initial,onDocumentChanged={latest.set(it)})
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-background-blur-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-background-blur-preset-Strong").assertIsDisplayed().performClick()
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-apply").fetchSemanticsNodes().isEmpty() }
            assertEquals("取消時は編集文書を変えない",initial,latest.get())

            compose.onNodeWithTag("photo-background-blur-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-background-blur-preset-Strong").assertIsDisplayed().performClick()
            compose.onNodeWithTag("photo-apply").assertIsEnabled().performClick()
            compose.waitUntil(15000) { latest.get().backgroundBlur.amount==PhotoBackgroundBlurPreset.Strong.amount }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-apply").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get()==initial }
            compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get().backgroundBlur.amount==PhotoBackgroundBlurPreset.Strong.amount }

            val committed=latest.get()
            assertEquals("既存cutout maskを維持",originalCutout,committed.cutoutMask)
            assertEquals("既存regional maskを維持",originalRegional,committed.regionalMask)
            val storedMask=committed.backgroundBlurSubjectMask
            assertNotNull("ぼかし用被写体maskを保存",storedMask?.rasterAlpha)

            val engine=PhotoEditEngine(context)
            val source=engine.load(reference)
            val expected=engine.render(source,committed)
            val entry=EditorProjectStore(context).savePhoto(reference,committed)
            try {
                val loaded=EditorProjectStore(context).load(entry.id)
                assertEquals("Project保存後の設定とmask",committed,loaded.photo)
                val savedSource=engine.load(loaded.file)
                val restored=engine.render(savedSource,loaded.photo!!)
                try {
                    assertTrue("再読込後も同じ画素",expected.sameAs(restored))
                    val png=engine.export(loaded.file,loaded.photo!!,null,false)
                    try {
                        val decoded=BitmapFactory.decodeFile(png.absolutePath)
                        try { assertTrue("PNG書き出しが表示結果と一致",expected.sameAs(decoded)) }
                        finally { decoded.recycle() }
                    } finally { png.delete() }
                } finally { savedSource.recycle();restored.recycle() }
                    val manifest=File(context.filesDir,"fast-edit-projects/${entry.id}/manifest.json")
                    val savedManifest=JSONObject(manifest.readText())
                    assertEquals("背景ぼかしをschema 20で保存",20,savedManifest.getInt("version"))
                    manifest.writeText(savedManifest.put("version",19).toString())
                    try { EditorProjectStore(context).load(entry.id);fail("schema 19で背景ぼかしを読み込ませない") }
                    catch(_:IllegalArgumentException) { }
            } finally {
                context.filesDir.resolve("fast-edit-projects/${entry.id}").deleteRecursively()
                source.recycle();expected.recycle();engine.releaseLayerCache()
            }
        } finally {
            scenario.close();subjectMask.recycle();sourceFile.delete()
        }
    }

    @Test fun rendererKeepsOpaqueSubjectAndBlursBackgroundOnly()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(32,16,Bitmap.Config.ARGB_8888)
        val subject=Bitmap.createBitmap(32,16,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until source.height)for(x in 0 until source.width) {
                val color=if(x in 12..19)Color.rgb(20,180,90) else if(x%2==0)Color.WHITE else Color.BLACK
                source.setPixel(x,y,color)
                subject.setPixel(x,y,if(x in 12..19)Color.WHITE else Color.TRANSPARENT)
            }
            val originalSubject=source.getPixel(15,8)
            val originalBackground=source.getPixel(2,8)
            applyPhotoBackgroundBlur(source,subject,PhotoBackgroundBlur(amount=1f))
            assertEquals("被写体の画素は保つ",originalSubject,source.getPixel(15,8))
            assertTrue("背景の高周波をぼかす",originalBackground!=source.getPixel(2,8))
        } finally { source.recycle();subject.recycle() }
    }
}
