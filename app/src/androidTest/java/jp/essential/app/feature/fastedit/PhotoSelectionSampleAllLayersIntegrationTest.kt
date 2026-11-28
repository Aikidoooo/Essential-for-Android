package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class PhotoSelectionSampleAllLayersIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    private fun alpha(mask:PhotoLayerMask):ByteArray {
        val bitmap=requireNotNull(mask.rasterAlpha).decode()
        try {
            val result=ByteArray(bitmap.width*bitmap.height)
            val row=IntArray(bitmap.width)
            for(y in 0 until bitmap.height) {
                bitmap.getPixels(row,0,bitmap.width,0,y,bitmap.width,1)
                for(x in row.indices)result[y*bitmap.width+x]=Color.alpha(row[x]).toByte()
            }
            return result
        } finally { bitmap.recycle() }
    }

    @Test fun magicWandSamplesVisibleCompositeAndPersistsSelection()=runBlocking<Unit> {
        val (original,reference)=PhotoEditFixture.file(context)
        val source=PhotoEditFixture.bitmap()
        val subjectMask=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val overlay=File(context.cacheDir,"photo-sample-all-layers-${UUID.randomUUID()}.png")
        val overlayBitmap=Bitmap.createBitmap(640,420,Bitmap.Config.ARGB_8888)
        Canvas(overlayBitmap).drawRect(280f,160f,360f,240f,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.RED })
        overlay.outputStream().use { check(overlayBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        overlayBitmap.recycle()
        val overlayBytes=overlay.readBytes()
        val overlayReference=ReferencedFile(Uri.fromFile(overlay),overlay.name,"image/png",ReferencedMediaType.Image,
            overlay.length(),widthPixels=640,heightPixels=420)
        val initial=PhotoDocument(removeBackground=true,cutoutCaptured=true,
            imageLayers=listOf(PhotoImageLayer(overlayReference,id="selection-sample",scale=1f)),
            layerOrder=listOf("image:selection-sample"))
        val originalBytes=original.readBytes()
        var selected:PhotoLayerMask?=null
        var scenario:ActivityScenario<MainActivity>?=null
        var saved:EditorProjectEntry?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,initial,subjectMask,{}, {},{selected=it})
            } } }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-sheet").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-sample-all-layers").assertIsNotSelected().performClick().assertIsSelected()
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-sample-all-layers-progress").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("photo-selection-sample-all-layers-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-magic-wand-open").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-magic-wand-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-magic-wand-canvas").performTouchInput { click(Offset(width*.5f,height*.5f)) }
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-magic-wand-preview").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("photo-selection-magic-wand-progress").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("photo-selection-magic-wand-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-magic-wand-apply").assertIsEnabled().performClick()
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()
            compose.waitUntil(10000) { selected!=null }

            val compositeMask=requireNotNull(selected)
            val compositeSelection=alpha(compositeMask)
            assertTrue("上レイヤーの赤領域を選択",(compositeSelection[180*640+300].toInt() and 255)>0)
            assertEquals("合成画像で隠れていた下層色は含めない",0,compositeSelection[200*640+250].toInt() and 255)

            val store=EditorProjectStore(context)
            saved=store.savePhoto(reference,initial.copy(selection=null,selectionMask=compositeMask),subjectMask)
            val reopened=store.load(saved!!.id).photo!!
            assertArrayEquals("Project再読込後の選択全alpha",compositeSelection,alpha(requireNotNull(reopened.selectionMask)))
            assertArrayEquals("元素材bytesを変更しない",originalBytes,original.readBytes())
            assertArrayEquals("選択元レイヤーbytesを変更しない",overlayBytes,overlay.readBytes())
        } finally {
            scenario?.close()
            subjectMask.recycle()
            source.recycle()
            original.delete()
            overlay.delete()
            saved?.let { File(context.filesDir,"fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun subjectSelectionReceivesVisibleCompositeWhenSampleAllLayersEnabled()=runBlocking<Unit> {
        val (original,_)=PhotoEditFixture.file(context)
        val source=PhotoEditFixture.bitmap()
        val overlay=File(context.cacheDir,"photo-subject-sample-all-layers-${UUID.randomUUID()}.png")
        val overlayBitmap=Bitmap.createBitmap(640,420,Bitmap.Config.ARGB_8888)
        Canvas(overlayBitmap).drawRect(280f,160f,360f,240f,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.RED })
        overlay.outputStream().use { check(overlayBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        overlayBitmap.recycle()
        val overlayReference=ReferencedFile(Uri.fromFile(overlay),overlay.name,"image/png",ReferencedMediaType.Image,
            overlay.length(),widthPixels=640,heightPixels=420)
        val initial=PhotoDocument(imageLayers=listOf(PhotoImageLayer(overlayReference,id="selection-subject-sample",scale=1f)),
            layerOrder=listOf("image:selection-subject-sample"))
        val generatedMask=PhotoEditFixture.mask(source.width,source.height)
        val observedCenter=AtomicInteger(0)
        var selected:PhotoLayerMask?=null
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                PhotoSelectionSheet(source,initial,null,{}, {},{selected=it},subjectMaskProvider={ composite ->
                    assertEquals(source.width,composite.width)
                    assertEquals(source.height,composite.height)
                    observedCenter.set(composite.getPixel(300,180))
                    generatedMask
                })
            } } }
            compose.waitUntil(10000) { compose.onAllNodesWithTag("photo-selection-sheet").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-selection-sample-all-layers").performClick().assertIsSelected()
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-sample-all-layers-progress").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("photo-selection-sample-all-layers-error").assertDoesNotExist()
            compose.onNodeWithTag("photo-selection-subject-open").assertIsEnabled().performClick()
            compose.waitUntil(20000) {
                compose.onAllNodesWithTag("photo-selection-subject-progress").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("photo-selection-subject-error").assertDoesNotExist()
            assertEquals("被写体providerへ上レイヤー込みの画素を渡す",Color.RED,observedCenter.get())
            compose.onNodeWithTag("photo-selection-apply").assertIsEnabled().performClick()
            compose.waitUntil(10000) { selected!=null }

            val selectedAlpha=alpha(requireNotNull(selected))
            assertTrue("providerのmask領域を選択",(selectedAlpha[180*640+300].toInt() and 255)>0)
            assertEquals("providerのmask外は未選択",0,selectedAlpha[100*640+100].toInt() and 255)
        } finally {
            scenario?.close()
            source.recycle()
            generatedMask.recycle()
            original.delete()
            overlay.delete()
        }
    }
}
