package jp.essential.app.feature.fastedit

import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import java.io.File
import java.util.UUID

internal interface FilmVoiceoverCapture {
    fun start()
    fun amplitude(): Int
    fun finish(): File
    fun cancel()
}

internal fun interface FilmVoiceoverCaptureFactory {
    fun create(context: Context): FilmVoiceoverCapture
}

internal val LocalFilmVoiceoverCaptureFactory = androidx.compose.runtime.staticCompositionLocalOf {
    FilmVoiceoverCaptureFactory(::AndroidFilmVoiceoverCapture)
}

internal val LocalFilmVoiceoverPermissionGranted = androidx.compose.runtime.staticCompositionLocalOf<(Context) -> Boolean> {
    { context -> ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
}

internal val LocalFilmVoiceoverCountdownIntervalMillis = androidx.compose.runtime.staticCompositionLocalOf { 1000L }

/** マイク入力をアプリ内の一時M4Aへ録音する。 */
internal class AndroidFilmVoiceoverCapture(context: Context) : FilmVoiceoverCapture {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var recorder: MediaRecorder? = null
    private var output: File? = null

    override fun start() = synchronized(lock) {
        check(recorder == null)
        val target = File(appContext.cacheDir, "film-voiceover-${UUID.randomUUID()}.m4a")
        val active = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(appContext) else MediaRecorder()
        try {
            active.setAudioSource(MediaRecorder.AudioSource.MIC)
            active.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            active.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            active.setAudioChannels(1)
            active.setAudioSamplingRate(44100)
            active.setAudioEncodingBitRate(128000)
            active.setOutputFile(target.absolutePath)
            active.prepare()
            active.start()
            output = target
            recorder = active
        } catch (error: Throwable) {
            runCatching { active.release() }
            target.delete()
            throw error
        }
    }

    override fun amplitude(): Int = synchronized(lock) {
        recorder?.maxAmplitude?.coerceAtLeast(0) ?: 0
    }

    override fun finish(): File = synchronized(lock) {
        val active = checkNotNull(recorder) { "録音が開始されていません" }
        val target = checkNotNull(output)
        recorder = null
        output = null
        try {
            active.stop()
            check(target.isFile && target.length() > 0L) { "録音データがありません" }
            target
        } catch (error: Throwable) {
            target.delete()
            throw error
        } finally {
            runCatching { active.release() }
        }
    }

    override fun cancel() { synchronized(lock) {
        val active = recorder
        val target = output
        recorder = null
        output = null
        try {
            if (active != null) runCatching { active.stop() }
        } finally {
            runCatching { active?.release() }
            target?.delete()
        }
    } }
}

internal fun filmVoiceoverTrack(file: File, durationMillis: Long, offsetMillis: Long): FilmAudioTrack {
    require(file.isFile && file.length() > 0L && durationMillis > 0L && offsetMillis >= 0L)
    val reference = ReferencedFile(Uri.fromFile(file), file.name, "audio/mp4", ReferencedMediaType.Audio,
        file.length(), durationMillis)
    return FilmAudioTrack(reference, offsetMillis = offsetMillis)
}

internal fun inspectFilmVoiceover(file: File, offsetMillis: Long): FilmAudioTrack {
    require(file.isFile && file.length() > 0L)
    val duration = withMetadataRetriever {
        it.setDataSource(file.absolutePath)
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } ?: 0L
    return filmVoiceoverTrack(file, duration, offsetMillis)
}
