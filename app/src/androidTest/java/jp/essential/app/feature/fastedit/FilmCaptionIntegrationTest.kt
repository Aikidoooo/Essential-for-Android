package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FilmCaptionIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun workspaceGeneratesAndAppliesEnglishCaptionsFromVideo() {
        org.junit.Assume.assumeTrue(
            "Whisperモデル同梱版で実行する",
            context.assets.list("").orEmpty().contains("tiny-encoder.int8.onnx.bin"),
        )
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val descriptor = automation.executeShellCommand("cat /data/local/tmp/whisper-en-real.pcm")
        val pcm = android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        org.junit.Assume.assumeTrue("英語音声フィクスチャが必要です", pcm.size > 3200)
        val speech = File.createTempFile("film-workspace-speech-", ".pcm", context.cacheDir)
        val source = File.createTempFile("film-workspace-speech-", ".mp4", context.cacheDir)
        try {
            speech.writeBytes(pcm)
            runBlocking {
                FfmpegRunner.execute(context, listOf(
                    "-f", "lavfi", "-i", "color=black:s=160x90:r=10:d=8",
                    "-itsoffset", "2", "-f", "s16le", "-ar", "16000", "-ac", "1", "-i", speech.absolutePath,
                    "-c:v", "mpeg4", "-c:a", "aac", "-y", source.absolutePath,
                ))
            }
            val video = ReferencedFile(
                Uri.fromFile(source), source.name, "video/mp4", ReferencedMediaType.Video,
                source.length(), 8_000, 10f, 160, 90,
            )
            val clip = FilmClip(video)
            val initial = FilmProject(listOf(clip), selectedId = clip.id)
            var latest = initial
            val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
            try {
                scenario.onActivity { activity -> activity.setContent {
                    EssentialTheme(darkTheme = true) {
                        FilmProjectWorkspace(video, {}, initialProject = initial, onProjectChanged = { latest = it })
                    }
                } }
                compose.onNodeWithContentDescription("字幕").performScrollTo().performClick()
                compose.onNodeWithTag("film-caption-language-en").performClick().assertIsSelected()
                compose.onNodeWithTag("film-caption-generate").assertIsEnabled().performClick()
                val recognizedCue = hasText("hello", substring = true, ignoreCase = true) and
                    hasAnyAncestor(hasTestTag("film-caption-list"))
                compose.waitUntil(120_000) {
                    compose.onAllNodes(recognizedCue, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.runOnIdle { assertEquals(initial, latest) }
                compose.onNodeWithTag("film-caption-apply").assertIsEnabled().performClick()
                compose.runOnIdle {
                    val cue = latest.captions.cues.first { it.text.contains("hello", ignoreCase = true) }
                    assertTrue(cue.startMillis in 1_700L..2_300L)
                    assertTrue(cue.endMillis in (cue.startMillis + 1)..8_000L)
                }
            } finally {
                scenario.close()
            }
        } finally {
            speech.delete()
            source.delete()
        }
    }

    @Test fun captionSheetUsesSelectedRecognitionLanguage() {
        var generated: FilmSpeechLanguage? = null
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme = true) {
                    var language by remember { mutableStateOf(FilmSpeechLanguage.Japanese) }
                    FilmCaptionSheet(FilmCaptions(), 3000, 0, {}, {}, {}, {}, {}, {},
                        onGenerate = { generated = language },
                        speechLanguage = language, onSpeechLanguageChange = { language = it })
                }
            } }
            compose.onNodeWithTag("film-caption-language-ja").assertIsSelected()
            compose.onNodeWithTag("film-caption-language-en").performClick().assertIsSelected()
            compose.onNodeWithTag("film-caption-generate").performClick()
            compose.runOnIdle { assertEquals(FilmSpeechLanguage.English, generated) }
        } finally {
            scenario.close()
        }
    }
    @Test fun trimmedPcmFeedsRecognizerAndKeepsExistingCaptions() = runBlocking<Unit> {
        val (source, video) = FilmEditFixture.video(context)
        try {
            val clip = FilmClip(video, FastEditSettings(start = .25f, end = .75f, speed = 2f))
            val existing = FilmCaption("既存", 0, 100)
            val project = FilmProject(listOf(FilmClip(video), clip), selectedId = clip.id,
                captions = FilmCaptions(listOf(existing)))
            var temporary: File? = null
            val result = generateFilmClipCaptions(context, project) { pcm ->
                temporary = pcm
                assertEquals(48_000L, pcm.length())
                assertTrue(pcm.readBytes().any { it != 0.toByte() })
                listOf(FilmSpeechSegment("認識結果", 200, 1_200))
            }
            assertFalse(requireNotNull(temporary).exists())
            assertEquals(existing, result.cues.first())
            val caption = result.cues.last()
            assertEquals("認識結果", caption.text)
            assertEquals(project.offsetOf(clip.id) + 100L, caption.startMillis)
            assertEquals(project.offsetOf(clip.id) + 600L, caption.endMillis)
            val curved = clip.copy(settings = clip.settings.copy(speedKeyframes = listOf(
                FilmSpeedKeyframe(750, .5f), FilmSpeedKeyframe(1_500, 2f),
            )))
            val curvedCaption = filmSpeechCaptions(
                listOf(FilmSpeechSegment("認識結果", 200, 1_200)), curved, project.offsetOf(clip.id), 1,
            ).single()
            assertEquals(project.offsetOf(clip.id) + 400L, curvedCaption.startMillis)
            assertEquals(project.offsetOf(clip.id) + 1_725L, curvedCaption.endMillis)
        } finally { source.delete() }
    }
    @Test fun delayedAudioKeepsItsOffsetInTheTrimmedCaptionClock() = runBlocking<Unit> {
        val source = File.createTempFile("film-caption-delayed-", ".mp4", context.cacheDir)
        val outputs = mutableListOf<File>()
        fun firstAudibleMillis(pcm: File): Long {
            val samples = ByteBuffer.wrap(pcm.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val onset = (0 until samples.limit()).first { kotlin.math.abs(samples.get(it).toInt()) > 300 }
            return onset * 1000L / FILM_CAPTION_SAMPLE_RATE
        }
        try {
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=black:s=160x90:r=10:d=4",
                "-itsoffset", "1", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=16000:duration=1",
                "-c:v", "mpeg4", "-c:a", "aac", "-y", source.absolutePath,
            ))
            val video = ReferencedFile(Uri.fromFile(source), source.name, "video/mp4", ReferencedMediaType.Video,
                source.length(), 4000, 10f, 160, 90)
            val clip = FilmClip(video, FastEditSettings(start = .125f, end = .75f, speed = 2f))
            val project = FilmProject(listOf(clip), selectedId = clip.id)
            val captions = generateFilmClipCaptions(context, project) { pcm ->
                val start = firstAudibleMillis(pcm)
                assertTrue("PCMの音声開始: ${start}ms", start in 490L..510L)
                listOf(FilmSpeechSegment("認識結果", start, start + 200))
            }
            val caption = captions.cues.single()
            assertTrue(caption.startMillis in 245L..255L)
            assertEquals(100L, caption.endMillis - caption.startMillis)
            val curved = clip.settings.copy(speedKeyframes = listOf(
                FilmSpeedKeyframe(500, 1f), FilmSpeedKeyframe(750, 2f),
            ))
            for ((settings, expected) in listOf(clip.settings to 250L, curved to 375L)) {
                val output = FastEditEngine(context).render(video, settings).also(outputs::add)
                val pcm = File.createTempFile("film-caption-export-", ".pcm", context.cacheDir).also(outputs::add)
                FfmpegRunner.execute(context, listOf(
                    "-i", output.absolutePath, "-map", "0:a:0", "-vn", "-ac", "1",
                    "-ar", FILM_CAPTION_SAMPLE_RATE.toString(), "-f", "s16le", "-y", pcm.absolutePath,
                ))
                val actual = firstAudibleMillis(pcm)
                // テンポ変換の窓とAACのフレーム丸めを許容する。
                assertTrue("書き出し音声の開始: ${actual}ms、期待: ${expected}ms", kotlin.math.abs(actual - expected) <= 60)
            }
        } finally {
            source.delete()
            outputs.forEach { it.delete() }
        }
    }

    private fun text(tag:String,value:String) {
        compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)
        androidx.test.espresso.Espresso.closeSoftKeyboard()
    }
    @Test fun captionProjectPreviewCancelOneUndoAndTimelineReopenUseSharedTrack() {
        val (source,file)=FilmEditFixture.video(context)
        val original=source.readBytes()
        val initial=FilmProject(listOf(FilmClip(file)),captions=FilmCaptions(listOf(FilmCaption("元の字幕",0,1000))))
        var latest=initial
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        fun open()=compose.onNodeWithContentDescription("字幕").performScrollTo().assertIsDisplayed().performClick()
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                FilmProjectWorkspace(file,{},initialProject=initial,onProjectChanged={latest=it})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-caption-preview").fetchSemanticsNodes().isNotEmpty() }
            open();text("film-caption-text","取消する字幕");compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(initial,latest) }
            open();text("film-caption-text","日本語の字幕\n二行目")
            text("film-caption-start","不正")
            compose.onNodeWithTag("film-caption-apply").assertIsNotEnabled()
            text("film-caption-start","00:00:00,137")
            text("film-caption-end","00:00:01,875")
            compose.onNodeWithTag("film-caption-y").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(.65f) }
            val screenshot=compose.onNodeWithTag("editor-tool-sheet").captureToImage().asAndroidBitmap()
            File(context.getExternalFilesDir(null),"film-captions.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG,100,it) }
            compose.onNodeWithTag("film-caption-apply").performClick()
            compose.runOnIdle {
                assertEquals("日本語の字幕\n二行目",latest.captions.cues.single().text)
                assertEquals(137L,latest.captions.cues.single().startMillis)
                assertEquals(1875L,latest.captions.cues.single().endMillis)
                assertEquals(.65f,latest.captions.style.y,.001f)
            }
            val committed=latest
            compose.onNodeWithContentDescription("元に戻す").performClick();compose.runOnIdle { assertEquals(initial,latest) }
            compose.onNodeWithContentDescription("元に戻す").assertIsNotEnabled()
            compose.onNodeWithContentDescription("やり直す").performClick();compose.runOnIdle { assertEquals(committed,latest) }
            compose.onNodeWithTag("film-project-seek").performSemanticsAction(SemanticsActions.SetProgress) { it(500f) }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("film-caption-preview").fetchSemanticsNodes().any {
                it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }.contains("日本語の字幕\n二行目")
            } }
            compose.onNodeWithTag("film-caption-track").performScrollTo().performClick()
            compose.onNodeWithTag("film-caption-text").assertTextContains("日本語の字幕\n二行目")
            compose.onNodeWithText("キャンセル").performClick()
            compose.runOnIdle { assertEquals(committed,latest) }
            assertArrayEquals(original,source.readBytes())
        } finally { scenario.close();source.delete() }
    }

    @Test fun sheetImportsIntoDraftExportsSnapshotAndEditsAddDeleteWithoutParentCommit() {
        var imported=false;var exported:String?=null
        val parsed=parseFilmSrt("1\n00:00:00,200 --> 00:00:01,100\n読み込んだ字幕\n")
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme=true) {
                var draft by remember { mutableStateOf(FilmCaptions()) }
                FilmCaptionSheet(draft,3000,1500,{draft=it},onImport={imported=true;draft=draft.copy(cues=parsed)},
                    onExport={exported=writeFilmSrt(it.cues)},onSeek={},onCancel={},onApply={})
            } } }
            compose.onNodeWithTag("film-caption-import").performClick()
            compose.runOnIdle { assertTrue(imported) }
            compose.onNodeWithTag("film-caption-text").assertTextContains("読み込んだ字幕")
            compose.onNodeWithTag("film-caption-export").performClick()
            compose.runOnIdle { assertEquals("読み込んだ字幕",parseFilmSrt(exported!!).single().text) }
            compose.onNodeWithTag("film-caption-add").performClick()
            text("film-caption-text","追加した字幕")
            compose.onNodeWithTag("film-caption-delete").performScrollTo().performClick()
            compose.onNodeWithTag("film-caption-export").performClick()
            compose.runOnIdle { assertEquals(1,parseFilmSrt(exported!!).size) }
        } finally { scenario.close() }
    }

    @Test fun srtFilesCharsetsAndProjectNewLegacySnapshotsRoundTripWithoutSourceChanges()=runBlocking<Unit> {
        val (source,file)=FilmEditFixture.video(context);val original=source.readBytes()
        val fixtures=mutableListOf<File>();var folder:File?=null
        try {
            val srt="1\r\n00:00:00,137 --> 00:00:01,875\r\n日本語の字幕\r\n"
            val tracks=listOf("UTF-8","UTF-16","windows-31j").map { encoding ->
                val input=File(context.cacheDir,"captions-${System.nanoTime()}.srt").also { fixtures+=it }
                input.writeBytes(srt.toByteArray(java.nio.charset.Charset.forName(encoding)))
                val before=input.readBytes();val cues=readFilmCaptionFile(context,Uri.fromFile(input))
                assertEquals("日本語の字幕",cues.single().text);assertEquals(137L,cues.single().startMillis)
                assertArrayEquals(before,input.readBytes());cues
            }
            val destination=File(context.cacheDir,"captions-out-${System.nanoTime()}.srt").also { fixtures+=it }
            val multilineCues = tracks.first().map { it.copy(text = "日本語の字幕\n\n \n続き &#10;") }
            writeFilmCaptionFile(context,Uri.fromFile(destination),multilineCues)
            val imported = readFilmCaptionFile(context,Uri.fromFile(destination))
            assertEquals(multilineCues.map { it.text },imported.map { it.text })
            val project=FilmProject(listOf(FilmClip(file)),captions=FilmCaptions(imported,FilmCaptionStyle(size=.08f,y=.7f,color=0xffffff00.toInt(),background=0,bold=false,font="serif"),enabled=false))
            val store=EditorProjectStore(context);val entry=store.saveFilm(project)
            folder=File(context.filesDir,"fast-edit-projects/${entry.id}")
            assertEquals(project.captions,store.load(entry.id).film!!.captions)
            val manifest=File(folder,"manifest.json");val json=JSONObject(manifest.readText())
            json.getJSONObject("payload").remove("captions");manifest.writeText(json.toString())
            assertEquals(FilmCaptions(),store.load(entry.id).film!!.captions)
            assertArrayEquals(original,source.readBytes())
        } finally { folder?.deleteRecursively();fixtures.forEach { it.delete() };source.delete() }
    }
}
