package jp.essential.app.feature.fastedit

import android.content.Context
import jp.essential.app.BuildConfig
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale

internal const val FILM_CAPTION_SAMPLE_RATE = 16_000
private val filmSpeechModelMutex = Mutex()

internal suspend fun InputStream.copyFilmCaptionInput(output: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    val coroutine = currentCoroutineContext()
    while (true) {
        coroutine.ensureActive()
        val count = read(buffer)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}

internal enum class FilmSpeechLanguage(val code: String, val label: String) {
    Japanese("ja", "日本語"),
    English("en", "英語"),
}

private data class FilmSpeechModelFile(val name: String, val size: Long, val sha256: String) {
    val assetName get() = if (name.endsWith(".onnx")) "$name.bin" else name

    suspend fun matches(file: File): Boolean {
        if (!file.isFile || file.length() != size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }.equals(sha256, ignoreCase = true)
    }
}

private val filmValidationModels = listOf(
    FilmSpeechModelFile("tiny-encoder.int8.onnx", 12_937_772, "D24FB083AE3B1041FC24E97971D60E280C9342201FBB67B0AB428A8B4A51A434"),
    FilmSpeechModelFile("tiny-decoder.int8.onnx", 89_855_401, "D2FECE8DD42771F1DF975C6C0445770D0C292BF7547C2CAE04A6C0CC57540925"),
    FilmSpeechModelFile("tiny-tokens.txt", 816_730, "B34B360DBB493E781E479794586D661700670D65564001F23024971D1F2FA126"),
)
private val filmSenseVoiceModels = listOf(
    FilmSpeechModelFile("sensevoice-model.int8.onnx", 239_233_841, "C71F0CE00BEC95B07744E116345E33D8CBBE08CEF896382CF907BF4B51A2CD51"),
    FilmSpeechModelFile("sensevoice-tokens.txt", 315_894, "F449EB28DC567533D7FA59BE34E2ABCA8784F771850C78A47FB731A31429A1DC"),
)

/** 入力は16 kHzのモノラルPCM。結果の時刻はPCMの先頭を基準とする。 */
internal fun interface FilmSpeechRecognizer {
    suspend fun recognize(pcm: File): List<FilmSpeechSegment>
}

/** 組み込まれた認識器と、配置済みまたは同梱のモデルを使用する。 */
internal fun filmValidationSpeechRecognizer(context: Context, language: FilmSpeechLanguage): FilmSpeechRecognizer? {
    return filmValidationSpeechRecognizer(context, language, allowSenseVoice = true)
}

private fun filmValidationSpeechRecognizer(
    context: Context,
    language: FilmSpeechLanguage,
    allowSenseVoice: Boolean,
): FilmSpeechRecognizer? {
    val directory = File(context.filesDir, "film-speech-model")
    val senseVoiceFiles = filmSenseVoiceModels.map { File(directory, it.name) }
    val useSenseVoice = allowSenseVoice && BuildConfig.DEBUG && language == FilmSpeechLanguage.Japanese && filmSenseVoiceModels.zip(senseVoiceFiles).all { (model, file) ->
        file.isFile && file.length() == model.size
    }
    val type = try {
        val className = if (useSenseVoice) "FilmSenseVoiceSpeechRecognizer" else "FilmSherpaSpeechRecognizer"
        Class.forName("jp.essential.app.feature.fastedit.$className", false, context.classLoader)
    } catch (_: ClassNotFoundException) {
        return null
    }
    if (useSenseVoice) return FilmSpeechRecognizer { pcm ->
        val recognizer = withContext(Dispatchers.IO) {
            if (filmSenseVoiceModels.zip(senseVoiceFiles).all { (model, file) -> model.matches(file) }) {
                type.getConstructor(File::class.java, File::class.java)
                    .newInstance(senseVoiceFiles[0], senseVoiceFiles[1]) as FilmSpeechRecognizer
            } else {
                checkNotNull(filmValidationSpeechRecognizer(context, language, allowSenseVoice = false)) {
                    "日本語の認識モデルを確認できませんでした"
                }
            }
        }
        recognizer.recognize(pcm)
    }
    val files = filmValidationModels.map { File(directory, it.name) }
    val assets = context.assets.list("").orEmpty().toSet()
    if (filmValidationModels.zip(files).any { (model, file) ->
        (!file.isFile || file.length() != model.size) && model.assetName !in assets
    }) return null
    return FilmSpeechRecognizer { pcm ->
        withContext(Dispatchers.IO) {
            filmSpeechModelMutex.withLock {
                check(directory.mkdirs() || directory.isDirectory)
                for ((model, file) in filmValidationModels.zip(files)) {
                    if (!model.matches(file)) {
                        check(model.assetName in assets) { "認識モデルを確認できませんでした" }
                        val temporary = File.createTempFile("film-model-", ".tmp", directory)
                        try {
                            context.assets.open(model.assetName).use { input ->
                                temporary.outputStream().use { output -> input.copyFilmCaptionInput(output) }
                            }
                            check(model.matches(temporary)) { "認識モデルを確認できませんでした" }
                            currentCoroutineContext().ensureActive()
                            check(temporary.renameTo(file)) { "認識モデルを準備できませんでした" }
                        } finally {
                            temporary.delete()
                        }
                    }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        val recognizer = type.getConstructor(File::class.java, File::class.java, File::class.java, String::class.java)
            .newInstance(files[0], files[1], files[2], language.code) as FilmSpeechRecognizer
        recognizer.recognize(pcm)
    }
}

internal suspend fun generateFilmClipCaptions(
    context: Context,
    project: FilmProject,
    recognizer: FilmSpeechRecognizer,
): FilmCaptions {
    val existing = project.captions
    val remaining = 1000 - existing.cues.size
    require(remaining > 0) { "字幕の上限に達しました" }
    val clip = project.selected
    val generated = withFilmCaptionAudio(context, clip) { pcm ->
        filmSpeechCaptions(recognizer.recognize(pcm), clip, project.offsetOf(clip.id), remaining)
    }
    return existing.copy(cues = existing.cues + generated)
}

/** 認識器にはトリム済みのモノラル16bit PCMを一時ファイルとして渡す。 */
internal suspend fun <T> withFilmCaptionAudio(
    context: Context,
    clip: FilmClip,
    recognize: suspend (File) -> T,
): T = withContext(Dispatchers.IO) {
    require(clip.file.type == ReferencedMediaType.Video && clip.freeze == null && clip.sourcePhoto == null && !clip.reverse)
    val duration = clip.sourceEndMillis - clip.sourceStartMillis
    require(duration > 0)
    val source = File.createTempFile("film-caption-source-", ".bin", context.cacheDir)
    try {
        val pcm = File.createTempFile("film-caption-audio-", ".pcm", context.cacheDir)
        try {
            val input = requireNotNull(context.contentResolver.openInputStream(clip.file.uri)) { "素材を開けませんでした" }
            input.use { stream -> source.outputStream().use { stream.copyFilmCaptionInput(it) } }
            currentCoroutineContext().ensureActive()
            fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
            FfmpegRunner.execute(context, listOf(
                "-ss", seconds(clip.sourceStartMillis), "-i", source.absolutePath,
                "-t", seconds(duration), "-map", "0:a:0", "-vn",
                // 音声トラックの開始が遅い場合も、PCMの先頭をトリム開始に合わせる。
                "-af", "aresample=$FILM_CAPTION_SAMPLE_RATE:async=1:first_pts=0",
                "-ac", "1", "-ar", FILM_CAPTION_SAMPLE_RATE.toString(),
                "-c:a", "pcm_s16le", "-f", "s16le", "-y", pcm.absolutePath,
            ))
            check(pcm.length() >= 2) { "認識できる音声がありません" }
            recognize(pcm)
        } finally {
            pcm.delete()
        }
    } finally {
        source.delete()
    }
}
