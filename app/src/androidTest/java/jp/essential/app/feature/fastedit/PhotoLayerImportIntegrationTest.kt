package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.core.content.FileProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.*
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoLayerImportIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun cancelledPhotoSelectionLeavesDocumentUntouched() = runBlocking<Unit> {
        val initial = PhotoDocument(strokes=listOf(PhotoStroke(listOf(PhotoPoint(.5f,.5f)),.08f,Color.RED)))
        val result = appendPickedPhotoLayer(initial, null) { error("キャンセル時に素材を確認してはいけません") }
        assertSame(initial, result)
    }

    @Test fun nonImagesAndProjectsAtTheLayerLimitAreRejected() = runBlocking<Unit> {
        val uri = Uri.parse("content://photo-picker/item")
        val video = ReferencedFile(uri,"clip.mp4","video/mp4",ReferencedMediaType.Video,1L)
        try {
            appendPickedPhotoLayer(PhotoDocument(),uri) { video }
            fail("動画を画像レイヤーへ追加できてはいけません")
        } catch (_: IllegalArgumentException) {
        }

        val image = ReferencedFile(uri,"photo.png","image/png",ReferencedMediaType.Image,1L)
        val full = PhotoDocument(imageLayers=List(8) { index -> PhotoImageLayer(image,id="layer-$index") })
        var inspected = false
        try {
            appendPickedPhotoLayer(full,uri) { inspected=true;image }
            fail("上限到達後に画像を追加できてはいけません")
        } catch (_: IllegalArgumentException) {
        }
        assertFalse(inspected)
    }

    @Test fun photoSourceMenuKeepsPhotosAndFilesAsSeparateRoutes() {
        var photoPickerRequested = false
        var filePickerRequested = false
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme=true) {
                        PhotoLayerControls(PhotoDocument(), PhotoLayerSelection(null), {},
                            { filePickerRequested=true }, header=true,
                            onPhotoPickerLaunch={ photoPickerRequested=true })
                    }
                }
            }
            compose.onNodeWithTag("photo-add-image-layer").performClick()
            compose.onNodeWithTag("photo-add-from-photos").assertIsDisplayed().performClick()
            compose.runOnIdle { assertTrue(photoPickerRequested);assertFalse(filePickerRequested) }

            compose.onNodeWithTag("photo-add-image-layer").performClick()
            compose.onNodeWithTag("photo-add-from-files").assertIsDisplayed().performClick()
            compose.runOnIdle { assertTrue(filePickerRequested) }
        } finally {
            scenario.close()
        }
    }

    @Test fun selectedPhotoBecomesAnOwnedProjectLayerAndStillRendersAfterSourceRemoval() = runBlocking<Unit> {
        val (baseFile, baseReference) = PhotoEditFixture.file(context)
        val baseBytes = baseFile.readBytes()
        val overlayDirectory = File(context.cacheDir,"photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val overlayFile = File(overlayDirectory,"photo-picker-${System.nanoTime()}.png")
        val overlayBitmap = Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        overlayFile.outputStream().use { check(overlayBitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        overlayBitmap.recycle()
        val overlayBytes = overlayFile.readBytes()
        val overlayUri = FileProvider.getUriForFile(context,"${context.packageName}.qr-images",overlayFile)
        val engine = PhotoEditEngine(context)
        val bitmaps = mutableListOf<Bitmap>()
        val store = EditorProjectStore(context)
        var projectDirectory: File? = null
        var exported: File? = null
        try {
            retainPickedPhotoReadAccess(context,overlayUri)
            val imported = appendPickedPhotoLayer(context,PhotoDocument(),overlayUri)
            assertEquals(1,imported.imageLayers.size)
            assertEquals("image:${imported.imageLayers.single().id}",imported.layerOrder.single())
            assertEquals(ReferencedMediaType.Image,imported.imageLayers.single().file.type)

            val source = engine.load(baseReference).also { bitmaps+=it }
            val rendered = engine.render(source,imported).also { bitmaps+=it }
            assertEquals(Color.RED,rendered.getPixel(rendered.width/2,rendered.height/2))
            assertEquals(source.getPixel(12,12),rendered.getPixel(12,12))
            assertArrayEquals(baseBytes,baseFile.readBytes())
            assertArrayEquals(overlayBytes,overlayFile.readBytes())

            val entry = store.savePhoto(baseReference,imported)
            projectDirectory = File(context.filesDir,"fast-edit-projects/${entry.id}")
            val loaded = store.load(entry.id)
            val restoredDocument = requireNotNull(loaded.photo)
            assertEquals(imported.imageLayers.single().id,restoredDocument.imageLayers.single().id)
            assertEquals("file",restoredDocument.imageLayers.single().file.uri.scheme)
            assertTrue(File(requireNotNull(restoredDocument.imageLayers.single().file.uri.path)).isFile)

            overlayFile.delete()
            baseFile.delete()
            engine.releaseLayerCache()
            val restoredSource = engine.load(loaded.file).also { bitmaps+=it }
            val restoredRender = engine.render(restoredSource,restoredDocument).also { bitmaps+=it }
            assertTrue(rendered.sameAs(restoredRender))
            val exportFile = engine.export(loaded.file,restoredDocument,null)
            exported = exportFile
            val exportedBitmap = requireNotNull(BitmapFactory.decodeFile(exportFile.absolutePath)).also { bitmaps+=it }
            assertTrue(restoredRender.sameAs(exportedBitmap))
        } finally {
            engine.releaseLayerCache()
            bitmaps.forEach { if(!it.isRecycled)it.recycle() }
            exported?.delete()
            projectDirectory?.deleteRecursively()
            overlayFile.delete()
            baseFile.delete()
        }
    }
}
