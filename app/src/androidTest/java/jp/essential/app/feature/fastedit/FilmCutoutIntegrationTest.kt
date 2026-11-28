package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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

class FilmCutoutIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun installedSubjectModelCanCutOutPortraitFrames() = runBlocking<Unit> {
        val available = hasFilmLocalCutoutModel(context) || isSubjectModelInstalled()
        org.junit.Assume.assumeTrue("端末に被写体モデルが準備済みの場合だけ検証する", available)
        verifyPortraitVideoCutout()
    }

    private suspend fun isSubjectModelInstalled(): Boolean {
        val segmenter = com.google.mlkit.vision.segmentation.subject.SubjectSegmentation.getClient(
            com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions.Builder().enableForegroundBitmap().build(),
        )
        return try {
            kotlinx.coroutines.withTimeout(15_000L) {
                kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { continuation ->
                    com.google.android.gms.common.moduleinstall.ModuleInstall.getClient(context)
                        .areModulesAvailable(segmenter)
                        .addOnSuccessListener { continuation.resumeWith(Result.success(it.areModulesAvailable())) }
                        .addOnFailureListener { continuation.resumeWith(Result.failure(it)) }
                        .addOnCanceledListener { continuation.cancel() }
                }
            }
        } finally {
            segmenter.close()
        }
    }

    private suspend fun verifyPortraitVideoCutout() {
        val portrait = File.createTempFile("film-cutout-portrait-", ".jpg", context.cacheDir)
        val video = File.createTempFile("film-cutout-subject-", ".mp4", context.cacheDir)
        val alpha = File.createTempFile("film-cutout-model-alpha-", ".png", context.cacheDir)
        var output: File? = null
        var saved: EditorProjectEntry? = null
        try {
            val assets = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
            assets.open("photo-face-astronaut.jpg").use { input ->
                portrait.outputStream().use { outputStream -> input.copyTo(outputStream) }
            }
            FfmpegRunner.execute(context, listOf(
                "-loop", "1", "-framerate", "2", "-i", portrait.absolutePath, "-t", "1",
                "-vf", "hflip=enable='gte(t,0.5)'", "-c:v", "mpeg4",
                "-pix_fmt", "yuv420p", "-y", video.absolutePath,
            ))
            val reference = ReferencedFile(Uri.fromFile(video), video.name, "video/mp4", ReferencedMediaType.Video,
                video.length(), 1000, 2f, 512, 512)
            val cutout = createFilmVideoCutoutReference(context, reference, 2)
            output = File(requireNotNull(cutout.uri.path))
            val store = EditorProjectStore(context)
            val layer = FilmVisualLayer(reference, videoCutoutFile = cutout)
            val entry = store.saveFilm(FilmProject(listOf(FilmClip(reference)), visuals = listOf(layer)))
            saved = entry
            val restored = requireNotNull(store.load(entry.id).film).visuals.single()
            val savedCutout = File(requireNotNull(restored.videoCutoutFile?.uri?.path))
            assertArrayEquals(output.readBytes(), savedCutout.readBytes())
            val restoredBackground = restored.restoreFilmCutout()
            assertNull(restoredBackground.videoCutoutFile)
            assertArrayEquals(video.readBytes(), File(requireNotNull(restoredBackground.file.uri.path)).readBytes())
            for (frame in 0..1) {
                FfmpegRunner.execute(context, listOf(
                    "-c:v", "libvpx-vp9", "-i", savedCutout.absolutePath,
                    "-vf", "select='eq(n,$frame)',alphaextract", "-frames:v", "1", "-y", alpha.absolutePath,
                ))
                val mask = requireNotNull(BitmapFactory.decodeFile(alpha.absolutePath))
                try {
                    val faceX = if (frame == 0) 220 else 291
                    val backgroundX = 511 - faceX
                    assertTrue("フレーム${frame + 1}の顔が残る", Color.red(mask.getPixel(faceX, 120)) > 128)
                    assertTrue("フレーム${frame + 1}の背景が透過する", Color.red(mask.getPixel(backgroundX, 120)) < 128)
                } finally {
                    mask.recycle()
                }
            }
        } finally {
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            output?.delete()
            listOf(portrait, video, alpha).forEach { it.delete() }
        }
    }

    @Test fun videoCutoutEncodesMovingAlphaAtEachOutputFrame() = runBlocking<Unit> {
        val (source, reference) = FilmEditFixture.video(context)
        val files = mutableListOf(source)
        var frameNumber = 0
        var saved: EditorProjectEntry? = null
        try {
            val output = encodeFilmVideoCutout(context, reference, 2, { processed, total ->
                assertEquals(6, total)
                assertEquals(frameNumber, processed)
            }) { input ->
                val edge = 20 * ++frameNumber
                Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888).apply {
                    Canvas(this).drawRect(edge.toFloat(), 0f, width.toFloat(), height.toFloat(),
                        Paint().apply { color = Color.RED })
                }
            }.also(files::add)
            assertEquals(6, frameNumber)
            val cutout = reference.copy(uri = Uri.fromFile(output), name = output.name,
                mimeType = "video/webm", sizeBytes = output.length(), frameRate = 2f)
            val project = FilmProject(listOf(FilmClip(reference)),
                visuals = listOf(FilmVisualLayer(reference, videoCutoutFile = cutout)))
            val store = EditorProjectStore(context)
            val entry = store.saveFilm(project)
            saved = entry
            val restored = requireNotNull(store.load(entry.id).film).visuals.single()
            val savedCutout = File(requireNotNull(restored.videoCutoutFile?.uri?.path))
            assertArrayEquals(output.readBytes(), savedCutout.readBytes())
            assertEquals(restored.file, restored.restoreFilmCutout().file)
            assertNull(restored.restoreFilmCutout().videoCutoutFile)
            val alpha = File.createTempFile("film-cutout-alpha-", ".png", context.cacheDir).also(files::add)
            for (frame in listOf(0, 5)) {
                FfmpegRunner.execute(context, listOf(
                    "-c:v", "libvpx-vp9", "-i", savedCutout.absolutePath,
                    "-vf", "select='eq(n,$frame)',alphaextract", "-frames:v", "1", "-y", alpha.absolutePath,
                ))
                val bitmap = requireNotNull(BitmapFactory.decodeFile(alpha.absolutePath))
                try {
                    assertEquals(if (frame == 0) 255 else 0, Color.red(bitmap.getPixel(60, 10)))
                    assertEquals(255, Color.red(bitmap.getPixel(200, 10)))
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            files.forEach { it.delete() }
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun cancellingVideoCutoutKeepsSourceAndRemovesTemporaryFrames() = runBlocking<Unit> {
        val (source, reference) = FilmEditFixture.video(context)
        val original = source.readBytes()
        fun temporaryOutputs() = context.cacheDir.listFiles().orEmpty()
            .filter { it.name.startsWith("film-video-cutout-") || it.name.startsWith("FilmCutout-") }
            .map { it.name }.toSet()
        val before = temporaryOutputs()
        var processedFrames = 0
        try {
            val result = runCatching {
                encodeFilmVideoCutout(context, reference, 2, { processed, _ ->
                    processedFrames = processed
                    throw kotlinx.coroutines.CancellationException("試験による取消")
                }) { input -> input }
            }
            assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertEquals(1, processedFrames)
            assertEquals(before, temporaryOutputs())
            assertArrayEquals(original, source.readBytes())
        } finally {
            source.delete()
        }
    }

    private fun video(): Pair<File, ReferencedFile> {
        val file = File(context.cacheDir, "film-cutout-main-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=black:s=160x90:r=30:d=1",
            "-f", "lavfi", "-i", "sine=frequency=440:duration=1", "-shortest",
            "-c:v", "mpeg4", "-c:a", "aac", "-pix_fmt", "yuv420p", "-y", file.absolutePath))
        return file to ReferencedFile(Uri.fromFile(file), file.name, "video/mp4", ReferencedMediaType.Video, file.length(), 1000, 30f, 160, 90)
    }

    private fun image(label: String, cutout: Boolean = false): ReferencedFile {
        val bitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            if (cutout) {
                canvas.drawColor(Color.TRANSPARENT)
                canvas.drawRect(Rect(40, 25, 120, 65), Paint().apply { color = Color.RED })
            } else {
                canvas.drawColor(Color.BLUE)
            }
            val file = File(context.cacheDir, "film-cutout-$label-${System.nanoTime()}.png")
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            return ReferencedFile(Uri.fromFile(file), file.name, "image/png", ReferencedMediaType.Image,
                file.length(), widthPixels = 160, heightPixels = 90)
        } finally { bitmap.recycle() }
    }

    private fun frame(output: File): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(output.absolutePath)
            return requireNotNull(retriever.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST))
        } finally { retriever.release() }
    }

    private suspend fun render(project: FilmProject, main: File): File {
        val directory = File(context.cacheDir, "film-cutout-render-${System.nanoTime()}").apply { check(mkdirs()) }
        val output = File(context.cacheDir, "film-cutout-out-${System.nanoTime()}.mp4")
        try {
            renderFilmComposition(context, project, main, directory, output, 160, 90) {}
            return output
        } finally { directory.deleteRecursively() }
    }

    @Test fun cutoutReplacesTheBackgroundAndRestoreBringsItBack() = runBlocking<Unit> {
        val (mainFile, main) = video()
        val original = image("original")
        val cutout = image("cutout", cutout = true)
        var outputCutout: File? = null
        var outputRestored: File? = null
        try {
            val layer = FilmVisualLayer(original, offsetMillis = 0, imageDurationMillis = 1000, x = .5f, y = .5f, scale = 1f,
                id = "cutout-layer", cutoutFile = cutout)
            val project = FilmProject(listOf(FilmClip(main)), visuals = listOf(layer))
            outputCutout = render(project, mainFile)
            val cutoutFrame = frame(outputCutout)
            try {
                val center = cutoutFrame.getPixel(80, 45)
                assertTrue("切り抜き中央が前景色でない: $center", (center shr 16 and 0xff) > 120 && (center shr 8 and 0xff) < 90 && (center and 0xff) < 90)
                val corner = cutoutFrame.getPixel(4, 4)
                assertTrue("切り抜き外が背景の黒でない: $corner", (corner and 0xff) < 40 && (corner shr 16 and 0xff) < 40)
            } finally { cutoutFrame.recycle() }

            val restored = project.copy(visuals = listOf(layer.restoreFilmCutout()))
            outputRestored = render(restored, mainFile)
            val restoredFrame = frame(outputRestored)
            try {
                val center = restoredFrame.getPixel(80, 45)
                assertTrue("復元後の中央が元画像の青でない: $center", (center and 0xff) > 120 && (center shr 16 and 0xff) < 90)
            } finally { restoredFrame.recycle() }
        } finally {
            mainFile.delete(); listOfNotNull(outputCutout, outputRestored).forEach { it.delete() }
            listOf(original, cutout).forEach { it.uri.path?.let(::File)?.delete() }
        }
    }

    @Test fun projectSaveAndLoadKeepTheCutoutReferenceAndRestore() = runBlocking<Unit> {
        val (mainFile, main) = video()
        val original = image("store-original")
        val cutout = image("store-cutout", cutout = true)
        var saved: EditorProjectEntry? = null
        try {
            val layer = FilmVisualLayer(original, offsetMillis = 0, imageDurationMillis = 1000, x = .5f, y = .5f, scale = 1f,
                id = "store-layer", cutoutFile = cutout)
            val project = FilmProject(listOf(FilmClip(main)), visuals = listOf(layer))
            saved = EditorProjectStore(context).saveFilm(project)
            val loaded = requireNotNull(EditorProjectStore(context).load(saved.id).film)
            assertNotNull(loaded.visuals.single().cutoutFile)
            assertEquals(original.name, loaded.visuals.single().file.name)
            assertNull(loaded.visuals.single().restoreFilmCutout().cutoutFile)
            assertEquals(cutout.name, loaded.visuals.single().renderFile.name)
        } finally {
            mainFile.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            listOf(original, cutout).forEach { it.uri.path?.let(::File)?.delete() }
        }
    }

    @Test fun videoCutoutReplacesTheBackgroundAndRestoreBringsItBack() = runBlocking<Unit> {
        val (mainFile, main) = video()
        val blueFile = File(context.cacheDir, "film-cutout-blue-${System.nanoTime()}.mp4")
        FfmpegRunner.execute(context, listOf(
            "-f", "lavfi", "-i", "color=c=blue:s=160x90:r=4:d=1",
            "-f", "lavfi", "-i", "sine=frequency=880:duration=1", "-shortest",
            "-c:v", "mpeg4", "-c:a", "aac", "-pix_fmt", "yuv420p", "-y", blueFile.absolutePath,
        ))
        val original = ReferencedFile(Uri.fromFile(blueFile), blueFile.name, "video/mp4",
            ReferencedMediaType.Video, blueFile.length(), 1000, 4f, 160, 90)
        var cutoutWebm: File? = null
        var outputCutout: File? = null
        var outputRestored: File? = null
        try {
            cutoutWebm = encodeFilmVideoCutout(context, original, 4, { _, _ -> }) { input ->
                Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888).apply {
                    Canvas(this).drawRect(input.width / 2f, 0f, input.width.toFloat(), input.height.toFloat(),
                        Paint().apply { color = Color.RED })
                }
            }
            val cutoutRef = original.copy(uri = Uri.fromFile(cutoutWebm), name = cutoutWebm.name,
                mimeType = "video/webm", sizeBytes = cutoutWebm.length(), frameRate = 4f)
            val layer = FilmVisualLayer(original, offsetMillis = 0, x = .5f, y = .5f, scale = 1f,
                id = "video-cutout-layer", videoCutoutFile = cutoutRef)
            val project = FilmProject(listOf(FilmClip(main)), visuals = listOf(layer))
            outputCutout = render(project, mainFile)
            val cutoutFrame = frame(outputCutout)
            try {
                val left = cutoutFrame.getPixel(20, 45)
                assertTrue("動画切り抜きの透過側が背景の黒でない: $left", (left and 0xff) < 40 && (left shr 16 and 0xff) < 40)
                val right = cutoutFrame.getPixel(120, 45)
                assertTrue("動画切り抜きの前景側が赤でない: $right", (right shr 16 and 0xff) > 120 && (right shr 8 and 0xff) < 90 && (right and 0xff) < 90)
            } finally { cutoutFrame.recycle() }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(outputCutout.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            } finally { retriever.release() }

            assertOverlayAudioIsAudible(outputCutout)

            val restored = project.copy(visuals = listOf(layer.restoreFilmCutout()))
            outputRestored = render(restored, mainFile)
            assertOverlayAudioIsAudible(outputRestored)
            val restoredFrame = frame(outputRestored)
            try {
                val left = restoredFrame.getPixel(20, 45)
                assertTrue("動画復元後が元動画の青でない: $left", (left and 0xff) > 120 && (left shr 16 and 0xff) < 90)
            } finally { restoredFrame.recycle() }
        } finally {
            listOfNotNull(mainFile, blueFile, cutoutWebm, outputCutout, outputRestored).forEach { it.delete() }
        }
    }

    private fun assertOverlayAudioIsAudible(output: File) {
        val pcm = File.createTempFile("film-cutout-audio-", ".pcm", context.cacheDir)
        try {
            FfmpegRunner.execute(context, listOf(
                "-ss", "0.2", "-i", output.absolutePath, "-t", "0.5", "-vn",
                "-ar", "8000", "-ac", "1", "-f", "s16le", "-y", pcm.absolutePath,
            ))
            val samples = java.nio.ByteBuffer.wrap(pcm.readBytes())
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            assertEquals(4000, samples.remaining())
            var cosine = 0.0
            var sine = 0.0
            for (index in 0 until samples.remaining()) {
                val angle = 2.0 * Math.PI * 880 * index / 8000
                val sample = samples.get(index) / 32768.0
                cosine += sample * kotlin.math.cos(angle)
                sine += sample * kotlin.math.sin(angle)
            }
            val amplitude = 2 * kotlin.math.hypot(cosine, sine) / samples.remaining()
            assertTrue("オーバーレイ素材の880Hz音声が聞こえる: $amplitude", amplitude > 0.015)
        } finally {
            pcm.delete()
        }
    }

    @Test fun visualSheetCancelsBackgroundRemovalWithoutChangingLayer() {
        val (source, reference) = video()
        val original = listOf(FilmVisualLayer(reference))
        var layers by mutableStateOf(original)
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmVisualSheet(layers, 3000, { layers = it }, {}, {}, {},
                    videoCutoutProvider = { _, progress ->
                        try {
                            progress(1, 2)
                            kotlinx.coroutines.awaitCancellation()
                        } finally {
                            stopped.set(true)
                        }
                    })
            } } }
            compose.onNodeWithTag("film-visual-cutout").performScrollTo().performClick()
            compose.onNodeWithTag("film-visual-cutout-cancel").performScrollTo().performClick()
            compose.waitUntil(5000) { stopped.get() }
            compose.onNodeWithTag("film-visual-cutout-cancel").assertDoesNotExist()
            compose.runOnIdle { assertEquals(original, layers) }
        } finally {
            scenario.close()
            source.delete()
        }
    }

    @Test fun visualSheetRemovesAndRestoresVideoWithAProvider() {
        val (videoFile, original) = video()
        val cutoutFile = File(context.cacheDir, "film-cutout-sheet-${System.nanoTime()}.webm").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val cutout = original.copy(uri = Uri.fromFile(cutoutFile), name = cutoutFile.name, mimeType = "video/webm")
        var layers by mutableStateOf(listOf(FilmVisualLayer(original, offsetMillis = 0,
            x = .5f, y = .5f, scale = 1f, id = "sheet-video-layer")))
        val finish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmVisualSheet(layers, 3000, { layers = it }, {}, {}, {},
                    videoCutoutProvider = { _, onProgress -> onProgress(1, 2); finish.await(); cutout })
            } } }
            compose.onNodeWithTag("film-visual-cutout").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("film-visual-cutout-cancel").assertExists()
            compose.runOnIdle { layers = layers.map { it.copy(settings = it.settings.copy(volume = .4f)) } }
            compose.waitForIdle()
            finish.complete(Unit)
            compose.waitUntil(5000) { layers.single().videoCutoutFile != null }
            compose.runOnIdle { assertEquals(.4f, layers.single().settings.volume, 0f) }
            compose.onNodeWithText("背景を復元").performClick()
            compose.runOnIdle { assertNull(layers.single().videoCutoutFile) }
        } finally {
            scenario.close()
            videoFile.delete()
            cutoutFile.delete()
        }
    }

    @Test fun visualSheetRemovesAndRestoresWithAProvider() {
        val original = image("sheet-original")
        val cutout = image("sheet-cutout", cutout = true)
        var layers by mutableStateOf(listOf(FilmVisualLayer(original, offsetMillis = 0, imageDurationMillis = 1000,
            x = .5f, y = .5f, scale = 1f, id = "sheet-layer")))
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmVisualSheet(layers, 3000, { layers = it }, {}, {}, {}, cutoutProvider = { cutout })
            } } }
            compose.onNodeWithTag("film-visual-cutout").performScrollTo().assertIsDisplayed().performClick()
            compose.waitUntil(5000) { layers.single().cutoutFile != null }
            compose.onNodeWithText("背景を復元").performClick()
            compose.runOnIdle { assertNull(layers.single().cutoutFile) }
        } finally {
            scenario.close()
            listOf(original, cutout).forEach { it.uri.path?.let(::File)?.delete() }
        }
    }
}
