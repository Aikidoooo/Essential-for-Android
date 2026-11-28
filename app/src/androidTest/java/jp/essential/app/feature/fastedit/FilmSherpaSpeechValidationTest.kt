package jp.essential.app.feature.fastedit

import android.util.Log
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Whisperモデルを同梱したビルドで、日本語・英語の実音声認識、完全無音、
 * 10秒窓をまたぐ長尺音声、途中取消を端末検証する。
 * 認識器や音声素材が未配置の環境では対象試験をスキップする。
 */
class FilmSherpaSpeechValidationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun invalidSenseVoiceModelFallsBackToBundledWhisper() = runBlocking<Unit> {
        val bundled = context.assets.list("").orEmpty().contains("tiny-encoder.int8.onnx.bin")
        val modelNames = listOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt")
        val external = modelNames.map { File("/data/local/tmp/essential-speech-fallback", it) }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun readShell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        assumeTrue("Whisperモデルが必要です", bundled || external.all { file ->
            readShell("ls ${file.path}").bufferedReader().use { it.readLine() == file.path }
        })
        val sandbox = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "speech-fallback-").toFile()
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getFilesDir(): File = sandbox
        }
        try {
            val directory = File(sandbox, "film-speech-model").apply { check(mkdir()) }
            if (!bundled) external.forEach { file ->
                readShell("cat ${file.path}").use { input ->
                    File(directory, file.name).outputStream().use { output -> input.copyTo(output) }
                }
            }
            // 正しいサイズと異なる内容で、SHA-256の照合失敗を再現する。
            java.io.RandomAccessFile(File(directory, "sensevoice-model.int8.onnx"), "rw").use { it.setLength(239_233_841) }
            java.io.RandomAccessFile(File(directory, "sensevoice-tokens.txt"), "rw").use { it.setLength(315_894) }
            val pcm = File(sandbox, "silence.pcm").apply { writeBytes(ByteArray(FILM_CAPTION_SAMPLE_RATE * 2)) }
            val recognizer = requireNotNull(filmValidationSpeechRecognizer(isolated, FilmSpeechLanguage.Japanese))
            assertTrue(recognizer.recognize(pcm).isEmpty())
            val sample = readShell("cat /data/local/tmp/whisper-ja-real.pcm").use { it.readBytes() }
            assertTrue("日本語の音声素材が必要です", sample.size > FILM_CAPTION_SAMPLE_RATE * 2)
            pcm.writeBytes(sample)
            val captions = recognizer.recognize(pcm)
            val durationMillis = sample.size * 1000L / (2 * FILM_CAPTION_SAMPLE_RATE)
            assertTrue(captions.any { cue -> cue.text.any { it in 'ぁ'..'ゖ' || it in 'ァ'..'ヺ' || it in '一'..'龯' } })
            assertTrue(captions.all { it.startMillis in 0 until it.endMillis && it.endMillis <= durationMillis })
            assertTrue(File(directory, "tiny-encoder.int8.onnx").isFile)
            assertTrue(File(directory, "tiny-decoder.int8.onnx").isFile)
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test fun generatesCaptionsFromTrimmedVideoAndPreservesThemInProjectAndSrt() = runBlocking<Unit> {
        val recognizer = filmValidationSpeechRecognizer(context, FilmSpeechLanguage.English)
        assumeTrue("Whisper同梱版のみ実行する", recognizer != null)
        val speech = copyTmpFixture("whisper-en-real.pcm")
        assumeTrue("英語音声fixtureが必要です", speech != null)
        val video = File.createTempFile("film-speech-video-", ".mp4", context.cacheDir)
        var projectDirectory: File? = null
        try {
            FfmpegRunner.execute(context, listOf(
                "-f", "lavfi", "-i", "color=black:s=160x90:r=10:d=8",
                "-itsoffset", "2", "-f", "s16le", "-ar", "16000", "-ac", "1", "-i", requireNotNull(speech).absolutePath,
                "-c:v", "mpeg4", "-c:a", "aac", "-y", video.absolutePath,
            ))
            val source = ReferencedFile(Uri.fromFile(video), video.name, "video/mp4", ReferencedMediaType.Video,
                video.length(), 8_000, 10f, 160, 90)
            val leading = FilmClip(source, FastEditSettings(end = .125f))
            val clip = FilmClip(source, FastEditSettings(start = .125f, end = .875f, speed = 2f))
            val initial = FilmProject(listOf(leading, clip), selectedId = clip.id)
            val captions = generateFilmClipCaptions(context, initial, requireNotNull(recognizer))
            val cue = captions.cues.first()
            assertTrue(cue.text.contains("hello", ignoreCase = true))
            // 先行クリップ1秒＋トリム後の発話開始1秒を2倍速にした位置。
            assertTrue("字幕開始: ${cue.startMillis}ms", cue.startMillis in 1_350L..1_650L)
            assertTrue(cue.endMillis > cue.startMillis)

            val store = EditorProjectStore(context)
            val entry = store.saveFilm(initial.copy(captions = captions))
            projectDirectory = File(context.filesDir, "fast-edit-projects/${entry.id}")
            val restored = requireNotNull(store.load(entry.id).film).captions
            assertEquals(captions, restored)
            assertEquals(restored.cues.map { Triple(it.text, it.startMillis, it.endMillis) },
                parseFilmSrt(writeFilmSrt(restored.cues)).map { Triple(it.text, it.startMillis, it.endMillis) })
        } finally {
            projectDirectory?.deleteRecursively()
            video.delete()
            speech?.delete()
        }
    }

    @Test fun recognizesRealJapaneseAndEnglishSpeechSilenceLongAndCancel() {
        runBlocking {
        val jaRecognizer = filmValidationSpeechRecognizer(context, FilmSpeechLanguage.Japanese)
        val enRecognizer = filmValidationSpeechRecognizer(context, FilmSpeechLanguage.English)
        assumeTrue("検証ビルド（Whisperモデル同梱）のみ実行する", jaRecognizer != null && enRecognizer != null)

        val jaFile = copyTmpFixture("whisper-ja-real.pcm")
        val enFile = copyTmpFixture("whisper-en-real.pcm")
        assumeTrue("実音声fixtureが端末に配置されている必要がある", jaFile != null && enFile != null)
        try {
        // 1. 日本語実音声の認識と区間時刻
        val jaSegments = jaRecognizer!!.recognize(jaFile!!)
        val jaText = jaSegments.joinToString(" ") { it.text }
        Log.i("FilmSherpaVal", "JA segments=${jaSegments.size} text=[$jaText] ranges=${jaSegments.map { "${it.startMillis}-${it.endMillis}" }}")
        assertTrue("日本語実音声から1件以上の字幕区間が返ること: $jaSegments", jaSegments.isNotEmpty())
        assertTrue("日本語実音声の時刻が妥当であること: $jaSegments", jaSegments.all { it.endMillis > it.startMillis })

        // 2. 英語実音声の認識と精度（キーワード一致）
        val enSegments = enRecognizer!!.recognize(enFile!!)
        val enText = enSegments.joinToString(" ") { it.text }.lowercase()
        Log.i("FilmSherpaVal", "EN segments=${enSegments.size} text=[$enText] ranges=${enSegments.map { "${it.startMillis}-${it.endMillis}" }}")
        assertTrue("英語実音声から1件以上の字幕区間が返ること: $enSegments", enSegments.isNotEmpty())
        assertTrue("英語実音声の認識に期待語(hello/world/subtitle/test)が含まれること: [$enText]",
            listOf("hello", "world", "subtitle", "test").any { it in enText })

        // 3. 完全無音（3秒ゼロPCM）は空結果になること
        val silenceFile = File.createTempFile("whisper-silence-", ".pcm", context.cacheDir)
        val longFile = File.createTempFile("whisper-long-", ".pcm", context.cacheDir)
        try {
            silenceFile.writeBytes(ByteArray(FILM_CAPTION_SAMPLE_RATE * 2 * 3))
            val silenceSegments = enRecognizer.recognize(silenceFile)
            Log.i("FilmSherpaVal", "SILENCE segments=${silenceSegments.size}")
            assertEquals("完全無音は0件になること", 0, silenceSegments.size)

            // 4. 長尺音声（英語音声 + 10秒無音 + 英語音声 ≒ 15秒、10秒窓境界をまたぐ）
            val enBytes = enFile.readBytes()
            val gap10s = ByteArray(FILM_CAPTION_SAMPLE_RATE * 2 * 10)
            longFile.outputStream().use { out ->
                out.write(enBytes)
                out.write(gap10s)
                out.write(enBytes)
            }
            val longSegments = enRecognizer.recognize(longFile)
            Log.i("FilmSherpaVal", "LONG segments=${longSegments.size} ranges=${longSegments.map { "${it.startMillis}-${it.endMillis}:${it.text}" }}")
            assertTrue("長尺音声で複数区間が返ること: $longSegments", longSegments.size >= 2)
            assertTrue("10秒窓を超えた後半区間(startMillis >= 10000)が正しく時刻シフトされること: $longSegments",
                longSegments.any { it.startMillis >= 10_000L })

            // 5. 実行途中の取消（CancellationException で中断）
            var cancelled = false
            val job = async(Dispatchers.IO) {
                try {
                    enRecognizer.recognize(longFile)
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            }
            delay(50L)
            job.cancel()
            runCatching { job.await() }
            assertTrue("認識途中で取消されたこと", job.isCancelled || cancelled)
            Log.i("FilmSherpaVal", "CANCEL verified: isCancelled=${job.isCancelled}, caught=$cancelled")
        } finally {
            silenceFile.delete()
            longFile.delete()
        }
        } finally {
            jaFile?.delete()
            enFile?.delete()
        }
        }
    }

    private fun copyTmpFixture(name: String): File? {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("cat /data/local/tmp/$name")
        val bytes = android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        if (bytes.size < 3200) return null
        return File(context.cacheDir, name).apply { writeBytes(bytes) }
    }
}
