package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import java.io.File

class PhotoAdjustmentCopyBatchIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun projectLibraryPastesSelectedGroupsToMultiplePhotosAndKeepsUndoVersions() {
        val (firstBitmap, firstFile) = PhotoEditFixture.file(context)
        val (secondBitmap, secondFile) = PhotoEditFixture.file(context)
        val (untouchedBitmap, untouchedFile) = PhotoEditFixture.file(context)
        val store = EditorProjectStore(context)
        val firstBefore = PhotoDocument(
            all = PhotoAdjustments(exposure = -.38f, saturation = .42f),
            subject = PhotoAdjustments(shadows = .27f),
            background = PhotoAdjustments(highlights = -.31f),
            selection = PhotoRegion(.14f, .18f, .76f, .83f),
            selectionMask = PhotoLayerMask(PhotoRegion(.14f, .18f, .76f, .83f)),
            removeBackground = true,
            cutoutCaptured = true,
            cutoutMask = PhotoLayerMask(PhotoRegion(.14f, .18f, .76f, .83f)),
            regionalCaptured = true,
            regionalRectangle = PhotoRegion(.2f, .22f, .78f, .88f)
        )
        val secondBefore = PhotoDocument(all = PhotoAdjustments(exposure = -.12f, saturation = .7f))
        val untouchedBefore = PhotoDocument(all = PhotoAdjustments(exposure = .08f, saturation = .55f))
        val clipboard = PhotoAdjustmentClipboard(
            adjustments = PhotoAdjustments(exposure = .67f, saturation = 1.8f, temperature = -.24f),
            optics = PhotoOptics(distortion = .22f),
            groups = setOf(PhotoAdjustmentCopyGroup.Light)
        )
        val firstEntry: EditorProjectEntry
        val secondEntry: EditorProjectEntry
        val untouchedEntry: EditorProjectEntry
        runBlocking {
            firstEntry = store.savePhoto(firstFile, firstBefore)
            secondEntry = store.savePhoto(secondFile, secondBefore)
            untouchedEntry = store.savePhoto(untouchedFile, untouchedBefore)
            store.savePhotoAdjustmentClipboard(clipboard)
        }
        val projectFolders = listOf(firstEntry, secondEntry, untouchedEntry).map { projectFolder(it.id) }
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        var batchCanvas: Bitmap? = null
        var restoredCanvas: Bitmap? = null
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = false) { FastEditScreen(onBack = {}) }
                }
            }
            compose.waitUntil(10000) {
                compose.onAllNodesWithTag("photo-batch-paste-start").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("photo-batch-paste-start").performScrollTo().performClick()
            compose.onNodeWithTag("photo-batch-target-${firstEntry.id}").performScrollTo().performClick()
            compose.onNodeWithTag("photo-batch-target-${secondEntry.id}").performScrollTo().performClick()
            compose.onNodeWithTag("photo-batch-paste-open-confirm").performScrollTo().performClick()
            compose.onNodeWithTag("photo-batch-paste-confirm").assertIsDisplayed().performClick()
            compose.waitUntil(15000) {
                runCatching {
                    val first = runBlocking { store.load(firstEntry.id).photo }
                    val second = runBlocking { store.load(secondEntry.id).photo }
                    first?.all?.exposure == clipboard.adjustments.exposure &&
                        second?.all?.exposure == clipboard.adjustments.exposure
                }.getOrDefault(false)
            }

            val firstAfter = runBlocking { store.load(firstEntry.id).photo!! }
            val secondAfter = runBlocking { store.load(secondEntry.id).photo!! }
            val untouchedAfter = runBlocking { store.load(untouchedEntry.id).photo!! }
            assertEquals(clipboard.adjustments.exposure, firstAfter.all.exposure, 0f)
            assertEquals(firstBefore.all.saturation, firstAfter.all.saturation, 0f)
            assertEquals(firstBefore.subject, firstAfter.subject)
            assertEquals(firstBefore.background, firstAfter.background)
            assertEquals(firstBefore.selection, firstAfter.selection)
            assertEquals(firstBefore.selectionMask, firstAfter.selectionMask)
            assertEquals(firstBefore.removeBackground, firstAfter.removeBackground)
            assertEquals(firstBefore.cutoutCaptured, firstAfter.cutoutCaptured)
            assertEquals(firstBefore.regionalRectangle, firstAfter.regionalRectangle)
            assertEquals(firstBefore.regionalCaptured, firstAfter.regionalCaptured)
            assertEquals(clipboard.adjustments.exposure, secondAfter.all.exposure, 0f)
            assertEquals(secondBefore.all.saturation, secondAfter.all.saturation, 0f)
            assertEquals(untouchedBefore, untouchedAfter)

            val firstAutoVersion = firstAfter.versions.single { it.kind == PhotoEditVersionKind.Auto }
            val secondAutoVersion = secondAfter.versions.single { it.kind == PhotoEditVersionKind.Auto }
            assertEquals(firstBefore.all, firstAutoVersion.snapshot.all)
            assertEquals(firstBefore.selection, firstAutoVersion.snapshot.selection)
            assertEquals(secondBefore.all, secondAutoVersion.snapshot.all)
            assertNotEquals(firstAutoVersion.id, secondAutoVersion.id)
            val firstManifest = JSONObject(File(projectFolders[0], "manifest.json").readText())
            assertTrue(firstManifest.getInt("version") >= 13)
            assertEquals(setOf(firstEntry.id, secondEntry.id, untouchedEntry.id),
                runBlocking { store.entries().filter { it.id in setOf(firstEntry.id, secondEntry.id, untouchedEntry.id) }.map { it.id }.toSet() })

            val firstProjectFile = runBlocking { store.load(firstEntry.id).file }
            val source = runBlocking { PhotoEditEngine(context).load(firstProjectFile) }
            val beforeRender = runBlocking { PhotoEditEngine(context).render(source, firstBefore) }
            val afterRender = runBlocking { PhotoEditEngine(context).render(source, firstAfter) }
            try {
                var hasChangedPixel = false
                for (y in 0 until beforeRender.height) {
                    for (x in 0 until beforeRender.width) {
                        if (beforeRender.getPixel(x, y) != afterRender.getPixel(x, y)) {
                            hasChangedPixel = true
                            break
                        }
                    }
                    if (hasChangedPixel) break
                }
                assertTrue(hasChangedPixel)
            } finally {
                source.recycle()
                beforeRender.recycle()
                afterRender.recycle()
            }

            compose.onNodeWithContentDescription("プロジェクトを開く ${firstEntry.name}", substring = false).performScrollTo().performClick()
            fun waitForPhotoRender() {
                compose.waitUntil(20000) {
                    compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().any {
                        it.config[SemanticsProperties.StateDescription] == "表示中"
                    }
                }
            }
            waitForPhotoRender()
            batchCanvas = compose.onNodeWithTag("photo-canvas").captureToImage().asAndroidBitmap()
            compose.onNodeWithContentDescription("その他", substring = false).performClick()
            compose.onNodeWithTag("photo-versions-open").performClick()
            compose.onNodeWithTag("photo-versions-auto-tab").performClick()
            compose.onNodeWithTag("photo-auto-version-item-${firstAutoVersion.id}").assertIsDisplayed().performClick()
            waitForPhotoRender()
            restoredCanvas = compose.onNodeWithTag("photo-canvas").captureToImage().asAndroidBitmap()
            assertNotEquals(
                batchCanvas!!.getPixel(batchCanvas!!.width / 2, batchCanvas!!.height / 2),
                restoredCanvas!!.getPixel(restoredCanvas!!.width / 2, restoredCanvas!!.height / 2)
            )
        } finally {
            scenario.close()
            batchCanvas?.recycle()
            restoredCanvas?.recycle()
            firstBitmap.delete()
            secondBitmap.delete()
            untouchedBitmap.delete()
            projectFolders.forEach(File::deleteRecursively)
            File(context.noBackupFilesDir, PHOTO_ADJUSTMENT_CLIPBOARD_FILE).delete()
            File(context.noBackupFilesDir, "$PHOTO_ADJUSTMENT_CLIPBOARD_FILE.bak").delete()
        }
    }

    private fun projectFolder(id: String) = File(File(context.filesDir, "fast-edit-projects"), id)
}
