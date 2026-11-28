package jp.essential.app.feature.fastedit

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.MediaFileEngine
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class PhotoJpegExportIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun originalExportPreservesBytesAndMimeInSavedFile() = runBlocking<Unit> {
        val (source, reference) = PhotoEditFixture.file(context)
        var output: File? = null
        var publishedName: String? = null
        var publishedFile: File? = null
        try {
            val originalBytes = source.readBytes()
            val copied = PhotoEditEngine(context).exportOriginal(reference)
            output = copied
            val name = MediaFileEngine(context).publishFile(copied, reference.mimeType)
            publishedName = name
            assertTrue(name.endsWith(".png"))
            val savedBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val uri = requireNotNull(context.contentResolver.query(
                    downloads,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.MIME_TYPE),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(name), null,
                )).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("image/png", cursor.getString(1))
                    ContentUris.withAppendedId(downloads, cursor.getLong(0))
                }
                requireNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
            } else {
                File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Essential/$name")
                    .also { publishedFile = it }.readBytes()
            }
            assertArrayEquals(originalBytes, savedBytes)
            assertArrayEquals(originalBytes, source.readBytes())
        } finally {
            output?.delete()
            source.delete()
            publishedFile?.delete()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) publishedName?.let { name ->
                context.contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(name))
            }
        }
    }

    @Test fun defaultPngExportRemainsPixelIdenticalToTheRenderedDocument()=runBlocking<Unit> {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val sourceBytes=sourceFile.readBytes()
        val engine=PhotoEditEngine(context)
        val source=engine.load(reference)
        val document=PhotoDocument(all=PhotoAdjustments(exposure=.12f))
        var expected:Bitmap?=null
        var actual:Bitmap?=null
        var output:File?=null
        try {
            expected=engine.render(source,document)
            output=engine.export(reference,document,null)
            assertTrue(output!!.name.endsWith(".png"))
            actual=BitmapFactory.decodeFile(output!!.absolutePath)
            assertNotNull(actual)
            assertTrue("既定PNGの全画素を維持",expected!!.sameAs(actual!!))
            assertArrayEquals("PNG出力で元ファイルを書き換えない",sourceBytes,sourceFile.readBytes())
        } finally {
            output?.delete();expected?.recycle();actual?.recycle();source.recycle();sourceFile.delete()
            engine.releaseLayerCache()
        }
    }

    @Test fun jpegQualityChangesOutputAndTransparentPixelsBecomeWhiteWithoutChangingSource()=runBlocking<Unit> {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val sourceBytes=sourceFile.readBytes()
        val engine=PhotoEditEngine(context)
        val source=engine.load(reference)
        val mask=PhotoEditFixture.mask(source.width,source.height)
        val document=PhotoDocument(removeBackground=true)
        var expected:Bitmap?=null
        var lowQuality:Bitmap?=null
        var highQuality:Bitmap?=null
        val outputs=mutableListOf<File>()
        try {
            expected=engine.render(source,document,mask)
            Canvas(expected!!).drawColor(Color.WHITE,PorterDuff.Mode.DST_OVER)

            val low=engine.export(reference,document,mask,options=PhotoExportOptions(PhotoExportFormat.Jpeg,10)).also { outputs+=it }
            val high=engine.export(reference,document,mask,options=PhotoExportOptions(PhotoExportFormat.Jpeg,100)).also { outputs+=it }
            assertTrue(low.name.endsWith(".jpg"));assertTrue(high.name.endsWith(".jpg"))
            lowQuality=BitmapFactory.decodeFile(low.absolutePath)
            highQuality=BitmapFactory.decodeFile(high.absolutePath)
            assertNotNull(lowQuality);assertNotNull(highQuality)
            assertEquals(source.width,highQuality!!.width);assertEquals(source.height,highQuality!!.height)
            val transparentArea=highQuality!!.getPixel(10,10)
            assertEquals(255,Color.alpha(transparentArea))
            assertTrue(Color.red(transparentArea)>=248 && Color.green(transparentArea)>=248 && Color.blue(transparentArea)>=248)
            assertTrue("quality 100の方がfixture画素に近い",pixelError(expected!!,highQuality!!)<pixelError(expected!!,lowQuality!!))
            assertArrayEquals("JPG出力で元ファイルを書き換えない",sourceBytes,sourceFile.readBytes())
        } finally {
            outputs.forEach { it.delete() }
            expected?.recycle();lowQuality?.recycle();highQuality?.recycle()
            mask.recycle();source.recycle();sourceFile.delete()
            engine.releaseLayerCache()
        }
    }

    @Test fun exportSheetSavesSelectedJpegQualityWithoutChangingPhotoDocument() {
        val (sourceFile,reference)=PhotoEditFixture.file(context)
        val sourceBytes=sourceFile.readBytes()
        val initial=PhotoDocument(all=PhotoAdjustments(exposure=.12f))
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        var savedUri:Uri?=null
        var savedFile:File?=null
        var savedName:String?=null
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
            compose.onNodeWithTag("photo-save-png").assertExists()
            val longSide = compose.onNodeWithTag("photo-export-size-custom").performScrollTo()
            longSide.performTextReplacement("511")
            compose.onNodeWithTag("photo-save-png").assertIsNotEnabled()
            longSide.performTextReplacement("600")
            compose.onNodeWithTag("photo-save-png").assertIsEnabled()
            compose.onAllNodesWithTag("photo-export-quality").assertCountEquals(0)
            compose.onNodeWithTag("photo-export-format-jpeg").performScrollTo().performClick()
            compose.onNodeWithTag("photo-export-quality").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it(37f) }
            compose.onNodeWithText("品質 37%").assertExists()
            compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithTag("photo-save-jpeg").performScrollTo().performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("を保存しました",substring=true).fetchSemanticsNodes().isNotEmpty() }

            val status=compose.onNodeWithText("を保存しました",substring=true).fetchSemanticsNode().config[SemanticsProperties.Text]
                .joinToString("") { it.text }
            val name=status.substringBefore(" を保存しました")
            savedName=name
            assertTrue(name.endsWith(".jpg"))
            if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) {
                context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.MediaColumns._ID,MediaStore.MediaColumns.MIME_TYPE,MediaStore.MediaColumns.RELATIVE_PATH),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",arrayOf(name),null)?.use { cursor ->
                    assertTrue("MediaStore JPG row exists",cursor.moveToFirst())
                    assertEquals("image/jpeg",cursor.getString(1))
                    assertTrue(requireNotNull(cursor.getString(2)).startsWith("${Environment.DIRECTORY_DOWNLOADS}/Essential"))
                    savedUri=ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cursor.getLong(0))
                } ?: fail("MediaStore query returned null")
            } else {
                savedFile=File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),"Essential/$name")
                assertTrue(savedFile!!.isFile)
            }
            val decoded=if(savedUri!=null) {
                requireNotNull(context.contentResolver.openInputStream(savedUri!!)).use { BitmapFactory.decodeStream(it) }
            } else BitmapFactory.decodeFile(savedFile!!.absolutePath)
            assertNotNull(decoded)
            try {
                assertEquals(600,decoded!!.width)
                assertEquals(394,decoded.height)
            } finally {
                decoded?.recycle()
            }
            compose.runOnIdle { assertEquals("export sheet does not edit the document",initial,latest) }
            assertArrayEquals("JPG export preserves source file",sourceBytes,sourceFile.readBytes())
        } finally {
            scenario?.close()
            savedUri?.let { context.contentResolver.delete(it,null,null) }
            if(savedUri==null && Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q) savedName?.let { name ->
                context.contentResolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?",arrayOf(name))
            }
            savedFile?.delete()
            sourceFile.delete()
        }
    }

    private fun pixelError(expected:Bitmap,actual:Bitmap):Long {
        var error=0L
        for(y in 0 until expected.height) for(x in 0 until expected.width) {
            val first=expected.getPixel(x,y);val second=actual.getPixel(x,y)
            error+=abs(Color.red(first)-Color.red(second))+abs(Color.green(first)-Color.green(second))+abs(Color.blue(first)-Color.blue(second))
        }
        return error
    }
}
