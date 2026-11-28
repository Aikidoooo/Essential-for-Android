package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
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
import java.util.UUID

class PhotoMagicWandIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun tapSelectionPreviewsAppliesSavesAndKeepsConfirmedRegions()=runBlocking<Unit> {
        val (original,reference)=PhotoEditFixture.file(context)
        val source=PhotoEditFixture.bitmap()
        val inputBytes=original.readBytes()
        var latest:PhotoDocument?=null
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        val initial=PhotoDocument(removeBackground=true,subject=PhotoAdjustments(exposure=.25f),background=PhotoAdjustments(brightness=-.2f))
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,initial,null,{}, {},{ value ->
                    latest=initial.copy(selection=null,selectionMask=value).preservePhotoEditRegionsFrom(initial)
                })
            } } }
            compose.onNodeWithTag("photo-selection-magic-wand-open").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-magic-wand-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-magic-wand-canvas").performTouchInput { click() }
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-magic-wand-preview").fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithTag("photo-selection-magic-wand-error").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-magic-wand-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-magic-wand-preview").assertExists()
            compose.onNodeWithTag("photo-selection-magic-wand-apply").assertIsEnabled().performClick()
            compose.waitUntil(10000) {
                compose.onAllNodesWithTag("photo-selection-apply").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()
            compose.runOnIdle {
                val result=requireNotNull(latest)
                assertTrue(result.cutoutCaptured && result.regionalCaptured)
                assertEquals(.25f,result.subject.exposure,0f)
                assertEquals(-.2f,result.background.brightness,0f)
            }
            val result=requireNotNull(latest)
            val raster=requireNotNull(result.selectionMask?.rasterAlpha)
            assertEquals(source.width,raster.width);assertEquals(source.height,raster.height)
            val selected=raster.decode()
            val alphaBefore=ByteArray(selected.width*selected.height)
            try {
                val row=IntArray(selected.width)
                for(y in 0 until selected.height) {
                    selected.getPixels(row,0,selected.width,0,y,selected.width,1)
                    for(x in row.indices)alphaBefore[y*selected.width+x]=Color.alpha(row[x]).toByte()
                }
                assertTrue("タップした円形領域を含む",Color.alpha(selected.getPixel(340,200))>0)
                assertEquals("離れた背景は含めない",0,Color.alpha(selected.getPixel(120,100)))
                val png=File(context.cacheDir,"magic-wand-${UUID.randomUUID()}.png")
                try {
                    png.outputStream().use { check(selected.compress(Bitmap.CompressFormat.PNG,100,it)) }
                    val restoredPng=BitmapFactory.decodeFile(png.absolutePath)!!
                    try {
                        assertEquals(selected.width,restoredPng.width);assertEquals(selected.height,restoredPng.height)
                        val originalRow=IntArray(selected.width);val outputRow=IntArray(selected.width)
                        for(y in 0 until selected.height) {
                            selected.getPixels(originalRow,0,selected.width,0,y,selected.width,1)
                            restoredPng.getPixels(outputRow,0,selected.width,0,y,selected.width,1)
                            for(x in originalRow.indices)assertEquals("alpha ($x,$y)",Color.alpha(originalRow[x]),Color.alpha(outputRow[x]))
                        }
                    } finally { restoredPng.recycle() }
                } finally { png.delete() }
            } finally { selected.recycle() }

            val store=EditorProjectStore(context)
            saved=store.savePhoto(reference,result)
            val reopened=store.load(saved!!.id).photo!!
            val reopenedAlpha=requireNotNull(reopened.selectionMask?.rasterAlpha).decode()
            try {
                val row=IntArray(reopenedAlpha.width)
                val actual=ByteArray(reopenedAlpha.width*reopenedAlpha.height)
                for(y in 0 until reopenedAlpha.height) {
                    reopenedAlpha.getPixels(row,0,reopenedAlpha.width,0,y,reopenedAlpha.width,1)
                    for(x in row.indices)actual[y*reopenedAlpha.width+x]=Color.alpha(row[x]).toByte()
                }
                assertArrayEquals(alphaBefore,actual)
            } finally { reopenedAlpha.recycle() }
            assertArrayEquals(inputBytes,original.readBytes())
        } finally {
            scenario?.close()
            source.recycle()
            original.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun subjectMaskBecomesSelectionAndSurvivesProjectReopen()=runBlocking<Unit> {
        val (original,reference)=PhotoEditFixture.file(context)
        val source=PhotoEditFixture.bitmap()
        val generatedMask=PhotoEditFixture.mask(source.width,source.height)
        val expectedAlpha=ByteArray(source.width*source.height)
        run {
            val row=IntArray(generatedMask.width)
            for(y in 0 until generatedMask.height) {
                generatedMask.getPixels(row,0,generatedMask.width,0,y,generatedMask.width,1)
                for(x in row.indices)expectedAlpha[y*generatedMask.width+x]=Color.alpha(row[x]).toByte()
            }
        }
        val initial=PhotoDocument(removeBackground=true,subject=PhotoAdjustments(exposure=.3f),background=PhotoAdjustments(contrast=.2f))
        var latest:PhotoDocument?=null
        var preview:PhotoDocument?=null
        var providerCalls=0
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},maskProvider={ image ->
                    assertEquals(source.width,image.width)
                    assertEquals(source.height,image.height)
                    providerCalls++
                    generatedMask
                },initialDocument=initial,onDocumentChanged={latest=it},onPreviewDocumentChanged={preview=it})
            } } }

            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-selection-subject-open").assertExists().assertIsEnabled().performClick()
            compose.waitUntil(20000) { preview?.selectionMask?.rasterAlpha!=null }
            compose.onNodeWithTag("photo-selection-subject-progress").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-subject-error").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(1,providerCalls)
            }
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()

            compose.waitUntil(10000) { latest?.selectionMask?.rasterAlpha!=null }
            val result=requireNotNull(latest)
            assertTrue("確定済みの背景除去状態を保持",result.cutoutCaptured)
            assertTrue("確定済みの補正領域状態を保持",result.regionalCaptured)
            assertTrue("選択を補正領域として保持",result.selectionMask?.rasterAlpha!=null)
            assertEquals(.3f,result.subject.exposure,0f)
            assertEquals(.2f,result.background.contrast,0f)
            val decoded=requireNotNull(result.selectionMask?.rasterAlpha).decode()
            try {
                val actual=ByteArray(decoded.width*decoded.height)
                val row=IntArray(decoded.width)
                for(y in 0 until decoded.height) {
                    decoded.getPixels(row,0,decoded.width,0,y,decoded.width,1)
                    for(x in row.indices)actual[y*decoded.width+x]=Color.alpha(row[x]).toByte()
                }
                assertArrayEquals("生成した被写体maskをalpha選択へ変換",expectedAlpha,actual)
            } finally { decoded.recycle() }

            val store=EditorProjectStore(context)
            saved=store.savePhoto(reference,result)
            val reopened=store.load(saved!!.id).photo!!
            val reopenedSelection=requireNotNull(reopened.selectionMask?.rasterAlpha).decode()
            try {
                val actual=ByteArray(reopenedSelection.width*reopenedSelection.height)
                val row=IntArray(reopenedSelection.width)
                for(y in 0 until reopenedSelection.height) {
                    reopenedSelection.getPixels(row,0,reopenedSelection.width,0,y,reopenedSelection.width,1)
                    for(x in row.indices)actual[y*reopenedSelection.width+x]=Color.alpha(row[x]).toByte()
                }
                assertArrayEquals("Project再読込後も選択alphaを保持",expectedAlpha,actual)
            } finally { reopenedSelection.recycle() }
        } finally {
            scenario?.close()
            source.recycle()
            generatedMask.recycle()
            original.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun repeatedAddAndSubtractTapsCommitOnceAndSurviveUndoRedoAndProjectSave()=runBlocking<Unit> {
        val (original,reference)=PhotoEditFixture.file(context)
        val source=PhotoEditFixture.bitmap()
        val originalBytes=original.readBytes()
        val initial=PhotoDocument(selectionMask=PhotoLayerMask(PhotoRegion(.1f,.1f,.3f,.5f)))
        var latest:PhotoDocument?=null
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        suspend fun alpha(mask:PhotoLayerMask):ByteArray {
            val cache=PhotoLayerMaskCache()
            val rendered=cache.bitmap(mask,source.width,source.height,source=source)
            try {
                val result=ByteArray(source.width*source.height)
                val row=IntArray(source.width)
                for(y in 0 until source.height) {
                    rendered.getPixels(row,0,source.width,0,y,source.width,1)
                    for(x in row.indices)result[y*source.width+x]=Color.alpha(row[x]).toByte()
                }
                return result
            } finally { cache.clear();rendered.recycle() }
        }
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoEditWorkspace(reference,{}, {},initialDocument=initial,onDocumentChanged={latest=it})
            } } }
            compose.onNodeWithContentDescription("領域を選択").performScrollTo().performClick()
            compose.onNodeWithTag("photo-selection-shape").performClick()
            compose.onNodeWithTag("photo-selection-magic-wand-open").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-magic-wand-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(20000) { compose.onAllNodesWithTag("photo-selection-magic-wand-progress").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("photo-selection-magic-wand-mode-add").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-selection-magic-wand-canvas").performTouchInput { click() }
            compose.waitUntil(20000) { compose.onAllNodesWithTag("photo-selection-magic-wand-progress").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("photo-selection-magic-wand-mode-subtract").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-selection-magic-wand-canvas").performTouchInput { click() }
            compose.waitUntil(20000) { compose.onAllNodesWithTag("photo-selection-magic-wand-progress").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("photo-selection-magic-wand-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-magic-wand-apply").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()
            compose.waitUntil(20000) { latest?.selectionMask?.components?.size==2 }

            val committed=requireNotNull(latest)
            val committedMask=requireNotNull(committed.selectionMask)
            val committedAlpha=alpha(committedMask)
            assertTrue("元の矩形選択を残す",(committedAlpha[100*source.width+120].toInt() and 255)>0)
            assertEquals("加算後に同じ領域を減算",0,committedAlpha[200*source.width+340].toInt() and 255)

            compose.onNodeWithContentDescription("元に戻す").assertIsEnabled().performClick()
            compose.waitUntil(10000) { latest?.selectionMask==initial.selectionMask }
            compose.onNodeWithContentDescription("やり直す").assertIsEnabled().performClick()
            compose.waitUntil(10000) { latest?.selectionMask?.components?.size==2 }

            val redone=requireNotNull(latest)
            val store=EditorProjectStore(context)
            saved=store.savePhoto(reference,redone)
            val reopened=store.load(saved!!.id).photo!!
            assertArrayEquals("Undo／Redo後の選択をProjectへ保存",committedAlpha,alpha(requireNotNull(reopened.selectionMask)))
            assertArrayEquals("元画像bytesは不変",originalBytes,original.readBytes())
        } finally {
            scenario?.close()
            source.recycle()
            original.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }
}
