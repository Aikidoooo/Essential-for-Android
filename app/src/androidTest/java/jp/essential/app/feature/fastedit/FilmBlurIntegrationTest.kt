package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class FilmBlurIntegrationTest {
    @Test
    fun savedBlurChangesExportedFrame() = runBlocking<Unit> {
        assertSavedEffectChangesExportedFrame(FilmClipEffect.Blur)
    }

    @Test
    fun savedGlowChangesExportedFrame() = runBlocking<Unit> {
        assertSavedEffectChangesExportedFrame(FilmClipEffect.Glow)
    }

    @Test
    fun savedGlitchChangesExportedFrameDuringPulse() = runBlocking<Unit> {
        assertSavedEffectChangesExportedFrame(FilmClipEffect.Glitch, 80_000)
    }

    @Test
    fun savedEasyShakeChangesExportedFrame() = runBlocking<Unit> {
        assertSavedEffectChangesExportedFrame(FilmClipEffect.EasyShake)
    }

    @Test
    fun savedPixelateChangesExportedFrame() = runBlocking<Unit> {
        assertSavedEffectChangesExportedFrame(FilmClipEffect.Pixelate)
    }

    @Test
    fun savedDirectionalBlurOnlySpreadsPixelsAlongSelectedAxis() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File.createTempFile("film-directional-blur-", ".mp4", context.cacheDir)
        val outputs = mutableListOf<File>()
        val saved = mutableListOf<EditorProjectEntry>()
        try {
            jp.essential.app.feature.files.FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=c=black:s=320x240:r=12:d=1",
                "-vf", "drawbox=x=100:y=60:w=120:h=120:color=white:t=fill",
                "-c:v", "mpeg4", "-y", source.absolutePath,
            ))
            val media = jp.essential.app.feature.files.ReferencedFile(
                android.net.Uri.fromFile(source), source.name, "video/mp4",
                jp.essential.app.feature.files.ReferencedMediaType.Video, source.length(), 1000, 12f, 320, 240,
            )
            val store = EditorProjectStore(context)
            val engine = FilmProjectEngine(context)
            for (rotation in 0..1) for (effect in listOf(FilmClipEffect.HorizontalBlur, FilmClipEffect.VerticalBlur)) {
                val settings = FastEditSettings(rotation = rotation, clipEffect = effect, clipEffectIntensity = 100f)
                val entry = store.saveFilm(FilmProject(listOf(FilmClip(media, settings)))).also(saved::add)
                val restored = requireNotNull(store.load(entry.id).film)
                assertEquals(settings, restored.clips.single().settings)
                val output = engine.render(restored).also(outputs::add)
                val frame = readFrame(output, 500_000)
                try {
                    assertEquals(if (rotation == 0) 320 else 240, frame.width)
                    assertEquals(if (rotation == 0) 240 else 320, frame.height)
                    val left = android.graphics.Color.red(frame.getPixel(frame.width / 2 - 62, frame.height / 2))
                    val top = android.graphics.Color.red(frame.getPixel(frame.width / 2, frame.height / 2 - 62))
                    val horizontal = effect == FilmClipEffect.HorizontalBlur
                    assertEquals("左側の広がり: $left", horizontal, left > 20)
                    assertEquals("上側の広がり: $top", !horizontal, top > 20)
                } finally {
                    frame.recycle()
                }
            }
        } finally {
            outputs.forEach { it.delete() }
            saved.forEach { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            source.delete()
        }
    }

    @Test
    fun savedGaussianBlurChangesExportedFrame() = runBlocking<Unit> {
        assertSavedEffectChangesExportedFrame(FilmClipEffect.GaussianBlur)
    }

    private suspend fun assertSavedEffectChangesExportedFrame(effect: FilmClipEffect, timeUs: Long = 500_000) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (source, media) = FilmEditFixture.video(context)
        val store = EditorProjectStore(context)
        val engine = FilmProjectEngine(context)
        val settings = FastEditSettings(end = .5f, clipEffect = effect, clipEffectIntensity = 100f)
        val clip = FilmClip(media, settings)
        val project = FilmProject(listOf(clip), selectedId = clip.id)
        val outputs = mutableListOf<File>()
        var saved: EditorProjectEntry? = null
        try {
            val entry = store.saveFilm(project)
            saved = entry
            val restored = requireNotNull(store.load(entry.id).film)
            val restoredClip = restored.clips.single()
            assertEquals(settings, restoredClip.settings)
            val plain = restored.copy(clips = listOf(restoredClip.copy(settings = settings.copy(clipEffectIntensity = 0f))))
            val plainFile = engine.render(plain).also(outputs::add)
            val effectedFile = engine.render(restored).also(outputs::add)
            val plainFrame = readFrame(plainFile, timeUs)
            try {
                val effectedFrame = readFrame(effectedFile, timeUs)
                try {
                    assertEquals(plainFrame.width, effectedFrame.width)
                    assertEquals(plainFrame.height, effectedFrame.height)
                    assertFalse(plainFrame.sameAs(effectedFrame))
                } finally {
                    effectedFrame.recycle()
                }
            } finally {
                plainFrame.recycle()
            }
        } finally {
            outputs.forEach { it.delete() }
            source.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    private fun readFrame(file: File, timeUs: Long): Bitmap {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            requireNotNull(retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST))
        } finally {
            retriever.release()
        }
    }
}
