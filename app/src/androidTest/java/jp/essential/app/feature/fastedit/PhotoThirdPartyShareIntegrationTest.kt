package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.MediaFileEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoThirdPartyShareIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun imageShareIntentOpensThePhotoAsABaseDocument() {
        val (source, _) = PhotoEditFixture.file(context)
        val shareDirectory = File(context.cacheDir, "photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val sharedImage = File(shareDirectory, "third-party-share-${System.nanoTime()}.png")
        source.copyTo(sharedImage)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", sharedImage)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            val activeScenario = ActivityScenario.launch<MainActivity>(intent)
            scenario = activeScenario
            compose.waitUntil(30_000) {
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
            sharedImage.delete()
        }
    }

    @Test fun sharedImageCanBeSavedAsProjectAssetAndRenderedAfterSourceRemoval() = runBlocking<Unit> {
        val (source, _) = PhotoEditFixture.file(context)
        val shareDirectory = File(context.cacheDir, "photo-edit-share").also { check(it.isDirectory || it.mkdirs()) }
        val sharedImage = File(shareDirectory, "third-party-project-${System.nanoTime()}.png")
        source.copyTo(sharedImage)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.qr-images", sharedImage)
        val sharedUri = requireNotNull(sharedPhotoUriFromIntent(Intent.ACTION_SEND, "image/png", uri.toString()))
        val selected = requireNotNull(resolvePickedPhotoForNewDocument(Uri.parse(sharedUri)) { MediaFileEngine(context).inspect(it) })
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
            sharedImage.delete()
            val base = engine.load(loaded.file).also { bitmaps += it }
            val rendered = engine.render(base, document).also { bitmaps += it }
            exported = engine.export(loaded.file, document, null)
            val png = requireNotNull(BitmapFactory.decodeFile(exported!!.absolutePath)).also { bitmaps += it }
            assertTrue(rendered.sameAs(png))
        } finally {
            engine.releaseLayerCache()
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
            exported?.delete()
            projectDirectory?.deleteRecursively()
            source.delete()
            sharedImage.delete()
        }
    }
}
