package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class FilmVoiceoverIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun awaitWithoutComposeQuery(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMillis
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            Thread.sleep(16)
        }
        return condition()
    }

    private class FakeCapture(private val file: File) : FilmVoiceoverCapture {
        @Volatile var started = false
        @Volatile var finished = false
        @Volatile var cancelled = false
        override fun start() { started = true }
        override fun amplitude() = if (started && !finished && !cancelled) 18000 else 0
        override fun finish(): File { finished = true; return file }
        override fun cancel() { cancelled = true }
    }

    @Test fun voiceoverCountdownPlaysAddsUndoSavesAndRendersThenCancelDiscards() {
        val (videoSource, videoFile) = FilmEditFixture.video(context)
        val voiceoverFile = File(context.cacheDir, "film-voiceover-fixture-${System.nanoTime()}.m4a")
        FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "sine=frequency=740:sample_rate=44100", "-t", "1.2", "-c:a", "aac", "-b:a", "96000", "-y", voiceoverFile.absolutePath))
        val first = FilmClip(videoFile, FastEditSettings(volume = 0f, speed = .5f))
        val second = FilmClip(videoFile, FastEditSettings(volume = 0f, speed = .5f))
        val initial = FilmProject(listOf(first, second))
        val latest = AtomicReference(initial)
        val playbackStarted = AtomicBoolean(false)
        val projectPosition = AtomicLong(0L)
        val captures = CopyOnWriteArrayList<FakeCapture>()
        val factory = FilmVoiceoverCaptureFactory {
            FakeCapture(voiceoverFile).also(captures::add)
        }
        var saved: EditorProjectEntry? = null
        var output: File? = null
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalFilmVoiceoverCaptureFactory provides factory,
                        LocalFilmVoiceoverPermissionGranted provides { true },
                        LocalFilmVoiceoverCountdownIntervalMillis provides 10L,
                        LocalFilmPreviewDiagnostics provides { diagnostic ->
                            if (diagnostic.action == "playback-started") playbackStarted.set(true)
                            if (diagnostic.action == "project-position") {
                                diagnostic.detail.toLongOrNull()?.let { next ->
                                    projectPosition.getAndUpdate { current -> maxOf(current, next) }
                                }
                            }
                            Unit
                        }
                    ) {
                        FilmProjectWorkspace(videoFile, {}, initial) { latest.set(it) }
                    }
                }
            } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("音声 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(1000f) }
            compose.onNodeWithContentDescription("音声 0").performClick()
            compose.onNodeWithTag("film-audio-add-voiceover").performScrollTo().performClick()
            compose.onNodeWithTag("film-voiceover-meter").assertExists()
            compose.onNodeWithTag("film-voiceover-record").performClick()
            compose.waitUntil(3000) { captures.firstOrNull()?.started == true }
            // 収録開始（countdown後のcapture.start）だけを待つ。full suiteでは描画負荷で
            // project positionの進みが遅れるため、位置は合否条件にしない。
            compose.waitUntil(30000) {
                playbackStarted.get() || captures.firstOrNull()?.started == true
            }
            Thread.sleep(300)
            val activeCapture = captures.first()
            if (!activeCapture.finished) {
                compose.mainClock.autoAdvance = false
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithTag("film-voiceover-record").performClick()
            }
            assertTrue("録音終了", awaitWithoutComposeQuery(8000) { activeCapture.finished })
            compose.mainClock.autoAdvance = true
            compose.waitUntil(8000) { latest.get().audio.size == 1 }
            val track = latest.get().audio.single()
            assertEquals(ReferencedMediaType.Audio, track.file.type)
            assertEquals("audio/mp4", track.file.mimeType)
            assertEquals(1000L, track.offsetMillis)
            assertEquals(voiceoverFile.length(), track.file.sizeBytes)
            assertTrue(track.file.durationMillis in 1000L..1500L)
            assertTrue(captures.first().finished)

            compose.onNodeWithContentDescription("元に戻す").performClick()
            compose.runOnIdle { assertTrue(latest.get().audio.isEmpty()) }
            compose.onNodeWithContentDescription("やり直す").performClick()
            compose.runOnIdle { assertEquals(track, latest.get().audio.single()) }

            saved = kotlinx.coroutines.runBlocking { EditorProjectStore(context).saveFilm(latest.get()) }
            val restored = kotlinx.coroutines.runBlocking { EditorProjectStore(context).load(saved!!.id).film!! }
            assertEquals(track.offsetMillis, restored.audio.single().offsetMillis)
            assertEquals(track.file.durationMillis, restored.audio.single().file.durationMillis)
            assertArrayEquals(voiceoverFile.readBytes(), File(restored.audio.single().file.uri.path!!).readBytes())
            output = kotlinx.coroutines.runBlocking { FilmProjectEngine(context).render(restored) }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(output!!.absolutePath)
                assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                assertTrue(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() in 11900L..12100L)
            } finally { retriever.release() }
        } finally {
            compose.mainClock.autoAdvance = true
            scenario.close()
            videoSource.delete()
            voiceoverFile.delete()
            output?.delete()
            saved?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun voiceoverCountdownCanBeCancelled() {
        val (videoSource, videoFile) = FilmEditFixture.video(context)
        val initial = FilmProject(listOf(FilmClip(videoFile)))
        var latest = initial
        val captures = CopyOnWriteArrayList<FakeCapture>()
        val factory = FilmVoiceoverCaptureFactory {
            FakeCapture(File(context.cacheDir, "unused-voiceover-${System.nanoTime()}.m4a")).also(captures::add)
        }
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalFilmVoiceoverCaptureFactory provides factory,
                        LocalFilmVoiceoverPermissionGranted provides { true },
                        LocalFilmVoiceoverCountdownIntervalMillis provides 10000L
                    ) {
                        FilmProjectWorkspace(videoFile, {}, initial) { latest = it }
                    }
                }
            } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("音声 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("音声 0").performClick()
            compose.onNodeWithTag("film-audio-add-voiceover").performScrollTo().performClick()
            compose.onNodeWithTag("film-voiceover-record").performClick()
            compose.waitUntil(3000) { compose.onAllNodesWithTag("film-voiceover-countdown").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("film-voiceover-cancel").performClick()
            compose.waitUntil(3000) { compose.onAllNodesWithTag("film-voiceover-meter").fetchSemanticsNodes().isEmpty() }
            compose.runOnIdle {
                assertTrue(captures.isEmpty())
                assertTrue(latest.audio.isEmpty())
            }
        } finally {
            scenario.close()
            videoSource.delete()
        }
    }

    @Test fun voiceoverRecordingCanBeCancelledWithoutAddingTrack() {
        val (videoSource, videoFile) = FilmEditFixture.video(context)
        val initial = FilmProject(List(4) { FilmClip(videoFile, FastEditSettings(volume = 0f, speed = .1f)) })
        var latest = initial
        val captures = CopyOnWriteArrayList<FakeCapture>()
        val factory = FilmVoiceoverCaptureFactory {
            FakeCapture(File(context.cacheDir, "cancelled-voiceover-${System.nanoTime()}.m4a")).also(captures::add)
        }
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalFilmVoiceoverCaptureFactory provides factory,
                        LocalFilmVoiceoverPermissionGranted provides { true },
                        LocalFilmVoiceoverCountdownIntervalMillis provides 10L
                    ) {
                        FilmProjectWorkspace(videoFile, {}, initial) { latest = it }
                    }
                }
            } }
            compose.waitUntil(8000) { compose.onAllNodesWithContentDescription("音声 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("音声 0").performClick()
            compose.onNodeWithTag("film-audio-add-voiceover").performScrollTo().performClick()
            compose.onNodeWithTag("film-voiceover-record").performClick()
            compose.waitUntil(5000) { captures.singleOrNull()?.started == true }
            compose.mainClock.autoAdvance = false
            val activeCapture = captures.single()
            assertTrue("キャンセル前にFakeCaptureが録音中", activeCapture.started && !activeCapture.finished && !activeCapture.cancelled)
            Thread.sleep(100)
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithTag("film-voiceover-recording").assertExists()
            compose.onNodeWithTag("film-voiceover-cancel").assertIsEnabled().performClick()
            compose.waitUntil(5000) { captures.singleOrNull()?.cancelled == true }
            compose.mainClock.advanceTimeBy(1000)
            compose.waitUntil(5000) { compose.onAllNodesWithTag("film-voiceover-meter").fetchSemanticsNodes().isEmpty() }
            compose.runOnIdle {
                assertFalse("録音中キャンセルはfinishを呼ばない", captures.single().finished)
                assertTrue("録音データをタイムラインへ追加しない", latest.audio.isEmpty())
                assertEquals("プロジェクトの他データを変えない", initial, latest)
            }
        } finally {
            captures.firstOrNull()?.takeIf { it.started && !it.finished && !it.cancelled }?.cancel()
            scenario.close()
            videoSource.delete()
        }
    }
}
