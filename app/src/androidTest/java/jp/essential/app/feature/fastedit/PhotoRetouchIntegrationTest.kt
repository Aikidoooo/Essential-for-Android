package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoRetouchIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun lightenStrokeUsesSelectionHistoryProjectAndRenderedPixels()=runBlocking<Unit> {
        val (original,file)=PhotoEditFixture.file(context)
        val initial=PhotoDocument()
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        var entry:EditorProjectEntry?=null
        val engine=PhotoEditEngine(context)
        var source:Bitmap?=null
        var before:Bitmap?=null
        var after:Bitmap?=null
        var restored:Bitmap?=null
        var exported:Bitmap?=null
        var exportFile:File?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-tools").performScrollToNode(hasTestTag("photo-lighten-tool"))
            compose.onNodeWithTag("photo-lighten-tool").performClick()
            compose.onNodeWithTag("photo-retouch-range-highlights").performClick()
            compose.onNodeWithTag("photo-retouch-range-highlights").assertIsSelected()
            compose.onNodeWithTag("photo-retouch-range-midtones").performClick()
            compose.onNodeWithTag("photo-retouch-range-midtones").assertIsSelected()
            compose.onNodeWithTag("photo-retouch-protect-tones").performClick()
            compose.onNodeWithTag("photo-retouch-exposure").assertExists()
            compose.onNodeWithTag("photo-retouch-hardness").assertExists()
            compose.onNodeWithTag("photo-retouch-roundness").assertExists()
            compose.onNodeWithTag("photo-retouch-angle").assertExists()
            compose.onNodeWithTag("photo-canvas").performTouchInput {
                swipe(Offset(width*.42f,height*.5f),Offset(width*.58f,height*.5f),300)
            }
            compose.waitUntil(10_000) { latest.strokes.size==1 && latest.strokes.single().retouch!=null }
            val stroke=latest.strokes.single()
            val retouch=requireNotNull(stroke.retouch)
            assertEquals(PhotoRetouchDirection.Lighten,retouch.direction)
            assertEquals(PhotoRetouchRange.Midtones,retouch.range)
            assertTrue(retouch.protectTones)

            compose.onNodeWithContentDescription("元に戻す",substring=false).performClick()
            compose.waitUntil(5_000) { latest.strokes.isEmpty() }
            compose.onNodeWithContentDescription("やり直す",substring=false).performClick()
            compose.waitUntil(5_000) { latest.strokes.size==1 }

            source=engine.load(file)
            before=engine.render(source!!,initial)
            after=engine.render(source!!,latest)
            val inspectedPoint=stroke.points[stroke.points.size/2]
            val inspectedX=(inspectedPoint.x*source!!.width).toInt().coerceIn(0,source!!.width-1)
            val inspectedY=(inspectedPoint.y*source!!.height).toInt().coerceIn(0,source!!.height-1)
            assertNotEquals("描画点=${stroke.points} 幅=${stroke.width} 画素=($inspectedX,$inspectedY)",
                before!!.getPixel(inspectedX,inspectedY),after!!.getPixel(inspectedX,inspectedY))

            val store=EditorProjectStore(context)
            entry=store.savePhoto(file,latest)
            val projectFolder=File(context.filesDir,"fast-edit-projects/${entry!!.id}")
            assertEquals(16,JSONObject(File(projectFolder,"manifest.json").readText()).getInt("version"))
            val loaded=store.load(entry!!.id).photo!!
            assertEquals(latest.strokes,loaded.strokes)
            restored=engine.render(source!!,loaded)
            assertTrue(after!!.sameAs(restored))
            exportFile=engine.export(file,loaded,null,animate=false)
            assertTrue("PNG出力ファイルが空です",exportFile!!.length()>8)
            assertEquals("PNG署名が一致しません",listOf(137,80,78,71,13,10,26,10),
                exportFile!!.inputStream().use { stream -> List(8) { stream.read() } })
            exported=BitmapFactory.decodeFile(exportFile!!.absolutePath)
            val exportedBitmap=requireNotNull(exported) { "PNG出力をBitmapとして読み込めません" }
            assertTrue("PNG出力画素が編集プレビューと一致しません",after!!.sameAs(exportedBitmap))
            val sourceOnDisk=BitmapFactory.decodeFile(original.absolutePath)
            try { assertTrue("出力後に元画像が変わっています",source!!.sameAs(sourceOnDisk)) }
            finally { sourceOnDisk.recycle() }
        } finally {
            scenario?.close()
            entry?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
            source?.recycle();before?.recycle();after?.recycle();restored?.recycle();exported?.recycle();exportFile?.delete()
            engine.releaseLayerCache();original.delete()
        }
    }
}
