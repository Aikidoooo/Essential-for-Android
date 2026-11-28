package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import jp.essential.app.feature.files.FfmpegRunner
import jp.essential.app.feature.files.MediaFileEngine
import jp.essential.app.feature.files.ReferencedFile
import jp.essential.app.feature.files.ReferencedMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 画像レイヤーの被写体を前景マスクで切り抜き、同じ寸法の透過PNGを作る。
 * 映像のフレームごとの追従は対象外で、画像クリップだけに適用する。
 */
internal suspend fun createFilmCutout(context: Context, file: ReferencedFile): ReferencedFile = withContext(Dispatchers.IO) {
    require(file.type == ReferencedMediaType.Image) { "背景透過は画像だけで使用できます" }
    val engine = MediaFileEngine(context.applicationContext)
    val bitmap = engine.foregroundBitmap(file)
    try {
        val output = File.createTempFile("film-cutout-", ".png", context.cacheDir)
        try {
            output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val base = file.name.substringBeforeLast('.', file.name).ifBlank { "cutout" }
            ReferencedFile(Uri.fromFile(output), "$base-背景透過.png", "image/png", ReferencedMediaType.Image,
                output.length(), widthPixels = bitmap.width, heightPixels = bitmap.height)
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    } finally { bitmap.recycle() }
}

/** フレーム単位で前景を切り出し、合成用の無音アルファ映像を生成する。 */
internal suspend fun createFilmVideoCutout(
    context: Context,
    file: ReferencedFile,
    frameRate: Int,
    onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
): File = withContext(Dispatchers.IO) {
    if (hasFilmLocalCutoutModel(context)) {
        withFilmLocalCutout(context) { foreground ->
            encodeFilmVideoCutout(context, file, frameRate, onProgress, foreground)
        }
    } else {
        MediaFileEngine(context.applicationContext).withSubjectFrameSession { session ->
            encodeFilmVideoCutout(context, file, frameRate, onProgress, session::foregroundBitmap)
        }
    }
}

/** 動画レイヤーの被写体をフレーム単位で切り抜き、透過WebMの参照として返す。 */
internal suspend fun createFilmVideoCutoutReference(
    context: Context,
    file: ReferencedFile,
    frameRate: Int,
    onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
): ReferencedFile {
    val output = createFilmVideoCutout(context, file, frameRate, onProgress)
    val base = file.name.substringBeforeLast('.', file.name).ifBlank { "cutout" }
    val width = if (file.widthPixels > 0) (file.widthPixels + 1) / 2 * 2 else 0
    val height = if (file.heightPixels > 0) (file.heightPixels + 1) / 2 * 2 else 0
    return ReferencedFile(
        uri = Uri.fromFile(output),
        name = "$base-背景透過.webm",
        mimeType = "video/webm",
        type = ReferencedMediaType.Video,
        sizeBytes = output.length(),
        durationMillis = file.durationMillis,
        frameRate = frameRate.toFloat(),
        widthPixels = width,
        heightPixels = height,
    )
}

internal suspend fun encodeFilmVideoCutout(
    context: Context,
    file: ReferencedFile,
    frameRate: Int,
    onProgress: (processed: Int, total: Int) -> Unit,
    foreground: suspend (Bitmap) -> Bitmap,
): File = withContext(Dispatchers.IO) {
    require(file.type == ReferencedMediaType.Video && frameRate > 0)
    val directory = File(context.cacheDir, "film-video-cutout-${UUID.randomUUID()}").apply { check(mkdir()) }
    try {
        val source = File(directory, "source.bin")
        requireNotNull(context.contentResolver.openInputStream(file.uri)) { "素材を開けませんでした" }.use { input ->
            source.outputStream().use { input.copyTo(it) }
        }
        currentCoroutineContext().ensureActive()
        val sequence = File(directory, "frame-%09d.png").absolutePath
        FfmpegRunner.execute(context, listOf(
            "-i", source.absolutePath, "-vf", "fps=$frameRate,scale=ceil(iw/2)*2:ceil(ih/2)*2",
            "-map", "0:v:0", "-an", "-y", sequence,
        ))
        currentCoroutineContext().ensureActive()
        val frames = directory.listFiles().orEmpty().filter { it.extension == "png" }.sortedBy(File::getName)
        check(frames.isNotEmpty()) { "映像フレームがありません" }
        for ((index, frame) in frames.withIndex()) {
            currentCoroutineContext().ensureActive()
            val input = requireNotNull(BitmapFactory.decodeFile(frame.absolutePath))
            try {
                val cutout = foreground(input)
                try {
                    require(cutout.width == input.width && cutout.height == input.height)
                    frame.outputStream().use { check(cutout.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally {
                    if (cutout !== input) cutout.recycle()
                }
            } finally {
                input.recycle()
            }
            onProgress(index + 1, frames.size)
        }
        currentCoroutineContext().ensureActive()
        val output = File.createTempFile("FilmCutout-", ".webm", context.cacheDir)
        try {
            FfmpegRunner.execute(context, listOf(
                "-framerate", frameRate.toString(), "-i", sequence, "-c:v", "libvpx-vp9",
                "-lossless", "1", "-pix_fmt", "yuva420p", "-an", "-y", output.absolutePath,
            ))
            currentCoroutineContext().ensureActive()
            check(output.length() > 0) { "背景除去映像を生成できませんでした" }
            output
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    } finally {
        directory.deleteRecursively()
    }
}

/** 背景除去を戻す。切り抜き済み素材の参照を外し、元素材を残す。 */
internal fun FilmVisualLayer.restoreFilmCutout() =
    if (cutoutFile == null && videoCutoutFile == null) this else copy(cutoutFile = null, videoCutoutFile = null)
