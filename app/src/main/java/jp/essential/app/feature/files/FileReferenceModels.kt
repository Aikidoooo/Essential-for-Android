package jp.essential.app.feature.files

import android.net.Uri

enum class ReferencedMediaType(val label: String) {
    Image("画像"),
    Video("動画"),
    Audio("音声"),
}

data class ReferencedFile(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val type: ReferencedMediaType,
    val sizeBytes: Long,
    val durationMillis: Long = 0L,
    val frameRate: Float = 0f,
    val widthPixels: Int = 0,
    val heightPixels: Int = 0,
    val videoCodec: String = "",
    val isDolbyVision: Boolean = false,
    val colorFormatLabel: String = "",
)

/** ファイル参照で変換・出力できる動画コンテナ拡張子。 */
enum class VideoContainerFormat(
    val extension: String,
    val mimeType: String,
    val ffmpegFormat: String,
    val label: String,
    val isAudioOnly: Boolean = false,
) {
    MP4("mp4", "video/mp4", "mp4", ".mp4"),
    MOV("mov", "video/quicktime", "mov", ".mov"),
    MKV("mkv", "video/x-matroska", "matroska", ".mkv"),
    WEBM("webm", "video/webm", "webm", ".WebM"),
    MP3("mp3", "audio/mpeg", "mp3", ".mp3", isAudioOnly = true),
    M4A("m4a", "audio/mp4", "mp4", ".m4a", isAudioOnly = true),
    WAV("wav", "audio/wav", "wav", ".wav", isAudioOnly = true),
}

/** 拡張子が一般的な動画コンテナかを判定する（MIME不明なMKV等の補完用）。 */
internal fun isVideoFileExtension(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("mp4", "mov", "mkv", "m4v", "webm", "3gp", "avi")
}

/** 文字列メタデータに Dolby Vision を示す識別子が含まれるか判定する。 */
internal fun isDolbyVisionDescriptor(vararg fields: String?): Boolean {
    val combined = fields.filterNotNull().joinToString(" ").lowercase()
    if (combined.isBlank()) return false
    return combined.contains("video/dolby-vision") ||
        combined.contains("dolby vision") ||
        combined.contains("dolby_vision") ||
        combined.contains("dovi") ||
        Regex("""\b(dvhe|dvh1|dvav|dva1|dvcc|dvvc)\b""").containsMatchIn(combined)
}

/** MP4 / MOV 等のヘッダバイト列に Dolby Vision ボックス／タグが存在するか判定する。 */
internal fun containsIsoBmffDolbyVisionBox(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    val markers = listOf(
        byteArrayOf('d'.code.toByte(), 'v'.code.toByte(), 'c'.code.toByte(), 'C'.code.toByte()),
        byteArrayOf('d'.code.toByte(), 'v'.code.toByte(), 'v'.code.toByte(), 'C'.code.toByte()),
        byteArrayOf('d'.code.toByte(), 'v'.code.toByte(), 'h'.code.toByte(), '1'.code.toByte()),
        byteArrayOf('d'.code.toByte(), 'v'.code.toByte(), 'h'.code.toByte(), 'e'.code.toByte()),
        byteArrayOf('d'.code.toByte(), 'v'.code.toByte(), 'a'.code.toByte(), '1'.code.toByte()),
        byteArrayOf('d'.code.toByte(), 'v'.code.toByte(), 'a'.code.toByte(), 'v'.code.toByte()),
    )
    for (index in 0..(bytes.size - 4)) {
        val b0 = bytes[index]
        if (b0 != 'd'.code.toByte()) continue
        for (marker in markers) {
            if (bytes[index + 1] == marker[1] && bytes[index + 2] == marker[2] && bytes[index + 3] == marker[3]) {
                return true
            }
        }
    }
    return false
}

/** 動画コンテナ・音声フォーマット（mp4 / mov / mkv / WebM / mp3 / m4a / wav）変換用の FFmpeg 引数リストを生成する。 */
internal fun buildVideoContainerConvertArguments(
    inputPath: String,
    outputPath: String,
    format: VideoContainerFormat,
    copyStreams: Boolean,
    webmAudioCodec: String = "libopus",
): List<String> = buildList {
    if (format.isAudioOnly) {
        addAll(listOf("-i", inputPath, "-vn"))
        when (format) {
            VideoContainerFormat.MP3 -> addAll(listOf("-c:a", "libmp3lame", "-q:a", "2", "-f", format.ffmpegFormat))
            VideoContainerFormat.M4A -> addAll(listOf("-c:a", "aac", "-b:a", "192k", "-f", format.ffmpegFormat, "-movflags", "+faststart"))
            VideoContainerFormat.WAV -> addAll(listOf("-c:a", "pcm_s16le", "-f", format.ffmpegFormat))
            else -> error("未対応の音声フォーマットです: ${format.extension}")
        }
        addAll(listOf("-y", outputPath))
        return@buildList
    }
    addAll(listOf("-i", inputPath, "-map", "0:v:0", "-map", "0:a?"))
    if (copyStreams) {
        addAll(listOf("-c", "copy"))
    } else if (format == VideoContainerFormat.WEBM) {
        addAll(
            listOf(
                "-c:v", "libvpx-vp9",
                "-crf", "32",
                "-b:v", "0",
                "-deadline", "realtime",
                "-cpu-used", "6",
                "-pix_fmt", "yuv420p",
                "-c:a", webmAudioCodec,
                "-b:a", "128k",
            ),
        )
    } else {
        addAll(listOf("-c:v", "mpeg4", "-q:v", "2", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "192k"))
    }
    addAll(listOf("-f", format.ffmpegFormat))
    if (format == VideoContainerFormat.MP4 || format == VideoContainerFormat.MOV) {
        addAll(listOf("-movflags", "+faststart"))
    }
    addAll(listOf("-y", outputPath))
}

/** Dolby Vision を除去し標準 BT.709 SDR 動画へ変換する FFmpeg 引数リストを生成する。 */
internal fun buildDolbyVisionRemovalArguments(
    inputPath: String,
    outputPath: String,
    format: VideoContainerFormat,
    videoFilter: String? = null,
): List<String> = buildList {
    val videoFormat = if (format.isAudioOnly) VideoContainerFormat.MP4 else format
    addAll(listOf("-i", inputPath, "-map", "0:v:0", "-map", "0:a?", "-map_metadata", "-1"))
    if (!videoFilter.isNullOrBlank()) {
        addAll(listOf("-vf", videoFilter))
    }
    if (videoFormat == VideoContainerFormat.WEBM) {
        addAll(
            listOf(
                "-c:v", "libvpx-vp9",
                "-crf", "30",
                "-b:v", "0",
                "-deadline", "realtime",
                "-cpu-used", "6",
                "-pix_fmt", "yuv420p",
                "-color_primaries", "bt709",
                "-color_trc", "bt709",
                "-colorspace", "bt709",
                "-color_range", "tv",
                "-c:a", "libopus",
                "-b:a", "128k",
                "-f", videoFormat.ffmpegFormat,
            ),
        )
    } else {
        addAll(
            listOf(
                "-c:v", "mpeg4",
                "-q:v", "2",
                "-pix_fmt", "yuv420p",
                "-color_primaries", "bt709",
                "-color_trc", "bt709",
                "-colorspace", "bt709",
                "-color_range", "tv",
                "-c:a", "aac",
                "-b:a", "192k",
                "-f", videoFormat.ffmpegFormat,
            ),
        )
    }
    if (videoFormat == VideoContainerFormat.MP4 || videoFormat == VideoContainerFormat.MOV) {
        addAll(listOf("-movflags", "+faststart"))
    }
    addAll(listOf("-y", outputPath))
}

/** 元ファイル名から拡張子・接尾辞を反映した出力表示名を作成する。 */
internal fun buildConvertedDisplayName(
    originalName: String,
    suffix: String?,
    targetExtension: String,
): String {
    val cleanExt = targetExtension.trimStart('.').lowercase()
    val base = originalName.substringBeforeLast('.', originalName).ifBlank { "Essential-video" }
    val tag = suffix?.trim()?.takeIf { it.isNotEmpty() }
    return if (tag != null) "${base}_${tag}.$cleanExt" else "${base}.$cleanExt"
}

/** 壊れたメタデータでもレイアウトを破綻させないプレビュー縦横比。 */
internal fun adaptivePreviewAspectRatio(widthPixels: Int, heightPixels: Int): Float =
    (widthPixels.coerceAtLeast(1).toFloat() / heightPixels.coerceAtLeast(1)).coerceIn(0.45f, 2.4f)

internal fun isPortraitPreview(aspectRatio: Float): Boolean = aspectRatio < 0.9f

/** 回転メタデータを反映した、画面に表示すべき動画寸法。 */
internal fun displayVideoDimensions(encodedWidth: Int, encodedHeight: Int, rotationDegrees: Int): Pair<Int, Int> =
    if (rotationDegrees.mod(180) == 0) encodedWidth to encodedHeight else encodedHeight to encodedWidth

enum class GifPreset(val label: String, val fps: Int, val width: Int) {
    Compact("軽量", 8, 480),
    Standard("標準", 12, 720),
    Smooth("なめらか", 20, 960),
}
