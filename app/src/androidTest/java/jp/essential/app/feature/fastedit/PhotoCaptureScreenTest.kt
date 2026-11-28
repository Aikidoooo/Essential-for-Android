package jp.essential.app.feature.fastedit

import android.Manifest
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.exifinterface.media.ExifInterface
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoCaptureScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun capturedPhotoOpensPhotoEditor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val grant = instrumentation.uiAutomation.executeShellCommand("pm grant $packageName ${Manifest.permission.CAMERA}")
        ParcelFileDescriptor.AutoCloseInputStream(grant).use { it.readBytes() }

        val cache = instrumentation.targetContext.cacheDir
        val previousCaptures = photoCaptureFixtures(cache).toSet()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FastEditScreen(onBack = {})
                    }
                }
            }

            compose.onNodeWithTag("photo-camera-entry").assertIsDisplayed().performClick()
            compose.waitUntil(20_000) {
                runCatching { compose.onNodeWithTag("photo-camera-capture").assertIsEnabled() }.isSuccess
            }
            val proMode = compose.onNodeWithTag("photo-camera-mode-pro")
            val manualSensorSupported = runCatching { proMode.assertIsEnabled(); true }.getOrDefault(false)
            var expectedIso: Int? = null
            if (manualSensorSupported) {
                proMode.performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("photo-camera-manual-controls").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("photo-camera-iso").performScrollTo().performTouchInput {
                    click(Offset(width * .7f, center.y))
                }
                expectedIso = compose.onNodeWithTag("photo-camera-iso-value")
                    .fetchSemanticsNode().config[SemanticsProperties.Text].single().text.toInt()
            } else {
                proMode.assertIsNotEnabled()
                assertTrue(
                    proMode.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
                        .any { it.contains("手動撮影に非対応") },
                )
            }
            compose.waitUntil(20_000) {
                runCatching { compose.onNodeWithTag("photo-camera-capture").assertIsEnabled() }.isSuccess
            }
            compose.onNodeWithTag("photo-camera-capture").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("photo-edit-workspace").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty()
            }
            val capturedFile = photoCaptureFixtures(cache).filter { it !in previousCaptures && it.extension == "jpg" }.singleOrNull()
            assertNotNull("撮影JPEGがPhoto Editへ渡される", capturedFile)
            val exif = ExifInterface(capturedFile!!)
            val capturedIso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1)
            expectedIso?.let { assertEquals("Proで指定したISOが撮影JPEGのEXIFへ記録される", it, capturedIso) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(capturedFile.absolutePath, bounds)
            assertTrue("撮影JPEGの寸法が読み取れる", bounds.outWidth > 0 && bounds.outHeight > 0)
        } finally {
            scenario.close()
            photoCaptureFixtures(cache).filterNot(previousCaptures::contains).forEach { it.delete() }
        }
    }

    @Test fun hdrModeCapturesBracketedPhotoIntoPhotoEditor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        val grant = instrumentation.uiAutomation.executeShellCommand("pm grant $packageName ${Manifest.permission.CAMERA}")
        ParcelFileDescriptor.AutoCloseInputStream(grant).use { it.readBytes() }

        val cache = instrumentation.targetContext.cacheDir
        val previousCaptures = photoCaptureFixtures(cache).toSet()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FastEditScreen(onBack = {})
                    }
                }
            }

            compose.onNodeWithTag("photo-camera-entry").assertIsDisplayed().performClick()
            compose.waitUntil(20_000) {
                runCatching { compose.onNodeWithTag("photo-camera-capture").assertIsEnabled() }.isSuccess
            }
            val hdrMode = compose.onNodeWithTag("photo-camera-mode-hdr")
            hdrMode.assertIsDisplayed()
            val hdrSupported = runCatching { hdrMode.assertIsEnabled(); true }.getOrDefault(false)
            assertTrue("HDR撮影分岐を実行する（非対応フォールバックでのすり抜けを禁止）", hdrSupported)
            hdrMode.performClick()
            hdrMode.assertIsSelected()
            compose.onNodeWithTag("photo-camera-capture").performClick()
            compose.waitUntil(45_000) {
                compose.onAllNodesWithTag("photo-edit-workspace").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty()
            }
            val capturedFile = photoCaptureFixtures(cache).filter { it !in previousCaptures && it.extension == "jpg" }.singleOrNull()
            assertNotNull("HDR合成JPEGがPhoto Editへ渡される", capturedFile)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(capturedFile!!.absolutePath, bounds)
            assertTrue("HDR合成JPEGの寸法が読み取れる", bounds.outWidth > 0 && bounds.outHeight > 0)
            val dngFile = java.io.File(capturedFile.parentFile, capturedFile.nameWithoutExtension + ".dng")
            assertTrue("32-bit float Linear DNGが同時保存される", dngFile.isFile && dngFile.length() > 16)
            val decodedDng = decodeLinearRgbFrom32BitDng(dngFile.readBytes())
            assertNotNull("32-bit Linear DNGが正しく復号できる", decodedDng)
            assertEquals(bounds.outWidth, decodedDng!!.first)
            assertEquals(bounds.outHeight, decodedDng.second)
            // PhotoEditEngine.load で32-bit Linear DNGを再読込できることを検証
            val reloadedBitmap = kotlinx.coroutines.runBlocking {
                PhotoEditEngine(instrumentation.targetContext).load(
                    jp.essential.app.feature.files.ReferencedFile(
                        uri = android.net.Uri.fromFile(dngFile),
                        name = dngFile.name,
                        mimeType = "image/x-adobe-dng",
                        type = jp.essential.app.feature.files.ReferencedMediaType.Image,
                        sizeBytes = dngFile.length(),
                        widthPixels = bounds.outWidth,
                        heightPixels = bounds.outHeight,
                    ),
                    edge = 512,
                )
            }
            assertTrue("32-bit DNGをPhotoEditEngineで再読込できる", reloadedBitmap.width > 0 && reloadedBitmap.height > 0)
            reloadedBitmap.recycle()
            // HDRシートに32-bit DNG保存・共有導線が表示され、保存が動作することを検証
            compose.onNodeWithTag("photo-hdr-open").performScrollTo().performClick()
            compose.onNodeWithTag("photo-hdr-save-dng").assertIsDisplayed().performClick()
            compose.onNodeWithTag("photo-hdr-share-dng").assertIsDisplayed()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("保存しました", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            val chooser = java.util.concurrent.atomic.AtomicReference<android.content.Intent>()
            val monitor = object : android.app.Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: android.content.Intent): android.app.Instrumentation.ActivityResult? {
                    if (intent.action != android.content.Intent.ACTION_CHOOSER) return null
                    chooser.set(intent)
                    return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
                }
            }
            instrumentation.addMonitor(monitor)
            try {
                compose.onNodeWithTag("photo-hdr-share-dng").performClick()
                compose.waitUntil(15_000) { chooser.get() != null }
                val send = requireNotNull(chooser.get().getParcelableExtra(
                    android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java,
                ))
                val uri = requireNotNull(send.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
                assertEquals(android.content.Intent.ACTION_SEND, send.action)
                assertEquals("image/x-adobe-dng", send.type)
                assertEquals(uri, send.clipData?.getItemAt(0)?.uri)
                assertTrue(send.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                val resolver = instrumentation.targetContext.contentResolver
                val shared = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
                assertTrue("共有DNGは撮影時のDNGと全バイト一致", dngFile.readBytes().contentEquals(shared))
                val name = uri.lastPathSegment
                if (name != null) java.io.File(cache, "photo-edit-share/$name").delete()
            } finally {
                instrumentation.removeMonitor(monitor)
            }
        } finally {
            scenario.close()
            photoCaptureFixtures(cache).filterNot(previousCaptures::contains).forEach { it.delete() }
        }
    }
    private fun photoCaptureFixtures(cache: java.io.File): List<java.io.File> =
        cache.listFiles().orEmpty().filter {
            it.isFile && it.name.startsWith("photo-capture-") && it.extension in setOf("jpg", "dng")
        }
}
