package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.exifinterface.media.ExifInterface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoInfoIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun assertInputValue(tag: String, value: String) {
        compose.onNodeWithTag(tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value)))
    }

    private fun jpegWithMetadata(): Pair<File, ReferencedFile> {
        val output = File(context.cacheDir, "photo-info-${System.nanoTime()}.jpg")
        val bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        try {
            output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 96, it)) }
        } finally { bitmap.recycle() }
        ExifInterface(output).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:05:09 12:34:56")
            setAttribute(ExifInterface.TAG_MAKE, "Canon")
            setAttribute(ExifInterface.TAG_MODEL, "EOS R")
            setAttribute(ExifInterface.TAG_LENS_MODEL, "RF 35mm F1.8 MACRO IS STM")
            setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "35/1")
            setAttribute(ExifInterface.TAG_EXPOSURE_TIME, "1/125")
            setAttribute(ExifInterface.TAG_F_NUMBER, "14/5")
            setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "400")
            setLatLong(35.6895, 139.6917)
            saveAttributes()
        }
        return output to ReferencedFile(Uri.fromFile(output), output.name, "image/jpeg", ReferencedMediaType.Image, output.length(), widthPixels = 640, heightPixels = 360)
    }

    @Test fun displaysFileAndExifInformationWithoutChangingTheSource() = runBlocking<Unit> {
        val (source, file) = jpegWithMetadata()
        val originalBytes = source.readBytes()
        val details = PhotoInfoReader.read(context, file, 640, 360)
        assertEquals(source.name, details.fileName)
        assertEquals("image/jpeg", details.mimeType)
        assertEquals(source.length(), details.sizeBytes)
        assertEquals("2025-05-09 12:34:56", details.captureDate)
        assertEquals("Canon EOS R", details.camera)
        assertEquals("RF 35mm F1.8 MACRO IS STM", details.lens)
        assertEquals("35 mm", details.focalLength)
        assertEquals("1/125 秒", details.exposureTime)
        assertEquals("f/2.8", details.aperture)
        assertEquals("ISO 400", details.iso)
        assertEquals("35.68950°, 139.69170°", details.location)

        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { PhotoEditWorkspace(file, {}, {}) }
            } }
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("写真情報").performClick()
            compose.onNodeWithTag("photo-info-camera").performScrollTo().assertIsDisplayed().assertTextEquals("Canon EOS R")
            compose.onNodeWithTag("photo-info-file").performScrollTo().assertTextEquals(source.name)
            compose.onNodeWithTag("photo-info-dimensions").performScrollTo().assertTextEquals("640 × 360 px")
            compose.onNodeWithTag("photo-info-date").performScrollTo().assertTextEquals("2025-05-09 12:34:56")
            compose.onNodeWithTag("photo-info-lens").performScrollTo().assertTextEquals("RF 35mm F1.8 MACRO IS STM")
            compose.onNodeWithTag("photo-info-focal-length").performScrollTo().assertTextEquals("35 mm")
            compose.onNodeWithTag("photo-info-exposure").performScrollTo().assertTextEquals("1/125 秒")
            compose.onNodeWithTag("photo-info-aperture").performScrollTo().assertTextEquals("f/2.8")
            compose.onNodeWithTag("photo-info-iso").performScrollTo().assertTextEquals("ISO 400")
            compose.onNodeWithTag("photo-info-location").performScrollTo().assertTextEquals("35.68950°, 139.69170°")
            compose.onNodeWithTag("photo-info-cancel").performClick()
            compose.onNodeWithContentDescription("写真情報").performClick()
            compose.onNodeWithTag("photo-metadata-title").performScrollTo().performTextInput("破棄する")
            compose.onNodeWithTag("photo-info-cancel").performClick()
            compose.onNodeWithContentDescription("写真情報").performClick()
            compose.onNodeWithTag("photo-metadata-title").performScrollTo()
            assertInputValue("photo-metadata-title", "")
            compose.onNodeWithTag("photo-rating-4").performScrollTo().performClick()
            compose.onNodeWithTag("photo-rating-4").assertIsSelected()
            compose.onNodeWithTag("photo-flag-rejected").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("photo-flag-picked").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("photo-metadata-title").performScrollTo().performTextInput("街 <夜>")
            compose.onNodeWithTag("photo-metadata-caption").performScrollTo().performTextInput("夕暮れ\n保存確認")
            compose.onNodeWithTag("photo-metadata-copyright").performScrollTo().performTextInput("© Essential")
            compose.onNodeWithTag("photo-metadata-keywords").performScrollTo().performTextInput("東京\n夜景")
            compose.onNodeWithTag("photo-info-apply").performClick()
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.onNodeWithContentDescription("写真情報").performClick()
            compose.onNodeWithTag("photo-rating-0").performScrollTo().assertIsSelected()
            compose.onNodeWithTag("photo-flag-unflagged").performScrollTo().assertIsSelected()
            compose.onNodeWithTag("photo-metadata-title").performScrollTo()
            assertInputValue("photo-metadata-title", "")
            compose.onNodeWithTag("photo-info-cancel").performClick()
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.onNodeWithContentDescription("写真情報").performClick()
            compose.onNodeWithTag("photo-metadata-title").performScrollTo()
            assertInputValue("photo-metadata-title", "街 <夜>")
            compose.onNodeWithTag("photo-metadata-caption").performScrollTo()
            assertInputValue("photo-metadata-caption", "夕暮れ\n保存確認")
            compose.onNodeWithTag("photo-metadata-copyright").performScrollTo()
            assertInputValue("photo-metadata-copyright", "© Essential")
            compose.onNodeWithTag("photo-metadata-keywords").performScrollTo()
            assertInputValue("photo-metadata-keywords", "東京\n夜景")
            compose.onNodeWithTag("photo-flag-picked").assertIsSelected()
            compose.onNodeWithTag("photo-rating-4").assertIsSelected()
            compose.onNodeWithTag("photo-info-cancel").performClick()
            assertArrayEquals("情報表示は元JPEGのbytesを変更しない", originalBytes, source.readBytes())
        } finally {
            scenario.close()
            source.delete()
        }
    }

    @Test fun missingExifKeepsBasicFileInformationAndHidesEmptyFields() = runBlocking<Unit> {
        val (source, file) = PhotoEditFixture.file(context)
        try {
            val details = PhotoInfoReader.read(context, file, 640, 420)
            assertEquals(source.name, details.fileName)
            assertEquals("image/png", details.mimeType)
            assertEquals(640, details.widthPixels)
            assertEquals(420, details.heightPixels)
            assertEquals(source.length(), details.sizeBytes)
            assertNull(details.captureDate)
            assertNull(details.camera)
            assertNull(details.lens)
            assertNull(details.location)
            assertNull(details.metadata)
        } finally { source.delete() }
    }

    @Test fun editedMetadataIsWrittenToPngXmpWithoutChangingImagePixelsOrSource() = runBlocking<Unit> {
        val (source, file) = PhotoEditFixture.file(context)
        val originalBytes = source.readBytes()
        val engine = PhotoEditEngine(context)
        val metadata = PhotoMetadata("東京 <夜>&", "夕暮れ\n保存確認", "© Essential 2026", listOf("東京", "夜景"))
        var output: File? = null
        try {
            val document = PhotoDocument(metadata = metadata)
            val sourceBitmap = engine.load(file)
            val expected = engine.render(sourceBitmap, document, null)
            output = engine.export(file, document, null)
            val packet = PhotoMetadataXmp.readPngPacket(output)
            org.junit.Assert.assertNotNull("PNG XMP chunkがありません", packet)
            assertEquals(metadata, PhotoMetadataXmp.parse(packet))
            val actual = BitmapFactory.decodeFile(output.absolutePath) ?: error("書き出しPNGを開けません")
            assertTrue("XMP付与後もPNG画像は同一", expected.sameAs(actual))
            val exportedFile = ReferencedFile(Uri.fromFile(output), output.name, "image/png", ReferencedMediaType.Image,
                output.length(), widthPixels = actual.width, heightPixels = actual.height)
            assertEquals("写真情報パネルがPNG XMPを再読込できる", metadata,
                PhotoInfoReader.read(context, exportedFile, actual.width, actual.height).metadata)
            assertArrayEquals("書き出しは元画像bytesを変更しない", originalBytes, source.readBytes())
            actual.recycle(); expected.recycle(); sourceBitmap.recycle()
        } finally {
            engine.releaseLayerCache()
            output?.delete()
            source.delete()
        }
    }
}
