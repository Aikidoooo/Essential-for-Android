package jp.essential.app.feature.fastedit

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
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

class PhotoExportWatermarkIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun watermarkChangesOnlyStillExportCopiesForPngAndJpeg()=runBlocking<Unit> {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val sourceBytes=sourceFile.readBytes()
        val engine=PhotoEditEngine(context)
        val source=engine.load(reference)
        val document=PhotoDocument(all=PhotoAdjustments(exposure=.12f))
        val baseline=engine.render(source,document)
        val outputs=mutableListOf<File>()
        val decoded=mutableListOf<Bitmap>()
        try {
            val plain=engine.export(reference,document,null).also { outputs+=it }
            val transparent=engine.export(reference,document,null,options=PhotoExportOptions(watermark=
                PhotoExportWatermark("Essential",PhotoWatermarkPlacement.TopRight,0))).also { outputs+=it }
            val png=engine.export(reference,document,null,options=PhotoExportOptions(watermark=
                PhotoExportWatermark("Essential",PhotoWatermarkPlacement.TopRight,100))).also { outputs+=it }
            val jpeg=engine.export(reference,document,null,options=PhotoExportOptions(PhotoExportFormat.Jpeg,100,
                PhotoExportWatermark("Essential",PhotoWatermarkPlacement.TopRight,100))).also { outputs+=it }
            val plainBitmap=BitmapFactory.decodeFile(plain.absolutePath)!!.also { decoded+=it }
            val transparentBitmap=BitmapFactory.decodeFile(transparent.absolutePath)!!.also { decoded+=it }
            val pngBitmap=BitmapFactory.decodeFile(png.absolutePath)!!.also { decoded+=it }
            val jpegBitmap=BitmapFactory.decodeFile(jpeg.absolutePath)!!.also { decoded+=it }

            assertTrue("既定PNGはdocument renderと一致",baseline.sameAs(plainBitmap))
            assertTrue("透過率0%は既定PNGと一致",plainBitmap.sameAs(transparentBitmap))
            val pngBounds=requireNotNull(changedBounds(plainBitmap,pngBitmap)) { "PNGへ透かしが描画されていません" }
            assertTrue("右上の配置",centerX(pngBounds)>pngBitmap.width/2 && centerY(pngBounds)<pngBitmap.height/2)
            assertTrue(jpeg.name.endsWith(".jpg"))
            assertEquals(source.width,jpegBitmap.width);assertEquals(source.height,jpegBitmap.height)
            assertTrue("JPGの右上に明るい透かし画素",brightPixelCount(jpegBitmap,android.graphics.Rect(jpegBitmap.width/2,0,jpegBitmap.width,jpegBitmap.height/2))>0)

            PhotoWatermarkPlacement.entries.forEach { placement ->
                val marked=photoApplyExportWatermark(baseline,PhotoExportWatermark("Essential",placement,100))
                try {
                    val bounds=requireNotNull(changedBounds(baseline,marked)) { "${placement.label}に画素差がありません" }
                    assertTrue("${placement.label}の横位置",when(placement.horizontal) {
                        0f -> centerX(bounds)<marked.width/2
                        1f -> centerX(bounds)>marked.width/2
                        else -> kotlin.math.abs(centerX(bounds)-marked.width/2)<marked.width/4
                    })
                    assertTrue("${placement.label}の縦位置",when(placement.vertical) {
                        0f -> centerY(bounds)<marked.height/2
                        1f -> centerY(bounds)>marked.height/2
                        else -> kotlin.math.abs(centerY(bounds)-marked.height/2)<marked.height/4
                    })
                } finally { marked.recycle() }
            }
            assertEquals("PhotoDocumentは不変",PhotoDocument(all=PhotoAdjustments(exposure=.12f)),document)
            val after=engine.render(source,document)
            try { assertTrue("通常canvas renderはexport watermarkの影響を受けない",baseline.sameAs(after)) } finally { after.recycle() }
            assertArrayEquals("元画像は不変",sourceBytes,sourceFile.readBytes())
        } finally {
            outputs.forEach { it.delete() };decoded.forEach { it.recycle() }
            baseline.recycle();source.recycle();sourceFile.delete();engine.releaseLayerCache()
        }
    }

    @Test fun exportSheetAppliesSelectedWatermarkWithoutChangingDocumentOrHistory()=runBlocking<Unit> {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val sourceBytes=sourceFile.readBytes()
        val initial=PhotoDocument(all=PhotoAdjustments(exposure=.12f))
        val engine=PhotoEditEngine(context)
        val loaded=engine.load(reference)
        val expected=engine.render(loaded,initial)
        loaded.recycle()
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        var savedUri:Uri?=null
        var savedFile:File?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(reference,{},{},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
                    runCatching { it.config[SemanticsProperties.StateDescription]=="表示中" }.getOrDefault(false)
                }
            }
            compose.onNodeWithContentDescription("書き出し").performClick()
            compose.onNodeWithTag("photo-save-png").assertIsDisplayed()
            compose.onNodeWithTag("photo-export-watermark-enabled").performClick()
            compose.onNodeWithTag("photo-save-png").performScrollTo().performClick()
            compose.onNodeWithText("透かし文字を入力してください").assertExists()
            compose.onNodeWithTag("photo-export-watermark-text").performTextInput("Essential")
            compose.onNodeWithTag("photo-export-watermark-position-topleft").performScrollTo().performClick()
            compose.onNodeWithTag("photo-export-watermark-opacity").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(100f) }
            compose.onNodeWithText("不透明度 100%").assertExists()
            compose.runOnIdle { assertEquals("Documentは不変",initial,latest) }
            compose.onNodeWithTag("photo-save-png").performScrollTo().performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("を保存しました",substring=true).fetchSemanticsNodes().isNotEmpty() }

            val status=compose.onNodeWithText("を保存しました",substring=true).fetchSemanticsNode().config[SemanticsProperties.Text]
                .joinToString("") { it.text }
            val name=status.substringBefore(" を保存しました")
            assertTrue(name.endsWith(".png"))
            if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) {
                context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.MIME_TYPE),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",arrayOf(name),null)?.use { cursor ->
                    assertTrue("MediaStore PNG row exists",cursor.moveToFirst())
                    assertEquals("image/png",cursor.getString(1))
                    savedUri=ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cursor.getLong(0))
                } ?: fail("MediaStore query returned null")
            } else {
                savedFile=File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),"Essential/$name")
                assertTrue(savedFile!!.isFile)
            }
            val actual=if(savedUri!=null) {
                requireNotNull(context.contentResolver.openInputStream(savedUri!!)).use { BitmapFactory.decodeStream(it) }
            } else BitmapFactory.decodeFile(savedFile!!.absolutePath)
            assertNotNull(actual)
            try {
                val bounds=requireNotNull(changedBounds(expected,actual!!)) { "左上へ出力透かしを適用" }
                assertTrue("左上の配置",centerX(bounds)<actual.width/2 && centerY(bounds)<actual.height/2)
                compose.runOnIdle { assertEquals("保存後もDocumentとUndo状態は変わらない",initial,latest) }
                assertArrayEquals("元画像は不変",sourceBytes,sourceFile.readBytes())
            } finally { actual!!.recycle() }
        } finally {
            savedUri?.let { context.contentResolver.delete(it,null,null) }
            savedFile?.delete();expected.recycle();sourceFile.delete();engine.releaseLayerCache();scenario?.close()
        }
    }

    private fun centerX(bounds:IntArray)=(bounds[0]+bounds[2])/2
    private fun centerY(bounds:IntArray)=(bounds[1]+bounds[3])/2

    /** 差がある画素の外接矩形をleft,top,right,bottomで返す。差がなければnull。 */
    private fun changedBounds(first:Bitmap,second:Bitmap):IntArray? {
        assertEquals(first.width,second.width);assertEquals(first.height,second.height)
        var left=first.width;var top=first.height;var right=-1;var bottom=-1
        val firstRow=IntArray(first.width);val secondRow=IntArray(second.width)
        for(y in 0 until first.height) {
            first.getPixels(firstRow,0,first.width,0,y,first.width,1)
            second.getPixels(secondRow,0,second.width,0,y,second.width,1)
            for(x in firstRow.indices)if(firstRow[x]!=secondRow[x]) {
                left=minOf(left,x);top=minOf(top,y);right=maxOf(right,x);bottom=maxOf(bottom,y)
            }
        }
        return if(right<left || bottom<top)null else intArrayOf(left,top,right+1,bottom+1)
    }

    private fun brightPixelCount(bitmap:Bitmap,area:android.graphics.Rect):Int {
        val row=IntArray(bitmap.width)
        var count=0
        for(y in area.top until area.bottom) {
            bitmap.getPixels(row,0,bitmap.width,0,y,bitmap.width,1)
            for(x in area.left until area.right)if(android.graphics.Color.red(row[x])>180 && android.graphics.Color.green(row[x])>180 && android.graphics.Color.blue(row[x])>180)count++
        }
        return count
    }
}
