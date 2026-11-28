package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.core.content.FileProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.MediaFileEngine
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoNewDocumentIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun homePhotosAndFilesStaySeparateAndPickedPhotoOpensAsBaseCanvas() {
        var photoRequest: PickVisualMediaRequest? = null
        var photoResult: ((Uri?) -> Unit)? = null
        var fileTypes: Array<String>? = null
        var fileResult: ((Uri?) -> Unit)? = null
        val (source, _) = PhotoEditFixture.file(context)
        val shareDirectory = File(context.cacheDir, "photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val pickerSource = File(shareDirectory, "new-document-${System.nanoTime()}.png")
        source.copyTo(pickerSource)
        val pickedUri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", pickerSource)
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            val launchedScenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            scenario = launchedScenario
            launchedScenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FastEditScreenForPickerTest(
                            onBack = {},
                            overrides = FastEditPickerLaunchOverrides(
                                photos = { request, complete -> photoRequest = request; photoResult = complete },
                                files = { types, complete -> fileTypes = types; fileResult = complete },
                            ),
                        )
                    }
                }
            }

            compose.onNodeWithTag("fastedit-create-photo").assertIsDisplayed().performClick()
            compose.runOnIdle {
                assertNotNull(photoRequest)
                assertEquals(ActivityResultContracts.PickVisualMedia.ImageOnly, photoRequest?.mediaType)
                assertNotNull(photoResult)
                assertNull(fileTypes)
            }
            photoResult?.invoke(null)
            compose.waitForIdle()
            compose.onNodeWithTag("fastedit-import-file").assertIsDisplayed()
            compose.onAllNodesWithTag("photo-edit-workspace").assertCountEquals(0)

            compose.onNodeWithTag("fastedit-import-file").performClick()
            compose.runOnIdle {
                assertArrayEquals(arrayOf("video/*", "audio/*", "image/*"), fileTypes)
                assertNotNull(fileResult)
            }
            compose.onAllNodesWithTag("photo-edit-workspace").assertCountEquals(0)

            compose.onNodeWithTag("fastedit-create-photo").performClick()
            compose.runOnIdle { assertNotNull(photoResult) }
            photoResult?.invoke(pickedUri)
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-edit-workspace").assertIsDisplayed()
            compose.onNodeWithTag("photo-canvas").assertIsDisplayed()
            compose.onNodeWithContentDescription("レイヤー").performScrollTo().performClick()
            compose.onNodeWithTag("photo-add-image-layer").assertIsDisplayed()
            compose.onAllNodesWithTag("photo-layer-list").assertCountEquals(0)
        } finally {
            scenario?.close()
            source.delete()
            pickerSource.delete()
        }
    }

    @Test fun pickedPhotoSavesAsBaseAndStillRendersAfterOriginalRemoval() = runBlocking<Unit> {
        assertNull(resolvePickedPhotoForNewDocument(null) { error("キャンセル時に選択画像を読んではいけません") })
        val (source, _) = PhotoEditFixture.file(context)
        val shareDirectory = File(context.cacheDir, "photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val pickerSource = File(shareDirectory, "new-document-project-${System.nanoTime()}.png")
        source.copyTo(pickerSource)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", pickerSource)
        val selected = requireNotNull(resolvePickedPhotoForNewDocument(uri) { MediaFileEngine(context).inspect(it) })
        val store = EditorProjectStore(context)
        val engine = PhotoEditEngine(context)
        val bitmaps = mutableListOf<Bitmap>()
        var projectDirectory: File? = null
        var exported: File? = null
        try {
            val entry = store.savePhoto(selected, PhotoDocument())
            projectDirectory = File(context.filesDir, "fast-edit-projects/${entry.id}")
            val loaded = store.load(entry.id)
            val document = requireNotNull(loaded.photo)
            assertTrue(document.imageLayers.isEmpty())

            source.delete()
            pickerSource.delete()
            val sourceBitmap = engine.load(loaded.file).also { bitmaps += it }
            val rendered = engine.render(sourceBitmap, document).also { bitmaps += it }
            exported = engine.export(loaded.file, document, null)
            val png = requireNotNull(BitmapFactory.decodeFile(exported!!.absolutePath)).also { bitmaps += it }
            assertTrue(rendered.sameAs(png))
        } finally {
            engine.releaseLayerCache()
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
            exported?.delete()
            projectDirectory?.deleteRecursively()
            source.delete()
            pickerSource.delete()
        }
    }
}
