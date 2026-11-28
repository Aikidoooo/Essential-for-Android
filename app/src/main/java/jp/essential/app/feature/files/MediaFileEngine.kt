package jp.essential.app.feature.files

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import jp.essential.app.core.ContainerProbeResult
import jp.essential.app.core.EssentialCore

internal data class SubjectAlphaMask(val left:Int,val top:Int,val width:Int,val height:Int,val alpha:ByteArray) {
    init { require(left>=0 && top>=0 && width>0 && height>0 && width.toLong()*height==alpha.size.toLong()) }
}

class MediaFileEngine(private val context: Context) {
    fun inspect(uri: Uri): ReferencedFile {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        var name = "Essential-file"
        var size = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.getString(0) ?: name
                size = if (cursor.isNull(1)) 0L else cursor.getLong(1)
            }
        }
        val isKnownMime = mime.startsWith("image/") ||
            mime.startsWith("video/") ||
            mime.startsWith("audio/") ||
            mime.contains("matroska", ignoreCase = true) ||
            isVideoFileExtension(name)

        // 画像以外の可能性が高い場合は最初にゼロコピーの Rust コンテナパーサーを1回だけ走らせる。
        val rustProbe: ContainerProbeResult? = if (!mime.startsWith("image/") && EssentialCore.isAvailable) {
            runCatching {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    EssentialCore.inspectContainer(pfd)
                }
            }.getOrNull()
        } else {
            null
        }

        val inferredByMetadata = if (isKnownMime) {
            null
        } else if (rustProbe != null) {
            when (rustProbe.mediaType) {
                "video" -> ReferencedMediaType.Video
                "audio" -> ReferencedMediaType.Audio
                else -> null
            }
        } else {
            detectReferencedTypeFromContent(uri)
        }

        val type = when {
            mime.startsWith("image/") -> ReferencedMediaType.Image
            mime.startsWith("video/") || mime.contains("matroska", ignoreCase = true) || isVideoFileExtension(name) -> ReferencedMediaType.Video
            mime.startsWith("audio/") -> ReferencedMediaType.Audio
            inferredByMetadata != null -> inferredByMetadata
            else -> error("画像・動画・音声ファイルだけを参照できます")
        }
        val resolvedMime = if (mime.isNotBlank() && mime != "application/octet-stream") {
            mime
        } else if (type == ReferencedMediaType.Video) {
            mimeFor(name.substringAfterLast('.', "mp4"))
        } else {
            mime
        }
        var duration = rustProbe?.durationMillis ?: 0L
        var frameRate = rustProbe?.frameRate ?: 0f
        var widthPixels = rustProbe?.width ?: 0
        var heightPixels = rustProbe?.height ?: 0
        var videoCodec = rustProbe?.codec ?: ""
        var isDolbyVision = rustProbe?.isDolbyVision ?: isDolbyVisionDescriptor(resolvedMime)
        var colorFormatLabel = if (isDolbyVision) "Dolby Vision" else ""

        val needRetriever = type != ReferencedMediaType.Image &&
            (duration == 0L || (type == ReferencedMediaType.Video && (widthPixels == 0 || heightPixels == 0 || frameRate == 0f)))
        if (needRetriever) {
            runCatching {
                jp.essential.app.core.withMetadataRetriever { retriever ->
                    retriever.setDataSource(context, uri)
                    if (duration == 0L) {
                        duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    }
                    if (type == ReferencedMediaType.Video) {
                        if (frameRate == 0f) {
                            frameRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
                        }
                        if (widthPixels == 0 || heightPixels == 0) {
                            val encodedWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                            val encodedHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                            val displayDimensions = displayVideoDimensions(encodedWidth, encodedHeight, rotation)
                            widthPixels = displayDimensions.first
                            heightPixels = displayDimensions.second
                        }
                    }
                }
            }
        }

        if (type == ReferencedMediaType.Video && (videoCodec.isBlank() || (!isDolbyVision && rustProbe == null))) {
            val probe = inspectVideoCodecAndDolbyVision(uri, resolvedMime, allowHeavyScan = rustProbe == null)
            if (videoCodec.isBlank()) videoCodec = probe.first
            if (probe.second) isDolbyVision = true
            if (isDolbyVision) colorFormatLabel = "Dolby Vision"
        }

        return ReferencedFile(
            uri = uri,
            name = name,
            mimeType = resolvedMime,
            type = type,
            sizeBytes = size,
            durationMillis = duration,
            frameRate = frameRate,
            widthPixels = widthPixels,
            heightPixels = heightPixels,
            videoCodec = videoCodec,
            isDolbyVision = isDolbyVision,
            colorFormatLabel = colorFormatLabel,
        )
    }

    /** 参照した動画を指定コンテナ拡張子・音声形式（mp4 / mov / mkv / WebM / mp3 / m4a / wav）へ変換して Download/Essential へ保存する。 */
    suspend fun convertVideoExtension(file: ReferencedFile, targetFormat: VideoContainerFormat): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "拡張子変更は動画だけで使用できます" }
        val output = tempFile("converted", targetFormat.extension)
        try {
            executeWithReadableInput(file) { sourcePath ->
                if (targetFormat.isAudioOnly) {
                    runFfmpeg(buildVideoContainerConvertArguments(sourcePath, output.absolutePath, targetFormat, copyStreams = false) + listOf("-threads", "0"))
                } else {
                    val copyResult = runCatching {
                        runFfmpeg(buildVideoContainerConvertArguments(sourcePath, output.absolutePath, targetFormat, copyStreams = true))
                    }
                    if (copyResult.isFailure || !output.exists() || output.length() <= 0L) {
                        output.delete()
                        val transcodeResult = runCatching {
                            runFfmpeg(buildVideoContainerConvertArguments(sourcePath, output.absolutePath, targetFormat, copyStreams = false) + listOf("-threads", "0"))
                        }
                        if ((transcodeResult.isFailure || !output.exists() || output.length() <= 0L) && targetFormat == VideoContainerFormat.WEBM) {
                            output.delete()
                            runFfmpeg(
                                buildVideoContainerConvertArguments(
                                    sourcePath,
                                    output.absolutePath,
                                    targetFormat,
                                    copyStreams = false,
                                    webmAudioCodec = "libvorbis",
                                ) + listOf("-threads", "0"),
                            )
                        } else {
                            transcodeResult.getOrThrow()
                        }
                    }
                }
            }
            val targetName = buildConvertedDisplayName(file.name, null, targetFormat.extension)
            publishFile(output, targetFormat.mimeType, targetName)
        } finally {
            output.delete()
        }
    }

    /** Dolby Vision 動画を Dolby Vision 非使用の標準 SDR 動画へ変換して Download/Essential へ保存する。 */
    suspend fun convertDolbyVisionToStandard(
        file: ReferencedFile,
        targetFormat: VideoContainerFormat = VideoContainerFormat.MP4,
    ): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "Dolby Vision変換は動画だけで使用できます" }
        val effectiveFormat = if (targetFormat.isAudioOnly) VideoContainerFormat.MP4 else targetFormat
        val output = tempFile("sdr-standard", effectiveFormat.extension)
        val filterCandidates = listOf(
            "zscale=t=linear:npl=100,format=gbrpf32le,tonemap=hable:desat=0,zscale=p=bt709:t=bt709:m=bt709:r=tv,format=yuv420p",
            "colorspace=all=bt709:fast=1,format=yuv420p",
            "format=yuv420p",
        )
        try {
            var lastError: Throwable? = null
            var succeeded = false
            executeWithReadableInput(file) { sourcePath ->
                for (filter in filterCandidates) {
                    output.delete()
                    val attempt = runCatching {
                        runFfmpeg(buildDolbyVisionRemovalArguments(sourcePath, output.absolutePath, effectiveFormat, filter) + listOf("-threads", "0"))
                    }
                    if (attempt.isSuccess && output.exists() && output.length() > 0L) {
                        succeeded = true
                        break
                    }
                    lastError = attempt.exceptionOrNull()
                }
            }
            if (!succeeded) {
                throw lastError ?: IllegalStateException("Dolby Vision非使用の動画へ変換できませんでした")
            }
            val outputUri = Uri.fromFile(output)
            val rustVerify = if (EssentialCore.isAvailable) {
                runCatching {
                    context.contentResolver.openFileDescriptor(outputUri, "r")?.use { pfd ->
                        EssentialCore.inspectContainer(pfd)
                    }
                }.getOrNull()
            } else {
                null
            }
            val stillDolby = rustVerify?.isDolbyVision
                ?: inspectVideoCodecAndDolbyVision(outputUri, effectiveFormat.mimeType, allowHeavyScan = true).second
            check(!stillDolby) { "変換後もDolby Vision情報が残っています" }
            val targetName = buildConvertedDisplayName(file.name, "standard", effectiveFormat.extension)
            publishFile(output, effectiveFormat.mimeType, targetName)
        } finally {
            output.delete()
        }
    }

    /** キャッシュ複製を極力避け、ダイレクトパス／SAF直読を優先して入力パスを解決する。 */
    internal fun <T> executeWithReadableInput(file: ReferencedFile, block: (String) -> T): T {
        val uri = file.uri
        if (uri.scheme == "file") {
            val direct = uri.path?.takeIf { File(it).isFile }
            if (direct != null) return block(direct)
        }
        val canUseSafDirect = uri.scheme == "content" && FfmpegRunner.usesMaintainedFfmpegKit()
        if (canUseSafDirect) {
            val safPath = runCatching { com.arthenica.ffmpegkit.FFmpegKitConfig.getSafParameterForRead(context, uri) }.getOrNull()
            if (!safPath.isNullOrBlank()) {
                val attempt = runCatching { block(safPath) }
                if (attempt.isSuccess) return attempt.getOrThrow()
            }
        }
        val cached = copyToCache(file)
        return try {
            block(cached.absolutePath)
        } finally {
            cached.delete()
        }
    }

    private fun inspectVideoCodecAndDolbyVision(
        uri: Uri,
        mimeHint: String,
        allowHeavyScan: Boolean = true,
    ): Pair<String, Boolean> {
        var detectedCodec = ""
        var dolby = isDolbyVisionDescriptor(mimeHint)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val trackMime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!trackMime.startsWith("video/")) continue
                detectedCodec = trackMime.substringAfter("video/").uppercase()
                val csdText = runCatching {
                    val buf = format.getByteBuffer("csd-0") ?: return@runCatching ""
                    val dup = buf.duplicate()
                    val arr = ByteArray(minOf(dup.remaining(), 4096))
                    dup.get(arr)
                    if (containsIsoBmffDolbyVisionBox(arr)) "dovi" else ""
                }.getOrDefault("")
                val codecString = runCatching { format.getString("codecs-string") }.getOrNull()
                if (isDolbyVisionDescriptor(trackMime, codecString, format.toString(), csdText)) {
                    dolby = true
                }
                break
            }
        } catch (_: Throwable) {
            // 非標準コンテナ等はヘッダスキャン / FFprobe へフォールバックする。
        } finally {
            runCatching { extractor.release() }
        }

        if (!dolby && allowHeavyScan) {
            // 先頭・末尾のコンテナヘッダ（ftyp/moov 内の dvcC/dvvC/dvh1/dvhe ボックス）を確認する。
            val boxDetected = runCatching {
                val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val head = ByteArray(minOf(262_144, if (size > 0) size.toInt() else 262_144))
                    val readHead = readUpTo(stream, head)
                    if (containsIsoBmffDolbyVisionBox(head.copyOf(readHead))) return@runCatching true
                    if (size > 524_288L) {
                        var toSkip = size - 262_144L - readHead
                        while (toSkip > 0L) {
                            val skipped = stream.skip(toSkip)
                            if (skipped <= 0L) break
                            toSkip -= skipped
                        }
                        val tail = ByteArray(262_144)
                        val readTail = readUpTo(stream, tail)
                        if (containsIsoBmffDolbyVisionBox(tail.copyOf(readTail))) return@runCatching true
                    }
                    false
                } ?: false
            }.getOrDefault(false)
            if (boxDetected) dolby = true
        }

        if (!dolby && allowHeavyScan && FfmpegRunner.usesMaintainedFfmpegKit()) {
            val probeText = runCatching {
                val path = if (uri.scheme == "file") uri.path
                else com.arthenica.ffmpegkit.FFmpegKitConfig.getSafParameterForRead(context, uri)
                if (path.isNullOrBlank()) null
                else {
                    val session = com.arthenica.ffmpegkit.FFprobeKit.executeWithArguments(
                        arrayOf("-v", "quiet", "-print_format", "json", "-show_streams", path),
                    )
                    session.output
                }
            }.getOrNull()
            if (isDolbyVisionDescriptor(probeText)) dolby = true
        }
        return detectedCodec to dolby
    }

    private fun readUpTo(stream: java.io.InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val count = stream.read(buffer, total, buffer.size - total)
            if (count <= 0) break
            total += count
        }
        return total
    }

    private fun detectReferencedTypeFromContent(uri: Uri): ReferencedMediaType? {
        val extractor = MediaExtractor()
        val fromExtractor = runCatching {
            extractor.setDataSource(context, uri, null)
            var hasVideo = false
            var hasAudio = false
            for (index in 0 until extractor.trackCount) {
                val trackMime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                if (trackMime.startsWith("video/")) hasVideo = true
                if (trackMime.startsWith("audio/")) hasAudio = true
            }
            when {
                hasVideo -> ReferencedMediaType.Video
                hasAudio -> ReferencedMediaType.Audio
                else -> null
            }
        }.getOrNull()
        runCatching { extractor.release() }
        if (fromExtractor != null) return fromExtractor

        val fromRetriever = runCatching {
            jp.essential.app.core.withMetadataRetriever { retriever ->
                retriever.setDataSource(context, uri)
                when {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" -> ReferencedMediaType.Video
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" -> ReferencedMediaType.Audio
                    else -> null
                }
            }
        }.getOrNull()
        if (fromRetriever != null) return fromRetriever

        if (FfmpegRunner.usesMaintainedFfmpegKit()) {
            val probeOutput = runCatching {
                val path = if (uri.scheme == "file") uri.path
                else com.arthenica.ffmpegkit.FFmpegKitConfig.getSafParameterForRead(context, uri)
                if (path.isNullOrBlank()) null
                else com.arthenica.ffmpegkit.FFprobeKit.executeWithArguments(
                    arrayOf("-v", "quiet", "-print_format", "json", "-show_streams", path),
                ).output
            }.getOrNull().orEmpty()
            if (probeOutput.contains("\"codec_type\": \"video\"") || probeOutput.contains("\"codec_type\":\"video\"")) {
                return ReferencedMediaType.Video
            }
            if (probeOutput.contains("\"codec_type\": \"audio\"") || probeOutput.contains("\"codec_type\":\"audio\"")) {
                return ReferencedMediaType.Audio
            }
        }
        return null
    }

    suspend fun compress(file: ReferencedFile, targetMegabytes: Int): String = withContext(Dispatchers.IO) {
        require(targetMegabytes in 1..500) { "目標サイズは1〜500MBで指定してください" }
        if (file.sizeBytes in 1..(targetMegabytes.toLong() * MEBIBYTE)) {
            val cached = copyToCache(file)
            return@withContext try {
                publishFile(cached, mimeFor(file.name.substringAfterLast('.', "")))
            } finally {
                cached.delete()
            }
        }
        when (file.type) {
            ReferencedMediaType.Image -> compressImage(file, targetMegabytes)
            ReferencedMediaType.Video -> compressVideo(file, targetMegabytes)
            ReferencedMediaType.Audio -> compressAudio(file, targetMegabytes)
        }
    }

    internal inner class SubjectFrameSession internal constructor(private val segmenter: SubjectSegmenter,private val multipleSubjects:Boolean) {
        suspend fun foregroundBitmap(bitmap:Bitmap):Bitmap=requireNotNull(process(InputImage.fromBitmap(bitmap,0)).foregroundBitmap) { "前景を認識できませんでした" }
        suspend fun foregroundBitmap(file:ReferencedFile):Bitmap {
            require(file.type==ReferencedMediaType.Image) { "背景透過は画像だけで使用できます" }
            val input=withContext(Dispatchers.IO) { InputImage.fromFilePath(context,file.uri) }
            return requireNotNull(process(input).foregroundBitmap) { "前景を認識できませんでした" }
        }
        suspend fun subjectMasks(bitmap:Bitmap):List<SubjectAlphaMask> {
            check(multipleSubjects) { "複数被写体マスクが有効ではありません" }
            val result=process(InputImage.fromBitmap(bitmap,0))
            return result.subjects.mapNotNull { subject ->
                val width=subject.width;val height=subject.height
                val expected=width.toLong()*height
                require(width>0 && height>0 && expected<=bitmap.width.toLong()*bitmap.height)
                val confidence=subject.confidenceMask ?: return@mapNotNull null
                val values=confidence.duplicate().apply { rewind() }
                require(values.remaining().toLong()>=expected) { "被写体マスクのサイズが一致しません" }
                val alpha=ByteArray(expected.toInt())
                for(index in alpha.indices)alpha[index]=(values.get().coerceIn(0f,1f)*255f).roundToInt().toByte()
                val left=subject.startX;val top=subject.startY
                require(left>=0 && top>=0 && left+width<=bitmap.width && top+height<=bitmap.height)
                SubjectAlphaMask(left,top,width,height,alpha)
            }
        }
        private suspend fun process(input:InputImage)=suspendCancellableCoroutine<com.google.mlkit.vision.segmentation.subject.SubjectSegmentationResult> { continuation ->
            segmenter.process(input)
                .addOnSuccessListener { result ->
                    if(continuation.isActive)continuation.resume(result)
                    else result.foregroundBitmap?.recycle()
                }
                .addOnFailureListener { if(continuation.isActive)continuation.resumeWithException(it) }
        }
    }

    internal suspend fun <T> withSubjectFrameSession(onDownload:(Float?)->Unit={},multipleSubjects:Boolean=false,
        block:suspend (SubjectFrameSession)->T):T {
        val options=SubjectSegmenterOptions.Builder().apply {
            if(multipleSubjects)enableMultipleSubjects(SubjectSegmenterOptions.SubjectResultOptions.Builder().enableConfidenceMask().build())
            else enableForegroundBitmap()
        }.build()
        val segmenter=SubjectSegmentation.getClient(options)
        try {
            val installer=ModuleInstall.getClient(context)
            val available = withTimeout(180_000L) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    installer.areModulesAvailable(segmenter)
                        .addOnSuccessListener { result ->
                            if (continuation.isActive) continuation.resume(result.areModulesAvailable())
                        }
                        .addOnFailureListener {
                            if (continuation.isActive) continuation.resume(false)
                        }
                        .addOnCanceledListener { continuation.cancel() }
                }
            }
            if (available) {
                onDownload(1f)
                return block(SubjectFrameSession(segmenter, multipleSubjects))
            }
            var listener:InstallStatusListener?=null
            try {
                withTimeout(180000L) {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        onDownload(null)
                        listener=InstallStatusListener { update ->
                            update.progressInfo?.let { info -> if(info.totalBytesToDownload>0)onDownload(info.bytesDownloaded.toFloat()/info.totalBytesToDownload) }
                            when(update.installState) {
                                ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED -> if(continuation.isActive) { onDownload(1f);continuation.resume(Unit) }
                                ModuleInstallStatusUpdate.InstallState.STATE_FAILED,
                                ModuleInstallStatusUpdate.InstallState.STATE_CANCELED -> if(continuation.isActive)continuation.resumeWithException(IllegalStateException("被写体モデルを取得できませんでした"))
                            }
                        }
                        installer.installModules(ModuleInstallRequest.newBuilder().addApi(segmenter).setListener(listener!!).build())
                            .addOnSuccessListener { if(it.areModulesAlreadyInstalled() && continuation.isActive) { onDownload(1f);continuation.resume(Unit) } }
                            .addOnFailureListener { if(continuation.isActive)continuation.resumeWithException(it) }
                    }
                }
            } finally { listener?.let(installer::unregisterListener) }
            return block(SubjectFrameSession(segmenter,multipleSubjects))
        } finally { segmenter.close() }
    }

    internal suspend fun subjectAlphaMasks(bitmap:Bitmap,onDownload:(Float?)->Unit={}):List<SubjectAlphaMask> {
        require(bitmap.width in 1..4096 && bitmap.height in 1..4096 && bitmap.width.toLong()*bitmap.height<=16_777_216L)
        return withSubjectFrameSession(onDownload,multipleSubjects=true) { it.subjectMasks(bitmap) }
    }

    suspend fun foregroundBitmap(file:ReferencedFile,onDownload:(Float?)->Unit={}):Bitmap {
        require(file.type==ReferencedMediaType.Image) { "背景透過は画像だけで使用できます" }
        return withSubjectFrameSession(onDownload) { it.foregroundBitmap(file) }
    }

    suspend fun foregroundBitmap(source:Bitmap,onDownload:(Float?)->Unit={}):Bitmap=
        withSubjectFrameSession(onDownload) { it.foregroundBitmap(source) }

    suspend fun removeBackground(file: ReferencedFile, onDownload: (Float?) -> Unit = {}): String {
        val bitmap = foregroundBitmap(file, onDownload)
        return withContext(Dispatchers.IO) {
            val output = tempFile("background-removed", "png")
            try {
                FileOutputStream(output).use { stream ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "透過PNGを書き出せませんでした" }
                }
                publishFile(output, "image/png")
            } finally { bitmap.recycle(); output.delete() }
        }
    }

    suspend fun extractFrame(file: ReferencedFile, positionMillis: Long): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "フレーム切り取りは動画だけで使用できます" }
        val output = tempFile("frame-${positionMillis}ms", "png")
        try {
            // 端末ハードウェアデコーダ（MediaMetadataRetriever）で FFmpeg プロセス起動・コピーなしに直接取得を試みる。
            val hwFrame = runCatching {
                jp.essential.app.core.withMetadataRetriever { retriever ->
                    retriever.setDataSource(context, file.uri)
                    retriever.getFrameAtTime(
                        positionMillis.coerceAtLeast(0L) * 1_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                    )
                }
            }.getOrNull()
            if (hwFrame != null) {
                try {
                    FileOutputStream(output).use { stream ->
                        check(hwFrame.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    }
                    return@withContext publishFile(output, "image/png")
                } finally {
                    hwFrame.recycle()
                }
            }
            executeWithReadableInput(file) { sourcePath ->
                runFfmpeg(listOf("-ss", seconds(positionMillis), "-i", sourcePath, "-frames:v", "1", "-compression_level", "2", "-y", output.absolutePath))
            }
            publishFile(output, "image/png")
        } finally {
            output.delete()
        }
    }

    /** プレイヤーの対応状況に依存せず、選択時刻の確認用フレームを小さく読み出す。 */
    suspend fun previewFrame(file: ReferencedFile, positionMillis: Long): Bitmap = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "プレビューは動画だけで使用できます" }
        val frame = jp.essential.app.core.withMetadataRetriever { retriever ->
            retriever.setDataSource(context, file.uri)
            retriever.getFrameAtTime(
                positionMillis.coerceAtLeast(0L) * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST,
            )
        } ?: error("この時刻の映像を読み取れませんでした")
        val maxDimension = maxOf(frame.width, frame.height)
        if (maxDimension <= 1_280) return@withContext frame
        val scale = 1_280f / maxDimension
        val scaled = Bitmap.createScaledBitmap(
            frame,
            (frame.width * scale).toInt().coerceAtLeast(1),
            (frame.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        frame.recycle()
        scaled
    }

    internal suspend fun forEachVideoFrame(
        file: ReferencedFile,
        positionsMillis: List<Long>,
        maxDimension: Int = 1_280,
        action: suspend (Long, Bitmap) -> Unit,
    ) = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "動画だけを解析できます" }
        jp.essential.app.core.withMetadataRetriever { retriever ->
            retriever.setDataSource(context, file.uri)
            positionsMillis.forEach { position ->
                currentCoroutineContext().ensureActive()
                val timeUs = position.coerceAtLeast(0L) * 1_000L
                val frame = if (Build.VERSION.SDK_INT >= 27 && maxDimension <= 512) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        maxDimension,
                        maxDimension,
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                } ?: error("動画のフレームを読み取れませんでした")
                val longest = maxOf(frame.width, frame.height)
                val sample = if (longest <= maxDimension) {
                    frame
                } else {
                    val scale = maxDimension.toFloat() / longest
                    Bitmap.createScaledBitmap(
                        frame,
                        (frame.width * scale).toInt().coerceAtLeast(1),
                        (frame.height * scale).toInt().coerceAtLeast(1),
                        true,
                    ).also { frame.recycle() }
                }
                try { action(position, sample) } finally { sample.recycle() }
            }
        }
    }

    suspend fun convertVideoToMp3(file: ReferencedFile): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "MP3変換は動画だけで使用できます" }
        val output = tempFile("audio", "mp3")
        try {
            executeWithReadableInput(file) { sourcePath ->
                runFfmpeg(listOf("-i", sourcePath, "-vn", "-c:a", "libmp3lame", "-q:a", "2", "-threads", "0", "-y", output.absolutePath))
            }
            publishFile(output, "audio/mpeg")
        } finally {
            output.delete()
        }
    }

    suspend fun makeGif(file: ReferencedFile, preset: GifPreset): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Video) { "GIF化は動画だけで使用できます" }
        val output = tempFile("${preset.label}-gif", "gif")
        val filter = "fps=${preset.fps},scale=${preset.width}:-1:flags=lanczos,split[s0][s1];[s0]palettegen=max_colors=256[p];[s1][p]paletteuse=dither=sierra2_4a"
        try {
            executeWithReadableInput(file) { sourcePath ->
                runFfmpeg(listOf("-i", sourcePath, "-filter_complex", filter, "-loop", "0", "-threads", "0", "-y", output.absolutePath))
            }
            publishFile(output, "image/gif")
        } finally {
            output.delete()
        }
    }

    /** 半音単位でキーを変更し、テンポを維持したWAVを別ファイルへ保存する。 */
    suspend fun changeAudioKey(file: ReferencedFile, semitones: Int): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Audio) { "キー変更は音声ファイルだけで使用できます" }
        require(semitones in -10..10) { "キーは−10〜＋10で指定してください" }
        val output = tempFile("key", "wav")
        try {
            executeWithReadableInput(file) { sourcePath ->
                runFfmpeg(listOf("-i", sourcePath, "-vn", "-af", AudioKeyFilter.create(semitones),
                    "-c:a", "pcm_s16le", "-y", output.absolutePath))
            }
            val key = if (semitones > 0) "+$semitones" else "$semitones"
            publishFile(output, "audio/wav", "${file.name.substringBeforeLast('.')}-key$key-${UUID.randomUUID()}.wav")
        } finally {
            output.delete()
        }
    }

    suspend fun trimAudio(file: ReferencedFile, startMillis: Long, endMillis: Long): String = withContext(Dispatchers.IO) {
        require(file.type == ReferencedMediaType.Audio || file.type == ReferencedMediaType.Video) {
            "音声切り取りは音声または動画ファイルで使用できます"
        }
        require(endMillis > startMillis) { "終了地点は開始地点より後にしてください" }
        val extension = "wav"
        val output = tempFile("trimmed-audio", extension)
        try {
            // ローカル PCM16 WAV は FFmpeg 起動なしで Rust による高速ブロック複製へ委譲する。
            val directPath = if (file.uri.scheme == "file") file.uri.path else null
            val trimmedByRust = directPath != null &&
                file.name.endsWith(".wav", ignoreCase = true) &&
                EssentialCore.trimWav(directPath, output.absolutePath, startMillis, endMillis)
            if (!trimmedByRust) {
                executeWithReadableInput(file) { sourcePath ->
                    runFfmpeg(listOf("-ss", seconds(startMillis), "-i", sourcePath, "-t", seconds(endMillis - startMillis), "-vn", "-c:a", "pcm_s16le", "-y", output.absolutePath))
                }
            }
            publishFile(output, mimeFor(extension))
        } finally {
            output.delete()
        }
    }

    private fun compressImage(file: ReferencedFile, targetMegabytes: Int): String {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val opened = resolver.openInputStream(file.uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
            true
        } ?: false
        if (!opened) error("画像を開けませんでした")
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "画像を読み取れませんでした" }

        // 巨大画像はデコード段階から inSampleSize でメモリ使用量を抑制する。
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
        val bitmap = resolver.openInputStream(file.uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("画像を読み取れませんでした")

        val output = tempFile("compressed-image", "jpg")
        val target = targetMegabytes.toLong() * MEBIBYTE
        var working = bitmap
        val memoryStream = ByteArrayOutputStream(256 * 1024)
        try {
            var bestBytes: ByteArray? = null
            for (step in 0 until 8) {
                memoryStream.reset()
                working.compress(Bitmap.CompressFormat.JPEG, 92, memoryStream)
                if (memoryStream.size() <= target) {
                    bestBytes = memoryStream.toByteArray()
                    break
                }
                memoryStream.reset()
                working.compress(Bitmap.CompressFormat.JPEG, 35, memoryStream)
                if (memoryStream.size() <= target || working.width <= 960) {
                    // メモリ上で 35..92 の品質を二分探索し、ファイル書き出し回数を1回に抑える。
                    var low = 35
                    var high = 92
                    bestBytes = memoryStream.toByteArray()
                    repeat(4) {
                        val mid = (low + high) / 2
                        memoryStream.reset()
                        working.compress(Bitmap.CompressFormat.JPEG, mid, memoryStream)
                        if (memoryStream.size() <= target) {
                            bestBytes = memoryStream.toByteArray()
                            low = mid + 1
                        } else {
                            high = mid - 1
                        }
                    }
                    break
                }
                val scaled = Bitmap.createScaledBitmap(
                    working,
                    (working.width * 0.82f).toInt().coerceAtLeast(1),
                    (working.height * 0.82f).toInt().coerceAtLeast(1),
                    true,
                )
                if (working !== bitmap) working.recycle()
                working = scaled
            }
            val finalBytes = bestBytes ?: run {
                memoryStream.reset()
                working.compress(Bitmap.CompressFormat.JPEG, 35, memoryStream)
                memoryStream.toByteArray()
            }
            FileOutputStream(output).use { it.write(finalBytes) }
            return publishFile(output, "image/jpeg")
        } finally {
            if (working !== bitmap) working.recycle()
            bitmap.recycle()
            output.delete()
        }
    }

    private fun compressVideo(file: ReferencedFile, targetMegabytes: Int): String {
        val durationSeconds = (file.durationMillis / 1000.0).coerceAtLeast(1.0)
        // コンテナとビットレート変動を見込み、指定上限を超えないよう余裕を持たせる。
        val totalBitRate = ((targetMegabytes * MEBIBYTE * 8 * 0.82) / durationSeconds).toLong()
        val audioBitRate = minOf(128_000L, (totalBitRate * 0.18).toLong()).coerceAtLeast(48_000L)
        val videoBitRate = (totalBitRate - audioBitRate).coerceAtLeast(120_000L)
        val output = tempFile("compressed-video", "mp4")
        try {
            executeWithReadableInput(file) { sourcePath ->
                val hwResult = runCatching {
                    runFfmpeg(
                        listOf(
                            "-i", sourcePath, "-c:v", "h264_mediacodec",
                            "-b:v", videoBitRate.toString(), "-c:a", "aac", "-b:a", audioBitRate.toString(),
                            "-movflags", "+faststart", "-y", output.absolutePath,
                        ),
                    )
                }
                if (hwResult.isFailure || !output.exists() || output.length() <= 0L) {
                    output.delete()
                    runFfmpeg(
                        listOf(
                            "-i", sourcePath, "-c:v", "mpeg4",
                            "-b:v", videoBitRate.toString(), "-maxrate", videoBitRate.toString(),
                            "-bufsize", (videoBitRate * 2).toString(), "-c:a", "aac", "-b:a", audioBitRate.toString(),
                            "-threads", "0", "-movflags", "+faststart", "-y", output.absolutePath,
                        ),
                    )
                }
            }
            return publishFile(output, "video/mp4")
        } finally {
            output.delete()
        }
    }

    private fun compressAudio(file: ReferencedFile, targetMegabytes: Int): String {
        val durationSeconds = (file.durationMillis / 1000.0).coerceAtLeast(1.0)
        val bitRate = ((targetMegabytes * MEBIBYTE * 8 * 0.94) / durationSeconds).toLong().coerceIn(32_000L, 320_000L)
        val output = tempFile("compressed-audio", "m4a")
        try {
            executeWithReadableInput(file) { sourcePath ->
                runFfmpeg(listOf("-i", sourcePath, "-vn", "-c:a", "aac", "-b:a", bitRate.toString(), "-y", output.absolutePath))
            }
            return publishFile(output, "audio/mp4")
        } finally {
            output.delete()
        }
    }

    private fun runFfmpeg(arguments: List<String>) {
        FfmpegRunner.execute(context, arguments)
    }

    private fun copyToCache(file: ReferencedFile): File {
        val extension = file.name.substringAfterLast('.', "bin").replace(Regex("[^A-Za-z0-9]"), "").ifBlank { "bin" }
        val output = tempFile("source", extension)
        context.contentResolver.openInputStream(file.uri)?.use { input ->
            FileOutputStream(output).use { out ->
                val buf = ByteArray(65_536)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        } ?: error("参照ファイルを開けませんでした")
        check(output.length() > 0L) { "参照ファイルが空です" }
        return output
    }

    internal fun publishFile(source: File, mimeType: String, displayNameOverride: String? = null): String {
        check(source.exists() && source.length() > 0L) { "出力ファイルが生成されませんでした" }
        val displayName = (displayNameOverride ?: source.name)
            .replace(Regex("[^A-Za-z0-9ぁ-んァ-ヶ一-龠._-]"), "_")
            .replace("..", "_")
            .trim('.')
            .ifBlank { "Essential-output.bin" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Essential")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("保存先を作成できませんでした")
            try {
                context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().use { input ->
                        val buf = ByteArray(65_536)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                    }
                } ?: error("保存先を開けませんでした")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            } catch (error: Throwable) {
                context.contentResolver.delete(uri, null, null)
                throw error
            }
        } else {
            val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Essential").apply { mkdirs() }
            val destination = File(directory, displayName)
            check(destination.canonicalFile.parentFile == directory.canonicalFile) { "無効な出力ファイル名です" }
            source.copyTo(destination, overwrite = true)
        }
        return displayName
    }

    private fun tempFile(label: String, extension: String) = File(context.cacheDir, "Essential-$label-${UUID.randomUUID()}.$extension")
    private fun seconds(millis: Long) = "%.3f".format(java.util.Locale.US, millis / 1000.0)
    private fun formatGain(gain: Float) = "%.4f".format(java.util.Locale.US, gain)
    private fun mimeFor(extension: String) = when (extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        else -> "application/octet-stream"
    }

    companion object {
        private const val MEBIBYTE = 1024L * 1024L
    }
}
