package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class FilmReverseIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** 前半を赤、後半を青にした2秒動画を作り、逆再生の前後を画素で判定する。 */
    private fun twoToneVideo(): Pair<File, ReferencedFile> {
        val first = File(context.cacheDir, "film-reverse-red-${System.nanoTime()}.mp4")
        val second = File(context.cacheDir, "film-reverse-blue-${System.nanoTime()}.mp4")
        val joined = File(context.cacheDir, "film-reverse-source-${System.nanoTime()}.mp4")
        val listing = File(context.cacheDir, "film-reverse-${System.nanoTime()}.txt")
        try {
            for ((file, color) in listOf(first to "0xE02020", second to "0x2030E0")) {
                FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=$color:s=160x90:r=24",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "1",
                    "-c:v", "mpeg4", "-q:v", "2", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-y", file.absolutePath))
            }
            listing.writeText("file '${first.absolutePath}'\nfile '${second.absolutePath}'")
            FfmpegRunner.execute(context, listOf("-f", "concat", "-safe", "0", "-i", listing.absolutePath, "-c", "copy", "-y", joined.absolutePath))
            return joined to ReferencedFile(Uri.fromFile(joined), joined.name, "video/mp4", ReferencedMediaType.Video,
                joined.length(), 2000, 24f, 160, 90)
        } finally {
            first.delete(); second.delete(); listing.delete()
        }
    }

    private fun frame(file: File, millis: Long): Int {
        val bitmap = withMetadataRetriever { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(millis * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: error("フレームを取得できませんでした")
        }
        try { return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2) }
        finally { bitmap.recycle() }
    }

    private fun assertBlueThenRed(file: File) {
        val head = frame(file, 120)
        val tail = frame(file, 1_850)
        assertTrue("逆再生の先頭が青ではありません: ${Integer.toHexString(head)}", Color.blue(head) > Color.red(head) + 60)
        assertTrue("逆再生の末尾が赤ではありません: ${Integer.toHexString(tail)}", Color.red(tail) > Color.blue(tail) + 60)
    }

    @Test fun clipClockDirectionAndConflictingFeaturesStayConsistent() {
        val source = File.createTempFile("film-reverse-model-", ".mp4", context.cacheDir)
        try {
            FfmpegRunner.execute(context, listOf("-f", "lavfi", "-i", "color=c=black:s=64x36:r=24", "-t", "1",
                "-c:v", "mpeg4", "-y", source.absolutePath))
            val file = ReferencedFile(Uri.fromFile(source), source.name, "video/mp4", ReferencedMediaType.Video,
                source.length(), 8000, 24f, 64, 36)
            val clip = FilmClip(file, FastEditSettings(start = .25f, end = .75f, speed = 2f), reverse = true)
            assertEquals(2000L, clip.durationMillis)
            assertEquals(6000L, clip.sourceAtLocal(0))
            assertEquals(5000L, clip.sourceAtLocal(500))
            assertEquals(2000L, clip.sourceAtLocal(2000))
            assertEquals(0L, clip.localAtSource(6000))
            assertEquals(1000L, clip.localAtSource(4000))
            assertEquals(2000L, clip.localAtSource(2000))
            val project = FilmProject(listOf(clip))
            assertFalse("逆再生クリップは分割しない", project.canSplitSelected(4000))
            assertFalse("逆再生クリップはフリーズを挿入しない", project.canInsertFreeze(4000))
            assertFalse("逆再生クリップはオーバーレイへ移さない", project.canMoveSelectedToOverlay())
            assertFalse("逆再生クリップは自動リフレームしない", project.canAutoReframeSelected())
            assertThrows(IllegalArgumentException::class.java) {
                clip.copy(settings = clip.settings.copy(audioEnhancement = FilmAudioEnhancement(enabled = true)))
            }
            val enhanced = project.update(clip.settings.copy(audioEnhancement = FilmAudioEnhancement(enabled = true)))
            assertFalse("音声エンハンスを有効にすると逆再生を解除する", enhanced.selected.reverse)
            assertTrue("音声エンハンスの設定は維持する", enhanced.selected.settings.audioEnhancement.enabled)
            val toggled = project.withReverseSelected()
            assertFalse(toggled.selected.reverse)
            val turnedOn = FilmProject(listOf(clip.copy(reverse = false))).withReverseSelected()
            assertTrue(turnedOn.selected.reverse)
            assertFalse("逆再生の有効化で競合するエンハンスを解除する", turnedOn.selected.settings.audioEnhancement.enabled)
            val connected = FilmProject(listOf(clip.copy(reverse = false, transition = FilmTransition.Dissolve), FilmClip(file)))
            assertEquals(300L, connected.overlapAfter(0))
            assertEquals(0L, FilmProject(listOf(clip, FilmClip(file))).transitionMaximumAfter(0))
            val cleared = connected.withReverseSelected().selected
            assertTrue(cleared.reverse)
            assertEquals("逆再生の面に触れる接続を解除する", FilmTransition.Cut, cleared.transition)
            assertEquals(0L, connected.withReverseSelected().overlapAfter(0))
            val nextReversed = FilmProject(listOf(clip.copy(reverse = false, transition = FilmTransition.Dissolve), FilmClip(file, reverse = true)))
            assertEquals(0L, nextReversed.transitionMaximumAfter(0))
            assertEquals(0L, nextReversed.overlapAfter(0))
        } finally { source.delete() }
    }

    @Test fun reverseRenderAndProjectExportPlayTheLastFrameFirst() = runBlocking<Unit> {
        val (source, media) = twoToneVideo()
        val outputs = mutableListOf<File>()
        var projectEntry: EditorProjectEntry? = null
        try {
            val original = source.readBytes()
            val rendered = FastEditEngine(context).render(media, FastEditSettings(volume = 1f), reverse = true).also(outputs::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(rendered.absolutePath)
                assertTrue("逆再生の音声が失われました", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("逆再生の長さが不正です: $duration", duration in 1_850L..2_250L)
            }
            assertBlueThenRed(rendered)
            assertArrayEquals("元素材を書き換えない", original, source.readBytes())

            val project = FilmProject(listOf(FilmClip(media, FastEditSettings(volume = 1f), reverse = true)))
            val exported = FilmProjectEngine(context).render(project).also(outputs::add)
            withMetadataRetriever { retriever ->
                retriever.setDataSource(exported.absolutePath)
                assertTrue("プロジェクト書き出しの音声が失われました", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
            }
            assertBlueThenRed(exported)

            projectEntry = EditorProjectStore(context).saveFilm(project)
            val restored = EditorProjectStore(context).load(projectEntry.id).film!!
            assertTrue("プロジェクト保存で逆再生が失われました", restored.selected.reverse)
        } finally {
            outputs.forEach(File::delete)
            source.delete()
            projectEntry?.let { File(context.filesDir, "fast-edit-projects/${it.id}").deleteRecursively() }
        }
    }

    @Test fun projectToolTogglesReverseAndClearsEnhancement() {
        val (source, media) = twoToneVideo()
        val initial = FilmProject(listOf(FilmClip(media, FastEditSettings(volume = 0f, audioEnhancement = FilmAudioEnhancement(enabled = true)))))
        var latest = initial
        val scenario = ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                FilmProjectWorkspace(media, {}, initial) { latest = it }
            } } }
            compose.onNodeWithContentDescription("逆再生").performScrollTo().performClick()
            compose.runOnIdle {
                assertTrue("逆再生が有効になりません", latest.selected.reverse)
                assertFalse("競合する音声エンハンスが残っています", latest.selected.settings.audioEnhancement.enabled)
            }
            compose.onNodeWithContentDescription("分割").assertIsNotEnabled()
            compose.onNodeWithContentDescription("逆再生中").performScrollTo().performClick()
            compose.runOnIdle { assertFalse("逆再生が解除されません", latest.selected.reverse) }
        } finally {
            scenario.close()
            source.delete()
        }
    }
}
