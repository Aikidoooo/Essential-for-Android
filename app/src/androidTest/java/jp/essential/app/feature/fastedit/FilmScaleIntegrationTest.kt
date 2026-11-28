package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

class FilmScaleIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun transformEditorUsesDecodedCanvasAspect() {
        val (original, video) = source()
        val reference = video.copy(widthPixels = 0, heightPixels = 0)
        val layer = FilmVisualLayer(reference, settings = FastEditSettings(manualCrop = FilmManualCrop(bottom = .5f)))
        val project = FilmProject(listOf(FilmClip(reference)), visuals = listOf(layer))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    FilmVisualTransformEditor(reference, project.selected.settings, 0, project, layer, 0, 0, null, {}, {})
                }
            } }
            compose.waitUntil(10_000) {
                val bounds = compose.onAllNodesWithTag("film-transform-canvas").fetchSemanticsNodes().singleOrNull()?.boundsInRoot
                bounds != null && bounds.height > 0f && abs(bounds.width / bounds.height - 90f / 160f) < .02f
            }
        } finally {
            scenario.close()
            original.delete()
        }
    }

    @Test fun projectPreviewReadsMissingFirstClipDimensions() {
        val (original, video) = source()
        val reference = video.copy(widthPixels = 0, heightPixels = 0)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { FilmProjectWorkspace(reference, {}) }
            } }
            compose.waitUntil(10_000) {
                val bounds = compose.onAllNodesWithTag("film-preview-content").fetchSemanticsNodes().singleOrNull()?.boundsInRoot
                bounds != null && bounds.height > 0f && abs(bounds.width / bounds.height - 90f / 160f) < .02f
            }
        } finally {
            scenario.close()
            original.delete()
        }
    }

    @Test fun exportSheetReadsMissingSourceDimensions() {
        val (original, video) = source()
        val project = FilmProject(listOf(FilmClip(video.copy(widthPixels = 0, heightPixels = 0))))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) { FilmExportSheet(project, {}, {}) }
            } }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("film-export-dimensions").fetchSemanticsNodes().any { node ->
                    node.config[SemanticsProperties.Text].any { it.text == "90 × 160" }
                }
            }
        } finally {
            scenario.close()
            original.delete()
        }
    }

    @Test fun automaticExportReadsMissingSourceDimensions() = runBlocking<Unit> {
        val (original, video) = source()
        var output: File? = null
        try {
            val reference = video.copy(widthPixels = 0, heightPixels = 0)
            val project = FilmProject(listOf(FilmClip(reference)))
            val rendered = FilmProjectEngine(context).render(project)
            output = rendered
            val bitmap = frame(rendered)
            try {
                assertEquals(90, bitmap.width)
                assertEquals(160, bitmap.height)
            } finally {
                bitmap.recycle()
            }
        } finally {
            output?.delete()
            original.delete()
        }
    }

    @Test fun previewUsesDecodedSizeForCropWithoutStoredDimensions() {
        val (original, video) = source()
        val reference = video.copy(widthPixels = 0, heightPixels = 0)
        val settings = FastEditSettings(manualCrop = FilmManualCrop(bottom = .5f))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    FilmEditWorkspace(reference, settings, false, null, {}, {}, {}, {}, {})
                }
            } }
            compose.waitUntil(10_000) {
                val bounds = runCatching {
                    compose.onNodeWithTag("film-preview-content").fetchSemanticsNode().boundsInRoot
                }.getOrNull()
                bounds != null && bounds.height > 0f && abs(bounds.width / bounds.height - 90f / 80f) < .02f
            }
        } finally {
            scenario.close()
            original.delete()
        }
    }

    @Test fun manualCropCancelApplyUndoAndRedo() {
        val (original, video) = FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmEditWorkspace(video, settings, false, null, { settings = it }, {}, {}, {}, {}, canvasAspect = 16f / 9f)
            } } }
            fun openCrop() = compose.onNodeWithTag("film-manual-crop").performScrollTo().performClick()
            fun width() = compose.onNodeWithTag("film-crop-width").performSemanticsAction(SemanticsActions.SetProgress) { it(.5f) }
            openCrop()
            width()
            compose.onNodeWithTag("editor-cancel").performClick()
            compose.runOnIdle { assertEquals(FilmManualCrop(), settings.manualCrop) }

            openCrop()
            width()
            compose.onNodeWithTag("film-crop-x").performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
            compose.onNodeWithTag("film-apply-adjustment").performClick()
            val expected = FilmManualCrop(.5f, 0f, 1f, 1f)
            compose.runOnIdle { assertEquals(expected, settings.manualCrop) }
            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertEquals(FilmManualCrop(), settings.manualCrop) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(expected, settings.manualCrop) }
        } finally { scenario.close(); original.delete() }
    }

    private fun source(): Pair<File, ReferencedFile> {
        val file = File(context.cacheDir, "film-scale-source-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=red:s=90x160:r=24", "-t", "1",
            "-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-y", file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file), file.name, "video/mp4", ReferencedMediaType.Video,
            file.length(), 1000, 24f, 90, 160)
    }

    private fun frame(output: File): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(output.absolutePath)
            return requireNotNull(retriever.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST))
        } finally { retriever.release() }
    }

    private fun isRed(bitmap: Bitmap, x: Int, y: Int): Boolean {
        val pixel = bitmap.getPixel(x, y)
        val r = pixel shr 16 and 0xff; val g = pixel shr 8 and 0xff; val b = pixel and 0xff
        return r > 120 && g < 90 && b < 90
    }

    private fun isBlack(bitmap: Bitmap, x: Int, y: Int): Boolean {
        val pixel = bitmap.getPixel(x, y)
        return (pixel shr 16 and 0xff) < 40 && (pixel shr 8 and 0xff) < 40 && (pixel and 0xff) < 40
    }

    @Test fun fitPadsAndFillCropsTheSameVerticalSource() = runBlocking<Unit> {
        val (source, video) = source()
        var fit: File? = null
        var fill: File? = null
        try {
            suspend fun render(mode: FilmScaleMode): File {
                val project = FilmProject(listOf(FilmClip(video, FastEditSettings(scaleMode = mode))),
                    exportSettings = FilmExportSettings(FilmExportSize.Automatic, 30, FilmExportQuality.High, FilmCanvasRatio.Landscape))
                return FilmProjectEngine(context).render(project)
            }
            fit = render(FilmScaleMode.Fit)
            fill = render(FilmScaleMode.Fill)
            val fitFrame = frame(fit); val fillFrame = frame(fill)
            try {
                assertEquals(160, fitFrame.width)
                assertEquals(90, fitFrame.height)
                assertTrue("フィットの中央が映像でない", isRed(fitFrame, 80, 45))
                assertTrue("フィットの左端が黒でない: ${fitFrame.getPixel(5, 45)}", isBlack(fitFrame, 5, 45))
                assertTrue("フルの中央が映像でない", isRed(fillFrame, 80, 45))
                assertTrue("フルの左端が映像でない: ${fillFrame.getPixel(5, 45)}", isRed(fillFrame, 5, 45))
            } finally { fitFrame.recycle(); fillFrame.recycle() }
        } finally {
            source.delete(); fit?.delete(); fill?.delete()
        }
    }

    @Test fun projectSaveAndLoadKeepTheScaleMode() = runBlocking<Unit> {
        val (source, video) = source()
        var saved: EditorProjectEntry? = null
        try {
            val project = FilmProject(listOf(FilmClip(video, FastEditSettings(scaleMode = FilmScaleMode.Fill))))
            saved = EditorProjectStore(context).saveFilm(project)
            val restored = requireNotNull(EditorProjectStore(context).load(saved.id).film)
            assertEquals(FilmScaleMode.Fill, restored.selected.settings.scaleMode)
        } finally {
            source.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun restoredMinimumCropAtFrameEdgeExportsVideo() = runBlocking<Unit> {
        val (source, video) = source()
        var saved: EditorProjectEntry? = null
        var output: File? = null
        try {
            val crop = FilmManualCrop(left = .9500005f, top = .9500005f, zoom = 4f, panX = 1f)
            val project = FilmProject(listOf(FilmClip(video, FastEditSettings(manualCrop = crop))))
            val store = EditorProjectStore(context)
            saved = store.saveFilm(project)
            val restored = requireNotNull(store.load(saved.id).film)
            assertEquals(crop, restored.selected.settings.manualCrop)
            val rendered = FilmProjectEngine(context).render(restored)
            output = rendered
            val bitmap = frame(rendered)
            try {
                assertTrue(isRed(bitmap, bitmap.width / 2, bitmap.height / 2))
            } finally {
                bitmap.recycle()
            }
        } finally {
            output?.delete()
            source.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun scaleModeToolTogglesFitAndFillOnAProjectCanvas() {
        val (source, file) = FilmEditFixture.video(context)
        var settings by mutableStateOf(FastEditSettings())
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmEditWorkspace(file, settings, false, null, { settings = it }, {}, {}, {}, {}, canvasAspect = 16f / 9f)
            } } }
            compose.onNodeWithTag("film-clip").performClick()
            compose.onNodeWithContentDescription("フィット").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(FilmScaleMode.Fill, settings.scaleMode) }
            compose.onNodeWithContentDescription("フィル").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(FilmScaleMode.Fit, settings.scaleMode) }
        } finally { scenario.close(); source.delete() }
    }

    private fun splitColorSource(): Pair<File, ReferencedFile> {
        val sourceFile = File(context.cacheDir, "film-crop-split-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf(
            "-f", "lavfi", "-i", "color=c=red:s=80x90:r=10:d=1",
            "-f", "lavfi", "-i", "color=c=blue:s=80x90:r=10:d=1",
            "-filter_complex", "[0:v][1:v]hstack=inputs=2[v]",
            "-map", "[v]", "-c:v", "mpeg4", "-pix_fmt", "yuv420p", "-y", sourceFile.absolutePath,
        ))
        return sourceFile to ReferencedFile(Uri.fromFile(sourceFile), sourceFile.name, "video/mp4",
            ReferencedMediaType.Video, sourceFile.length(), 1000, 10f, 160, 90)
    }

    @Test fun visualLayerPreviewAndExportUseTheSameZoomedPanRegion() = runBlocking<Unit> {
        val (sourceFile, video) = splitColorSource()
        val (baseFile, baseVideo) = source()
        val layer = FilmVisualLayer(video, x = .5f, y = .5f, scale = 1f,
            settings = FastEditSettings(manualCrop = FilmManualCrop(zoom = 2f, panX = 1f)))
        val project = FilmProject(listOf(FilmClip(baseVideo)), visuals = listOf(layer),
            exportSettings = FilmExportSettings(canvasRatio = FilmCanvasRatio.Landscape))
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        var output: File? = null
        fun isBlue(pixel: Int): Boolean =
            android.graphics.Color.blue(pixel) > 150 && android.graphics.Color.red(pixel) < 60
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    FilmOverlayPreview(project, 500L, false, Modifier.size(160.dp, 90.dp))
                }
            } }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("film-visual-content-${layer.id}")
                    .fetchSemanticsNodes().any { it.config[SemanticsProperties.StateDescription] == "映像を表示中" }
            }
            val bounds = compose.onNodeWithTag("film-overlay-preview").fetchSemanticsNode().boundsInWindow
            compose.waitUntil(10_000) {
                val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                try {
                    isBlue(shot.getPixel(bounds.center.x.toInt(), bounds.center.y.toInt()))
                } finally {
                    shot.recycle()
                }
            }
            val rendered = FilmProjectEngine(context).render(project)
            output = rendered
            val bitmap = frame(rendered)
            try {
                assertTrue(isBlue(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)))
            } finally {
                bitmap.recycle()
            }
        } finally {
            scenario.close()
            output?.delete()
            sourceFile.delete()
            baseFile.delete()
        }
    }

    @Test fun manualCropExportsExactRegionPixels() = runBlocking<Unit> {
        val (sourceFile, video) = splitColorSource()
        var leftOut: File? = null
        var rightOut: File? = null
        try {
            val engine = FilmProjectEngine(context)
            leftOut = engine.render(FilmProject(listOf(FilmClip(video, FastEditSettings(manualCrop = FilmManualCrop(left = 0f, right = 0.5f))))))
            rightOut = engine.render(FilmProject(listOf(FilmClip(video, FastEditSettings(manualCrop = FilmManualCrop(left = 0.5f, right = 1f))))))
            val leftBmp = frame(leftOut)
            val rightBmp = frame(rightOut)
            try {
                val lp = leftBmp.getPixel(leftBmp.width / 2, leftBmp.height / 2)
                assertTrue("左クロップが赤でない: $lp", android.graphics.Color.red(lp) > 150 && android.graphics.Color.blue(lp) < 60)
                val rp = rightBmp.getPixel(rightBmp.width / 2, rightBmp.height / 2)
                assertTrue("右クロップが青でない: $rp", android.graphics.Color.blue(rp) > 150 && android.graphics.Color.red(rp) < 60)
            } finally {
                leftBmp.recycle()
                rightBmp.recycle()
            }
        } finally {
            leftOut?.delete()
            rightOut?.delete()
            sourceFile.delete()
        }
    }
}
