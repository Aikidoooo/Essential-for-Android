package jp.essential.app.feature.fastedit

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import jp.essential.app.core.withMetadataRetriever
import jp.essential.app.feature.files.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal const val FILM_SPEED_MINIMUM = 0.1f
internal const val FILM_SPEED_MAXIMUM = 10f

internal enum class FilmClipEffect {
    None,
    Glitch,
    EasyShake,
    Blur,
    Glow,
    HorizontalBlur,
    VerticalBlur,
    Pixelate,
    GaussianBlur,
    BlurChroma,
    BokehBlur,
    BokehColorful,
    BokehGolden,
    BokehSparkle,
    EyeFocus,
    FocusBlur,
    ChromaGlow,
    EdgeGlow,
    Shine,
    LightLeakDreamy,
    LightLeakSoft,
    LightLeakVintage,
    LightLeakWarm,
    CrtGlow,
    CrtRetro,
    CrtSecurity,
    Glass,
    StainedGlass,
    Blocks,
    Superhive,
    GlitchDigital,
    RgbDrift,
    RgbFlicker,
    RgbPulse,
    ShakeImpact,
    ShakePulse,
    ZoomGrow,
    ZoomPulse,
    ZoomShrink,
}

internal data class FastEditSettings(
    val start: Float = 0f, val end: Float = 1f, val rotation: Int = 0,
    val brightness: Float = 0f, val saturation: Float = 1f, val volume: Float = 1f,
    val mirror: Boolean = false, val flip: Boolean = false,
    val speed: Float = 1f,
    val contrast:Float=1f,
    val filterPreset: FilmFilterPreset = FilmFilterPreset.Original,
    val filterIntensity: Float = 0f,
    val videoStabilization: Boolean = false,
    val audioEnhancement: FilmAudioEnhancement = FilmAudioEnhancement(),
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val scaleMode: FilmScaleMode = FilmScaleMode.Fit,
    val speedKeyframes: List<FilmSpeedKeyframe> = emptyList(),
    val shadows: Float = 0f,
    val midtones: Float = 0f,
    val highlights: Float = 0f,
    val clipEffect: FilmClipEffect = FilmClipEffect.None,
    val clipEffectIntensity: Float = 0f,
    val manualCrop: FilmManualCrop = FilmManualCrop(),
    val opacity: Float = 1f,
    val grading: PhotoColorGrading = PhotoColorGrading(),
    val mixer: PhotoColorMixer = PhotoColorMixer(),
) {
    init {
        require(speed.isFinite() && speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
        require(contrast.isFinite() && contrast in 0f..2f)
        require(clipEffectIntensity.isFinite() && clipEffectIntensity in 0f..100f)
        require(filterIntensity.isFinite() && filterIntensity in 0f..100f)
        require(vignette.isFinite() && vignette in 0f..1f && grain.isFinite() && grain in 0f..1f)
        require(listOf(shadows,midtones,highlights).all { it.isFinite() && it in -1f..1f })
        require(speedKeyframes.size <= FILM_SPEED_KEYFRAME_MAXIMUM && speedKeyframes.zipWithNext().all { (a, b) -> a.sourceMillis < b.sourceMillis })
        require(opacity.isFinite() && opacity in 0f..1f)
    }
}

/** 映像・画像編集設定からFFmpegのビデオフィルタ列を組み立てる。 */
internal fun buildFastEditVideoFilters(
    settings: FastEditSettings,
    hasAlphaSource: Boolean = false,
    isVideo: Boolean = true,
    transparentVideo: Boolean = false,
    reverse: Boolean = false,
    shortSidePixels: Int = 720,
    exifOrientation: Int = ExifInterface.ORIENTATION_NORMAL,
    speedCurveSetpts: String? = null,
): List<String> {
    fun number(value: Float) = String.format(Locale.US, "%.4f", value)
    fun offset(value: Float) = when {
        value < 0f -> number(value)
        value > 0f -> "+${number(value)}"
        else -> ""
    }
    val look = filmYuvLook(settings.filterPreset, settings.filterIntensity)
    val effectiveSettings = settings.copy(
        brightness = (settings.brightness + look.brightnessOffset).coerceIn(-1f, 1f),
        contrast = (settings.contrast * look.contrastMultiplier).coerceIn(0f, 2f),
    )
    val saturation = settings.saturation * look.saturationMultiplier
    val color = "lutyuv=y='${filmLumaExpression(effectiveSettings)}':u=(val-128)*${number(saturation)}+128${offset(look.uOffset)}:v=(val-128)*${number(saturation)}+128${offset(look.vOffset)}"
    // YUVA→RGBAの変換でalphaが丸め直されないよう、元の8bit alphaを最後に戻す。
    val filters = mutableListOf<String>()
    if (!isVideo) filters += exifOrientationFilters(exifOrientation)
    if (isVideo && settings.videoStabilization) filters += "deshake=rx=16:ry=16:edge=mirror:search=exhaustive"
    filters += if (hasAlphaSource) {
        "format=rgba,split=2[filmColor][filmAlpha];[filmAlpha]alphaextract[filmMask];" +
            "[filmColor]format=yuv444p,$color,format=rgba[filmAdjusted];[filmAdjusted][filmMask]alphamerge"
    } else {
        "format=yuv444p,$color"
    }
    filmColorMixerFilter(settings.mixer)?.let(filters::add)
    filmGradingFilter(settings.grading)?.let(filters::add)
    if (settings.mirror) filters += "hflip"
    if (settings.flip) filters += "vflip"
    repeat(settings.rotation.mod(4)) { filters += "transpose=1" }
    filmManualCropFilter(settings.manualCrop)?.let(filters::add)
    if (isVideo) filters += "scale=trunc(iw/2)*2:trunc(ih/2)*2"
    // 反転後に速度のPTSを作り直し、出力が先頭から再生されるようにする。
    if (reverse && speedCurveSetpts == null) filters += listOf("reverse", "setpts=PTS-STARTPTS")
    if (isVideo) {
        filters += speedCurveSetpts ?: "setpts=(PTS-STARTPTS)/${number(settings.speed)}"
    }
    filters += filmClipFinishingFilters(settings, shortSidePixels)
    if (settings.opacity < 1f) {
        val op = number(settings.opacity)
        filters += if (hasAlphaSource) {
            "format=rgba,colorchannelmixer=aa=$op"
        } else {
            "format=rgba,colorchannelmixer=rr=$op:gg=$op:bb=$op"
        }
    }
    if (transparentVideo) filters += "format=yuva420p"
    return filters
}

/** 映像・画像編集設定から単一のFFmpeg `-vf` 用フィルタ文字列を生成する。 */
internal fun buildFastEditFilter(
    settings: FastEditSettings,
    hasAlphaSource: Boolean = false,
    isVideo: Boolean = true,
    transparentVideo: Boolean = false,
    reverse: Boolean = false,
    shortSidePixels: Int = 720,
    exifOrientation: Int = ExifInterface.ORIENTATION_NORMAL,
    speedCurveSetpts: String? = null,
): String = buildFastEditVideoFilters(
    settings = settings,
    hasAlphaSource = hasAlphaSource,
    isVideo = isVideo,
    transparentVideo = transparentVideo,
    reverse = reverse,
    shortSidePixels = shortSidePixels,
    exifOrientation = exifOrientation,
    speedCurveSetpts = speedCurveSetpts,
).joinToString(",")

internal class FastEditEngine(private val context: Context) {
    suspend fun render(file: ReferencedFile, settings: FastEditSettings, videoQuality: Int = 3, reverse: Boolean = false): File = withContext(Dispatchers.IO) {
        require(videoQuality in 1..31)
        require(settings.start >= 0f && settings.end <= 1f && settings.end > settings.start)
        require(settings.speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
        val image = file.type == ReferencedMediaType.Image
        val video = file.type == ReferencedMediaType.Video
        val blankVideo = video && isFilmBlankClip(file)
        val transparentVideo = video && file.mimeType == "video/webm"
        require(image || file.durationMillis > 0) { "長さを取得できないファイルは編集できません" }
        require(!reverse || video) { "逆再生は動画クリップだけに適用できます" }
        val directLocalSource = if (!blankVideo && file.uri.scheme == "file") file.uri.path?.let(::File)?.takeIf(File::isFile) else null
        val copiedSource = if (!blankVideo && directLocalSource == null) File.createTempFile("fast-edit-source-", ".bin", context.cacheDir) else null
        val source = directLocalSource ?: copiedSource
        val output = File.createTempFile("FastEdit-", if (image) ".png" else if (transparentVideo) ".webm" else if (video) ".mp4" else ".m4a", context.cacheDir)
        try {
            if (copiedSource != null) {
                context.contentResolver.openInputStream(file.uri)?.use { input -> copiedSource.outputStream().use { input.copyTo(it) } }
                    ?: error("素材を開けませんでした")
            }
            val imageOrientation = if (image && source != null) runCatching { source.inputStream().use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } }.getOrDefault(ExifInterface.ORIENTATION_NORMAL) else ExifInterface.ORIENTATION_NORMAL
            fun number(value: Float) = String.format(Locale.US, "%.4f", value)
            val shortSide = if ((video || image) && settings.clipEffectIntensity > 0f &&
                settings.clipEffect.usesSpatialSampling) {
                val (width, height) = if (blankVideo) file.widthPixels to file.heightPixels
                else if (image) file.widthPixels.coerceAtLeast(2) to file.heightPixels.coerceAtLeast(2)
                else filmSourceDimensions(context, file)
                filmEffectShortSide(width, height, settings.rotation, settings.manualCrop)
            } else 720
            if (video && !blankVideo && settings.speedKeyframes.isNotEmpty() && source != null) {
                renderSpeedCurve(source, file, settings, videoQuality, output, transparentVideo, shortSide)
                check(output.length() > 0) { "編集結果を作成できませんでした" }
                return@withContext output
            }
            val args = mutableListOf<String>()
            if (blankVideo) {
                val color = filmBlankClipColor(file) ?: "#000000"
                val w = file.widthPixels.coerceAtLeast(2)
                val h = file.heightPixels.coerceAtLeast(2)
                val durationSec = number(file.durationMillis / 1000f * (settings.end - settings.start))
                args += listOf("-f", "lavfi", "-i", "color=c=$color:s=${w}x${h}:r=30:d=$durationSec")
            } else {
                val inputFile = requireNotNull(source)
                if (transparentVideo) args += listOf("-c:v", "libvpx-vp9")
                if (!image && !transparentVideo) args += listOf("-ss", number(file.durationMillis / 1000f * settings.start), "-t", number(file.durationMillis / 1000f * (settings.end - settings.start)))
                if (image) args += "-noautorotate"
                args += listOf("-i", inputFile.absolutePath)
                if (transparentVideo) args += listOf("-ss", number(file.durationMillis / 1000f * settings.start), "-t", number(file.durationMillis / 1000f * (settings.end - settings.start)))
            }
            if (image || video) {
                val filterString = buildFastEditFilter(
                    settings = settings,
                    hasAlphaSource = image || transparentVideo,
                    isVideo = !image,
                    transparentVideo = transparentVideo,
                    reverse = reverse,
                    shortSidePixels = shortSide,
                    exifOrientation = imageOrientation,
                )
                args += listOf("-vf", filterString, "-map", "0:v:0")
                if (image) args += listOf("-map_metadata", "-1", "-frames:v", "1", "-c:v", "png")
                else if (transparentVideo) args += listOf("-c:v", "libvpx-vp9", "-lossless", "1", "-pix_fmt", "yuva420p", "-an")
                else args += listOf("-c:v", "mpeg4", "-threads", "2", "-q:v", videoQuality.toString(), "-pix_fmt", "yuv420p")
            }
            if (!image && !transparentVideo) {
                if (blankVideo || (video && settings.volume == 0f)) args += "-an"
                else {
                    val enhancement = filmAudioEnhancementFilter(settings.audioEnhancement)
                    val sourceAudioFilters = when {
                        reverse -> listOf("areverse", "asetpts=PTS-STARTPTS")
                        video -> listOf("aresample=async=1:first_pts=0")
                        else -> emptyList()
                    }
                    val audioFilters = sourceAudioFilters +
                        listOf(filmAudioSpeedFilter(settings.speed), enhancement).filter(String::isNotBlank) + "volume=${number(settings.volume)}"
                    args += listOf("-map", "0:a:0?", "-af", audioFilters.joinToString(","), "-c:a", "aac", "-b:a", "192k")
                }
                args += listOf("-movflags", "+faststart")
            }
            FfmpegRunner.execute(context, args + listOf("-y", output.absolutePath))
            check(output.length() > 0) { "編集結果を作成できませんでした" }
            output
        } catch (error: Throwable) { output.delete(); throw error }
        finally { copiedSource?.delete() }
    }

    /** 透過動画合成時に元動画の音声トラックだけを同じトリム・速度・エンハンス条件で出力する。 */
    suspend fun renderAudioOnly(file: ReferencedFile, settings: FastEditSettings, reverse: Boolean = false): File? = withContext(Dispatchers.IO) {
        if (file.type != ReferencedMediaType.Video || isFilmBlankClip(file) || settings.volume <= 0f || file.durationMillis <= 0L) return@withContext null
        val directLocalSource = if (file.uri.scheme == "file") file.uri.path?.let(::File)?.takeIf(File::isFile) else null
        val copiedSource = if (directLocalSource == null) File.createTempFile("fast-edit-audio-src-", ".bin", context.cacheDir) else null
        val source = directLocalSource ?: requireNotNull(copiedSource)
        val output = File.createTempFile("FastEditAudio-", ".m4a", context.cacheDir)
        try {
            if (copiedSource != null) {
                context.contentResolver.openInputStream(file.uri)?.use { input -> copiedSource.outputStream().use { input.copyTo(it) } }
                    ?: return@withContext null
            }
            val hasAudio = withMetadataRetriever {
                it.setDataSource(source.absolutePath)
                it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            }
            if (!hasAudio) {
                output.delete()
                return@withContext null
            }
            fun number(value: Float) = String.format(Locale.US, "%.4f", value)
            fun seconds(millis: Long) = String.format(Locale.ROOT, "%.6f", millis / 1000.0)
            if (settings.speedKeyframes.isNotEmpty()) {
                val windowStart = (settings.start * file.durationMillis).toLong()
                val windowEnd = (settings.end * file.durationMillis).toLong()
                val segments = filmSpeedSegments(windowStart, windowEnd, settings.speedKeyframes, settings.speed)
                val graph = speedCurveAudioGraph(segments, windowStart, settings)
                FfmpegRunner.execute(context, listOf(
                    "-ss", seconds(windowStart), "-t", seconds(windowEnd - windowStart), "-i", source.absolutePath,
                    "-filter_complex", graph, "-map", "[aout]",
                    "-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "2", "-y", output.absolutePath,
                ))
            } else {
                val enhancement = filmAudioEnhancementFilter(settings.audioEnhancement)
                val audioFilters = (if (reverse) listOf("areverse", "asetpts=PTS-STARTPTS") else emptyList()) +
                    listOf(filmAudioSpeedFilter(settings.speed), enhancement).filter(String::isNotBlank) + "volume=${number(settings.volume)}"
                FfmpegRunner.execute(context, listOf(
                    "-ss", number(file.durationMillis / 1000f * settings.start),
                    "-t", number(file.durationMillis / 1000f * (settings.end - settings.start)),
                    "-i", source.absolutePath,
                    "-vn", "-map", "0:a:0", "-af", audioFilters.joinToString(","),
                    "-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "2", "-y", output.absolutePath,
                ))
            }
            check(output.length() > 0) { "音声を出力できませんでした" }
            output
        } catch (error: Throwable) {
            output.delete()
            throw error
        } finally {
            copiedSource?.delete()
        }
    }

    /**
     * 速度キーを段階的な速度区間へ分け、各区間の映像PTSと音声テンポを合わせる。
     * 音声は区間ごとにatempoし、連結してからエンハンスと音量を一度だけ掛ける。
     */
    private fun renderSpeedCurve(source: File, file: ReferencedFile, settings: FastEditSettings, videoQuality: Int,
        output: File, transparentVideo: Boolean, shortSide: Int) {
        fun seconds(millis: Long) = String.format(Locale.ROOT, "%.6f", millis / 1000.0)
        val windowStart = (settings.start * file.durationMillis).toLong()
        val windowEnd = (settings.end * file.durationMillis).toLong()
        val segments = filmSpeedSegments(windowStart, windowEnd, settings.speedKeyframes, settings.speed)
        val videoFile = File.createTempFile("fast-edit-curve-video-", if (transparentVideo) ".webm" else ".mp4", context.cacheDir)
        val audioFile = File.createTempFile("fast-edit-curve-audio-", ".m4a", context.cacheDir)
        try {
            val filterString = buildFastEditFilter(
                settings = settings,
                hasAlphaSource = transparentVideo,
                isVideo = true,
                transparentVideo = transparentVideo,
                reverse = false,
                shortSidePixels = shortSide,
                speedCurveSetpts = filmSpeedSetptsExpression(windowStart, segments),
            )
            val videoArgs = mutableListOf<String>()
            if (transparentVideo) videoArgs += listOf("-c:v", "libvpx-vp9")
            videoArgs += listOf("-ss", seconds(windowStart), "-t", seconds(windowEnd - windowStart))
            videoArgs += listOf("-i", source.absolutePath, "-map", "0:v:0", "-an", "-vf", filterString)
            videoArgs += if (transparentVideo) listOf("-c:v", "libvpx-vp9", "-lossless", "1", "-pix_fmt", "yuva420p")
                else listOf("-c:v", "mpeg4", "-threads", "2", "-q:v", videoQuality.toString(), "-pix_fmt", "yuv420p")
            FfmpegRunner.execute(context, videoArgs + listOf("-y", videoFile.absolutePath))
            val hasAudio = !transparentVideo && withMetadataRetriever { it.setDataSource(source.absolutePath); it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" }
            if (hasAudio && settings.volume > 0f) {
                val graph = speedCurveAudioGraph(segments, windowStart, settings)
                FfmpegRunner.execute(context, listOf(
                    "-ss", seconds(windowStart), "-t", seconds(windowEnd - windowStart), "-i", source.absolutePath,
                    "-filter_complex", graph, "-map", "[aout]",
                    "-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-ac", "2", "-y", audioFile.absolutePath))
                FfmpegRunner.execute(context, listOf(
                    "-i", videoFile.absolutePath, "-i", audioFile.absolutePath,
                    "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", "-movflags", "+faststart", "-y", output.absolutePath))
            } else {
                videoFile.copyTo(output, overwrite = true)
            }
        } finally {
            videoFile.delete()
            audioFile.delete()
        }
    }

    private fun speedCurveAudioGraph(segments: List<FilmSpeedSegment>, windowStart: Long, settings: FastEditSettings): String {
        fun seconds(millis: Long) = String.format(Locale.ROOT, "%.6f", millis / 1000.0)
        val parts = mutableListOf<String>()
        val labels = segments.indices.map { "s$it" }
        if (segments.size == 1) {
            val segment = segments.first()
            parts += "[0:a]aresample=async=1:first_pts=0,atrim=start=0:end=${seconds(segment.endMillis - windowStart)},asetpts=PTS-STARTPTS,${filmAudioSpeedFilter(segment.speed)}[s0]"
        } else {
            // トリム開始からの無音を分割前に補い、各区間の素材時刻を維持する。
            parts += "[0:a]aresample=async=1:first_pts=0,asplit=${segments.size}" + labels.joinToString("") { "[$it]" }
            segments.forEachIndexed { index, segment ->
                parts += "[s$index]atrim=start=${seconds(segment.startMillis - windowStart)}:end=${seconds(segment.endMillis - windowStart)}," +
                    "asetpts=PTS-STARTPTS,${filmAudioSpeedFilter(segment.speed)}[o$index]"
            }
            parts += segments.indices.joinToString("") { "[o$it]" } + "concat=n=${segments.size}:v=0:a=1[a]"
        }
        val tail = mutableListOf<String>()
        filmAudioEnhancementFilter(settings.audioEnhancement).takeIf(String::isNotBlank)?.let(tail::add)
        tail += "volume=${String.format(Locale.ROOT, "%.4f", settings.volume)}"
        parts += "[${if (segments.size == 1) "s0" else "a"}]${tail.joinToString(",")}[aout]"
        return parts.joinToString(";")
    }
}

/** EXIFの向きを画素へ適用し、書き出し後に同じ向きが再適用されるのを防ぐ。 */
private fun exifOrientationFilters(orientation: Int): List<String> = when (orientation) {
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> listOf("hflip")
    ExifInterface.ORIENTATION_ROTATE_180 -> listOf("hflip", "vflip")
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> listOf("vflip")
    ExifInterface.ORIENTATION_TRANSPOSE -> listOf("transpose=1", "hflip")
    ExifInterface.ORIENTATION_ROTATE_90 -> listOf("transpose=1")
    ExifInterface.ORIENTATION_TRANSVERSE -> listOf("transpose=2", "hflip")
    ExifInterface.ORIENTATION_ROTATE_270 -> listOf("transpose=2")
    else -> emptyList()
}

/** 音程を保ち、各段階を0.5〜2倍に収めて0.1〜10倍の速度を変える。 */
internal fun filmAudioSpeedFilter(speed: Float): String {
    require(speed.isFinite() && speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM)
    if (speed == 1f) return "anull"
    var remaining = speed
    val stages = mutableListOf<String>()
    while (remaining > 2f) { stages += "atempo=2.0"; remaining /= 2f }
    while (remaining < .5f) { stages += "atempo=0.5"; remaining /= .5f }
    stages += "atempo=${String.format(Locale.ROOT, "%.6f", remaining)}"
    return stages.joinToString(",")
}
