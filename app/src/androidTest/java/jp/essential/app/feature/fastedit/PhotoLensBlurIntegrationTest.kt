package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class PhotoLensBlurIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun pointFocusDepthOverlayProjectReloadAndPngStayConnected()=runBlocking<Unit> {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val initial=PhotoDocument(lensBlur=PhotoLensBlur(amount=.82f,focusRange=.28f))
        val latest=AtomicReference(initial)
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        var saved:EditorProjectEntry?=null
        var legacySaved:EditorProjectEntry?=null
        var source:Bitmap?=null
        var expected:Bitmap?=null
        val engine=PhotoEditEngine(context)
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest.set(it)})
                }
            } }
            compose.waitUntil(15000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-lens-blur-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-lens-blur-bokeh-Ring").performScrollTo().performClick()
            compose.onNodeWithTag("photo-lens-blur-place-focus").performClick()
            compose.onNodeWithTag("photo-canvas").performTouchInput {
                click(percentOffset(.28f,.36f))
            }
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-apply").fetchSemanticsNodes().isEmpty() }
            assertEquals("取消時は焦点も編集文書へ反映しない",initial,latest.get())

            compose.onNodeWithTag("photo-lens-blur-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-lens-blur-bokeh-Ring").performScrollTo().performClick()
            compose.onNodeWithTag("photo-lens-blur-place-focus").performClick()
            compose.onNodeWithTag("photo-canvas").performTouchInput {
                swipe(percentOffset(.28f,.36f),percentOffset(.72f,.62f),durationMillis=450)
            }
            compose.onNodeWithTag("photo-lens-blur-depth-overlay").performClick()
            compose.onNodeWithTag("photo-lens-blur-depth-overlay-canvas").assertIsDisplayed()
            compose.onNodeWithTag("photo-apply").performClick()
            compose.waitUntil(15000) { latest.get().lensBlur.focusX !in .49f.. .51f || latest.get().lensBlur.focusY !in .49f.. .51f }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-apply").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get()==initial }
            compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
            compose.waitUntil(8000) { latest.get().lensBlur.focusX !in .49f.. .51f || latest.get().lensBlur.focusY !in .49f.. .51f }

            val committed=latest.get()
            assertEquals("ぼかし量を保持",.82f,committed.lensBlur.amount,0f)
            assertEquals("範囲を保持",.28f,committed.lensBlur.focusRange,0f)
            assertEquals("ボケ形状を保持",PhotoLensBlurBokeh.Ring,committed.lensBlur.bokeh)
            assertTrue("ドラッグ終点Xを焦点へ保存",committed.lensBlur.focusX>.6f)
            assertTrue("ドラッグ終点Yを焦点へ保存",committed.lensBlur.focusY>.5f)

            source=engine.load(reference)
            expected=engine.render(source!!,committed)
            saved=EditorProjectStore(context).savePhoto(reference,committed)
            val manifest=JSONObject(File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json").readText())
            assertEquals("ボケ形状をschema 22で保存",22,manifest.getInt("version"))
            val loaded=EditorProjectStore(context).load(saved!!.id)
            assertEquals("焦点・範囲・ボケ形状を再読込",committed,loaded.photo)
            legacySaved=EditorProjectStore(context).savePhoto(reference,committed.copy(lensBlur=committed.lensBlur.copy(bokeh=PhotoLensBlurBokeh.Circle)))
            val legacyManifest=JSONObject(File(context.filesDir,"fast-edit-projects/${legacySaved!!.id}/manifest.json").readText())
            assertEquals("従来形状のレンズぼかしはschema 21を維持",21,legacyManifest.getInt("version"))
            assertEquals("schema 21の既存焦点設定を再読込",PhotoLensBlurBokeh.Circle,EditorProjectStore(context).load(legacySaved!!.id).photo!!.lensBlur.bokeh)
            val manifestFile=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json")
            manifest.put("version",20);manifestFile.writeText(manifest.toString())
            try { EditorProjectStore(context).load(saved!!.id);throw AssertionError("schema 20でレンズぼかしを読み込ませない") }
            catch(_:IllegalArgumentException) { }
            manifest.put("version",21);manifestFile.writeText(manifest.toString())
            try { EditorProjectStore(context).load(saved!!.id);throw AssertionError("schema 21で新しいボケ形状を読み込ませない") }
            catch(_:IllegalArgumentException) { }
            manifest.put("version",22);manifestFile.writeText(manifest.toString())
            val savedSource=engine.load(loaded.file)
            val restored=engine.render(savedSource,loaded.photo!!)
            try {
                assertTrue("Project再読込後の画素が一致",expected!!.sameAs(restored))
                val png=engine.export(loaded.file,loaded.photo!!,null,false)
                try {
                    val decoded=BitmapFactory.decodeFile(png.absolutePath)
                    try { assertTrue("PNG書き出しが表示結果と一致",expected!!.sameAs(decoded)) }
                    finally { decoded.recycle() }
                } finally { png.delete() }
            } finally { savedSource.recycle();restored.recycle() }
        } finally {
            scenario.close()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            legacySaved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source?.recycle();expected?.recycle();engine.releaseLayerCache();sourceFile.delete()
        }
    }

    @Test fun pointFocusKeepsCenterSharpAndBlursOuterDetail()=runBlocking<Unit> {
        val source=Bitmap.createBitmap(64,32,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until source.height)for(x in 0 until source.width) {
                val color=if((x+y)%2==0)Color.WHITE else Color.BLACK
                source.setPixel(x,y,color)
            }
            val focused=source.getPixel(32,16)
            val outside=source.getPixel(1,16)
            applyPhotoLensBlur(source,PhotoLensBlur(amount=1f,focusX=.5f,focusY=.5f,focusRange=.08f))
            assertEquals("指定焦点の画素を保持",focused,source.getPixel(32,16))
            assertTrue("焦点範囲の外をぼかす",outside!=source.getPixel(1,16))
        } finally { source.recycle() }
    }

    @Test fun allBokehStylesRenderDistinctApertureShapes()=runBlocking<Unit> {
        val outputs=mutableListOf<Bitmap>()
        try {
            for(style in PhotoLensBlurBokeh.entries) {
                val source=Bitmap.createBitmap(192,96,Bitmap.Config.ARGB_8888)
                for(y in 0 until source.height)for(x in 0 until source.width)source.setPixel(x,y,Color.rgb(8,10,12))
                for((centerX,centerY,color) in listOf(
                    Triple(28,22,Color.rgb(255,240,210)),Triple(67,46,Color.rgb(240,250,255)),
                    Triple(119,24,Color.rgb(255,225,180)),Triple(157,60,Color.rgb(250,245,230))
                ))for(y in centerY-2..centerY+2)for(x in centerX-2..centerX+2) {
                    if((x-centerX)*(x-centerX)+(y-centerY)*(y-centerY)<=5)source.setPixel(x,y,color)
                }
                applyPhotoLensBlur(source,PhotoLensBlur(amount=1f,focusX=.97f,focusY=.95f,focusRange=.04f,bokeh=style))
                outputs+=source
            }
            for(first in outputs.indices)for(second in first+1 until outputs.size) {
                val a=IntArray(outputs[first].width*outputs[first].height)
                val b=IntArray(a.size)
                outputs[first].getPixels(a,0,outputs[first].width,0,0,outputs[first].width,outputs[first].height)
                outputs[second].getPixels(b,0,outputs[second].width,0,0,outputs[second].width,outputs[second].height)
                assertTrue("${PhotoLensBlurBokeh.entries[first]}と${PhotoLensBlurBokeh.entries[second]}の形状を画素で区別",a.indices.any { a[it]!=b[it] })
            }
        } finally { outputs.forEach { if(!it.isRecycled)it.recycle() } }
    }

    @Test fun uniformBrightSurfaceDoesNotBecomeArtificialPointBokeh()=runBlocking<Unit> {
        val circle=Bitmap.createBitmap(96,48,Bitmap.Config.ARGB_8888)
        val ring=Bitmap.createBitmap(96,48,Bitmap.Config.ARGB_8888)
        try {
            for(y in 0 until 48)for(x in 0 until 96) {
                val color=Color.rgb(232,232,232)
                circle.setPixel(x,y,color);ring.setPixel(x,y,color)
            }
            applyPhotoLensBlur(circle,PhotoLensBlur(amount=1f,focusX=.5f,focusY=.5f,focusRange=.08f,bokeh=PhotoLensBlurBokeh.Circle))
            applyPhotoLensBlur(ring,PhotoLensBlur(amount=1f,focusX=.5f,focusY=.5f,focusRange=.08f,bokeh=PhotoLensBlurBokeh.Ring))
            assertTrue("局所コントラストのない面に形状点を作らない",circle.sameAs(ring))
        } finally { circle.recycle();ring.recycle() }
    }
}
