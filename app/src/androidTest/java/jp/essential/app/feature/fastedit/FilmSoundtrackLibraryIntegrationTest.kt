package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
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
import java.util.concurrent.atomic.AtomicReference

class FilmSoundtrackLibraryIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun localSoundtrackCanBeSearchedPreviewedReusedAndRenderedAfterLibraryRemoval() = runBlocking<Unit> {
        val (videoSource, videoFile) = FilmEditFixture.video(context)
        val originalVideo = videoSource.readBytes()
        val audioSource = File(context.cacheDir, "film-soundtrack-fixture-${System.nanoTime()}.m4a")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "sine=frequency=520:sample_rate=44100", "-t", "2", "-c:a", "aac", "-b:a", "96000", "-y", audioSource.absolutePath))
        val originalAudio = audioSource.readBytes()
        val media = ReferencedFile(Uri.fromFile(audioSource), "local-music.m4a", "audio/mp4", ReferencedMediaType.Audio,
            audioSource.length(), 2_000L)
        val store = FilmSoundtrackLibraryStore(context)
        val savedTrack = store.save(media)
        val initial = FilmProject(listOf(FilmClip(videoFile)))
        val latest = AtomicReference(initial)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        var savedProject: EditorProjectEntry? = null
        var rendered: File? = null
        try {
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FilmProjectWorkspace(videoFile, {}, initial) { latest.set(it) }
                    }
                }
            }
            compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription("音声 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("音声 0").performClick()
            compose.onNodeWithTag("film-audio-open-soundtrack-library").performScrollTo().performClick()
            compose.onNodeWithTag("film-soundtrack-search").performTextInput("music")
            compose.onNodeWithTag("film-soundtrack-filter-From30To60").performScrollTo().performClick()
            compose.onNodeWithTag("film-soundtrack-no-results").assertExists()
            compose.onNodeWithTag("film-soundtrack-filter-All").performClick()
            compose.onNodeWithTag("film-soundtrack-preview-${savedTrack.id}").performScrollTo().performClick()
            compose.waitUntil(8_000) {
                compose.onAllNodesWithTag("film-soundtrack-playing-${savedTrack.id}").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("film-soundtrack-preview-${savedTrack.id}").performClick()
            compose.waitUntil(3_000) { compose.onAllNodesWithTag("film-soundtrack-playing-${savedTrack.id}").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("film-soundtrack-add-${savedTrack.id}").performScrollTo().performClick()
            compose.waitUntil(8_000) { latest.get().audio.size == 1 }
            val addedTrack = latest.get().audio.single()
            assertEquals("local-music.m4a", addedTrack.file.name)
            assertArrayEquals(originalAudio, File(addedTrack.file.uri.path!!).readBytes())
            assertNotEquals(File(context.filesDir, "film-soundtrack-library/${savedTrack.id}.bin").absolutePath, addedTrack.file.uri.path)

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.waitUntil(3_000) { latest.get().audio.isEmpty() }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.waitUntil(3_000) { latest.get().audio.size == 1 }

            savedProject = EditorProjectStore(context).saveFilm(latest.get())
            val restored = EditorProjectStore(context).load(savedProject!!.id).film!!
            assertEquals(addedTrack.file.durationMillis, restored.audio.single().file.durationMillis)
            assertArrayEquals(originalAudio, File(restored.audio.single().file.uri.path!!).readBytes())

            val remaining = store.remove(savedTrack.id)
            assertTrue(remaining.isEmpty())
            assertArrayEquals(originalAudio, File(restored.audio.single().file.uri.path!!).readBytes())
            rendered = FilmProjectEngine(context).render(restored)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(rendered!!.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            } finally {
                retriever.release()
            }
            assertArrayEquals(originalVideo, videoSource.readBytes())
        } finally {
            scenario.close()
            audioSource.delete()
            videoSource.delete()
            rendered?.delete()
            savedProject?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
            runCatching { store.remove(savedTrack.id) }
        }
    }
}
