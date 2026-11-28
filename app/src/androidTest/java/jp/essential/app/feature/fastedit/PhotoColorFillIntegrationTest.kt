package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.semantics.getOrNull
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

class PhotoColorFillIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun ready()=compose.waitUntil(15000) {
        compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().singleOrNull()
            ?.config?.getOrNull(SemanticsProperties.StateDescription)=="表示中"
    }

    private fun blendChannel(base:Int,fill:Int,alpha:Int)=(base*(255-alpha)+fill*alpha+127)/255

    @Test fun selectedColorFillUsesSelectionAlphaAndSurvivesUndoClearProjectReloadAndPng()=runBlocking<Unit> {
        val (input,reference)=PhotoEditFixture.file(context)
        val originalBytes=input.readBytes()
        val selection=PhotoLayerMask(PhotoRegion(0f,0f,.5f,1f),feather=0f)
        val initial=PhotoDocument(selectionMask=selection)
        val engine=PhotoEditEngine(context)
        var source:Bitmap?=null
        var fillPixels:Bitmap?=null
        var afterClear:Bitmap?=null
        var projectSource:Bitmap?=null
        var restoredPixels:Bitmap?=null
        var decodedPng:Bitmap?=null
        var exported:File?=null
        var saved:EditorProjectEntry?=null
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            source=engine.load(reference)
            scenario.onActivity { it.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            ready()
            compose.onNodeWithContentDescription("領域を選択").performClick()
            compose.onNodeWithTag("photo-selection-color-fill").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-color-hex").performScrollTo().performTextClearance()
            compose.onNodeWithTag("photo-color-hex").performTextInput("#80FF2000")
            compose.onNodeWithTag("photo-color-apply").performClick()
            compose.waitUntil(10000) { latest.strokes.size==1 }

            val filled=latest
            val stroke=filled.strokes.single()
            assertTrue(stroke.colorFill)
            assertEquals(0x80FF2000.toInt(),stroke.color)
            assertEquals(selection,filled.selectionMask)
            assertEquals(selection,filled.layerMasks["stroke:${stroke.id}"])
            assertEquals("stroke:${stroke.id}",filled.layers().last().key)

            fillPixels=engine.render(source!!,filled)
            val x=120
            val y=210
            val base=source!!.getPixel(x,y)
            val actual=fillPixels!!.getPixel(x,y)
            assertEquals(255,Color.alpha(actual))
            assertEquals(blendChannel(Color.red(base),255,128),Color.red(actual))
            assertEquals(blendChannel(Color.green(base),32,128),Color.green(actual))
            assertEquals(blendChannel(Color.blue(base),0,128),Color.blue(actual))
            assertEquals("選択外の画素は変えない",source!!.getPixel(500,y),fillPixels!!.getPixel(500,y))

            compose.onNodeWithTag("photo-selection-clear").performClick()
            compose.waitUntil(10000) { latest.selectionMask==null && latest.selection==null }
            afterClear=engine.render(source!!,latest)
            assertTrue("選択を解除しても塗り範囲を保持",fillPixels!!.sameAs(afterClear))

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(filled,latest) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(filled,latest) }

            val store=EditorProjectStore(context)
            saved=store.savePhoto(reference,latest)
            val manifestFile=File(context.filesDir,"fast-edit-projects/${saved!!.id}/manifest.json")
            val manifest=JSONObject(manifestFile.readText())
            assertEquals(14,manifest.getInt("version"))
            assertTrue(manifest.getJSONObject("payload").getJSONObject("document")
                .getJSONArray("strokes").getJSONObject(0).getBoolean("colorFill"))
            val loaded=store.load(saved!!.id)
            assertEquals(latest,loaded.photo)

            assertArrayEquals(originalBytes,input.readBytes())
            input.delete()
            projectSource=engine.load(loaded.file)
            restoredPixels=engine.render(projectSource!!,loaded.photo!!)
            assertTrue("Project再読込の画素",fillPixels!!.sameAs(restoredPixels))
            exported=engine.export(loaded.file,loaded.photo!!,null,false)
            decodedPng=BitmapFactory.decodeFile(exported!!.absolutePath)
            assertNotNull(decodedPng)
            assertTrue("PNG出力の画素",fillPixels!!.sameAs(decodedPng))

            manifest.put("version",13)
            manifest.getJSONObject("payload").getJSONObject("document")
                .getJSONArray("strokes").getJSONObject(0).remove("colorFill")
            manifestFile.writeText(manifest.toString())
            assertFalse("schema 13以前はcolorFillなしとして読む",store.load(saved!!.id).photo!!.strokes.single().colorFill)
        } finally {
            scenario.close()
            listOfNotNull(source,fillPixels,afterClear,projectSource,restoredPixels,decodedPng)
                .forEach { if(!it.isRecycled)it.recycle() }
            exported?.delete()
            engine.releaseLayerCache()
            input.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
